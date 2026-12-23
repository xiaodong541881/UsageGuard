package com.usageguard.data.repo

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.usageguard.data.source.channel.installerPackageName
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.room.Room
import com.usageguard.data.db.AppBatterySnapshot
import com.usageguard.data.db.AppDailyUsage
import com.usageguard.data.db.AppDatabase
import com.usageguard.data.db.BatterySnapshot
import com.usageguard.data.db.NetEvent
import com.usageguard.data.db.PermissionEvent
import com.usageguard.data.db.RiskSnapshot
import com.usageguard.data.db.SyncStateRow
import com.usageguard.data.db.UsageAgg
import com.usageguard.data.source.AppOpsAccessEvent
import com.usageguard.data.source.AppOpsCollector
import com.usageguard.data.source.AppOpsParser
import com.usageguard.data.source.SystemQuery
import com.usageguard.data.source.UsageSessionReader
import com.usageguard.data.source.UsageStatsCollector
import com.usageguard.domain.AbnormalType
import com.usageguard.domain.BatteryMath
import com.usageguard.domain.BatteryStatsParser
import com.usageguard.domain.ForegroundSession
import com.usageguard.domain.RiskEngine
import com.usageguard.domain.RiskLevel
import com.usageguard.domain.RiskRules
import com.usageguard.domain.TrendCalculator
import com.usageguard.domain.TrendPoint
import com.usageguard.domain.UidBatteryStats
import com.usageguard.domain.UsageEvent
import com.usageguard.domain.foregroundDurations
import com.usageguard.domain.foregroundSessions
import com.usageguard.monitor.BatterySnapshotCalculator
import com.usageguard.monitor.isFullCharge
import com.usageguard.monitor.opShortLabel
import com.usageguard.monitor.currentLevel
import com.usageguard.util.Range
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

// 阶段二 daily_counter 事件类型（与 monitor/ScreenStateReceiver.kt 的 ScreenStateRecorder 常量一致）
private const val TYPE_SCREEN_ON = "screen_on"
private const val TYPE_SCREEN_OFF = "screen_off"
private const val TYPE_UNLOCK = "unlock"

/**
 * 同步处理器（P2）：纯逻辑，可单测。
 * 输入 dumpsys appops 文本 → 解析 → 去重入库 → 重算异常与风险快照 → 推进游标。
 * 任一步失败不写脏数据（全部插入在同一事务内由调用方兜底为“失败保留旧数据”）。
 */
class SyncProcessor(
    private val dao: com.usageguard.data.db.UsageDao,
    private val isSystemApp: (String) -> Boolean = { false },
    private val rarePermissionCategories: (String) -> Set<String> = { emptySet() },
) {
    suspend fun processAppOpsDump(dump: String, zone: ZoneId = ZoneId.systemDefault()): Int {
        val events = AppOpsParser.parse(dump, zone)
        if (events.isEmpty()) return 0
        // IGNORE 冲突返回 -1：只计真正新增的行
        val inserted = dao.insertPermissionEvents(
            events.map { PermissionEvent(pkg = it.pkg, op = it.op, timestamp = it.timestamp, foreground = it.foreground) }
        ).count { it >= 0 }

        // 重算全部异常与风险快照（v1 规模可控；只写内存中计算好的结果，不破坏旧数据）
        val all = dao.permissionEventsBetween(0L, Long.MAX_VALUE)
            .map { it.copy(op = it.op.removePrefix("android:").uppercase()) }
        val today = Instant.now().atZone(zone).toLocalDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        val abnormalOut = ArrayList<com.usageguard.data.db.AbnormalEvent>()
        val snapshots = ArrayList<RiskSnapshot>()
        for ((pkg, evs) in all.groupBy { it.pkg }) {
            val domainEvents = evs.map { AppOpsAccessEvent(it.pkg, it.op, it.timestamp, it.foreground) }
            val res = RiskEngine.compute(
                domainEvents, null, rarePermissionCategories(pkg), isSystemApp(pkg), zone
            )
            res.abnormal.forEach {
                abnormalOut.add(com.usageguard.data.db.AbnormalEvent(pkg = it.pkg, type = it.type.name, timestamp = it.timestamp, detail = it.detail))
            }
            snapshots.add(RiskSnapshot(pkg, today, res.score, res.level.name))
        }
        dao.clearAbnormalEvents()
        dao.clearRiskSnapshots()
        dao.insertAbnormalEvents(abnormalOut)
        dao.upsertRiskSnapshots(snapshots)
        dao.upsertSyncState(SyncStateRow("last_event_ts", events.maxOf { it.timestamp }))
        return inserted
    }
}

/** 同步管理器：UsageStats + 通道 AppOps → 本地库；任一步失败返回 Failure，旧数据原样保留。 */
class SyncManager(
    private val dao: com.usageguard.data.db.UsageDao,
    private val context: Context,
    private val processor: SyncProcessor,
    private val systemQuery: SystemQuery,
    /** 是否允许高级采集（AppOps 通道）；基础模式仅采集 UsageStats，不访问 shell 通道。 */
    private val advanced: () -> Boolean = { true },
) {
    /** 切日幂等游标：持久化于 sync_state（key="last_day_id"），跨进程/重启/时区回退均有效。 */
    companion object {
        const val KEY_LAST_DAY_ID = "last_day_id"
    }

    suspend fun run(): SyncResult {
        return try {
            // 0) 切日幂等：只把 last_day_id 推进到“实际可得”的今天（不伪造缺失日、不补历史快照）。
            //    时区回退（今天 id < 已存 id）同样只更新为今天，不做任何回溯。
            val zone = ZoneId.systemDefault()
            val todayId = java.time.LocalDate.now(zone)
                .format(DateTimeFormatter.BASIC_ISO_DATE).toLong()
            if (dao.syncValue(KEY_LAST_DAY_ID) != todayId) {
                dao.upsertSyncState(SyncStateRow(KEY_LAST_DAY_ID, todayId))
            }

            // 1) UsageStats（使用情况访问已授予时）
            val usage = UsageStatsCollector(context).collectDailyUsage(7)
            dao.upsertDailyUsage(usage)
            // 基础模式：不调用 AppOps / shell 通道，不使用情况也不报同步失败
            if (!advanced()) return SyncResult.Success(0)

            // 2) 通道 AppOps（当前选中通道 → 其余已就绪通道；无通道判失败，不写脏数据）
            val dump = AppOpsCollector(systemQuery).collectDump()
                ?: throw IllegalStateException("appops 通道不可用")
            val inserted = processor.processAppOpsDump(dump)
            SyncResult.Success(inserted)
        } catch (e: Exception) {
            SyncResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }
}

/** 真实仓库：页面数据全部来自本地库 + 领域层。 */
class RealUsageRepository(
    context: Context,
    database: AppDatabase? = null,
    /** 异常提醒策略（白名单 / 阈值 / 免打扰由 MonitorManager.shouldAlert 提供）。 */
    private val alertPolicy: (pkg: String, score: Int) -> Boolean = { _, _ -> true },
    /** 异常检测开关（关闭后不再重算异常与提醒，历史异常保留）。 */
    private val abnormalEnabled: () -> Boolean = { true },
    /** 监控白名单（采集时过滤这些应用的事件，不入库）。 */
    private val exclusions: () -> Set<String> = { emptySet() },
    /** 是否处于高级采集模式；基础模式禁止任何 su / shell 通道调用。 */
    private val advanced: () -> Boolean = { true },
) : UsageRepository {
    /** 内置追踪器 IP 库（assets/trackers.json），网络记录标记用。 */
    private val trackerRules: com.usageguard.monitor.TrackerRules by lazy {
        com.usageguard.monitor.TrackerRules.load(appContext)
    }
    private val appContext = context.applicationContext
    private val zone: ZoneId = ZoneId.systemDefault()
    val database: AppDatabase = database ?: Room.databaseBuilder(appContext, AppDatabase::class.java, "usage_guard.db")
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
        .build()
    private val dao = this.database.usageDao()
    private val pm = appContext.packageManager
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** 揪咪探针实时事件入库存档：唯一索引 (pkg,op,timestamp,foreground) 天然去重。
     *  入库前把探针的 appops 全名（android:xxx）归一化为短名（与 dumpsys 口径一致），
     *  保证与历史短名事件同表同口径（否则同一操作会以两种 op 值重复计分）。 */
    suspend fun insertMonitorEvents(rows: List<PermissionEvent>) {
        val normalized = rows.map { it.copy(op = it.op.removePrefix("android:").uppercase()) }
        dao.insertPermissionEvents(normalized)
        // 异常检测开关关闭时不重算异常、不提醒（历史异常记录保留）。
        if (!abnormalEnabled()) return
        val abnormal = recomputeFromLiveEvents(normalized)
        for ((a, score) in abnormal) {
            if (!alertPolicy(a.pkg, score)) continue
            val typeLabel = com.usageguard.domain.AbnormalType.entries
                .firstOrNull { it.name == a.type }?.label ?: a.type
            com.usageguard.notify.Notifier.postAbnormalAlert(
                appContext,
                labelOf(a.pkg),
                typeLabel,
            )
        }
    }

    /** 探针网络连接事件入库存档：探针只报 uid（pkg 为 "uid:<uid>" 占位），
     *  入库前解析为真实应用包名（uid<10000 或解析失败标 "system:<uid>"），
     *  保证唯一索引 (pkg,remoteAddr,port,proto,startTime) 口径一致。
     *  REPLACE 冲突策略保留会话最新 end（探针会多次补写同一会话）。
     *  监控白名单内的应用解析后在此过滤（不入库）。 */
    suspend fun insertNetEvents(rows: List<NetEvent>) {
        val ex = exclusions()
        dao.insertNetEvents(
            rows.map { ev ->
                val uid = ev.pkg.removePrefix("uid:").toIntOrNull()
                ev.copy(pkg = if (uid != null) uidToPkg(uid) else ev.pkg)
            }.filter { it.pkg !in ex }
        )
    }

    /** uid → 应用包名；uid<10000 是系统/共享 uid，统一标为 "system:<uid>"。 */
    private fun uidToPkg(uid: Int): String {
        if (uid < 10000) return "system:$uid"
        val pkgs = try { pm.getPackagesForUid(uid) } catch (e: Exception) { null }
        return if (pkgs.isNullOrEmpty()) "system:$uid" else pkgs[0]
    }

    /** P2：实时事件增量重算风险快照与异常记录（按触及包、今日窗口）。
     *  探针上报的是 appops 全名（android:xxx），重算前归一化为短名（与 dumpsys 口径一致）。
     *  返回新产生的异常与其所在风险分（供提醒阈值判断）。 */
    private suspend fun recomputeFromLiveEvents(
        newEvents: List<PermissionEvent>,
    ): List<Pair<com.usageguard.data.db.AbnormalEvent, Int>> {
        if (newEvents.isEmpty()) return emptyList()
        val touched = newEvents.map { it.pkg }.toSet()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val fromMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val toMs = now.toEpochMilli()
        val dateStr = today.format(fmt)
        val alertFrom = now.minus(2, java.time.temporal.ChronoUnit.MINUTES).toEpochMilli()
        val usageAgg = dao.usageBetween(dateStr, dateStr)
        val totalDeviceMs = usageAgg.sumOf { it.foregroundMs }
        val alerted = mutableListOf<Pair<com.usageguard.data.db.AbnormalEvent, Int>>()
        for (pkg in touched) {
            val events = toDomain(dao.permissionEventsBetween(fromMs, toMs).filter { it.pkg == pkg })
            if (events.isEmpty()) continue
            val daily = RiskEngine.DailyUsage(
                foregroundMs = usageAgg.firstOrNull { it.pkg == pkg }?.foregroundMs ?: 0L,
                totalDeviceMs = totalDeviceMs,
            )
            val res = RiskEngine.compute(events, daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
            dao.upsertRiskSnapshots(listOf(RiskSnapshot(pkg, dateStr, res.score, res.level.name)))
            dao.deleteAbnormalFor(pkg, fromMs, toMs)
            val inserted = res.abnormal.map {
                com.usageguard.data.db.AbnormalEvent(
                    pkg = it.pkg, type = it.type.name, timestamp = it.timestamp, detail = it.detail,
                )
            }
            dao.insertAbnormalEvents(inserted)
            alerted += inserted.filter { it.timestamp >= alertFrom }.map { it to res.score }
        }
        return alerted
    }

    private val processor = SyncProcessor(
        dao,
        isSystemApp = { pkg -> isSystemPackage(pkg) },
        rarePermissionCategories = { pkg -> rareCategoriesOf(pkg) },
    )
    /** 系统只读查询（三通道 + PM 回退，缓存）。 */
    private val systemQuery = SystemQuery(appContext)
    private val syncManager = SyncManager(dao, appContext, processor, systemQuery, advanced)

    private fun isSystemPackage(pkg: String): Boolean = try {
        val ai = pm.getApplicationInfo(pkg, 0)
        (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    } catch (e: Exception) { false }

    private fun rareCategoriesOf(pkg: String): Set<String> = try {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        info.requestedPermissions.orEmpty()
            .mapNotNull { RiskRules.RARE_PERMISSION_CATEGORIES[it] }
            .toSet()
    } catch (e: Exception) { emptySet() }

    private fun labelOf(pkg: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    /** 归一化 op 名：探针实时事件为 appops 全名（android:xxx），dumpsys 为短名（FINE_LOCATION）。 */
    private fun toDomain(evs: List<PermissionEvent>): List<AppOpsAccessEvent> =
        evs.map { AppOpsAccessEvent(it.pkg, it.op.removePrefix("android:").uppercase(), it.timestamp, it.foreground) }

    /** 页面应用集合 = 有用量 ∪ 有权限事件（避免纯后台 App 从列表消失）；
     *  元数据（来源分类/安装者/系统/禁用/冻结）统一取自系统快照（三通道 + PM 回退，缓存）。 */
    private suspend fun pageRows(range: Range, now: Instant): List<AppRow> = withContext(Dispatchers.IO) {
        val fromMs = range.start(now, zone).toEpochMilli()
        val fromDate = Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().format(fmt)
        val toDate = now.atZone(zone).toLocalDate().format(fmt)
        val usage = dao.usageBetween(fromDate, toDate)
        val events = dao.permissionEventsBetween(fromMs, now.toEpochMilli())
        val pkgs = (usage.map { it.pkg } + events.map { it.pkg }).distinct()
        val deviceFg = usage.sumOf { it.foregroundMs }
        val meta = systemQuery.snapshots().associateBy { it.pkg }
        val usageByPkg = usage.associateBy { it.pkg }
        val eventsByPkg = events.groupBy { it.pkg }
        pkgs.map { pkg ->
            val agg = usageByPkg[pkg]
            val evs = toDomain(eventsByPkg[pkg].orEmpty())
            val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
            val res = RiskEngine.compute(evs, daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
            val s = meta[pkg]
            AppRow(
                pkg, labelOf(pkg), agg?.foregroundMs ?: 0L, agg?.launches?.toInt() ?: 0,
                res.score, res.level,
                installer = s?.installer, isSystem = s?.system ?: false,
                isDisabled = s?.isDisabled ?: false, isSuspended = s?.suspended ?: false,
                lastUsedAt = 0L, source = s?.source,
            )
        }
    }

    override suspend fun home(range: Range, now: Instant): HomeOverview = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        android.util.Log.w("UsageGuardPerf", "home() start $t0 range=${range.name}")
        val rows = pageRows(range, now)
        val total = rows.sumOf { it.usageMs }
        val top5 = rows.sortedByDescending { it.usageMs }.take(5).map { TopRow(it.pkg, it.label, it.usageMs) }
        val risk = rows.filter { it.score >= RiskRules.HIGH_SCORE_CUTOFF }
        val fromMs = range.start(now, zone).toEpochMilli()
        val todayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val abnormal = dao.abnormalEventsBetween(fromMs, now.toEpochMilli()).take(5).map {
            AbnormalRow(it.pkg, labelOf(it.pkg), "", abnormalTypeOf(it.type), it.timestamp)
        }
        val hourly = IntArray(24)
        dao.permissionEventsBetween(todayStart, now.toEpochMilli())
            .forEach { ev ->
                val h = java.time.Instant.ofEpochMilli(ev.timestamp).atZone(zone).hour
                if (h in 0..23) hourly[h]++
            }
        android.util.Log.w("UsageGuardPerf", "home() done ${System.currentTimeMillis() - t0}ms")
        HomeOverview(
            rangeLabel = range.label, totalUsageMs = total, appCount = rows.size,
            // 与记录页「共 N 条记录」同口径：eventLogCount（权限 + 网络 + 异常 全类型），同时间范围枚举
            permissionCalls = eventLogCount(null, fromMs, now.toEpochMilli(), null),
            backgroundCalls = dao.permissionEventsBetween(fromMs, now.toEpochMilli()).count { !it.foreground },
            riskAppCount = risk.size, maxRiskScore = risk.maxOfOrNull { it.score } ?: 0,
            top5 = top5, recentAbnormal = abnormal, hourly = hourly,
        )
    }

    override suspend fun apps(range: Range, sort: AppSort, riskOnly: Boolean, query: String, now: Instant): List<AppRow> =
        withContext(Dispatchers.IO) {
            var result = pageRows(range, now)
            if (riskOnly) result = result.filter { it.score >= RiskRules.HIGH_SCORE_CUTOFF }
            if (query.isNotBlank()) result = result.filter { it.label.contains(query) || it.pkg.contains(query) }
            when (sort) {
                AppSort.USAGE -> result.sortedByDescending { it.usageMs }
                AppSort.RISK -> result.sortedByDescending { it.score }
                AppSort.NAME -> result.sortedBy { it.label }
            }
        }

    /** 全部已安装应用（含已停用）：包集合与元数据统一取自系统快照（三通道 + PM 回退，缓存），
     *  保证来源分类卡六桶之和 == 已安装总数（含已停用）。 */
    override suspend fun allApps(range: Range, now: Instant): List<AppRow> = withContext(Dispatchers.IO) {
        val fromMs = range.start(now, zone).toEpochMilli()
        val fromDate = java.time.Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().format(fmt)
        val toDate = now.atZone(zone).toLocalDate().format(fmt)
        val usage = dao.usageBetween(fromDate, toDate)
        val events = dao.permissionEventsBetween(fromMs, now.toEpochMilli())
        val deviceFg = usage.sumOf { it.foregroundMs }
        val usageByPkg = usage.associateBy { it.pkg }
        val eventsByPkg = events.groupBy { it.pkg }
        val bgCallsOf = events
            .asSequence()
            .filter { !it.foreground }
            .groupingBy { it.pkg }
            .eachCount()
        systemQuery.snapshots().map { s ->
            val pkg = s.pkg
            val agg = usageByPkg[pkg]
            val pkgEvents = eventsByPkg[pkg].orEmpty()
            val evs = toDomain(pkgEvents)
            val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
            val res = RiskEngine.compute(evs, daily, rareCategoriesOf(pkg), s.system, zone)
            AppRow(
                pkg = pkg,
                label = labelOf(pkg),
                usageMs = agg?.foregroundMs ?: 0L,
                launches = agg?.launches?.toInt() ?: 0,
                score = res.score, level = res.level,
                installer = s.installer,
                isSystem = s.system,
                isDisabled = s.isDisabled,
                isSuspended = s.suspended,
                lastUsedAt = pkgEvents.maxOfOrNull { it.timestamp } ?: 0L,
                source = s.source,
                bgCalls = bgCallsOf[pkg] ?: 0,
            )
        }
    }

    /** 实时应用级停用包集合：以 PackageManager 当前设置为准（与快照缓存无关）。 */
    override suspend fun disabledAppPkgs(pkgs: List<String>): Set<String> = withContext(Dispatchers.IO) {
        pkgs.filter { systemQuery.appDisabled(it) }.toSet()
    }

    override suspend fun permissionRecords(range: Range, now: Instant): List<PermissionRecordRow> {
        val fromMs = range.start(now, zone).toEpochMilli()
        return dao.permissionEventsBetween(fromMs, now.toEpochMilli()).map {
            PermissionRecordRow(it.pkg, labelOf(it.pkg), it.op, AppOpsParser.opLabel(it.op), it.timestamp, it.foreground)
        }
    }

    override suspend fun abnormalRecords(range: Range, now: Instant): List<AbnormalRow> {
        val fromMs = range.start(now, zone).toEpochMilli()
        return dao.abnormalEventsBetween(fromMs, now.toEpochMilli()).map {
            AbnormalRow(it.pkg, labelOf(it.pkg), "", abnormalTypeOf(it.type), it.timestamp)
        }
    }

    override suspend fun netRecords(range: Range, now: Instant): List<NetRecordRow> {
        val fromMs = range.start(now, zone).toEpochMilli()
        val tracker = trackerRules
        return dao.netEventsBetween(fromMs, now.toEpochMilli()).map {
            NetRecordRow(
                pkg = it.pkg,
                label = if (it.pkg.startsWith("system:")) "系统进程" else labelOf(it.pkg),
                remoteAddr = it.remoteAddr, port = it.port, proto = it.proto,
                startTime = it.startTime, endTime = it.endTime, foreground = it.foreground,
                // v1.3.0：命中内置追踪器 IP 库时标记平台名
                tracker = tracker.match(it.remoteAddr),
            )
        }
    }

    override suspend fun detail(pkg: String, range: Range, now: Instant): AppDetail? = withContext(Dispatchers.IO) {
        val fromMs = range.start(now, zone).toEpochMilli()
        val toMs = now.toEpochMilli()
        val fromDate = Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().format(fmt)
        val toDate = now.atZone(zone).toLocalDate().format(fmt)
        val usageRows = dao.usageBetween(fromDate, toDate)
        val agg = usageRows.firstOrNull { it.pkg == pkg }
        val events = dao.permissionEventsBetween(fromMs, toMs).filter { it.pkg == pkg }.sortedBy { it.timestamp }
        val deviceFg = usageRows.sumOf { it.foregroundMs }
        val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
        val dom = toDomain(events)
        val res = RiskEngine.compute(dom, daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)

        val trend: List<TrendPoint> = if (range == Range.TODAY) {
            hourlyTrend(pkg, now)
        } else {
            TrendCalculator.bucketsForRange(dao.allDailyUsage().filter { it.pkg == pkg }, range, zone)
        }

        val breakdown = dom.groupBy { opShortLabel(it.op) }.map { (label, evs) ->
            PermCount(label, evs.count { it.foreground }, evs.count { !it.foreground })
        }
        val behaviorBreakdown = dom.groupBy { behaviorCategory(it.op) }.map { (cat, evs) ->
            PermCount(cat, evs.count { it.foreground }, evs.count { !it.foreground })
        }
        val abnormal = dao.abnormalEventsBetween(fromMs, toMs).filter { it.pkg == pkg }
            .map { AbnormalRow(it.pkg, labelOf(it.pkg), "", abnormalTypeOf(it.type), it.timestamp) }
        if (agg == null && events.isEmpty() && abnormal.isEmpty()) return@withContext null
        AppDetail(
            pkg = pkg, label = labelOf(pkg), score = res.score, level = res.level,
            usageMs = agg?.foregroundMs ?: 0L, launches = agg?.launches?.toInt() ?: 0,
            sensitiveCalls = events.size, trend = trend,
            permBreakdown = breakdown, behaviorBreakdown = behaviorBreakdown,
            abnormal = abnormal, bill = res.bill,
        )
    }

    /** 第 4 批：应用风险分快速路径（仅 score/level，与 detail() 同口径；无记录也返回基线分，供徽章恒显）。 */
    override suspend fun appRiskOf(pkg: String, range: Range, now: Instant): RiskScoreRow? =
        withContext(Dispatchers.IO) {
            val fromMs = range.start(now, zone).toEpochMilli()
            val toMs = now.toEpochMilli()
            val fromDate = Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().format(fmt)
            val toDate = now.atZone(zone).toLocalDate().format(fmt)
            val usageRows = dao.usageBetween(fromDate, toDate)
            val agg = usageRows.firstOrNull { it.pkg == pkg }
            val events = dao.permissionEventsBetween(fromMs, toMs).filter { it.pkg == pkg }.sortedBy { it.timestamp }
            val deviceFg = usageRows.sumOf { it.foregroundMs }
            val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
            val res = RiskEngine.compute(toDomain(events), daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
            RiskScoreRow(res.score, res.level)
        }

    override suspend fun permissionGrants(): List<PermGrantRow> = withContext(Dispatchers.IO) {
        val installed = runCatching { pm.getInstalledApplications(0) }.getOrNull() ?: return@withContext emptyList()
        val out = ArrayList<PermGrantRow>()
        for (ai in installed) {
            val perms = runCatching {
                pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
                    .mapNotNull { perm ->
                        if (pm.checkPermission(perm, ai.packageName) == PackageManager.PERMISSION_GRANTED) {
                            sensitivePermLabel(perm)
                        } else null
                    }
                    .distinct()
            }.getOrElse { emptyList() }
            if (perms.isNotEmpty()) out.add(PermGrantRow(ai.packageName, labelOf(ai.packageName), perms))
        }
        out.sortedWith(compareByDescending<PermGrantRow> { it.perms.size }.thenBy { it.label })
    }

    /**
     * 今天按小时趋势：public API 无 INTERVAL_HOURLY，用 UsageEvents 前台事件计数（每小时启动次数）。
     */
    private fun hourlyTrend(pkg: String, now: Instant): List<TrendPoint> {
        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val from = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val perHour = LongArray(24)
        val events = usm.queryEvents(from, now.toEpochMilli())
        if (events != null) {
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.packageName != pkg || e.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
                val h = Instant.ofEpochMilli(e.timeStamp).atZone(zone).hour
                perHour[h]++
            }
        }
        return (0..23).map { h -> TrendPoint("${h}时", perHour[h]) }
    }

    override suspend fun refresh(): SyncResult = syncManager.run()

    override suspend fun syncInfo(): SyncInfo = withContext(Dispatchers.IO) {
        val last = dao.syncValue("last_event_ts")
        val bytes = try { appContext.getDatabasePath("usage_guard.db").length() } catch (e: Exception) { 0L }
        SyncInfo(last, dao.permissionEventCount(), dao.abnormalEventCount(), bytes)
    }

    override suspend fun attentionHeatmap(now: Instant): List<HeatmapRow> {
        val todayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val events = dao.permissionEventsBetween(todayStart, now.toEpochMilli())
        val byPkg = events.filter { !it.foreground }.groupBy { it.pkg }
        val rows = byPkg.entries.map { (pkg, evs) ->
            val counts = IntArray(24)
            for (e in evs) {
                val h = Instant.ofEpochMilli(e.timestamp).atZone(zone).hour
                if (h in 0..23) counts[h]++
            }
            HeatmapRow(pkg, labelOf(pkg), counts)
        }
        return rows.sortedByDescending { it.counts.sum() }.take(6)
    }

    override suspend fun attentionHour(hour: Int, now: Instant): List<AttentionHourRow> {
        val todayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val events = dao.permissionEventsBetween(todayStart, now.toEpochMilli())
        val rows = events.filter { !it.foreground }
            .filter { Instant.ofEpochMilli(it.timestamp).atZone(zone).hour == hour }
            .groupBy { it.pkg }
            .entries
            .map { (pkg, evs) -> AttentionHourRow(pkg, labelOf(pkg), evs.size) }
        return rows.sortedByDescending { it.count }
    }

    private fun abnormalTypeOf(name: String): AbnormalType = when (name) {
        "NIGHT" -> AbnormalType.NIGHT
        "HIGH_FREQUENCY" -> AbnormalType.HIGH_FREQUENCY
        else -> AbnormalType.BACKGROUND
    }

    // ---- v1.3.0：数据保留 / 备份导出 / 周报 / 深夜报告 ----

    /** 数据保留策略：删除 cutoff（时间戳）之前的事件与 cutoffDate 之前的日汇总/风险快照。
     *  cutoff<=0 表示保留全部（跳过清理）。 */
    suspend fun pruneOlderThan(cutoff: Long, cutoffDate: String?) {
        if (cutoff <= 0) return
        dao.deletePermissionEventsOlderThan(cutoff)
        dao.deleteNetEventsOlderThan(cutoff)
        dao.deleteAbnormalEventsOlderThan(cutoff)
        if (cutoffDate != null) {
            dao.deleteDailyUsageOlderThan(cutoffDate)
            dao.deleteRiskSnapshotsOlderThan(cutoffDate)
            dao.deleteDailyCounterOlderThan(cutoffDate)
            dao.deleteBatterySnapshotsOlderThan(cutoffDate)
            dao.deleteAppBatterySnapshotsOlderThan(cutoffDate)
            dao.deleteNotificationDailyOlderThan(cutoffDate)
        }
    }

    /** 一键清空全部本地记录（使用时长汇总与风险快照一并清空；调用前需确认弹窗）。 */
    suspend fun clearAllRecords() {
        dao.clearPermissionEvents()
        dao.clearNetEvents()
        dao.clearAbnormalEvents()
        dao.clearRiskSnapshots()
        dao.clearDailyUsage()
    }

    /** 导出记录（权限 / 网络）到系统下载目录，支持时间范围与 CSV / JSON / 文本格式。
     *  返回可提示用户的位置描述（API 29+ 为 "Downloads/<文件名>"），失败返回 null。 */
    suspend fun exportCsv(
        kind: ExportKind,
        fromMs: Long = 0L,
        toMs: Long = 0L,
        format: ExportFormat = ExportFormat.CSV,
    ): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val now = Instant.now()
        val to = if (toMs > 0L) toMs else now.toEpochMilli()
        val from = if (fromMs > 0L) fromMs else 0L
        val stamp = now.atZone(zone).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
        val ext = when (format) {
            ExportFormat.CSV -> "csv"
            ExportFormat.JSON -> "json"
            ExportFormat.TEXT -> "txt"
        }
        val body: String
        val fileName: String
        when (kind) {
            ExportKind.PERMISSIONS -> {
                fileName = "用量管家-权限记录-$stamp.$ext"
                val rows = dao.permissionEventsBetween(from, to)
                body = when (format) {
                    ExportFormat.CSV -> buildString {
                        appendLine("pkg,label,op,opLabel,timestamp,foreground")
                        for (r in rows) {
                            appendLine(
                                listOf(
                                    csvCell(r.pkg), csvCell(labelOf(r.pkg)), csvCell(r.op),
                                    csvCell(AppOpsParser.opLabel(r.op)),
                                    Instant.ofEpochMilli(r.timestamp).atZone(zone).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                                    if (r.foreground) "1" else "0",
                                ).joinToString(",")
                            )
                        }
                    }
                    ExportFormat.JSON -> org.json.JSONArray().apply {
                        for (r in rows) {
                            put(
                                org.json.JSONObject()
                                    .put("pkg", r.pkg).put("label", labelOf(r.pkg)).put("op", r.op)
                                    .put("opLabel", AppOpsParser.opLabel(r.op))
                                    .put("timestamp", Instant.ofEpochMilli(r.timestamp).atZone(zone).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                                    .put("foreground", r.foreground)
                            )
                        }
                    }.toString()
                    ExportFormat.TEXT -> buildString {
                        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        for (r in rows) {
                            appendLine(
                                "${Instant.ofEpochMilli(r.timestamp).atZone(zone).format(fmt)} " +
                                    "${labelOf(r.pkg)} ${AppOpsParser.opLabel(r.op)} " +
                                    if (r.foreground) "前台" else "后台"
                            )
                        }
                    }
                }
            }
            ExportKind.NETWORK -> {
                fileName = "用量管家-网络记录-$stamp.$ext"
                val rows = dao.netEventsBetween(from, to)
                body = when (format) {
                    ExportFormat.CSV -> buildString {
                        appendLine("pkg,label,addr,port,proto,start,end,foreground")
                        for (r in rows) {
                            appendLine(
                                listOf(
                                    csvCell(r.pkg),
                                    csvCell(if (r.pkg.startsWith("system:")) "系统进程" else labelOf(r.pkg)),
                                    csvCell(r.remoteAddr), r.port.toString(), r.proto,
                                    r.startTime.toString(), r.endTime.toString(),
                                    if (r.foreground) "1" else "0",
                                ).joinToString(",")
                            )
                        }
                    }
                    ExportFormat.JSON -> org.json.JSONArray().apply {
                        for (r in rows) {
                            put(
                                org.json.JSONObject()
                                    .put("pkg", r.pkg).put("label", if (r.pkg.startsWith("system:")) "系统进程" else labelOf(r.pkg))
                                    .put("addr", r.remoteAddr).put("port", r.port).put("proto", r.proto)
                                    .put("start", r.startTime).put("end", r.endTime)
                                    .put("foreground", r.foreground)
                            )
                        }
                    }.toString()
                    ExportFormat.TEXT -> buildString {
                        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        for (r in rows) {
                            appendLine(
                                "${Instant.ofEpochMilli(r.startTime).atZone(zone).format(fmt)} " +
                                    "${if (r.pkg.startsWith("system:")) "系统进程" else labelOf(r.pkg)} " +
                                    "${r.remoteAddr}:${r.port} ${r.proto} " +
                                    if (r.foreground) "前台" else "后台"
                            )
                        }
                    }
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(
                    android.provider.MediaStore.MediaColumns.MIME_TYPE,
                    if (format == ExportFormat.CSV) "text/csv" else "text/plain"
                )
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = appContext.contentResolver
                .insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
            val out = appContext.contentResolver.openOutputStream(uri) ?: return@withContext null
            out.use { it.write(body.toByteArray()) }
            "${android.os.Environment.DIRECTORY_DOWNLOADS}/$fileName"
        } else {
            val dir = appContext.getExternalFilesDir(null) ?: return@withContext null
            val f = java.io.File(dir, fileName)
            f.writeText(body)
            f.absolutePath
        }
    }

    /** CSV 单元格转义（含逗号/引号/换行时加引号并转义内部引号）。 */
    private fun csvCell(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
            "\"" + v.replace("\"", "\"\"") + "\""
        else v

    override suspend fun weeklyReport(now: Instant): WeeklyReport {
        val today = now.atZone(zone).toLocalDate()
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val weekStart = monday.minusWeeks(1)       // 上周一
        val weekEnd = monday.minusDays(1)          // 上周日
        val from = weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = weekEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val events = dao.permissionEventsBetween(from, to)
        val abnormals = dao.abnormalEventsBetween(from, to)
        val snapshots = dao.riskSnapshotsBetween(weekStart.format(fmt), weekEnd.format(fmt))
        return WeeklyReport(
            from = from, to = to,
            eventCount = events.size,
            backgroundCount = events.count { !it.foreground },
            abnormalCount = abnormals.size,
            riskApps = snapshots.count { it.score >= RiskRules.HIGH_SCORE_CUTOFF },
            avgRisk = if (snapshots.isEmpty()) 0 else (snapshots.sumOf { it.score.toLong() } / snapshots.size).toInt(),
            topApps = events.groupBy { it.pkg }.entries
                .map { (pkg, evs) -> TopRow(pkg, labelOf(pkg), evs.size.toLong()) }
                .sortedByDescending { it.usageMs }.take(5),
            topAbnormal = abnormals.groupBy { it.pkg }.entries
                .map { (pkg, evs) -> TopRow(pkg, labelOf(pkg), evs.size.toLong()) }
                .sortedByDescending { it.usageMs }.take(3),
        )
    }

    override suspend fun nightReport(now: Instant): NightReport {
        val zone = zone
        val today = now.atZone(zone).toLocalDate()
        val nightStart = today.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val nightEnd = today.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()
        val events = dao.permissionEventsBetween(nightStart, nightEnd).filter { !it.foreground }
        return NightReport(
            from = nightStart, to = nightEnd,
            eventCount = events.size,
            topApps = events.groupBy { it.pkg }.entries
                .map { (pkg, evs) -> TopRow(pkg, labelOf(pkg), evs.size.toLong()) }
                .sortedByDescending { it.usageMs }.take(5),
        )
    }

    // ---- v1.4.0 批次 1：应用画像 / 管理 / 备份 / 事件日志 ----

    override suspend fun appProfile(pkg: String): AppProfileRow? = withContext(Dispatchers.IO) {
        runCatching {
            val info = pm.getPackageInfo(
                pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS,
            )
            val app = info.applicationInfo
            if (app == null) return@runCatching null
            val enabled = pm.getApplicationEnabledSetting(pkg)
            val disabled = enabled == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                enabled == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            val suspended = if (android.os.Build.VERSION.SDK_INT >= 29) {
                runCatching { pm.isPackageSuspended(pkg) }.getOrDefault(false)
            } else false
            val preinstalled = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val installer = installerPackageName(pm, pkg)
            val apkBytes = runCatching {
                (listOf(File(app.sourceDir)) + app.splitSourceDirs.orEmpty().map { File(it) })
                    .sumOf { it.length() }
            }.getOrNull()
            val nativeLibs = if (app.nativeLibraryDir.isNotEmpty()) {
                listOfNotNull(
                    runCatching {
                        val abi = app.nativeLibraryDir.substringAfterLast("/")
                        when {
                            abi.startsWith("arm64") -> "arm64-v8a"
                            abi.startsWith("arm") -> "armeabi-v7a"
                            abi.startsWith("x86_64") -> "x86_64"
                            abi.startsWith("x86") -> "x86"
                            else -> abi
                        }
                    }.getOrNull(),
                )
            } else emptyList()
            AppProfileRow(
                pkg = pkg, label = labelOf(pkg),
                versionName = info.versionName,
                versionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info),
                targetSdk = app.targetSdkVersion,
                minSdk = app.minSdkVersion,
                installedAt = info.firstInstallTime,
                updatedAt = info.lastUpdateTime,
                apkBytes = apkBytes,
                installer = installer,
                preinstalled = preinstalled,
                disabled = disabled,
                suspended = suspended,
                installed = true,
                nativeLibs = nativeLibs,
                requestedPermissions = info.requestedPermissions?.toList().orEmpty(),
            )
        }.getOrNull()
    }

    override suspend fun appArchive(pkg: String): AppArchiveRow? = withContext(Dispatchers.IO) {
        systemQuery.appArchive(pkg)
    }

    override suspend fun manageApp(pkg: String, action: String): Boolean {
        val m = AppGraph.monitor ?: return false
        val res = m.managePackage(action, pkg) ?: return false
        val ok = runCatching { JSONObject(res).optBoolean("ok", false) }.getOrDefault(false)
        // 停用/启用成功后让包清单缓存失效，应用页「已停用」筛选与详情状态下次查询即刷新
        if (ok) systemQuery.invalidate()
        return ok
    }

    /** 备份根目录：外部文件 backups/（shell 身份可读，探针 reinstall 从此恢复）。 */
    private fun backupRoot(): File? = appContext.getExternalFilesDir(null)?.let { File(it, "backups") }

    override suspend fun backupApp(pkg: String): BackupRow? = withContext(Dispatchers.IO) {
        val m = AppGraph.monitor ?: return@withContext null
        val uid = runCatching { pm.getPackageUid(pkg, 0) }.getOrDefault(-1)
        if (uid < 0) return@withContext null
        val desc = m.packageApks(pkg, uid) ?: return@withContext null
        val json = runCatching { JSONObject(desc) }.getOrNull() ?: return@withContext null
        val token = json.optString("token")
        val version = json.optLong("versionCode")
        val sizes = json.optJSONArray("sizes") ?: return@withContext null
        if (token.isEmpty() || sizes.length() == 0) return@withContext null
        val root = backupRoot() ?: return@withContext null
        val dir = File(root, pkg)
        if (!dir.exists() && !dir.mkdirs()) return@withContext null
        var total = 0L
        for (i in 0 until sizes.length()) {
            val size = sizes.optLong(i)
            val pfd = m.openPackageApk(pkg, uid, i, token) ?: continue
            val name = if (i == 0) "base.apk" else "split_$i.apk"
            val tmp = File(dir, ".new-$name")
            try {
                pfd.use { p ->
                    ParcelFileDescriptor.AutoCloseInputStream(p).use { src ->
                        tmp.outputStream().use { out -> src.copyTo(out, 128 * 1024) }
                    }
                }
                if (!tmp.renameTo(File(dir, name))) return@withContext null
                total += size
            } catch (e: Exception) {
                tmp.delete()
                return@withContext null
            }
        }
        val meta = JSONObject()
            .put("label", labelOf(pkg)).put("uid", uid)
            .put("t", System.currentTimeMillis()).put("versionCode", version)
        File(dir, "meta.json").writeText(meta.toString())
        BackupRow(pkg, labelOf(pkg), System.currentTimeMillis(), total, sizes.length())
    }

    override suspend fun backups(): List<BackupRow> = withContext(Dispatchers.IO) {
        val root = backupRoot() ?: return@withContext emptyList()
        val dirs = root.listFiles { f -> f.isDirectory } ?: return@withContext emptyList()
        dirs.mapNotNull { dir ->
            val apks = dir.listFiles { f -> f.name.endsWith(".apk") }.orEmpty()
            if (apks.isEmpty()) return@mapNotNull null
            val meta = runCatching { JSONObject(File(dir, "meta.json").readText()) }.getOrNull()
            val t = meta?.optLong("t") ?: dir.lastModified()
            BackupRow(
                pkg = dir.name,
                label = meta?.optString("label")?.takeIf { it.isNotBlank() } ?: labelOf(dir.name),
                backedUpAt = t,
                totalBytes = apks.sumOf { it.length() },
                apkCount = apks.size,
            )
        }.sortedByDescending { it.backedUpAt }
    }

    override suspend fun restoreBackup(pkg: String): Boolean {
        val m = AppGraph.monitor ?: return false
        val res = m.managePackage("reinstall", pkg) ?: return false
        return runCatching { JSONObject(res).optBoolean("ok", false) }.getOrDefault(false)
    }

    override suspend fun deleteBackup(pkg: String): Boolean = withContext(Dispatchers.IO) {
        val root = backupRoot() ?: return@withContext false
        val dir = File(root, pkg)
        if (!dir.exists()) return@withContext false
        runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    override suspend fun eventLog(pkg: String?, offset: Int, limit: Int): List<EventLogRow> =
        withContext(Dispatchers.IO) {
            val to = System.currentTimeMillis()
            val perms = dao.permissionEventsBetween(0, to).map {
                EventLogRow(
                    type = "permission", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                    op = it.op, detail = com.usageguard.monitor.opShortLabel(it.op), foreground = it.foreground,
                )
            }
            val abns = dao.allAbnormalEvents().map {
                val typeLabel = AbnormalType.entries.firstOrNull { e -> e.name == it.type }?.label ?: it.type
                EventLogRow(
                    type = "abnormal", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                    op = null, detail = typeLabel, foreground = false,
                )
            }
            val nets = dao.netEventsBetween(0, to).map {
                EventLogRow(
                    type = "network", ts = it.startTime, pkg = it.pkg, label = labelOf(it.pkg),
                    op = it.proto, detail = "${it.proto.uppercase()} · ${it.remoteAddr}:${it.port}", foreground = it.foreground,
                )
            }
            val all = (perms + abns + nets).sortedByDescending { it.ts }
            val filtered = if (pkg == null) all else all.filter { it.pkg == pkg }
            filtered.drop(offset).take(limit)
        }

    override suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow> =
        withContext(Dispatchers.IO) {
            val permRows = dao.permissionEventsPage(fromMs, toMs, foreground, pkg, limit, offset).map {
                EventLogRow(
                    type = "permission", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                    op = it.op, detail = com.usageguard.monitor.opShortLabel(it.op), foreground = it.foreground,
                )
            }
            val netRows = dao.netEventsPage(fromMs, toMs, foreground, pkg, limit, offset).map {
                EventLogRow(
                    type = "network", ts = it.startTime, pkg = it.pkg, label = labelOf(it.pkg),
                    op = it.proto, detail = "${it.proto.uppercase()} · ${it.remoteAddr}:${it.port}", foreground = it.foreground,
                )
            }
            // abnormal 无前台事件（全部后台）：fg=true 时排除
            val abnRows = if (foreground == true) emptyList() else
                dao.abnormalEventsBetween(fromMs, toMs).filter { pkg == null || it.pkg == pkg }.map {
                    val typeLabel = AbnormalType.entries.firstOrNull { e -> e.name == it.type }?.label ?: it.type
                    EventLogRow(
                        type = "abnormal", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                        op = null, detail = typeLabel, foreground = false,
                    )
                }
            // 三表各自分页后合并按时间倒序；UI 统一以 offset=0、增大 limit 的方式懒加载（合并排序后跨表偏移为近似语义）
            (permRows + abnRows + netRows).sortedByDescending { it.ts }
        }

    override suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int =
        withContext(Dispatchers.IO) {
            var n = dao.permissionEventsCount(fromMs, toMs, foreground, pkg)
            n += dao.netEventsCount(fromMs, toMs, foreground, pkg)
            if (foreground != true) n += dao.abnormalEventsCount(fromMs, toMs, pkg)
            n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

    override suspend fun eventRows(pkg: String, type: String, fromMs: Long, toMs: Long): List<EventLogRow> =
        withContext(Dispatchers.IO) {
            when (type) {
                "permission" -> dao.permissionEventsBetween(fromMs, toMs).filter { it.pkg == pkg }.map {
                    EventLogRow(
                        type = "permission", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                        op = it.op, detail = com.usageguard.monitor.opShortLabel(it.op), foreground = it.foreground,
                    )
                }
                "network" -> dao.netEventsBetween(fromMs, toMs).filter { it.pkg == pkg }.map {
                    EventLogRow(
                        type = "network", ts = it.startTime, pkg = it.pkg, label = labelOf(it.pkg),
                        op = it.proto, detail = "${it.proto.uppercase()} · ${it.remoteAddr}:${it.port}", foreground = it.foreground,
                    )
                }
                "abnormal" -> dao.abnormalEventsBetween(fromMs, toMs).filter { it.pkg == pkg }.map {
                    val typeLabel = AbnormalType.entries.firstOrNull { e -> e.name == it.type }?.label ?: it.type
                    EventLogRow(
                        type = "abnormal", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                        op = null, detail = typeLabel, foreground = false,
                    )
                }
                else -> emptyList()
            }
        }

    override suspend fun appRuntimeInfo(pkg: String): AppRuntimeInfo = withContext(Dispatchers.IO) {
        runCatching {
            val ai = pm.getApplicationInfo(pkg, 0)
            AppRuntimeInfo(
                uid = ai.uid.takeIf { it > 0 },
                enabled = ai.enabled,
                suspended = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0,
            )
        }.getOrNull() ?: AppRuntimeInfo(null, null, null)
    }

    override suspend fun eventPkgs(fromMs: Long, toMs: Long, foreground: Boolean?): List<String> = withContext(Dispatchers.IO) {
        val perm = dao.permissionEventsBetween(fromMs, toMs)
            .filter { foreground == null || it.foreground == foreground }
            .map { it.pkg }
        val net = dao.netEventsBetween(fromMs, toMs)
            .filter { foreground == null || it.foreground == foreground }
            .map { it.pkg }
        val abn = if (foreground != true) dao.abnormalEventsBetween(fromMs, toMs).map { it.pkg } else emptyList()
        (perm + net + abn).distinct()
    }

    override suspend fun permissionEventRows(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): List<EventLogRow> =
        withContext(Dispatchers.IO) {
            dao.permissionEventsBetween(fromMs, toMs)
                .filter { (pkg == null || it.pkg == pkg) && (foreground == null || it.foreground == foreground) }
                .map { EventLogRow("permission", it.timestamp, it.pkg, labelOf(it.pkg), it.op, opShortLabel(it.op), it.foreground) }
                .sortedByDescending { it.ts }
        }

    override suspend fun riskTrend(pkg: String, now: Instant): List<RiskTrendPoint> =
        withContext(Dispatchers.IO) {
            val today = now.atZone(zone).toLocalDate()
            val from = today.minusWeeks(11).with(java.time.DayOfWeek.MONDAY)
            val to = today.with(java.time.DayOfWeek.SUNDAY)
            val rows = dao.riskSnapshotsBetween(from.format(fmt), to.format(fmt))
                .filter { it.pkg == pkg }
            val perWeek = rows.groupBy {
                java.time.LocalDate.parse(it.date, fmt).with(java.time.DayOfWeek.MONDAY)
            }
            (0L until 12L).map { w ->
                val ws = from.plusWeeks(w)
                RiskTrendPoint(
                    weekStart = ws.atStartOfDay(zone).toInstant().toEpochMilli(),
                    label = ws.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd")),
                    score = perWeek[ws]?.maxOf { it.score } ?: 0,
                )
            }
        }

    override suspend fun dailyUsage(range: Range, now: Instant): List<TrendPoint> =
        withContext(Dispatchers.IO) {
            val today = now.atZone(zone).toLocalDate()
            val (from, days) = when (range) {
                Range.TODAY -> return@withContext emptyList()
                Range.WEEK -> today.with(java.time.DayOfWeek.MONDAY) to 7
                else -> today.withDayOfMonth(1) to today.lengthOfMonth()
            }
            val to = from.plusDays((days - 1).toLong())
            val byDay = dao.allDailyUsage()
                .filter { it.date in from.format(fmt)..to.format(fmt) }
                .groupBy { it.date }
                .mapValues { (_, rows) -> rows.sumOf { it.foregroundMs } }
            val fmtLabel = java.time.format.DateTimeFormatter.ofPattern(
                if (range == Range.WEEK) "MM-dd" else "dd"
            )
            (0 until days).map { i ->
                val day = from.plusDays(i.toLong())
                TrendPoint(day.format(fmtLabel), byDay[day.format(fmt)] ?: 0L)
            }
        }

    /** 今天每小时前台使用分钟数：RESUME→PAUSED 会话按整点边界拆分到各自小时槽。
     *  查询窗口前伸到昨日 00:00 以捕获跨午夜会话（如 23:50→00:10），
     *  但只累计属于今天的段——昨日段计入昨日槽，绝不污染今日小时条（屏幕时间样式）。 */
    override suspend fun usageByHour(now: Instant): List<Int> =
        usageByHourOf(now.atZone(zone).toLocalDate().toString(), now)

    /** 顶层前台会话 → 指定日期每小时使用分钟数（24 格，屏幕口径）。
     *  先按全量事件流还原顶层会话，再按包/分类过滤，避免过滤事件后丢失「其他应用切走」的截断点。 */
    private fun foregroundMinutesByHour(
        sessions: List<ForegroundSession>,
        target: LocalDate,
        include: (String) -> Boolean,
    ): List<Int> {
        val perHour = LongArray(24)
        for (s in sessions) {
            if (!include(s.pkg)) continue
            for ((segStart, segMs) in splitIntoHourSegments(s.startMs, s.endMs, zone)) {
                val segZdt = Instant.ofEpochMilli(segStart).atZone(zone)
                if (segZdt.toLocalDate() == target) perHour[segZdt.hour] += segMs
            }
        }
        return (0..23).map { h -> (perHour[h] / 60_000L).toInt() }
    }

    /** 指定日期每小时前台使用分钟数（24 格）。过去日期查询 [date 00:00, date+1 00:00)；
     *  今天复用跨午夜会话拆分逻辑（窗口前伸到昨日 00:00），只累计属于该日期的段。 */
    override suspend fun usageByHourOf(date: String, now: Instant): List<Int> = withContext(Dispatchers.IO) {
        val target = LocalDate.parse(date)
        val today = now.atZone(zone).toLocalDate()
        // 跨午夜会话的 RESUME 事件在昨日（如 23:50），查询窗口必须覆盖昨日 00:00 起
        val from = target.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = if (target == today) now.toEpochMilli() else target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val events = UsageSessionReader.readEvents(appContext, from, to)
        foregroundMinutesByHour(foregroundSessions(events, to), target) { true }
    }

    /** 指定日期某应用每小时前台使用分钟数（24 格，屏幕口径）。 */
    override suspend fun appUsageByHourOf(pkg: String, date: String, now: Instant): List<Int> = withContext(Dispatchers.IO) {
        val target = LocalDate.parse(date)
        val today = now.atZone(zone).toLocalDate()
        val from = target.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = if (target == today) now.toEpochMilli() else target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val events = UsageSessionReader.readEvents(appContext, from, to)
        foregroundMinutesByHour(foregroundSessions(events, to), target) { it == pkg }
    }

    /** 指定日期某功能分类每小时前台使用分钟数（24 格，屏幕口径；分类规则见 FunctionalCategory）。 */
    override suspend fun usageByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant): List<Int> =
        withContext(Dispatchers.IO) {
            val target = LocalDate.parse(date)
            val today = now.atZone(zone).toLocalDate()
            val from = target.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val to = if (target == today) now.toEpochMilli() else target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val events = UsageSessionReader.readEvents(appContext, from, to)
            val matchCache = HashMap<String, Boolean>()
            foregroundMinutesByHour(foregroundSessions(events, to), target) { pkg ->
                matchCache.getOrPut(pkg) { functionalCategoryOf(pkg, labelOf(pkg)) == cat }
            }
        }

    /** 指定日期某功能分类每小时后台调用次数（24 格，后台口径）。 */
    override suspend fun bgCallsByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant): IntArray =
        withContext(Dispatchers.IO) {
            val target = LocalDate.parse(date)
            val fromMs = target.atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val perHour = IntArray(24)
            dao.permissionEventsBetween(fromMs, toMs).forEach { ev ->
                if (!ev.foreground && functionalCategoryOf(ev.pkg, labelOf(ev.pkg)) == cat) {
                    perHour[Instant.ofEpochMilli(ev.timestamp).atZone(zone).hour] += 1
                }
            }
            perHour
        }

    // ---- 第二批：使用统计（屏幕/后台口径） ----

    /** 区间 [from, to]（yyyy-MM-dd 闭区间）内按天汇总前台使用（屏幕口径）。 */
    override suspend fun usageDaysBetween(from: String, to: String, now: Instant): List<UsageDay> =
        withContext(Dispatchers.IO) {
            dao.allDailyUsage()
                .filter { it.date in from..to } // ISO 字符串字典序即日期序
                .groupBy { it.date }
                .map { (date, rows) ->
                    UsageDay(date, rows.sumOf { it.foregroundMs }, rows.sumOf { it.launches })
                }
                .sortedBy { it.date }
        }

    /** 区间内单应用前台使用汇总，按使用时长降序（屏幕口径）。 */
    override suspend fun usageAppsBetween(from: String, to: String, now: Instant): List<UsageAppRow> =
        withContext(Dispatchers.IO) {
            dao.usageBetween(from, to)
                .map { UsageAppRow(it.pkg, labelOf(it.pkg), it.foregroundMs, it.launches.toInt()) }
                .sortedByDescending { it.usageMs }
        }

    /** 区间内按天汇总后台调用次数（后台口径：foreground=false 权限事件计数；阶段二无 bgMs 时长，不提供）。 */
    override suspend fun bgCallDaysBetween(from: String, to: String, now: Instant): List<BgCallDay> =
        withContext(Dispatchers.IO) {
            val fromMs = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            dao.permissionEventsBetween(fromMs, toMs)
                .filter { !it.foreground }
                .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate().toString() }
                .filterKeys { it in from..to }
                .map { (date, rows) -> BgCallDay(date, rows.size) }
                .sortedBy { it.date }
        }

    /** 指定日期每小时后台调用次数（24 格，后台口径：foreground=false 事件计数）。 */
    override suspend fun bgCallsByHourOf(date: String, now: Instant): IntArray =
        withContext(Dispatchers.IO) {
            val target = LocalDate.parse(date)
            val today = now.atZone(zone).toLocalDate()
            val fromMs = target.atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = if (target == today) now.toEpochMilli() else target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val perHour = IntArray(24)
            dao.permissionEventsBetween(fromMs, toMs)
                .filter { !it.foreground && Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() == target }
                .forEach { perHour[Instant.ofEpochMilli(it.timestamp).atZone(zone).hour]++ }
            perHour
        }

    /** 区间内单应用后台调用次数，按次数降序（后台口径同上）。 */
    override suspend fun bgAppsBetween(from: String, to: String, now: Instant): List<BgAppRow> =
        withContext(Dispatchers.IO) {
            val fromMs = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            dao.permissionEventsBetween(fromMs, toMs)
                .filter { !it.foreground }
                .groupBy { it.pkg }
                .map { (pkg, rows) -> BgAppRow(pkg, labelOf(pkg), rows.size) }
                .sortedByDescending { it.bgCalls }
        }

    /** 区间内后台敏感调用次数（后台 + 敏感权限，用于后台汇总卡片）。 */
    override suspend fun bgSensitiveCallsBetween(from: String, to: String, now: Instant): Int =
        withContext(Dispatchers.IO) {
            val fromMs = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            dao.permissionEventsBetween(fromMs, toMs).count { !it.foreground && RiskRules.isSensitive(it.op) }
        }

    /** 指定日期某应用每小时后台调用次数（24 格，后台口径：该包 foreground=false 权限事件计数）。 */
    override suspend fun bgCallsByHourOfApp(pkg: String, date: String, now: Instant): IntArray =
        withContext(Dispatchers.IO) {
            val target = LocalDate.parse(date)
            val today = now.atZone(zone).toLocalDate()
            val fromMs = target.atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = if (target == today) now.toEpochMilli() else target.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val perHour = IntArray(24)
            dao.permissionEventsBetween(fromMs, toMs)
                .filter { !it.foreground && it.pkg == pkg && Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() == target }
                .forEach { perHour[Instant.ofEpochMilli(it.timestamp).atZone(zone).hour]++ }
            perHour
        }

    /** 区间内某应用敏感调用次数（全部权限事件中敏感权限计数；用于应用统计详情概览）。 */
    override suspend fun appSensitiveCallsBetween(pkg: String, from: String, to: String, now: Instant): Int =
        withContext(Dispatchers.IO) {
            val fromMs = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
            val toMs = LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            dao.permissionEventsBetween(fromMs, toMs).count { it.pkg == pkg && RiskRules.isSensitive(it.op) }
        }

    /** 某天亮屏/息屏/解锁计数器汇总（daily_counter，pkg=_system）。 */
    override suspend fun counterDay(date: String): CounterDay =
        withContext(Dispatchers.IO) {
            val rows = dao.dailyCountersBetween(date, date)
            fun count(type: String) = rows.filter { it.type == type }.sumOf { it.count }
            fun firstTs(type: String) = rows.filter { it.type == type }.minOfOrNull { it.firstTs } ?: 0L
            CounterDay(
                date = date,
                screenOn = count(TYPE_SCREEN_ON),
                screenOff = count(TYPE_SCREEN_OFF),
                unlock = count(TYPE_UNLOCK),
                firstScreenOnAt = firstTs(TYPE_SCREEN_ON),
                firstUnlockAt = firstTs(TYPE_UNLOCK),
            )
        }

    /** 区间内通知次数摘要（notification_daily 按包聚合；未授权时为空列表，UI 显示「未授权」入口而非 0）。 */
    override suspend fun notificationCountsBetween(from: String, to: String, now: Instant): List<NotificationCountRow> =
        withContext(Dispatchers.IO) {
            dao.notificationCountsBetween(from, to)
                .groupBy { it.pkg }
                .map { (pkg, rows) -> NotificationCountRow(pkg, labelOf(pkg), rows.sumOf { it.count }) }
                .sortedByDescending { it.count }
        }

    private val usageLimitStore by lazy { AppUsageLimitStore(appContext) }

    override suspend fun usageLimit(pkg: String): UsageLimitConfig = usageLimitStore.load(pkg)

    override suspend fun setUsageLimit(pkg: String, config: UsageLimitConfig): Boolean = usageLimitStore.save(pkg, config)

    // ---- 第三批：电池统计 ----
    private val batteryBaseline by lazy { BatteryBaselineStore(appContext) }
    private val fullChargeStore by lazy { BatteryFullChargeStore(appContext) }

    override suspend fun currentBatteryState(now: Instant): BatteryStateRow = withContext(Dispatchers.IO) {
        runCatching {
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            // 插电类型：getPlugType 为 @SystemApi 非公共 API，走 ACTION_BATTERY_CHANGED 的 EXTRA_PLUGGED（公共 API）
            val intent = appContext.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Context.RECEIVER_NOT_EXPORTED else 0
            )
            // 上次充满时间只读本地记录（极快）：不在每秒刷新里同步跑 root 全量 dumpsys batterystats，
            // 否则 prefs 为空（刚升级/清缓存）时每秒堆积一个 dumpsys 进程会把系统 batterystats 服务拖超时。
            // 缺失时的回填由启动时单次后台 prefetchLastFullChargeIfNeeded() 完成，写完 prefs 后下一次刷新自动显示。
            val lastFull = fullChargeStore.read()
            BatteryStateRow(
                level = level,
                // 充电状态：统一读全 App 唯一充电状态源（ChargingStatus，sticky 初始化 + 动态广播实时更新）
                charging = ChargingStatus.charging.value,
                plugType = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                lastFullChargeAt = lastFull,
                capacityMah = null,
            )
        }.getOrElse { BatteryStateRow(null, null, null, null, null) }
    }

    /** root 回填：prefs 无 last_full_charge_ms 时用 dumpsys batterystats（完整 dump，不带 --charged）解析一次；无 root/失败返回 null。 */
    private fun backfillLastFullChargeFromBatterystats(): Long? = runCatching {
        val text = runRoot("/system/bin/dumpsys batterystats")
        BatteryStatsParser.parseLastFullChargeTime(text)
    }.getOrNull()

    private val fullBackfillLock = Any()

    @Volatile
    private var fullBackfillTried = false

    /**
     * 单次回填上次充满时间：整个进程生命周期最多起一次 `su -c dumpsys batterystats`。
     * 进行中/已失败时不重复启动（老实现每次 UI 刷新都回退重跑，会把 batterystats 系统服务打爆重启）。
     */
    private fun ensureLastFullChargeBackfilled(): Long? {
        fullChargeStore.read()?.let { return it }
        synchronized(fullBackfillLock) {
            if (fullBackfillTried) return fullChargeStore.read()
            fullBackfillTried = true
        }
        val parsed = backfillLastFullChargeFromBatterystats()
        if (parsed != null) fullChargeStore.save(parsed)
        return parsed
    }

    /** 应用启动时调用一次：prefs 无上次充满时间则后台单次回填，不阻塞 UI；基础模式不执行 su。 */
    suspend fun prefetchLastFullChargeIfNeeded() = withContext(Dispatchers.IO) {
        if (!advanced()) return@withContext
        ensureLastFullChargeBackfilled()
    }

    override suspend fun batteryDaysBetween(from: String, to: String, now: Instant): List<BatteryDayRow> =
        withContext(Dispatchers.IO) {
            val snaps = dao.batterySnapshotsBetween(from, to)
            if (snaps.isEmpty()) return@withContext emptyList()
            snaps.groupBy { it.dayId }
                .map { (day, rows) ->
                    val ordered = rows.sortedBy { it.ts }
                    val drain = BatterySnapshotCalculator.computeDayDrain(ordered)
                    BatteryDayRow(
                        dayId = day,
                        drainPercent = drain.percentDrain,
                        estimated = drain.estimated,
                        snapshotCount = rows.size,
                        chargeTransitions = BatteryMath.chargeTransitions(rows),
                        firstLevel = ordered.firstOrNull()?.level,
                        lastLevel = ordered.lastOrNull()?.level,
                    )
                }
                .sortedBy { it.dayId }
        }

    override suspend fun batteryHourRows(dayId: String, now: Instant): List<BatteryMath.HourDrain> =
        withContext(Dispatchers.IO) {
            BatteryMath.hourDrains(dao.batterySnapshotsOfDay(dayId), now.toEpochMilli())
        }

    /**
     * 应用电池当日差值（mAh）：dumpsys batterystats 当日累计 - 基线累计。
     * 基线规则：无基线→首日存基线返回未知；系统重置（任一 uid 累计 < 基线）→重置基线当日未知；
     * 基线日与目标日相差 >1 天→基线过旧重置；目标日早于基线日→无法归因返回。
     * 当日/次日可归因 → 差值入库，随后基线推进为当前累计（下次以新基线算差值）。
     */
    private suspend fun ensureAppBatterySnapshots(dayId: String, now: Instant) {
        if (dao.appBatterySnapshotsOfDay(dayId).isNotEmpty()) return
        val dump = systemQuery.batteryStatsDump() ?: return
        val parsed = BatteryStatsParser.parse(dump)
        val curByUid = parsed.uids.mapNotNull { st -> st.totalMah?.let { st.uid to it } }.toMap()
        if (curByUid.isEmpty()) return
        val baseline = batteryBaseline.read()
        if (baseline == null) {
            batteryBaseline.save(dayId, curByUid)
            return
        }
        val (refDay, refMap) = baseline
        if (curByUid.any { (uid, cur) -> refMap[uid]?.let { cur < it } == true }) {
            batteryBaseline.save(dayId, curByUid)
            return
        }
        val dayDiff = java.time.temporal.ChronoUnit.DAYS.between(
            java.time.LocalDate.parse(refDay), java.time.LocalDate.parse(dayId)
        )
        when {
            dayDiff > 1L -> { batteryBaseline.save(dayId, curByUid); return }
            dayDiff < 0L -> return
        }
        val delta = BatteryMath.dailyAttribution(refMap, curByUid).delta
        val rows = parsed.uids.mapNotNull { st ->
            val pkgs = runCatching { pm.getPackagesForUid(st.uid) }.getOrNull()
            val pkg = pkgs?.firstOrNull() ?: return@mapNotNull null
            val mah = delta[st.uid] ?: return@mapNotNull null
            if (mah <= 0L) return@mapNotNull null
            AppBatterySnapshot(dayId = dayId, pkg = pkg, totalMah = mah)
        }
        if (refDay != dayId) batteryBaseline.save(dayId, curByUid)
        if (rows.isNotEmpty()) rows.forEach {
            dao.upsertAppBatterySnapshot(dayId = dayId, pkg = it.pkg, fgMah = null, bgMah = null, totalMah = it.totalMah)
        }
    }

    /** root 命令执行（su -c cmd）：先读完流再 waitFor，防管道阻塞；基础模式直接返回空串。 */
    private fun runRoot(cmd: String): String {
        if (!advanced()) return ""
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() } // 必须先读完流再 waitFor
        p.waitFor()
        return out
    }

    /** u0a436 → 10436（用户应用 uid 换算：u{user}a{app} = user*100000 + 10000 + app；忽略大小写；非 u..a.. 形式按原数字）。 */
    private fun toNumericUid(s: String): Int? = BatteryStatsParser.numericUidOf(s)

    /**
     * 当前口径的 Map<数字 UID 字符串, mAh>：
     *  - unplug（自上次拔电）→ raw（--charged 原值，系统拔电即清零）；
     *  - full（自上次充满）→ base + raw 逐 UID 相加；armed 且当前插着电（刚充满还没拔）→ 空（显示 0）。
     * 每次成功读到 raw 都会更新 power_last_seen_json；按当前插电状态做漏事件兜底。
     * 读 raw 失败（su 失败 / 解析不到）→ 返回空 Map，不改任何状态。
     */
    private suspend fun currentPowerByUid(): Map<String, Double> {
        val raw = PowerDumpReader.rawByUid()
        if (raw.isEmpty()) return emptyMap()
        val plugged = PowerDumpReader.pluggedNow(appContext)
        var st = fullChargeStore.fullState()
        if (!plugged) {
            st = reconcileOnRead(st, pluggedNow = false, level = currentLevel(appContext))
        }
        st = st.copy(lastSeen = raw)
        fullChargeStore.saveState(st)
        if (fullChargeStore.caliber() == "unplug") return raw
        if (st.armed && plugged) return emptyMap() // 刚充满还没拔 → 直接显示 0
        return toFullMap(st.base, raw)
    }

    /**
     * 按当前口径取每应用耗电（mAh，降序）：raw → 包名映射（系统 UID <10000 不进列表；
     * 共享 UID 只取第一个包）。任何解析失败返回空列表并保留 PowerDumpReader 的 Log。
     */
    private suspend fun getAppPowerUsage(pm: PackageManager): List<Pair<String, Double>> {
        val uidMap = currentPowerByUid()
        if (uidMap.isEmpty()) return emptyList()
        val result = mutableListOf<Pair<String, Double>>()
        for ((uidStr, mah) in uidMap) {
            val uid = uidStr.toIntOrNull() ?: continue
            val pkg = BatteryStatsParser.resolveAppPkg(uid) { pm.getPackagesForUid(it)?.toList() } ?: continue
            result.add(pkg to mah)
        }
        result.sortByDescending { it.second }
        return result
    }

    override suspend fun batteryAppsBetween(dayId: String, now: Instant): List<BatteryAppRow> =
        withContext(Dispatchers.IO) {
            if (!advanced()) return@withContext emptyList()
            // 保留：应用详情页「近7天」差值历史依赖基线链
            ensureAppBatterySnapshots(dayId, now)
            // 取数（本轮指定实现）：su -c dumpsys batterystats --charged → Estimated power use (mAh) → 包名映射
            val pkgMah = try { getAppPowerUsage(pm) } catch (t: Throwable) { emptyList() }
            if (pkgMah.isEmpty()) return@withContext emptyList() // 解析不到 → 空（UI 显示空态），不造假数据
            val total = pkgMah.sumOf { it.second }
            pkgMah.map { (pkg, mah) ->
                val mahLong = kotlin.math.round(mah).toLong()
                BatteryAppRow(
                    pkg = pkg,
                    label = labelOf(pkg),
                    totalMah = mahLong,
                    totalPercent = if (total > 0.0) kotlin.math.round(mah * 100 / total).toInt() else null,
                    fgMah = null,
                    bgMah = null,
                    fgMs = null,
                    bgMs = null,
                    wakeLockCount = null,
                    wakeLockMs = null,
                    sysTotalMah = mahLong,
                    sysTotalPercent = if (total > 0.0) kotlin.math.round(mah * 100 / total).toInt() else null,
                )
            }
        }

    /** 首页「应用活动（耗电估算）」卡直连取数（兼容旧调用）：内部走 appPowerUsageCard。 */
    override suspend fun appPowerUsage(now: Instant): List<BatteryAppRow> = appPowerUsageCard(now).rows

    /**
     * 首页「应用活动（耗电估算）」卡：su -c dumpsys batterystats --charged → Estimated power use (mAh) → 包名映射。
     * 当口径为「上次充满」且刚充满仍插电时，按纯函数 resolveAppActivityDisplay 回退展示「上次拔电」的 raw 累计，
     * 并由 UI 标明口径，避免刚充满时卡片被误认为取数失败。
     */
    override suspend fun appPowerUsageCard(now: Instant): AppPowerUsageDisplay = withContext(Dispatchers.IO) {
        val caliber = fullChargeStore.caliber()
        if (!advanced()) {
            return@withContext AppPowerUsageDisplay(emptyList(), caliber, false, false)
        }
        val snap = try { PowerDumpReader.snapshot() } catch (t: Throwable) { PowerDumpReader.Snapshot(emptyMap(), emptyMap()) }
        val raw = snap.raw
        val plugged = try { PowerDumpReader.pluggedNow(appContext) } catch (t: Throwable) { false }
        var st = fullChargeStore.fullState()
        // 抓取失败且没有「上次充满」历史累计基数时返回空；full 有 base 时即使当前 raw 为空也展示历史周期应用
        if (raw.isEmpty() && st.base.isEmpty()) {
            return@withContext AppPowerUsageDisplay(
                rows = emptyList(),
                effectiveCaliber = caliber,
                fallbackFromFull = false,
                justFullPlugged = caliber == "full" && st.armed && plugged,
            )
        }
        if (!plugged) {
            st = reconcileOnRead(st, pluggedNow = false, level = currentLevel(appContext))
        }
        st = st.copy(lastSeen = raw)
        fullChargeStore.saveState(st)
        val display = resolveAppActivityDisplay(caliber, raw, st.base, st.armed, plugged)
        // 后台时长 / WakeLock 明细只属于 raw（自上次拔电）周期；full 跨多次充电周期无法直接相加，保持未知不造假
        val stats = if (display.caliber == "unplug") snap.statsByUid else emptyMap()
        // 屏幕活跃与当前展示口径同一时间窗口（首页卡片/列表/单应用详情共用，避免各算各的）
        val lastFull = ensureLastFullChargeBackfilled()
        val lastUnplug = fullChargeStore.lastUnplugMs()
            ?: if (display.caliber == "unplug") {
                PowerDumpReader.startClockTime()?.also { fullChargeStore.saveLastUnplugMs(it) }
            } else null
        val windowStart = caliberWindowStart(display.caliber, lastFull, lastUnplug)
        val foreground = if (windowStart != null) screenActiveByPkg(windowStart, now.toEpochMilli()) else null
        // 候选应用 = 有估算 mAh 的 UID ∪ 当前周期带系统明细的 UID ∪ 窗口内真实使用的应用（未计量也保留展示）
        val candidateUids = (display.map.keys.asSequence() + stats.keys.map { it.toString() }.asSequence() + st.base.keys.asSequence())
            .mapNotNull { it.toIntOrNull() }.toSet()
        val extraPkgs = foreground?.keys ?: emptySet()
        val (uidPkgs, labels, pkgToUid) = buildPowerMeta(candidateUids, extraPkgs)
        val rows = buildPowerRows(
            display = display.map,
            uidPkgs = uidPkgs,
            labels = labels,
            foreground = foreground,
            statsByUid = stats,
            systemTotalMah = if (display.caliber == "unplug") snap.totalMah else null,
            extraPkgs = extraPkgs,
            pkgToUid = pkgToUid,
        )
        AppPowerUsageDisplay(
            rows = rows,
            effectiveCaliber = display.caliber,
            fallbackFromFull = display.fallbackFromFull,
            justFullPlugged = caliber == "full" && st.armed && plugged,
        )
    }

    /** 收集候选 UID → 包列表、包标签、包→UID 映射（支持共享 UID 与未计量但有真实使用的应用）。 */
    private fun buildPowerMeta(
        candidateUids: Set<Int>,
        extraPkgs: Set<String>,
    ): Triple<Map<Int, List<String>>, Map<String, String>, Map<String, Int>> {
        val uidPkgs = LinkedHashMap<Int, List<String>>()
        val labels = LinkedHashMap<String, String>()
        val pkgToUid = LinkedHashMap<String, Int>()
        fun addUid(uid: Int) {
            if (uid < 10000 || uidPkgs.containsKey(uid)) return
            val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList() }.getOrNull() ?: return
            if (pkgs.isEmpty()) return
            uidPkgs[uid] = pkgs
            for (pkg in pkgs) {
                pkgToUid[pkg] = uid
                if (pkg !in labels) labels[pkg] = labelOf(pkg)
            }
        }
        candidateUids.forEach(::addUid)
        for (pkg in extraPkgs) {
            if (pkg.isBlank()) continue
            val uid = runCatching { pm.getPackageUid(pkg, 0) }.getOrNull()
            if (uid != null && uid >= 10000) {
                pkgToUid[pkg] = uid
                addUid(uid)
            }
            if (pkg !in labels) labels[pkg] = labelOf(pkg)
        }
        return Triple(uidPkgs, labels, pkgToUid)
    }

    override suspend fun powerCaliber(): String = withContext(Dispatchers.IO) {
        fullChargeStore.caliber()
    }

    override suspend fun setPowerCaliber(c: String): Boolean = withContext(Dispatchers.IO) {
        fullChargeStore.setCaliber(c)
    }

    override suspend fun powerCaliberInfo(now: Instant): PowerCaliberInfo = withContext(Dispatchers.IO) {
        val caliber = fullChargeStore.caliber()
        if (!advanced()) {
            return@withContext PowerCaliberInfo(caliber, fullChargeStore.read(), fullChargeStore.lastUnplugMs())
        }
        val lastFull = ensureLastFullChargeBackfilled()
        // 上次拔电：prefs 有值即用；unplug 口径且无值 → 用 dump 的 Start clock time 兜底（系统拔电清零时刻）
        val lastUnplug = fullChargeStore.lastUnplugMs()
            ?: if (caliber == "unplug") PowerDumpReader.startClockTime()?.also { fullChargeStore.saveLastUnplugMs(it) } else null
        PowerCaliberInfo(caliber, lastFull, lastUnplug)
    }

    /**
     * 应用电池用量页源数据：一次 IO 读取 raw / base / 状态机标记 + UID→包名 / 标签映射。
     * raw 抓取失败（su 失败 / 解析不到）→ 返回 null（页面显示空态，不造假）。
     * 与 currentPowerByUid 共用同一套读取与漏事件兜底（含统一充电状态源）。
     */
    override suspend fun powerRawBase(now: Instant): PowerRawBase? = withContext(Dispatchers.IO) {
        if (!advanced()) return@withContext null
        val snap = PowerDumpReader.snapshot()
        val raw = snap.raw
        val caliber = fullChargeStore.caliber()
        var st = fullChargeStore.fullState()
        // 抓取失败且没有历史累计基数时返回 null（空态）；full 有 base 时即使当前 raw 为空也继续展示历史周期应用
        if (raw.isEmpty() && st.base.isEmpty()) return@withContext null
        val plugged = PowerDumpReader.pluggedNow(appContext)
        if (!plugged) {
            st = reconcileOnRead(st, pluggedNow = false, level = currentLevel(appContext))
        }
        st = st.copy(lastSeen = raw)
        fullChargeStore.saveState(st)
        // 候选应用 = raw UID ∪ base UID（上次充满历史周期）∪ 系统明细 UID ∪ 窗口内真实使用应用：
        // 修复「上次充满」只遍历 raw 导致 base-only 应用被丢弃、两页签应用列表几乎一样的问题。
        val candidateUids = (raw.keys.asSequence() + st.base.keys.asSequence() + snap.statsByUid.keys.map { it.toString() }.asSequence())
            .mapNotNull { it.toIntOrNull() }
            .filter { it >= 10000 }
            .toSet()
        // 屏幕活跃：按当前口径窗口起点（上次充满 / 上次拔电）用系统使用事件统计真实前台时长；
        // 起点未知（从未记录/解析不到）→ null → 页面显示「未知」，不造假 0。
        val lastFull = ensureLastFullChargeBackfilled()
        // 与界面显示口径一致：口径 full 且刚充满仍插电时回退展示「上次拔电」raw，屏幕活跃窗口也按上次拔电起算
        val effectiveCaliber = if (caliber == "full" && st.armed && plugged) "unplug" else caliber
        val lastUnplug = fullChargeStore.lastUnplugMs()
            ?: if (effectiveCaliber == "unplug") PowerDumpReader.startClockTime()?.also { fullChargeStore.saveLastUnplugMs(it) } else null
        val windowStart = caliberWindowStart(effectiveCaliber, lastFull, lastUnplug)
        val foreground = if (windowStart != null) {
            screenActiveByPkg(windowStart, now.toEpochMilli())
        } else {
            null
        }
        val extraPkgs = foreground?.keys ?: emptySet()
        val (uidPkgs, labels, pkgToUid) = buildPowerMeta(candidateUids, extraPkgs)
        PowerRawBase(
            raw = raw,
            base = st.base,
            armed = st.armed,
            plugged = plugged,
            uidPkgs = uidPkgs,
            labels = labels,
            foreground = foreground,
            appStats = snap.statsByUid,
            systemTotalMah = if (effectiveCaliber == "unplug") snap.totalMah else null,
            pkgToUid = pkgToUid,
        )
    }

    /** 口径窗口内各包屏幕活跃（前台）时长：统一走顶层会话算法（新 RESUME 截断上一段、迟到 PAUSE 不误清空、尾部截到 now），
     *  查询前伸 24h 捕获跨窗口会话，再与窗口 [fromMs, toMs) 求交集裁剪。 */
    private suspend fun screenActiveByPkg(fromMs: Long, toMs: Long): Map<String, Long> =
        withContext(Dispatchers.IO) {
            if (toMs <= fromMs) return@withContext emptyMap()
            val queryFrom = maxOf(fromMs - 24L * 3_600_000L, 0L)
            val events = UsageSessionReader.readEvents(appContext, queryFrom, toMs)
            foregroundDurations(events, fromMs, toMs)
        }

    override suspend fun batteryAppDaysBetween(pkg: String, from: String, to: String, now: Instant): List<BatteryAppDayRow> =
        withContext(Dispatchers.IO) {
            dao.appBatterySnapshotsBetween(from, to)
                .filter { it.pkg == pkg }
                .map { BatteryAppDayRow(pkg = it.pkg, dayId = it.dayId, totalMah = it.totalMah) }
                .sortedBy { it.dayId }
        }

    override suspend fun batteryHealth(now: Instant): BatteryHealth? = withContext(Dispatchers.IO) {
        if (!advanced()) return@withContext null
        val dump = runCatching { systemQuery.batteryHealthDump() }.getOrNull()
            ?: return@withContext null
        // 逐行解析 "==路径/字段==\n值"；同名候选路径按遍历顺序取第一个有值的（battery → BAT0 → BAT1）
        val byField = LinkedHashMap<String, String>()
        var cur: String? = null
        for (line in dump.lineSequence()) {
            if (line.startsWith("==") && line.endsWith("==")) {
                cur = line.removePrefix("==").removeSuffix("==")
                continue
            }
            if (cur != null && line.isNotBlank()) {
                byField.putIfAbsent(cur, line.trim())
            }
        }
        fun v(field: String): String? = byField[field]
        fun l(field: String): Long? = v(field)?.toLongOrNull()
        BatteryHealth(
            cycleCount = l("battery/cycle_count") ?: l("BAT0/cycle_count") ?: l("BAT1/cycle_count"),
            chargeFullMah = (l("battery/charge_full") ?: l("BAT0/charge_full") ?: l("BAT1/charge_full"))?.div(1000),
            chargeFullDesignMah =
                (l("battery/charge_full_design") ?: l("BAT0/charge_full_design") ?: l("BAT1/charge_full_design"))?.div(1000),
            healthText = v("battery/health") ?: v("BAT0/health") ?: v("BAT1/health"),
            tempC = (l("battery/temp") ?: l("BAT0/temp") ?: l("BAT1/temp"))?.let { it / 10.0 },
            voltageV = (l("battery/voltage_now") ?: l("BAT0/voltage_now") ?: l("BAT1/voltage_now"))?.let {
                kotlin.math.round(it / 1_000_000.0 * 100.0) / 100.0
            },
        )
    }

    companion object {
        /** 把 [fromMs, toMs) 会话按整点边界拆成 (段起始毫秒, 段长毫秒) 列表。
         *  23 点段的边界为次日 00:00（跨午夜自然进入新一天，段携带真实起始时间）；
         *  边界用 ZonedDateTime 计算（DST 安全）。 */
        fun splitIntoHourSegments(fromMs: Long, toMs: Long, zone: ZoneId): List<Pair<Long, Long>> {
            val out = ArrayList<Pair<Long, Long>>()
            var cur = fromMs
            while (cur < toMs) {
                val zdt = Instant.ofEpochMilli(cur).atZone(zone)
                val h = zdt.hour
                val dayStart = zdt.toLocalDate().atStartOfDay(zone)
                val boundary = if (h == 23) dayStart.plusDays(1)
                else dayStart.plusHours((h + 1).toLong())
                val next = minOf(boundary.toInstant().toEpochMilli(), toMs)
                if (next > cur) out += cur to (next - cur)
                cur = next
            }
            return out
        }

        /** 把 [fromMs, toMs) 时长按整点边界拆分到各小时槽（23→0 跨日环绕），返回 hour→毫秒。 */
        fun splitDurationIntoHours(fromMs: Long, toMs: Long, zone: ZoneId): LongArray {
            val perHour = LongArray(24)
            for ((segStart, segMs) in splitIntoHourSegments(fromMs, toMs, zone)) {
                perHour[Instant.ofEpochMilli(segStart).atZone(zone).hour] += segMs
            }
            return perHour
        }
    }
}
