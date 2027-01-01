package com.usageguard.data.repo

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import com.usageguard.data.source.channel.installerPackageName
import com.usageguard.ui.common.AppLabel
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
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
    /** 异常检测开关（关闭时只入库不重算，历史异常保留）。 */
    private val abnormalEnabled: () -> Boolean = { true },
    /** 监控白名单（采集时过滤这些应用的事件，不入库）。 */
    private val exclusions: () -> Set<String> = { emptySet() },
    /** 权限访问记录开关（关闭时不入库）。 */
    private val captureAccess: () -> Boolean = { true },
) {
    suspend fun processAppOpsDump(dump: String, zone: ZoneId = ZoneId.systemDefault()): Int {
        if (!captureAccess()) return 0
        val ex = exclusions()
        val events = AppOpsParser.parse(dump, zone).filter { it.pkg !in ex }
        if (events.isEmpty()) return 0
        // IGNORE 冲突返回 -1：只计真正新增的行
        val ids = dao.insertPermissionEvents(
            events.map { PermissionEvent(pkg = it.pkg, op = it.op, timestamp = it.timestamp, foreground = it.foreground) }
        )
        val newEvents = events.filterIndexed { i, _ -> (ids.getOrNull(i) ?: -1L) >= 0L }
        dao.upsertSyncState(SyncStateRow("last_event_ts", events.maxOf { it.timestamp }))
        if (newEvents.isEmpty() || !abnormalEnabled()) return newEvents.size
        // 只重算「本次新增事件触及的包 + 事件所在自然日」，保留其他日期、其他包的历史快照与异常。
        // 按日窗口计算（当天事件 + 当天用量），与首页/详情页的风险口径一致；不再整表清空。
        val newByPkg = newEvents.groupBy { it.pkg }
        for ((pkg, fresh) in newByPkg) {
            val dates = fresh.map { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }.distinct()
            for (date in dates) {
                val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
                val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
                val dayEvents = dao.permissionEventsBetween(dayStart, dayEnd).filter { it.pkg == pkg }
                if (dayEvents.isEmpty()) continue
                val dateStr = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
                val usageOfDay = dao.usageBetween(dateStr, dateStr)
                val agg = usageOfDay.firstOrNull { it.pkg == pkg }
                val deviceFg = usageOfDay.sumOf { it.foregroundMs }
                val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
                val domainEvents = dayEvents.map {
                    AppOpsAccessEvent(it.pkg, it.op.removePrefix("android:").uppercase(), it.timestamp, it.foreground)
                }
                val res = RiskEngine.compute(domainEvents, daily, rarePermissionCategories(pkg), isSystemApp(pkg), zone)
                dao.upsertRiskSnapshots(listOf(RiskSnapshot(pkg, dateStr, res.score, res.level.name)))
                dao.deleteAbnormalFor(pkg, dayStart, dayEnd)
                if (res.abnormal.isNotEmpty()) {
                    dao.insertAbnormalEvents(res.abnormal.map {
                        com.usageguard.data.db.AbnormalEvent(
                            pkg = it.pkg, type = it.type.name, timestamp = it.timestamp, detail = it.detail,
                        )
                    })
                }
            }
        }
        return newEvents.size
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
    /** 权限访问记录开关（关闭时不拉取 AppOps，避免无意义的 shell 同步）。 */
    private val captureAccess: () -> Boolean = { true },
    /** 使用统计入库后回调：检查应用使用限制并在超限时发通知提醒。 */
    private val onUsageSynced: suspend () -> Unit = {},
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
            //    按自然日事件会话重算后整段替换旧行，避免旧口径写入的错误应用残留
            val usageCollector = UsageStatsCollector(context)
            if (usageCollector.hasUsageAccess()) {
                val today = LocalDate.now(zone)
                val usage = usageCollector.collectDailyUsage(7, zone)
                // 读到有效系统事件才整段覆盖；系统无返回（如测试/通道暂不可用）时保留旧记录
                if (usage.isNotEmpty()) {
                    dao.deleteDailyUsageBetween(today.minusDays(6).toString(), today.toString())
                    dao.upsertDailyUsage(usage)
                }
            }
            runCatching { onUsageSynced() }
            // 基础模式：不调用 AppOps / shell 通道，不使用情况也不报同步失败
            if (!advanced()) return SyncResult.Success(0)
            if (!captureAccess()) return SyncResult.Success(0)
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
    /** 权限访问记录开关（关闭后同步链路与实时探针都不再入库权限事件）。 */
    private val captureAccess: () -> Boolean = { true },
    /** 当前是否处于免打扰时段（使用时长超限提醒在此时段内静默，时段结束后再提醒）。 */
    private val quietNow: () -> Boolean = { false },
) : UsageRepository {
    /** 内置追踪器 IP 库（assets/trackers.json），网络记录标记用。 */
    private val trackerRules: com.usageguard.monitor.TrackerRules by lazy {
        com.usageguard.monitor.TrackerRules.load(appContext)
    }
    private val appContext = context.applicationContext
    private val zone: ZoneId = ZoneId.systemDefault()
    val database: AppDatabase = database ?: Room.databaseBuilder(appContext, AppDatabase::class.java, "usage_guard.db")
        .addMigrations(
            AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6,
        )
        .build()
    private val dao = this.database.usageDao()
    private val pm = appContext.packageManager
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    /** 实时探针事件入库存档：唯一索引 (pkg,op,timestamp,foreground) 天然去重。
     *  入库前把探针的 appops 全名（android:xxx）归一化为短名（与 dumpsys 口径一致），
     *  保证与历史短名事件同表同口径（否则同一操作会以两种 op 值重复计分）。 */
    suspend fun insertMonitorEvents(rows: List<PermissionEvent>) {
        if (!captureAccess()) return
        val ex = exclusions()
        val normalized = rows.map { it.copy(op = it.op.removePrefix("android:").uppercase()) }
            .filter { it.pkg !in ex }
        if (normalized.isEmpty()) return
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
        abnormalEnabled = abnormalEnabled,
        exclusions = exclusions,
        captureAccess = captureAccess,
    )
    /** 系统只读查询（三通道 + PM 回退，缓存）。 */
    private val systemQuery = SystemQuery(appContext)
    private val syncManager = SyncManager(
        dao, appContext, processor, systemQuery, advanced, captureAccess,
        onUsageSynced = { UsageLimitReminder.checkAndNotify(appContext, quietNow = quietNow) },
    )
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
    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun labelOf(pkg: String): String {
        if (pkg.startsWith("system:")) return "系统进程"
        labelCache[pkg]?.let { return it }
        val raw = try {
            @Suppress("DEPRECATION")
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)).toString()
        } catch (e: Exception) { null }
        val readable = AppLabel.readable(raw ?: pkg, pkg)
        labelCache[pkg] = readable
        return readable
    }
    /** 归一化 op 名：探针实时事件为 appops 全名（android:xxx），dumpsys 为短名（FINE_LOCATION）。 */
    private fun toDomain(evs: List<PermissionEvent>): List<AppOpsAccessEvent> =
        evs.map { AppOpsAccessEvent(it.pkg, it.op.removePrefix("android:").uppercase(), it.timestamp, it.foreground) }
    private val bgStatsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var bgStatsRequestedAt = 0L
    /** 后台预取 batterystats（只触发一次/分钟），不阻塞首页首屏；结果写入 PowerDumpReader 内存缓存。 */
    private fun requestRiskStatsPrefetch() {
        if (!advanced()) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - bgStatsRequestedAt < 60_000L) return
        bgStatsRequestedAt = nowMs
        bgStatsScope.launch {
            runCatching { PowerDumpReader.snapshot() }
            bgStatsRequestedAt = 0L
        }
    }
    /** 风险分用的真实后台时长（今日取系统 batterystats 各 UID 后台运行时长；只读内存缓存，不在页面加载链路同步执行 dumpsys）。 */
    private fun riskBackgroundMs(uid: Int?, range: Range): Long? {
        if (range != Range.TODAY || uid == null || uid < 10000) return null
        val stats = PowerDumpReader.peekStats(300_000L)
        if (stats == null) {
            requestRiskStatsPrefetch()
            return null
        }
        return stats[uid]?.bgMs
    }
    /** 单应用路径（详情/风险徽标）按包名解析 UID 后复用同一缓存口径，不在加载链路同步 dumpsys。 */
    private fun riskBackgroundMs(pkg: String, range: Range): Long? {
        val uid = runCatching {
            pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).uid
        }.getOrNull()
        return riskBackgroundMs(uid, range)
    }
    private data class PkgMeta(
        val uid: Int?,
        val system: Boolean,
        val rare: Set<String>,
        val label: String,
    )
    @Volatile private var pkgMetaAt = 0L
    @Volatile private var pkgMetaCache: Map<String, PkgMeta> = emptyMap()
    private val pkgMetaLock = Any()
    /** 批量预取安装包元数据（uid/系统标记/罕见权限/应用名），避免 pageRows 对每个包多次 PackageManager IPC。 */
    private fun pkgMetaSnapshot(): Map<String, PkgMeta> {
        val nowMs = System.currentTimeMillis()
        if (pkgMetaCache.isNotEmpty() && nowMs - pkgMetaAt in 0 until 120_000L) return pkgMetaCache
        synchronized(pkgMetaLock) {
            val now2 = System.currentTimeMillis()
            if (pkgMetaCache.isNotEmpty() && now2 - pkgMetaAt in 0 until 120_000L) return pkgMetaCache
            val out = HashMap<String, PkgMeta>()
            runCatching {
                @Suppress("DEPRECATION")
                val infos = pm.getInstalledPackages(
                    PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES
                )
                for (info in infos) {
                    val app = info.applicationInfo ?: continue
                    val rare = info.requestedPermissions.orEmpty()
                        .mapNotNull { RiskRules.RARE_PERMISSION_CATEGORIES[it] }
                        .toSet()
                    val raw = runCatching { pm.getApplicationLabel(app).toString() }.getOrNull()
                    val label = AppLabel.readable(raw ?: info.packageName, info.packageName)
                    val system = (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                    out[info.packageName] = PkgMeta(app.uid, system, rare, label)
                }
            }
            if (out.isNotEmpty()) {
                pkgMetaCache = out
                pkgMetaAt = now2
            }
            return pkgMetaCache
        }
    }
    private fun riskDaily(agg: com.usageguard.data.db.UsageAgg?, deviceFg: Long, backgroundMs: Long?): RiskEngine.DailyUsage? =
        agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs), backgroundMs) }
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
        val pkgMeta = pkgMetaSnapshot()
        val usageByPkg = usage.associateBy { it.pkg }
        val eventsByPkg = events.groupBy { it.pkg }
        pkgs.map { pkg ->
            val agg = usageByPkg[pkg]
            val evs = toDomain(eventsByPkg[pkg].orEmpty())
            val pmInfo = pkgMeta[pkg]
            val daily = riskDaily(agg, deviceFg, riskBackgroundMs(pmInfo?.uid, range))
            val res = RiskEngine.compute(
                evs, daily,
                pmInfo?.rare ?: rareCategoriesOf(pkg),
                pmInfo?.system ?: isSystemPackage(pkg),
                zone,
            )
            val s = meta[pkg]
            AppRow(
                pkg, pmInfo?.label ?: labelOf(pkg), agg?.foregroundMs ?: 0L, agg?.launches?.toInt() ?: 0,
                res.score, res.level,
                installer = s?.installer, isSystem = s?.system ?: pmInfo?.system ?: false,
                isDisabled = s?.isDisabled ?: false, isSuspended = s?.suspended ?: false,
                lastUsedAt = 0L, source = s?.source,
            )
        }
    }
    override suspend fun home(range: Range, now: Instant): HomeOverview = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        android.util.Log.w("UsageGuardPerf", "home() start $t0 range=${range.name}")
        val fromMs = range.start(now, zone).toEpochMilli()
        val toMs = now.toEpochMilli()
        val todayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        // 聚合查询与逐应用风险计算并行，避免多个 Room 查询串行等待
        val rowsDeferred = async(Dispatchers.IO) { pageRows(range, now) }
        val permCountDeferred = async(Dispatchers.IO) {
            dao.permissionEventsCount(fromMs, toMs, null, null)
        }
        val bgCountDeferred = async(Dispatchers.IO) {
            dao.permissionEventsBackgroundCount(fromMs, toMs)
        }
        val abnormalDeferred = async(Dispatchers.IO) {
            dao.abnormalEventsBetween(fromMs, toMs).take(5).map {
                AbnormalRow(it.pkg, labelOf(it.pkg), "", abnormalTypeOf(it.type), it.timestamp)
            }
        }
        val hourlyDeferred = async(Dispatchers.IO) {
            val hourly = IntArray(24)
            dao.permissionEventsBetween(todayStart, toMs).forEach { ev ->
                val h = java.time.Instant.ofEpochMilli(ev.timestamp).atZone(zone).hour
                if (h in 0..23) hourly[h]++
            }
            hourly
        }
        val rows = rowsDeferred.await()
        val total = rows.sumOf { it.usageMs }
        val top5 = rows.sortedByDescending { it.usageMs }.take(5).map { TopRow(it.pkg, it.label, it.usageMs) }
        val risk = rows.filter { it.score >= RiskRules.HIGH_SCORE_CUTOFF }
        val abnormal = abnormalDeferred.await()
        val hourly = hourlyDeferred.await()
        android.util.Log.w("UsageGuardPerf", "home() done ${System.currentTimeMillis() - t0}ms")
        HomeOverview(
            rangeLabel = range.label, totalUsageMs = total, appCount = rows.size,
            // 与「今日权限访问（按小时）」同口径：只统计权限类 AppOps 事件（不含网络/异常）
            permissionCalls = permCountDeferred.await().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            backgroundCalls = bgCountDeferred.await().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            riskAppCount = risk.size,
            maxRiskScore = rows.maxOfOrNull { it.score } ?: 0,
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
    private suspend fun syncInstallHistory(nowMs: Long) {
        val promptPrefix = com.usageguard.data.category.NewInstallCategoryPrompt
        val baselineAt = promptPrefix.ensureScanBaseline(appContext, nowMs)
        val old = dao.allInstallHistory().associateBy { it.pkg }
        // 不要依赖可能过期的包清单缓存：每 12 秒刷新先用 PackageManager 当前安装集合做差分，
        // 只有发现新增/卸载（或首次建库）才重建系统快照，避免小米等系统拦截 PACKAGE_ADDED 广播时漏掉新装应用。
        val liveInstalled: Set<String> = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                pm.getInstalledApplications(0).map { it.packageName }.toSet()
            }
        }.getOrElse {
            systemQuery.snapshots().filter { it.installed }.map { it.pkg }.toSet()
        }
        val newPkgs = liveInstalled.filter { old[it] == null || old[it]?.uninstalledAt != null }
        val removedPkgs = old.values.filter { it.pkg !in liveInstalled && it.uninstalledAt == null }
        // 先快速处理新装提示（只读 PackageManager 单包信息，不等系统快照重建），随后再重建快照补安装历史。
        if (old.isNotEmpty() && baselineAt > 0L && newPkgs.isNotEmpty()) {
            for (pkg in newPkgs) {
                val firstInstall = runCatching {
                    withContext(Dispatchers.IO) {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0).firstInstallTime
                    }
                }.getOrDefault(0L)
                if (firstInstall > baselineAt) {
                    val ai = runCatching {
                        withContext(Dispatchers.IO) { pm.getApplicationInfo(pkg, 0) }
                    }.getOrNull()
                    com.usageguard.data.category.AppInstallClassifier.assignAndPromptIfNeeded(
                        appContext, dao, pkg, ai, nowMs, allowExistingUnclassified = true,
                    )
                }
            }
        }
        if (newPkgs.isNotEmpty() || removedPkgs.isNotEmpty() || old.isEmpty()) {
            systemQuery.invalidate()
            val snaps = systemQuery.snapshots()
            val installed = snaps.filter { it.installed }.associateBy { it.pkg }
            for (pkg in newPkgs) {
                val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                val snap = installed[pkg] ?: com.usageguard.data.source.AppSnapshot(
                    pkg = pkg,
                    system = ai != null && (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0,
                    installed = true,
                )
                val label = labelOf(pkg)
                dao.upsertInstallHistory(
                    com.usageguard.data.db.AppInstallHistory(
                        pkg = pkg, label = label, source = snap.source.label,
                        installedAt = nowMs, uninstalledAt = null, lastSeenAt = nowMs,
                    )
                )
                dao.insertInstallEvent(
                    com.usageguard.data.db.InstallEventEntity(
                        pkg = pkg, label = label, type = "INSTALL",
                        ts = nowMs, source = snap.source.label,
                    )
                )
            }
            for (prev in removedPkgs) {
                dao.markUninstalled(prev.pkg, nowMs)
                dao.insertInstallEvent(
                    com.usageguard.data.db.InstallEventEntity(
                        pkg = prev.pkg, label = prev.label, type = "UNINSTALL",
                        ts = nowMs, source = prev.source,
                    )
                )
            }
        }
        // 基线推进到本次扫描开始时间：之后安装的应用由下一次刷新/补扫处理
        promptPrefix.setScanBaseline(appContext, nowMs)
    }
    override suspend fun uninstalledApps(range: Range, now: Instant): List<AppRow> = withContext(Dispatchers.IO) {
        val nowMs = now.toEpochMilli()
        syncInstallHistory(nowMs)
        buildUninstalled(systemQuery.snapshots())
    }
    private suspend fun buildUninstalled(snaps: List<com.usageguard.data.source.AppSnapshot>): List<AppRow> {
        val installedPkgs = snaps.filter { it.installed }.map { it.pkg }.toSet()
        val out = LinkedHashMap<String, AppRow>()
        // 1) 系统仍保留数据的已卸载包（-u / 其它用户）
        for (s in snaps.filter { !it.installed }) {
            out[s.pkg] = AppRow(
                pkg = s.pkg, label = labelOf(s.pkg), usageMs = 0L, launches = 0,
                score = 0, level = RiskLevel.NORMAL, installer = s.installer,
                isSystem = s.system, source = s.source,
            )
        }
        // 2) 安装历史中已卸载的包
        for (h in dao.allInstallHistory()) {
            if (h.uninstalledAt == null || h.pkg in installedPkgs || h.pkg in out) continue
            val src = com.usageguard.data.source.AppSource.entries.firstOrNull { it.label == h.source }
            out[h.pkg] = AppRow(
                pkg = h.pkg, label = AppLabel.readable(h.label, h.pkg), usageMs = 0L, launches = 0,
                score = 0, level = RiskLevel.NORMAL, source = src,
            )
        }
        // 3) 事件历史中出现过、当前未安装的包
        for (pkg in dao.allEventPkgs()) {
            if (pkg in installedPkgs || pkg in out || !AppLabel.isPackageName(pkg)) continue
            out[pkg] = AppRow(
                pkg = pkg, label = labelOf(pkg), usageMs = 0L, launches = 0,
                score = 0, level = RiskLevel.NORMAL, source = com.usageguard.data.source.AppSource.OTHER,
            )
        }
        return out.values.sortedBy { it.label }
    }
    override suspend fun otherUserApps(range: Range, now: Instant): List<AppRow> = withContext(Dispatchers.IO) {
        val currentInstalled = runCatching { systemQuery.snapshots() }
            .getOrDefault(emptyList()).filter { it.installed }.map { it.pkg }.toSet()
        val others = runCatching { systemQuery.otherUserSnapshots() }.getOrDefault(emptyList())
        others.filter { it.second.pkg !in currentInstalled }
            .distinctBy { it.second.pkg }
            .map { (userId, s) ->
                AppRow(
                    pkg = s.pkg,
                    label = labelOf(s.pkg),
                    usageMs = 0L,
                    launches = 0,
                    score = 0,
                    level = RiskLevel.NORMAL,
                    installer = s.installer,
                    isSystem = s.system,
                    isDisabled = s.isDisabled,
                    isSuspended = s.suspended,
                    source = s.source,
                    userId = userId,
                )
            }
            .sortedBy { AppLabel.readable(it.label, it.pkg) }
    }
    override suspend fun allApps(range: Range, now: Instant): List<AppRow> = withContext(Dispatchers.IO) {
        val nowMs = now.toEpochMilli()
        syncInstallHistory(nowMs)
        buildInstalled(range, now, systemQuery.snapshots())
    }
    private suspend fun buildInstalled(range: Range, now: Instant, snaps: List<com.usageguard.data.source.AppSnapshot>): List<AppRow> {
        val nowMs = now.toEpochMilli()
        val fromMs = range.start(now, zone).toEpochMilli()
        val fromDate = java.time.Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().format(fmt)
        val toDate = now.atZone(zone).toLocalDate().format(fmt)
        val usage = dao.usageBetween(fromDate, toDate)
        val events = dao.permissionEventsBetween(fromMs, nowMs)
        val deviceFg = usage.sumOf { it.foregroundMs }
        val usageByPkg = usage.associateBy { it.pkg }
        val eventsByPkg = events.groupBy { it.pkg }
        val bgCallsOf = events
            .asSequence()
            .filter { !it.foreground }
            .groupingBy { it.pkg }
            .eachCount()
        return snaps.filter { it.installed }.map { s ->
            val pkg = s.pkg
            val agg = usageByPkg[pkg]
            val pkgEvents = eventsByPkg[pkg].orEmpty()
            val evs = toDomain(pkgEvents)
            val daily = riskDaily(agg, deviceFg, riskBackgroundMs(pkg, range))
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
    override suspend fun appsOverview(range: Range, now: Instant): Pair<List<AppRow>, List<AppRow>> = withContext(Dispatchers.IO) {
        val nowMs = now.toEpochMilli()
        syncInstallHistory(nowMs)
        val snaps = systemQuery.snapshots()
        buildInstalled(range, now, snaps) to buildUninstalled(snaps)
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
        val daily = riskDaily(agg, deviceFg, riskBackgroundMs(pkg, range))
        val dom = toDomain(events)
        val res = RiskEngine.compute(dom, daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
        val trend: List<TrendPoint> = if (range == Range.TODAY) {
            hourlyTrend(pkg, now)
        } else {
            TrendCalculator.bucketsForRange(dao.allDailyUsage().filter { it.pkg == pkg }, range, zone)
        }
        val breakdown = dom.groupBy { opShortLabel(it.op) }.map { (label, evs) ->
            PermCount(label, evs.count { it.foreground }, evs.count { !it.foreground })
        }.sortedByDescending { it.foreground + it.background }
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
            val daily = riskDaily(agg, deviceFg, riskBackgroundMs(pkg, range))
            val res = RiskEngine.compute(toDomain(events), daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
            RiskScoreRow(res.score, res.level)
        }
    override suspend fun permissionGrants(): List<PermGrantRow> = withContext(Dispatchers.IO) {
        val installed = runCatching { pm.getInstalledApplications(0) }.getOrNull() ?: return@withContext emptyList()
        val out = ArrayList<PermGrantRow>()
        val systemPkgs = HashSet<String>()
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
            if (perms.isNotEmpty()) {
                out.add(PermGrantRow(ai.packageName, labelOf(ai.packageName), perms))
                if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) {
                    systemPkgs.add(ai.packageName)
                }
            }
        }
        // 用户安装的应用排在前面（含真实预授权系统应用，不隐藏），再按权限数量降序
        out.sortedWith(
            compareBy<PermGrantRow> { it.pkg in systemPkgs }
                .thenByDescending { it.perms.size }
                .thenBy { it.label }
        )
    }
    /**
     * 今天按小时趋势：与本周/本月趋势同口径（前台使用时长），取屏幕口径的每小时分钟数折算毫秒，
     * 不再混用“每小时启动次数”导致同一趋势卡单位不一致。
     */
    private suspend fun hourlyTrend(pkg: String, now: Instant): List<TrendPoint> {
        val todayStr = now.atZone(zone).toLocalDate().format(fmt)
        val minutes = appUsageByHourOf(pkg, todayStr, now)
        return (0..23).map { h -> TrendPoint("${h}时", minutes.getOrElse(h) { 0 } * 60_000L) }
    }
    override suspend fun refresh(): SyncResult {
        syncInstallHistory(System.currentTimeMillis())
        return syncManager.run()
    }
    override suspend fun networkTraffic(range: Range, now: Instant): TrafficSummary = withContext(Dispatchers.IO) {
        val startMs = maxOf(range.start(now, zone).toEpochMilli(), now.minusSeconds(365L * 24 * 3600).toEpochMilli())
        val endMs = now.toEpochMilli()
        val pm = appContext.packageManager
        val usm = appContext.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
            ?: return@withContext TrafficSummary(emptyList(), unavailableReason = "当前系统不支持 NetworkStatsManager")
        val byUid = HashMap<Int, LongArray>() // [rx, tx]
        var wifiRx = 0L; var wifiTx = 0L; var mobileRx = 0L; var mobileTx = 0L
        var totalRxAll = 0L; var totalTxAll = 0L
        var okCount = 0
        val usableTypes = ArrayList<Int>()
        val failMsgs = ArrayList<String>()
        val types = listOf(
            ConnectivityManager.TYPE_WIFI,
            ConnectivityManager.TYPE_MOBILE,
            ConnectivityManager.TYPE_ETHERNET,
        )
        for (type in types) {
            try {
                val stats = usm.querySummary(type, null, startMs, endMs)
                try {
                    val bucket = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(bucket)
                        val arr = byUid.getOrPut(bucket.uid) { LongArray(2) }
                        arr[0] += bucket.rxBytes
                        arr[1] += bucket.txBytes
                        totalRxAll += bucket.rxBytes
                        totalTxAll += bucket.txBytes
                        if (type == ConnectivityManager.TYPE_WIFI) { wifiRx += bucket.rxBytes; wifiTx += bucket.txBytes }
                        if (type == ConnectivityManager.TYPE_MOBILE) { mobileRx += bucket.rxBytes; mobileTx += bucket.txBytes }
                    }
                } finally {
                    stats.close()
                }
                usableTypes += type
                okCount++
            } catch (e: SecurityException) {
                failMsgs.add("缺少「使用情况访问」权限")
            } catch (e: Exception) {
                // 部分机型不支持以太网/移动网络查询（如 NPE），属于系统类型不可用，不向用户暴露异常类名
                failMsgs.add("部分网络类型系统不支持")
            }
        }
        if (okCount == 0) {
            return@withContext TrafficSummary(
                emptyList(),
                unavailableReason = "无法读取系统流量统计：${failMsgs.distinct().joinToString("；").ifBlank { "系统限制" }}",
            )
        }
        // 趋势：对每个真实时间窗口分别 querySummary，再按窗口起点汇总，绝不把整段汇总桶塞进第一格
        val trendRx = HashMap<Long, Long>()
        val trendTx = HashMap<Long, Long>()
        val wifiTrendRx = HashMap<Long, Long>()
        val wifiTrendTx = HashMap<Long, Long>()
        val mobileTrendRx = HashMap<Long, Long>()
        val mobileTrendTx = HashMap<Long, Long>()
        val nowMs = now.toEpochMilli()
        val windows = com.usageguard.data.repo.trafficTrendWindows(range, now, ZoneId.systemDefault())
        var trendQueryFailed = false
        for ((ws, weRaw) in windows) {
            val we = minOf(weRaw, nowMs)
            if (we <= ws) continue
            var rx = 0L
            var tx = 0L
            var wifiRxWin = 0L
            var wifiTxWin = 0L
            var mobileRxWin = 0L
            var mobileTxWin = 0L
            for (type in usableTypes) {
                try {
                    val st = usm.querySummary(type, null, ws, we)
                    try {
                        val b = NetworkStats.Bucket()
                        while (st.hasNextBucket()) {
                            st.getNextBucket(b)
                            rx += b.rxBytes
                            tx += b.txBytes
                            when (type) {
                                ConnectivityManager.TYPE_WIFI -> {
                                    wifiRxWin += b.rxBytes
                                    wifiTxWin += b.txBytes
                                }
                                ConnectivityManager.TYPE_MOBILE -> {
                                    mobileRxWin += b.rxBytes
                                    mobileTxWin += b.txBytes
                                }
                            }
                        }
                    } finally {
                        st.close()
                    }
                } catch (_: Exception) {
                    trendQueryFailed = true
                }
            }
            trendRx[ws] = rx
            trendTx[ws] = tx
            wifiTrendRx[ws] = wifiRxWin
            wifiTrendTx[ws] = wifiTxWin
            mobileTrendRx[ws] = mobileRxWin
            mobileTrendTx[ws] = mobileTxWin
        }
        val connections = HashMap<String, Int>()
        val connEventsByPkg = HashMap<String, Int>()
        try {
            dao.netEventsBetween(startMs, endMs).forEach { ev ->
                connections.merge("${ev.pkg}|${ev.remoteAddr}:${ev.port}", 1, Int::plus)
                connEventsByPkg.merge(ev.pkg, 1, Int::plus)
            }
        } catch (_: Exception) { }
        val connCountByPkg = connections.entries
            .groupBy({ it.key.substringBefore('|') }, { it.value })
            .mapValues { it.value.size }
        val rows = LinkedHashMap<String, AppTrafficRow>()
        for ((uid, bytes) in byUid) {
            if (bytes[0] == 0L && bytes[1] == 0L) continue
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: continue
            val old = rows[pkg]
            rows[pkg] = AppTrafficRow(
                pkg = pkg, label = labelOf(pkg),
                rxBytes = (old?.rxBytes ?: 0L) + bytes[0],
                txBytes = (old?.txBytes ?: 0L) + bytes[1],
                connections = connCountByPkg[pkg] ?: 0,
                connectionEvents = connEventsByPkg[pkg] ?: 0,
            )
        }
        // 本地连接记录中出现但系统流量为 0（如仅局域网/连接被拦截）的包也展示真实连接数
        for (pkg in connCountByPkg.keys) {
            if (rows.containsKey(pkg) || !pkg.contains('.')) continue
            rows[pkg] = AppTrafficRow(
                pkg, labelOf(pkg), 0L, 0L,
                connCountByPkg[pkg] ?: 0, connEventsByPkg[pkg] ?: 0
            )
        }
        val list = rows.values.sortedByDescending { (it.rxBytes + it.txBytes) * 1_000_000L + it.connectionEvents }.map { r ->
            r.copy(
                connections = connCountByPkg[r.pkg] ?: r.connections,
                connectionEvents = connEventsByPkg[r.pkg] ?: r.connectionEvents,
            )
        }
        val note = buildString {
            append("来自系统 NetworkStats（Wi-Fi / 移动网络 / 以太网按 UID 按真实时间窗口汇总）")
            if (failMsgs.isNotEmpty()) append("；部分网络类型系统不支持，已跳过")
            if (trendQueryFailed) append("；部分时段分桶查询失败，趋势仅显示成功时段")
            val rowsSum = list.sumOf { it.rxBytes + it.txBytes }
            if (totalRxAll + totalTxAll > rowsSum) append("；合计含系统或共享 UID 的流量，不归属到单个应用")
            append("；连接地址数来自本地已采集的联网记录（去重 IP:端口）")
        }
        // 趋势桶：按真实时间窗口补全完整分格（今天 24 小时 / 本周 7 天 / 本月整月 / 最近 12 周），无流量留空
        val zone0 = ZoneId.systemDefault()
        val trend = com.usageguard.data.repo.buildAlignedTrafficTrend(range, now, zone0, trendRx, trendTx)
        val wifiTrend = com.usageguard.data.repo.buildAlignedTrafficTrend(range, now, zone0, wifiTrendRx, wifiTrendTx)
        val mobileTrend = com.usageguard.data.repo.buildAlignedTrafficTrend(range, now, zone0, mobileTrendRx, mobileTrendTx)
        TrafficSummary(
            rows = list,
            totalRxBytes = totalRxAll,
            totalTxBytes = totalTxAll,
            sourceNote = note,
            wifiRxBytes = wifiRx,
            wifiTxBytes = wifiTx,
            mobileRxBytes = mobileRx,
            mobileTxBytes = mobileTx,
            trend = trend,
            wifiTrend = wifiTrend,
            mobileTrend = mobileTrend,
        )
    }
    override suspend fun syncInfo(): SyncInfo = withContext(Dispatchers.IO) {
        // 实时采集直接写入事件表，sync_state 只在整库同步时更新；以事件表最新时间为准，
        // 避免已有记录仍显示“从未同步”。
        val last = dao.latestPermissionEventTs() ?: dao.syncValue("last_event_ts")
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
        dao.deleteInstallEventsBefore(cutoff)
        dao.deleteStandbyRecordsBefore(cutoff)
    }
    /** 一键清空全部本地记录（全部业务表清空并回收数据库文件空间；调用前需确认弹窗）。 */
    suspend fun clearAllRecords() {
        withContext(Dispatchers.IO) {
            dao.clearPermissionEvents()
            dao.clearNetEvents()
            dao.clearAbnormalEvents()
            dao.clearRiskSnapshots()
            dao.clearDailyUsage()
            dao.clearDailyCounter()
            dao.clearBatterySnapshots()
            dao.clearAppBatterySnapshots()
            dao.clearNotificationDaily()
            dao.clearInstallHistory()
            dao.clearInstallEvents()
            runCatching { database.openHelper.writableDatabase.execSQL("VACUUM") }
        }
    }
    /** 导出记录（权限 / 网络）到系统下载目录，支持时间范围与 CSV / JSON / 文本格式。
     *  返回可提示用户的位置描述（API 29+ 为 "Downloads/<文件名>"），失败返回 null。 */
    suspend fun exportCsv(
        kind: ExportKind,
        fromMs: Long = 0L,
        toMs: Long = 0L,
        format: ExportFormat = ExportFormat.CSV,
        pkgFilter: String? = null,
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
        // 单应用导出时文件名带上应用名，避免和其他应用的导出混淆。
        val appTag = pkgFilter?.let { "-" + labelOf(it).replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_") } ?: ""
        val body: String
        val fileName: String
        when (kind) {
            ExportKind.PERMISSIONS -> {
                fileName = "用量管家$appTag-权限记录-$stamp.$ext"
                val rows = dao.permissionEventsBetween(from, to).let { list ->
                    if (pkgFilter != null) list.filter { it.pkg == pkgFilter } else list
                }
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
                fileName = "用量管家$appTag-网络记录-$stamp.$ext"
                val rows = dao.netEventsBetween(from, to).let { list ->
                    if (pkgFilter != null) list.filter { it.pkg == pkgFilter } else list
                }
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
        val snapshots: List<RiskSnapshot> = dao.riskSnapshotsBetween(weekStart.format(fmt), weekEnd.format(fmt))
            .ifEmpty {
                // 历史风险快照缺失（旧版每 12s 清空快照导致）时，用该周真实事件 + 当日用量现场重算，
                // 避免周报平均风险分恒为 0；有快照时直接读快照。
                if (events.isEmpty()) emptyList() else {
                    val sFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
                    val usageByDay = dao.allDailyUsage()
                        .filter { it.date >= weekStart.format(sFmt) && it.date <= weekEnd.format(sFmt) }
                        .groupBy { it.date }
                    val rebuilt = ArrayList<RiskSnapshot>()
                    for ((date, evsOfDay) in events.groupBy {
                        Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate()
                    }) {
                        val dateStr = date.format(sFmt)
                        val usage = usageByDay[dateStr].orEmpty()
                        val deviceFg = usage.sumOf { it.foregroundMs }
                        for ((pkg, evs) in evsOfDay.groupBy { it.pkg }) {
                            val agg = usage.firstOrNull { it.pkg == pkg }
                            val daily = agg?.let { RiskEngine.DailyUsage(it.foregroundMs, maxOf(deviceFg, it.foregroundMs)) }
                            val res = RiskEngine.compute(toDomain(evs), daily, rareCategoriesOf(pkg), isSystemPackage(pkg), zone)
                            rebuilt.add(RiskSnapshot(pkg, dateStr, res.score, res.level.name))
                        }
                    }
                    rebuilt
                }
            }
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
            val classified = systemQuery.snapshots().firstOrNull { it.pkg == pkg }?.source
                ?: com.usageguard.data.source.AppSource.OTHER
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
                source = classified,
            )
        }.getOrNull()
    }
    override suspend fun appArchive(pkg: String): AppArchiveRow? = withContext(Dispatchers.IO) {
        systemQuery.appArchive(pkg)
    }
    override suspend fun manageApp(pkg: String, action: String): Boolean = manageAppDetailed(pkg, action).ok
    override suspend fun manageAppDetailed(pkg: String, action: String): ManageResult {
        val m = AppGraph.monitor ?: return ManageResult(false, "未开启监控服务")
        val res = m.managePackageDetailed(action, pkg)
        if (res.ok) {
            // 停用/启用/卸载成功后让包清单缓存失效，应用页筛选与详情状态下次查询即刷新
            systemQuery.invalidate()
        }
        return res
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
            val permRows = dao.permissionEventsBetween(fromMs, toMs)
                .filter { (pkg == null || it.pkg == pkg) && (foreground == null || it.foreground == foreground) }
                .map {
                EventLogRow(
                    type = "permission", ts = it.timestamp, pkg = it.pkg, label = labelOf(it.pkg),
                    op = it.op, detail = com.usageguard.monitor.opShortLabel(it.op), foreground = it.foreground,
                )
            }
            val netRows = dao.netEventsBetween(fromMs, toMs)
                .filter { (pkg == null || it.pkg == pkg) && (foreground == null || it.foreground == foreground) }
                .map {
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
            // 三表全量区间合并后再精确分页，保证时间线小时计数/统计不因各表独立分页而漏计
            (permRows + abnRows + netRows).sortedByDescending { it.ts }.drop(offset).take(limit)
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
    /** 本进程内已按系统 UsageStats 重算过的历史日期（yyyy-MM-dd），避免每次前台刷新重复查询。 */
    private val historyUsageRecomputed = java.util.Collections.synchronizedSet(HashSet<String>())

    /** 打开历史日期/范围时按系统 UsageStats 重算较早日期并覆盖写库；今日与昨日由前台节拍刷新。 */
    private suspend fun ensureHistoricalUsageSynced(from: String, to: String, now: Instant) {
        val today = now.atZone(zone).toLocalDate()
        val cutoff = today.minusDays(1)
        val fromDate = runCatching { LocalDate.parse(from) }.getOrNull() ?: return
        val toDate = runCatching { LocalDate.parse(to) }.getOrNull() ?: return
        val end = if (toDate.isAfter(cutoff)) cutoff else toDate
        if (fromDate.isAfter(end)) return
        val collector = UsageStatsCollector(appContext)
        if (!collector.hasUsageAccess()) return
        val missing = ArrayList<LocalDate>()
        var d = fromDate
        while (!d.isAfter(end)) {
            if (d.toString() !in historyUsageRecomputed) missing += d
            d = d.plusDays(1)
        }
        if (missing.isEmpty()) return
        val first = missing.first()
        val last = missing.last()
        val usage = runCatching {
            collector.collectDailyUsageRange(first, last, now.toEpochMilli(), zone)
        }.getOrNull() ?: return
        // 读到有效系统事件才整段覆盖：先删旧行再写入，避免系统不再返回的历史应用残留
        if (usage.isNotEmpty()) {
            dao.deleteDailyUsageBetween(first.toString(), last.toString())
            dao.upsertDailyUsage(usage)
        }
        missing.forEach { historyUsageRecomputed.add(it.toString()) }
    }

    override suspend fun refreshTodayUsageIfNeeded(now: Instant) = withContext(Dispatchers.IO) {
        // 实时静默刷新：每次按系统前台事件重算近两天使用时长并整段覆盖写库；
        // 先删后写，避免旧口径/旧快照里的应用（如今天未使用的应用）一直残留在今日列表。
        val collector = UsageStatsCollector(appContext)
        if (!collector.hasUsageAccess()) return@withContext
        val today = now.atZone(zone).toLocalDate()
        val usage = runCatching { collector.collectDailyUsage(2, zone) }.getOrNull() ?: return@withContext
        if (usage.isNotEmpty()) {
            dao.deleteDailyUsageBetween(today.minusDays(1).toString(), today.toString())
            dao.upsertDailyUsage(usage)
        }
    }
    override suspend fun permissionCountDaysBetween(from: String, to: String, now: Instant): List<BgCallDay> =
        withContext(Dispatchers.IO) {
            val startMs = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
            val byDay = HashMap<String, Int>()
            dao.permissionEventsBetween(startMs, endMs).forEach { ev ->
                val d = Instant.ofEpochMilli(ev.timestamp).atZone(zone).toLocalDate().format(fmt)
                byDay[d] = (byDay[d] ?: 0) + 1
            }
            byDay.entries.sortedBy { it.key }.map { BgCallDay(it.key, it.value) }
        }
    override suspend fun dailyPermissionCounts(range: Range, now: Instant): List<TrendPoint> =
        withContext(Dispatchers.IO) {
            if (range == Range.TODAY) return@withContext emptyList()
            val today = now.atZone(zone).toLocalDate()
            val rows = dao.allDailyUsage()
            val (from, days) = when (range) {
                Range.WEEK -> today.with(java.time.DayOfWeek.MONDAY) to 7
                Range.MONTH -> today.withDayOfMonth(1) to today.lengthOfMonth()
                Range.ALL -> {
                    val earliest = rows
                        .mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
                        .minOrNull()
                    val start = when {
                        earliest == null -> today
                        earliest.isAfter(today) -> today
                        else -> earliest
                    }
                    start to (java.time.temporal.ChronoUnit.DAYS.between(start, today).toInt() + 1).coerceAtLeast(1)
                }
                Range.TODAY -> return@withContext emptyList()
            }
            val to = from.plusDays((days - 1).toLong())
            val counts = permissionCountDaysBetween(from.format(fmt), to.format(fmt), now).associate { it.date to it.count.toLong() }
            val fmtLabel = java.time.format.DateTimeFormatter.ofPattern(if (range == Range.MONTH) "dd" else "MM-dd")
            (0 until days).map { i ->
                val day = from.plusDays(i.toLong())
                TrendPoint(day.format(fmtLabel), counts[day.format(fmt)] ?: 0L)
            }
        }
    override suspend fun dailyUsage(range: Range, now: Instant): List<TrendPoint> =
        withContext(Dispatchers.IO) {
            if (range == Range.TODAY) return@withContext emptyList()
            val today = now.atZone(zone).toLocalDate()
            val rowsBefore = dao.allDailyUsage()
            val (from, days) = when (range) {
                Range.WEEK -> today.with(java.time.DayOfWeek.MONDAY) to 7
                Range.MONTH -> today.withDayOfMonth(1) to today.lengthOfMonth()
                // 总共：从最早一天有记录起按天铺到今天是真实口径（旧实现落到“本月”，
                // 导致「总共」显示的是本月数据）
                Range.ALL -> {
                    val earliest = rowsBefore
                        .mapNotNull { runCatching { java.time.LocalDate.parse(it.date) }.getOrNull() }
                        .minOrNull()
                    val start = when {
                        earliest == null -> today
                        earliest.isAfter(today) -> today
                        else -> earliest
                    }
                    start to (java.time.temporal.ChronoUnit.DAYS.between(start, today).toInt() + 1).coerceAtLeast(1)
                }
                Range.TODAY -> return@withContext emptyList()
            }
            val to = from.plusDays((days - 1).toLong())
            // 历史日期此前若被旧口径写入过错误数据，读图前先按系统 UsageStats 重算并覆盖
            ensureHistoricalUsageSynced(from.format(fmt), to.format(fmt), now)
            val rows = dao.allDailyUsage()
            val byDay = rows
                .filter { it.date in from.format(fmt)..to.format(fmt) }
                .groupBy { it.date }
                .mapValues { (_, dayRows) -> dayRows.sumOf { it.foregroundMs } }
            val fmtLabel = java.time.format.DateTimeFormatter.ofPattern(
                if (range == Range.MONTH) "dd" else "MM-dd"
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
            ensureHistoricalUsageSynced(from, to, now)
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
            ensureHistoricalUsageSynced(from, to, now)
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
    override suspend fun counterDay(date: String): CounterDay = withContext(Dispatchers.IO) {
            val rows = dao.dailyCountersBetween(date, date)
            fun localCount(type: String) = rows.filter { it.type == type }.sumOf { it.count }
            fun localFirst(type: String) = rows.filter { it.type == type }.minOfOrNull { it.firstTs } ?: 0L
            val local = CounterDay(
                date = date,
                screenOn = localCount(TYPE_SCREEN_ON),
                screenOff = localCount(TYPE_SCREEN_OFF),
                unlock = localCount(TYPE_UNLOCK),
                firstScreenOnAt = localFirst(TYPE_SCREEN_ON),
                firstUnlockAt = localFirst(TYPE_UNLOCK),
            )
            val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return@withContext local
            val fromMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = minOf(
                day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                System.currentTimeMillis(),
            )
            if (endMs <= fromMs) return@withContext local
            val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return@withContext local
            val events = runCatching { usm.queryEvents(fromMs, endMs) }.getOrNull() ?: return@withContext local
            var on = 0
            var off = 0
            var unlock = 0
            var firstOn = 0L
            var firstUnlock = 0L
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                when (e.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> {
                        on++
                        if (firstOn == 0L || e.timeStamp < firstOn) firstOn = e.timeStamp
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> off++
                    UsageEvents.Event.KEYGUARD_HIDDEN -> {
                        unlock++
                        if (firstUnlock == 0L || e.timeStamp < firstUnlock) firstUnlock = e.timeStamp
                    }
                }
            }
            // 系统事件服务有记录时以系统 UsageStats 为准（进程被杀/重启也不丢），否则回退本地采集
            if (on + off + unlock == 0) local else CounterDay(
                date = date, screenOn = on, screenOff = off, unlock = unlock,
                firstScreenOnAt = firstOn, firstUnlockAt = firstUnlock,
            )
        }
    /** 指定日期每小时解锁次数：直接统计系统 UsageStats 的 KEYGUARD_HIDDEN 事件（真实解锁时间点，按本地小时归类）。 */
    override suspend fun unlockByHourOf(date: String, now: Instant): IntArray =
        withContext(Dispatchers.IO) {
            val out = IntArray(24)
            if (android.os.Build.VERSION.SDK_INT < 28) return@withContext out
            val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return@withContext out
            val fromMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = minOf(
                day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                now.toEpochMilli(),
            )
            if (endMs <= fromMs) return@withContext out
            val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return@withContext out
            val events = runCatching { usm.queryEvents(fromMs, endMs) }.getOrNull() ?: return@withContext out
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.KEYGUARD_HIDDEN) {
                    val h = Instant.ofEpochMilli(e.timeStamp).atZone(zone).hour
                    if (h in 0..23) out[h]++
                }
            }
            out
        }
    /** 区间内通知次数摘要（notification_daily 按包聚合；排除用量管家自身通知；未授权时为空列表，UI 显示「未授权」入口而非 0）。 */
    override suspend fun notificationCountsBetween(from: String, to: String, now: Instant): List<NotificationCountRow> =
        withContext(Dispatchers.IO) {
            dao.notificationCountsBetween(from, to)
                .filter { it.pkg != appContext.packageName }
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
    @Volatile private var sysBatteryHistoryAt = 0L
    @Volatile private var sysBatteryHistory: List<BatterySnapshot> = emptyList()
    /** 系统 Battery History 全天电量点（5 分钟缓存；无 Root/高级通道时返回空，不伪造）。 */
    private suspend fun systemBatterySnapshots(nowMs: Long): List<BatterySnapshot> {
        if (nowMs - sysBatteryHistoryAt in 0 until 300_000L) return sysBatteryHistory
        val dump = runCatching { systemQuery.batteryHistoryDump() }.getOrNull()
        val parsed = if (dump.isNullOrBlank()) emptyList()
        else runCatching { BatteryStatsParser.parseHistorySnapshots(dump, nowMs) }.getOrDefault(emptyList())
        sysBatteryHistory = parsed
        sysBatteryHistoryAt = nowMs
        return parsed
    }
    /** 合并系统 Battery History 与本地已采集快照：系统点优先，本地 90 秒内重复点去重。 */
    private suspend fun mergedBatterySnapshots(fromDay: String, toDay: String, nowMs: Long): List<BatterySnapshot> {
        val local = dao.batterySnapshotsBetween(fromDay, toDay)
        val sys = systemBatterySnapshots(nowMs).filter { it.dayId in fromDay..toDay }
        if (sys.isEmpty()) return local.sortedBy { it.ts }
        val merged = sys.toMutableList()
        for (l in local) {
            if (merged.none { kotlin.math.abs(it.ts - l.ts) < 90_000L }) merged.add(l)
        }
        return merged.sortedBy { it.ts }
    }
    override suspend fun currentBatteryState(now: Instant): BatteryStateRow = withContext(Dispatchers.IO) {
        runCatching {
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val intent = appContext.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Context.RECEIVER_NOT_EXPORTED else 0
            )
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 }
                ?: intent?.let { i ->
                    val lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    if (lv >= 0 && sc > 0) lv * 100 / sc else null
                }
            val lastFull = fullChargeStore.read() ?: run {
                // 当前正好充满且插着电：用当前时间作为真实充满时刻（之后拔电即可作为周期起点）
                val chargingNow = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    ?.let { it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL } == true
                if (chargingNow && level == 100) now.toEpochMilli().also { fullChargeStore.save(it) } else null
            }
            val chargeCounterMah = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                ?.takeIf { it > 0 }?.let { (it / 1000L) }
            BatteryStateRow(
                level = level,
                // 充电状态：统一读全 App 唯一充电状态源（ChargingStatus，sticky 初始化 + 动态广播实时更新）
                charging = ChargingStatus.charging.value,
                plugType = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                lastFullChargeAt = lastFull,
                capacityMah = chargeCounterMah,
            )
        }.getOrElse { BatteryStateRow(null, null, null, null, null) }
    }
    /** 回填：prefs 无 last_full_charge_ms 时用 dumpsys batterystats（完整 dump，不带 --charged）解析一次；无通道/失败返回 null。 */
    private suspend fun backfillLastFullChargeFromBatterystats(): Long? = runCatching {
        val text = PowerDumpReader.fullBatteryStatsDump() ?: return@runCatching null
        BatteryStatsParser.parseLastFullChargeTime(text)
    }.getOrNull()
    private val fullBackfillLock = Any()
    @Volatile
    private var fullBackfillTried = false
    /**
     * 单次回填上次充满时间：整个进程生命周期最多执行一次 dumpsys batterystats。
     * 进行中/已失败时不重复执行（老实现每次 UI 刷新都回退重跑，会把 batterystats 系统服务打爆重启）。
     */
    private suspend fun ensureLastFullChargeBackfilled(): Long? {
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
            val snaps = mergedBatterySnapshots(from, to, now.toEpochMilli())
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
                        rising = drain.rising,
                    )
                }
                .sortedBy { it.dayId }
        }
    override suspend fun batteryHourRows(dayId: String, now: Instant): List<BatteryMath.HourDrain> =
        withContext(Dispatchers.IO) {
            val snaps = mergedBatterySnapshots(dayId, dayId, now.toEpochMilli())
            BatteryMath.hourDrains(snaps, now.toEpochMilli())
        }
    /** 包名是否系统应用（FLAG_SYSTEM；查询失败按非系统处理）。 */
    private fun isSystemApp(pkg: String): Boolean = runCatching {
        (pm.getApplicationInfo(pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
    }.getOrDefault(false)
    /** 无包名的系统 UID 显示名（只用于 UID < 10000 的系统组件）。 */
    private fun systemUidLabel(uid: Int): String = when (uid) {
        1000 -> "Android 系统"
        1001 -> "电话与短信存储"
        1002 -> "蓝牙"
        1013 -> "媒体服务"
        1016 -> "Wi-Fi"
        1019 -> "NFC"
        1027 -> "网络堆栈"
        1068 -> "媒体存储"
        1073 -> "网络管理"
        else -> "系统组件 UID $uid"
    }
    /**
     * 今日（当天起点至现在）每 UID 耗电增量：
     *  - 系统统计起点（Start clock time）就在今天：当前累计本身即今天 0 点以来，直接使用；
     *  - 否则用「当前累计 − 今天起点累计」：今天第一次读取时把当前累计记为今日起点（baselineStarted，暂无增量），
     *    之后同一天每次读取重算增量；任一 uid 回退视为系统今天清零（reset=true，以当前为新起点，不拿旧值顶替）。
     *  - 增量 > 0 的 UID 产出：能解析到包名的按包名（共享 UID 合并到第一个包）；UID < 10000 且无包名的产出 "system:<uid>" 系统组件行。
     * 只有基础模式或系统电池统计通道不可用/解析不到时返回 available=false，不造假。
     */
    override suspend fun batteryTodayUsage(now: Instant): BatteryTodayUsage = withContext(Dispatchers.IO) {
        if (!advanced()) return@withContext BatteryTodayUsage(available = false)
        val dump = runCatching { systemQuery.batteryStatsDump() }.getOrNull()
        if (dump.isNullOrBlank()) return@withContext BatteryTodayUsage(available = false)
        val parsed = runCatching { BatteryStatsParser.parse(dump) }.getOrNull()
            ?: return@withContext BatteryTodayUsage(available = false)
        val curByUid: Map<Int, Long> = parsed.uids.mapNotNull { st -> st.totalMah?.let { st.uid to it } }.toMap()
        if (curByUid.isEmpty()) return@withContext BatteryTodayUsage(available = false)
        val todayId = BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate())
        val startOfDayMs = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val statsStart = BatteryStatsParser.startClockTime(dump)
        var reset = false
        var baselineStarted = false
        var baselineAt: Long? = null
        val deltaByUid: Map<Int, Long> = if (statsStart != null && statsStart >= startOfDayMs) {
            baselineAt = statsStart
            curByUid
        } else {
            val base = batteryBaseline.read()
            if (base == null) {
                batteryBaseline.save(todayId, curByUid, now.toEpochMilli())
                baselineStarted = true
                baselineAt = now.toEpochMilli()
                emptyMap()
            } else {
                val dayDiff = runCatching {
                    java.time.temporal.ChronoUnit.DAYS.between(
                        java.time.LocalDate.parse(base.dayId), java.time.LocalDate.parse(todayId)
                    )
                }.getOrDefault(0L)
                val anyReset = curByUid.any { (uid, cur) -> base.uids[uid]?.let { cur < it } == true }
                if (dayDiff > 0L || anyReset) {
                    // 起点不是今天（今天首次读取）或系统统计今天被清零：以当前累计记为今天起点
                    batteryBaseline.save(todayId, curByUid, now.toEpochMilli())
                    if (dayDiff > 0L || base.dayId != todayId) {
                        baselineStarted = true
                        baselineAt = now.toEpochMilli()
                    } else {
                        reset = true
                        baselineAt = now.toEpochMilli()
                    }
                    emptyMap()
                } else {
                    baselineAt = base.savedAt
                    BatteryMath.dailyAttribution(base.uids, curByUid).delta
                }
            }
        }
        // 包名 / 系统组件合并（同包求和）
        val merged = LinkedHashMap<String, Pair<String, Long>>()
        for (st in parsed.uids) {
            val mah = deltaByUid[st.uid] ?: continue
            if (mah <= 0L) continue
            val pkgs = runCatching { pm.getPackagesForUid(st.uid) }.getOrNull()
            val pkg: String
            val label: String
            if (!pkgs.isNullOrEmpty()) {
                pkg = pkgs.first()
                label = runCatching { labelOf(pkg) }.getOrDefault(pkg)
            } else if (st.uid in 1000..9999) {
                pkg = "system:${st.uid}"
                label = systemUidLabel(st.uid)
            } else continue // 已卸载残留 uid（无包名）不产出
            val prev = merged[pkg]
            merged[pkg] = (label) to ((prev?.second ?: 0L) + mah)
        }
        val total = merged.values.sumOf { it.second }
        val rows = merged.map { (pkg, v) ->
            val (label, mah) = v
            val pct = if (total > 0L) ((mah * 100) / total).toInt().coerceIn(0, 100) else null
            BatteryAppRow(
                pkg = pkg,
                label = label,
                totalMah = mah,
                totalPercent = pct,
                fgMah = null,
                bgMah = null,
                fgMs = null,
                bgMs = null,
                wakeLockCount = null,
                wakeLockMs = null,
                sysTotalMah = mah,
                sysTotalPercent = pct,
                percentWholeDevice = false,
            )
        }.sortedByDescending { it.totalMah ?: 0L }
        BatteryTodayUsage(
            rows = rows,
            reset = reset,
            baselineStarted = baselineStarted,
            baselineAt = baselineAt,
            available = true,
        )
    }
    /** 把今日应用耗电增量写入 app_battery_snapshot（只增不减）；历史日不重算。 */
    private suspend fun ensureAppBatterySnapshots(dayId: String, now: Instant) {
        val todayId = BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate())
        if (dayId != todayId) return
        val rows = batteryTodayUsage(now).rows.filter { !it.pkg.startsWith("system:") && !isSystemApp(it.pkg) }
        if (rows.isEmpty()) return
        val existing = dao.appBatterySnapshotsOfDay(dayId).associate { it.pkg to (it.totalMah ?: 0L) }
        rows.forEach { row ->
            val mah = row.totalMah ?: return@forEach
            if (mah > (existing[row.pkg] ?: 0L)) {
                dao.upsertAppBatterySnapshot(dayId = dayId, pkg = row.pkg, fgMah = null, bgMah = null, totalMah = mah)
            }
        }
    }
    /** 当前口径的 Map<数字 UID 字符串, mAh>：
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
            val todayId = BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate())
            if (dayId == todayId) {
                // 今日：用「当前累计 − 今日起点」的增量（应用行，去掉系统组件）
                return@withContext batteryTodayUsage(now).rows.filter {
                    !it.pkg.startsWith("system:") && !isSystemApp(it.pkg)
                }
            }
            // 历史日：读当日入库的 app_battery_snapshot（当日差值口径），不再拿当前累计顶替
            val snaps = dao.appBatterySnapshotsOfDay(dayId).filter { (it.totalMah ?: 0L) > 0L }
            if (snaps.isEmpty()) return@withContext emptyList()
            val total = snaps.sumOf { it.totalMah ?: 0L }
            snaps.map { s ->
                val mah = s.totalMah ?: 0L
                BatteryAppRow(
                    pkg = s.pkg,
                    label = labelOf(s.pkg),
                    totalMah = mah,
                    totalPercent = if (total > 0L) ((mah * 100) / total).toInt().coerceIn(0, 100) else null,
                    sysTotalMah = mah,
                    sysTotalPercent = if (total > 0L) ((mah * 100) / total).toInt().coerceIn(0, 100) else null,
                    percentWholeDevice = false,
                )
            }.sortedByDescending { it.totalMah ?: 0L }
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
            return@withContext AppPowerUsageDisplay(emptyList(), caliber, false, false, false)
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
                channelAvailable = raw.isNotEmpty(),
            )
        }
        if (!plugged) {
            st = reconcileOnRead(st, pluggedNow = false, level = currentLevel(appContext))
        }
        st = st.copy(lastSeen = raw)
        fullChargeStore.saveState(st)
        val display = resolveAppActivityDisplay(caliber, raw, st.base, st.armed, plugged)
        // 活动明细（后台时长 / WakeLock）跨充电周期累计：自上次充满 = 历史已结束周期累计 + 本周期 raw；刚充满回退/上次拔电用 raw
        val stats = activityStatsFor(
            caliber = display.caliber,
            rawStats = snap.statsByUid,
            baseStats = st.baseStats,
            armed = caliber == "full" && st.armed && plugged,
            plugged = plugged,
        )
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
            batteryCapacityMah = snap.capacityMah,
        )
        AppPowerUsageDisplay(
            rows = rows,
            effectiveCaliber = display.caliber,
            fallbackFromFull = display.fallbackFromFull,
            justFullPlugged = caliber == "full" && st.armed && plugged,
            channelAvailable = raw.isNotEmpty(),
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
        val candidateUids = (raw.keys.asSequence() + st.base.keys.asSequence() + snap.statsByUid.keys.map { it.toString() }.asSequence()
            + st.baseStats.keys.map { it.toString() }.asSequence())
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
            appStats = activityStatsFor(
                caliber = effectiveCaliber,
                rawStats = snap.statsByUid,
                baseStats = st.baseStats,
                armed = caliber == "full" && st.armed && plugged,
                plugged = plugged,
            ),
            systemTotalMah = if (effectiveCaliber == "unplug") snap.totalMah else null,
            pkgToUid = pkgToUid,
            batteryCapacityMah = snap.capacityMah,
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
            // 打开应用电池详情时补采今日归因，保证历史日序列每天至少触发一次采集
            val todayId = BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate())
            if (to >= todayId) runCatching { ensureAppBatterySnapshots(todayId, now) }
            dao.appBatterySnapshotsBetween(from, to)
                .filter { it.pkg == pkg }
                .map { BatteryAppDayRow(pkg = it.pkg, dayId = it.dayId, totalMah = it.totalMah) }
                .sortedBy { it.dayId }
        }
    override suspend fun batteryHealth(now: Instant): BatteryHealth? = withContext(Dispatchers.IO) {
        // 1) 公共 API sticky 电池广播：电量/健康/温度/电压/技术（无需任何额外权限）
        var healthText: String? = null
        var tempC: Double? = null
        var voltageV: Double? = null
        var chargeCounterMah: Long? = null
        var technology: String? = null
        runCatching {
            val intent = appContext.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Context.RECEIVER_NOT_EXPORTED else 0
            ) ?: return@runCatching
            healthText = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
                else -> null
            }
            intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                .takeIf { it != Int.MIN_VALUE }?.let { tempC = it / 10.0 }
            intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                .takeIf { it > 0 }?.let { voltageV = kotlin.math.round(it / 1000.0 * 100.0) / 100.0 }
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            chargeCounterMah = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                ?.takeIf { it > 0 }?.let { it / 1000L }
        }
        // 1.5) 系统属性提供的循环次数（Android 13+ 部分机型支持；不支持时返回 MIN_VALUE，忽略）
        var cycleFromApi: Long? = null
        runCatching {
            val prop = BatteryManager::class.java.getField("BATTERY_PROPERTY_CYCLE_COUNT").getInt(null)
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            cycleFromApi = bm?.getIntProperty(prop)?.takeIf { it > 0 }?.toLong()
        }
        // 2) dumpsys battery：补充 technology / 健康原文 / 温度 / 电压 / charge counter（通道不可用则跳过）
        var estimatedCapacity: Long? = null
        var learnedCapacity: Long? = null
        runCatching {
            val dump = PowerDumpReader.batteryDump() ?: return@runCatching
            fun field(name: String): String? = dump.lineSequence()
                .map { it.trim() }.firstOrNull { it.startsWith("$name:") }
                ?.substringAfter(":")?.trim()?.takeIf { it.isNotBlank() }
            field("health")?.toIntOrNull()?.let {
                healthText = when (it) {
                    2 -> "Good"; 3 -> "Overheat"; 4 -> "Dead"; 5 -> "Over voltage"
                    6 -> "Failure"; 7 -> "Cold"; else -> healthText
                }
            }
            field("temperature")?.toDoubleOrNull()?.let { tempC = it / 10.0 }
            field("voltage")?.toDoubleOrNull()?.takeIf { it > 0 }?.let {
                voltageV = kotlin.math.round(it / 10.0) / 100.0
            }
            field("Charge counter")?.toLongOrNull()?.takeIf { it > 0 }?.let { chargeCounterMah = it / 1000L }
            field("technology")?.let { technology = it }
        }
        // 3) dumpsys batterystats --charged：容量字段（Estimated / Last learned battery capacity）
        runCatching {
            val stats = PowerDumpReader.batteryStatsDump() ?: return@runCatching
            Regex("""Estimated battery capacity:\s*([0-9]+)\s*mAh""").find(stats)?.groupValues?.get(1)?.toLongOrNull()
                ?.let { estimatedCapacity = it }
            Regex("""Last learned battery capacity:\s*([0-9]+)\s*mAh""").find(stats)?.groupValues?.get(1)?.toLongOrNull()
                ?.let { learnedCapacity = it }
            if (estimatedCapacity == null) {
                Regex("""\bCapacity:\s*([0-9]+)""").find(stats)?.groupValues?.get(1)?.toLongOrNull()
                    ?.let { estimatedCapacity = it }
            }
        }
        // 3.5) 记录系统侧估算的设计容量，用于与出厂节点值并列对照
        val designFromStats = estimatedCapacity
        // 4) sysfs 节点（仅部分机型 shell/root 可读）：仅用于补充 cycle_count 等本地拿不到的字段
        val cycleNodeValues = LinkedHashMap<String, Long>()
        var designFromNode: Long? = null
        runCatching {
            val dump = systemQuery.batteryHealthDump() ?: return@runCatching
            val byField = LinkedHashMap<String, String>()
            var cur: String? = null
            for (line in dump.lineSequence()) {
                if (line.startsWith("==") && line.endsWith("==")) {
                    cur = line.removePrefix("==").removeSuffix("==")
                    continue
                }
                if (cur != null && line.isNotBlank()) byField.putIfAbsent(cur, line.trim())
            }
            fun v(f: String): String? = byField[f]
            fun l(f: String): Long? = v(f)?.toLongOrNull()
            // 所有真实循环来源都收集：power_supply 节点 + 小米电量计 fg_master 节点
            // （实测 battery/cycle_count=5，而 fg_master/qmax_cyclecount=35，分别代表不同底层统计）
            for ((key, raw) in byField) {
                val isCycleNode = key.endsWith("/cycle_count") ||
                    key.endsWith("/cycle_count_learned") ||
                    key == "fg_master/cyclecount" ||
                    key == "fg_master/qmax_cyclecount"
                if (isCycleNode) {
                    raw.toLongOrNull()?.takeIf { it > 0L }?.let { cycleNodeValues[key] = it }
                }
            }
            if (learnedCapacity == null) {
                learnedCapacity = (l("battery/charge_full") ?: l("BAT0/charge_full") ?: l("BAT1/charge_full"))?.div(1000)
            }
            if (estimatedCapacity == null) {
                val nodeDesign = (l("battery/charge_full_design") ?: l("BAT0/charge_full_design")
                    ?: l("BAT1/charge_full_design"))?.div(1000)
                if (nodeDesign != null) {
                    designFromNode = nodeDesign
                    estimatedCapacity = nodeDesign
                }
            } else {
                // 系统侧已有估算值时，仍单独记录出厂节点值，供 UI 双值并列
                designFromNode = (l("battery/charge_full_design") ?: l("BAT0/charge_full_design")
                    ?: l("BAT1/charge_full_design"))?.div(1000)
            }
            if (tempC == null) tempC = (l("battery/temp") ?: l("BAT0/temp") ?: l("BAT1/temp"))?.let { it / 10.0 }
            if (voltageV == null) {
                voltageV = (l("battery/voltage_now") ?: l("BAT0/voltage_now") ?: l("BAT1/voltage_now"))?.let {
                    kotlin.math.round(it / 1_000_000.0 * 100.0) / 100.0
                }
            }
        }
        // 只要读到任意一个真实字段就返回（不再因 sysfs 不可读整体判 null）
        if (healthText == null && tempC == null && voltageV == null &&
            estimatedCapacity == null && learnedCapacity == null && technology == null &&
            cycleNodeValues.isEmpty() && cycleFromApi == null
        ) return@withContext null
        // 循环次数与设计容量：只认真实来源并记录来源说明，读不到就是 null（UI 写「系统未提供」），不估算
        // 循环次数：只认真实来源，不估算；同一电池可能有多个节点，按“实际循环计数”优先级取主值：
        // 电量计 Qmax 循环计数（如 qmax_cyclecount）优先，其次 learned 字段、电量计节点、系统电池属性，
        // 最后才是通用 power_supply cycle_count（部分机型该节点只是部分循环/出厂计数）。
        val cycleCandidates = ArrayList<Triple<Int, Long, String>>()
        for ((key, value) in cycleNodeValues) {
            val priority = when {
                key.endsWith("qmax_cyclecount") -> 0
                key.contains("learned", ignoreCase = true) -> 1
                key.startsWith("fg_master/") -> 2
                else -> 4
            }
            val label = if (key.startsWith("fg_master/")) "电量计节点 $key" else "电池节点 $key"
            cycleCandidates += Triple(priority, value, label)
        }
        cycleFromApi?.let { v ->
            cycleCandidates += Triple(3, v, "系统电池属性 BATTERY_PROPERTY_CYCLE_COUNT")
        }
        val orderedCycles = cycleCandidates.sortedWith(compareBy({ it.first }, { it.second }))
        val cycleMain = orderedCycles.firstOrNull()?.second
        val cycleSource = orderedCycles.firstOrNull()?.third
        val cycleAltPair = orderedCycles.firstOrNull { it.second != cycleMain }
        val cycleAlt = cycleAltPair?.second
        val cycleAltSource = cycleAltPair?.third
        val designMain = designFromNode ?: designFromStats
        val designAlt = listOfNotNull(designFromNode, designFromStats).distinct()
            .takeIf { it.size > 1 }?.firstOrNull { it != designMain }
        BatteryHealth(
            cycleCount = cycleMain,
            chargeFullMah = learnedCapacity,
            chargeFullDesignMah = designMain,
            healthText = healthText,
            tempC = tempC,
            voltageV = voltageV,
            chargeCounterMah = chargeCounterMah,
            technology = technology,
            cycleCountAlt = cycleAlt,
            cycleCountAltSource = cycleAltSource,
            chargeFullDesignAltMah = designAlt,
            cycleCountSource = cycleSource,
        )
    }
    // ==================== v2.3.0 应用分类 / 数据管理 / 安装时间线 / 待机监测 ====================
    private suspend fun ensureCategoriesSeeded() {
        if (dao.allAppCategories().isEmpty()) {
            val now = System.currentTimeMillis()
            dao.upsertAppCategories(
                com.usageguard.data.category.AppCategoryCatalog.presets.map {
                    com.usageguard.data.db.AppCategoryEntity(
                        id = it.id, name = it.nameZh, color = it.color,
                        isPreset = true, sortOrder = it.id, createdAt = now,
                    )
                }
            )
        }
    }
    private fun categoryEntityToModel(e: com.usageguard.data.db.AppCategoryEntity) =
        AppCategory(e.id, e.name, e.color, e.isPreset, e.sortOrder)
    private fun pkgLabelForCategory(pkg: String): String =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("")
    @Volatile private var manualSamplesCache: List<com.usageguard.data.category.ManualCategorySample>? = null
    private suspend fun manualCategorySamples(): List<com.usageguard.data.category.ManualCategorySample> {
        manualSamplesCache?.let { return it }
        val list = dao.allCategoryAssignments()
            .filter { it.source == "USER" && it.categoryId != com.usageguard.data.category.CategoryIds.UNCLASSIFIED }
            .map {
                com.usageguard.data.category.ManualCategorySample(
                    pkg = it.pkg,
                    label = pkgLabelForCategory(it.pkg),
                    categoryId = it.categoryId,
                )
            }
        manualSamplesCache = list
        return list
    }
    private fun autoPrefs(): android.content.SharedPreferences =
        appContext.getSharedPreferences("online_classify_auto", Context.MODE_PRIVATE)

    /** 规则升级：仅把系统组件/系统模块的自动归类改为“系统”，用户手动分类与既有其他分类保持不变。 */
    private suspend fun migrateCategoryRulesIfNeeded() {
        val p = autoPrefs()
        if (p.getInt("category_rules_version", 1) >= 3) return
        val all = dao.allCategoryAssignments()
        val now = System.currentTimeMillis()
        val snaps = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList()).associateBy { it.pkg }
        val updates = ArrayList<com.usageguard.data.db.AppCategoryAssignment>()
        for (a in all) {
            if (a.source == "USER") continue
            val src = snaps[a.pkg]?.source
            if ((src == com.usageguard.data.source.AppSource.SYSTEM_COMPONENT ||
                    src == com.usageguard.data.source.AppSource.SYSTEM_MODULE) &&
                a.categoryId != com.usageguard.data.category.CategoryIds.SYSTEM
            ) {
                updates += a.copy(
                    categoryId = com.usageguard.data.category.CategoryIds.SYSTEM,
                    source = "SYSTEM_AUTO",
                    updatedAt = now,
                )
            }
        }
        if (updates.isNotEmpty()) dao.upsertCategoryAssignments(updates)
        p.edit()
            .putInt("category_rules_version", 3)
            .remove("last_batch")
            .remove("last_summary")
            .apply()
    }
    /** 补全已安装 + 历史 + 用量记录出现过的应用的自动归类（不覆盖任何已有归属）。 */
    private suspend fun ensureAutoAssignments() {
        migrateCategoryRulesIfNeeded()
        val existing = dao.allCategoryAssignments().associateBy { it.pkg }.toMutableMap()
        val samples = manualCategorySamples()
        val snaps = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList())
        val installedSnaps = snaps.associateBy { it.pkg }
        val known = LinkedHashSet<String>()
        known += snaps.filter { it.installed }.map { it.pkg }
        known += dao.allInstallHistory().map { it.pkg }
        known += dao.allDailyUsage().map { it.pkg }
        val now = System.currentTimeMillis()
        val fresh = ArrayList<com.usageguard.data.db.AppCategoryAssignment>()
        for (pkg in known) {
            if (pkg in existing) continue
            if (!AppLabel.isPackageName(pkg)) continue
            val snap = installedSnaps[pkg]
            val isSys = snap?.system ?: isSystemPackage(pkg)
            val androidCat = runCatching { pm.getApplicationInfo(pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
            val (cid, src) = com.usageguard.data.category.AppCategoryCatalog.autoAssign(
                pkg, androidCat, isSys, pkgLabelForCategory(pkg), samples, snap?.source,
            )
            fresh += com.usageguard.data.db.AppCategoryAssignment(pkg, cid, src, now)
        }
        if (fresh.isNotEmpty()) dao.upsertCategoryAssignments(fresh)
    }
    override suspend fun appCategories(): List<AppCategory> = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        dao.allAppCategories().map { categoryEntityToModel(it) }
    }
    override suspend fun createAppCategory(name: String, color: Int): Int = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@withContext -1
        val all = dao.allAppCategories()
        if (all.any { it.name.equals(trimmed, ignoreCase = true) }) return@withContext -1
        val maxOrder = all.maxOfOrNull { it.sortOrder } ?: 0
        dao.upsertAppCategory(
            com.usageguard.data.db.AppCategoryEntity(
                name = trimmed, color = color, isPreset = false,
                sortOrder = maxOrder + 1, createdAt = System.currentTimeMillis(),
            )
        ).toInt()
    }
    override suspend fun updateAppCategory(id: Int, name: String?, color: Int?): Boolean = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        val cur = dao.appCategoryById(id) ?: return@withContext false
        if (id == com.usageguard.data.category.CategoryIds.UNCLASSIFIED) return@withContext false
        val newName = name?.trim()?.takeIf { it.isNotEmpty() } ?: cur.name
        if (name != null && newName != cur.name && dao.allAppCategories().any { it.id != id && it.name.equals(newName, ignoreCase = true) }) {
            return@withContext false
        }
        dao.upsertAppCategory(cur.copy(name = newName, color = color ?: cur.color))
        true
    }
    override suspend fun deleteAppCategory(id: Int): Boolean = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        val cur = dao.appCategoryById(id) ?: return@withContext false
        if (cur.isPreset) return@withContext false
        val fallback = com.usageguard.data.category.CategoryIds.UNCLASSIFIED
        val affected = dao.allCategoryAssignments().filter { it.categoryId == id }
        val now = System.currentTimeMillis()
        // 自定义分类删除后，其下应用回到自动归类（不强制留在未分类，允许后续自动匹配）
        manualSamplesCache = null
        val samples = manualCategorySamples().filter { it.categoryId != id }
        val snapsForDelete = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList()).associateBy { it.pkg }
        for (a in affected) {
            val snap = snapsForDelete[a.pkg]
            val isSys = snap?.system ?: isSystemPackage(a.pkg)
            val androidCat = runCatching { pm.getApplicationInfo(a.pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
            val (cid, src) = com.usageguard.data.category.AppCategoryCatalog.autoAssign(
                a.pkg, androidCat, isSys, pkgLabelForCategory(a.pkg), samples, snap?.source,
            )
            dao.upsertCategoryAssignment(a.copy(categoryId = if (cid == id) fallback else cid, source = src, updatedAt = now))
        }
        dao.deleteCustomCategory(id)
        true
    }
    private fun rangeDates(range: Range, now: Instant): Pair<String, String> {
        val from = when (range) {
            Range.ALL -> "1970-01-01"
            else -> Instant.ofEpochMilli(range.start(now, zone).toEpochMilli()).atZone(zone).toLocalDate().format(fmt)
        }
        val to = now.atZone(zone).toLocalDate().format(fmt)
        return from to to
    }
    private suspend fun buildCategoryStats(
        range: Range, includeSystem: Boolean, now: Instant,
    ): Triple<List<CategoryStat>, Long, String?> = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        ensureAutoAssignments()
        val cats = dao.allAppCategories().map { categoryEntityToModel(it) }
        val assignments = dao.allCategoryAssignments().associate { it.pkg to it.categoryId }
        val (fromDate, toDate) = rangeDates(range, now)
        val rows = dao.dailyUsageBetween(fromDate, toDate)
        val snaps = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList())
        val installedSnaps = snaps.filter { it.installed }.associateBy { it.pkg }
        val systemCache = HashMap<String, Boolean>()
        fun isSystem(pkg: String): Boolean = systemCache.getOrPut(pkg) {
            installedSnaps[pkg]?.system ?: run {
                val bi = com.usageguard.data.category.AppCategoryCatalog.builtinSuggestion(pkg)
                bi == com.usageguard.data.category.CategoryIds.SYSTEM || isSystemPackage(pkg)
            }
        }
        val advancedOn = advanced()
        val trafficByPkg: Map<String, Long>? = if (advancedOn) {
            runCatching { networkTraffic(range, now).rows.associate { it.pkg to (it.rxBytes + it.txBytes) } }.getOrNull()
        } else null
        val notifByPkg: Map<String, Int>? = if (advancedOn) {
            runCatching { dao.notificationCountsBetween(fromDate, toDate).groupBy { it.pkg }.mapValues { e -> e.value.sumOf { it.count } } }.getOrNull()
        } else null
        val batteryByPkg: Map<String, Double>? = if (advancedOn) {
            runCatching {
                dao.appBatterySnapshotsBetween(fromDate, toDate)
                    .filter { it.totalMah != null }
                    .groupBy { it.pkg }
                    .mapValues { e -> e.value.sumOf { it.totalMah ?: 0L }.toDouble() }
                    .filterValues { it > 0.0 }
            }.getOrNull()
        } else null
        data class Acc(
            var fg: Long = 0, var launches: Int = 0, val days: MutableSet<String> = mutableSetOf(),
            var bgMs: Long = 0, var hasBgMs: Boolean = false, var bgCalls: Int = 0,
            var lastUsed: Long = 0,
        )
        val byPkg = HashMap<String, Acc>()
        for (r in rows) {
            if (r.foregroundMs <= 0 && r.launches <= 0 && (r.bgMs ?: 0L) <= 0 && r.bgCalls <= 0) continue
            if (!includeSystem && (isSystem(r.pkg) || assignments[r.pkg] == com.usageguard.data.category.CategoryIds.SYSTEM)) continue
            val a = byPkg.getOrPut(r.pkg) { Acc() }
            a.fg += r.foregroundMs
            a.launches += r.launches
            if (r.foregroundMs > 0 || r.launches > 0) a.days += r.date
            r.bgMs?.let { a.bgMs += it; a.hasBgMs = true }
            a.bgCalls += r.bgCalls
        }
        val totalAll = byPkg.values.sumOf { it.fg }
        val grouped = byPkg.entries.groupBy { assignments[it.key] ?: com.usageguard.data.category.CategoryIds.UNCLASSIFIED }
        val unAvail: String? = when {
            !advancedOn -> "开启高级采集后可查看后台时长、流量、电量与通知次数"
            else -> null
        }
        val stats = cats.map { cat ->
            val entries = grouped[cat.id].orEmpty()
            val catTotal = entries.sumOf { it.value.fg }
            val appStats = entries.map { (pkg, a) ->
                val inst = installedSnaps[pkg]
                CategoryAppStat(
                    pkg = pkg,
                    label = labelOf(pkg),
                    usageMs = a.fg,
                    launches = a.launches,
                    usedDays = a.days.size,
                    bgMs = if (advancedOn && a.hasBgMs) a.bgMs else if (advancedOn) 0L else null,
                    bgCalls = if (advancedOn) a.bgCalls else null,
                    trafficBytes = trafficByPkg?.get(pkg),
                    mah = batteryByPkg?.get(pkg),
                    notifCount = notifByPkg?.get(pkg) ?: if (advancedOn) 0 else null,
                    isSystem = isSystem(pkg),
                    installed = installedSnaps.containsKey(pkg),
                    lastUsedAt = a.lastUsed,
                    installer = inst?.installer,
                )
            }.sortedByDescending { it.usageMs }
            CategoryStat(
                category = cat,
                totalMs = catTotal,
                appCount = appStats.size,
                percent = if (totalAll > 0) catTotal.toFloat() / totalAll else 0f,
                apps = appStats,
            )
        }.filter { includeSystem || it.category.id != com.usageguard.data.category.CategoryIds.SYSTEM }
            .sortedWith(compareByDescending<CategoryStat> { it.category.id == com.usageguard.data.category.CategoryIds.UNCLASSIFIED }
            .thenByDescending { it.totalMs })
        Triple(stats, totalAll, unAvail)
    }
    override suspend fun categoryStats(range: Range, includeSystem: Boolean, now: Instant): CategoryStatsResult {
        val (stats, total, unAvail) = buildCategoryStats(range, includeSystem, now)
        return CategoryStatsResult(range, includeSystem, total, stats, advanced(), unAvail)
    }
    override suspend fun categoryApps(categoryId: Int, range: Range, includeSystem: Boolean, now: Instant): List<CategoryAppStat> {
        val (stats, _, _) = buildCategoryStats(range, includeSystem, now)
        return stats.firstOrNull { it.category.id == categoryId }?.apps ?: emptyList()
    }
    override suspend fun categoryPkgs(categoryId: Int): Set<String> = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        ensureAutoAssignments()
        dao.allCategoryAssignments().filter { it.categoryId == categoryId }.map { it.pkg }.toSet()
    }
    override suspend fun categoryOfApp(pkg: String): Int? = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        dao.categoryAssignmentOf(pkg)?.categoryId ?: run {
            val snap = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList()).firstOrNull { it.pkg == pkg }
            val isSys = snap?.system ?: isSystemPackage(pkg)
            val androidCat = runCatching { pm.getApplicationInfo(pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
            val (cid, src) = com.usageguard.data.category.AppCategoryCatalog.autoAssign(
                pkg, androidCat, isSys, pkgLabelForCategory(pkg), manualCategorySamples(), snap?.source,
            )
            dao.upsertCategoryAssignment(
                com.usageguard.data.db.AppCategoryAssignment(pkg, cid, src, System.currentTimeMillis())
            )
            cid
        }
    }
    override suspend fun pendingNewInstallApps(): List<String> = withContext(Dispatchers.IO) {
        val prompt = com.usageguard.data.category.NewInstallCategoryPrompt
        val prefs = appContext.getSharedPreferences(
            prompt.PREFS_NAME, Context.MODE_PRIVATE
        )
        val key = prompt.KEY_PKGS
        val stored = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
        if (stored.isEmpty()) {
            return@withContext emptyList()
        }
        val kept = stored.filter { pkg ->
            val installed = runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
            val cid = dao.categoryAssignmentOf(pkg)?.categoryId
                ?: com.usageguard.data.category.CategoryIds.UNCLASSIFIED
            installed && cid == com.usageguard.data.category.CategoryIds.UNCLASSIFIED
        }.sorted()
        if (kept.toSet() != stored) {
            prefs.edit().putStringSet(key, kept.toSet()).apply()
        }
        kept
    }
    override suspend fun dismissNewInstallApps() = withContext(Dispatchers.IO) {
        com.usageguard.data.category.NewInstallCategoryPrompt.clear(appContext)
        Unit
    }
    override suspend fun categoryAssignmentMap(): Map<String, Int> = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        ensureAutoAssignments()
        dao.allCategoryAssignments().associate { it.pkg to it.categoryId }
    }
    override suspend fun assignAppCategory(pkg: String, categoryId: Int): Boolean = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        if (dao.appCategoryById(categoryId) == null) return@withContext false
        manualSamplesCache = null
        dao.upsertCategoryAssignment(
            com.usageguard.data.db.AppCategoryAssignment(pkg, categoryId, "USER", System.currentTimeMillis())
        )
        true
    }
    override suspend fun autoAssignApp(pkg: String): Int? = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        val snap = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList()).firstOrNull { it.pkg == pkg }
        val isSys = snap?.system ?: isSystemPackage(pkg)
        val androidCat = runCatching { pm.getApplicationInfo(pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
        val (cid, src) = com.usageguard.data.category.AppCategoryCatalog.autoAssign(
            pkg, androidCat, isSys, pkgLabelForCategory(pkg), manualCategorySamples(), snap?.source,
        )
        if (cid == com.usageguard.data.category.CategoryIds.UNCLASSIFIED) return@withContext cid
        manualSamplesCache = null
        dao.upsertCategoryAssignment(
            com.usageguard.data.db.AppCategoryAssignment(pkg, cid, src, System.currentTimeMillis())
        )
        cid
    }
    override suspend fun categoryIncludeSystem(): Boolean = withContext(Dispatchers.IO) {
        appContext.getSharedPreferences("usageguard_ui_prefs", Context.MODE_PRIVATE)
            .getBoolean("category_include_system", false)
    }
    override suspend fun setCategoryIncludeSystem(value: Boolean) = withContext(Dispatchers.IO) {
        appContext.getSharedPreferences("usageguard_ui_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("category_include_system", value).apply()
        Unit
    }
    override suspend fun assignAppsCategory(pkgs: List<String>, categoryId: Int): Int = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        if (dao.appCategoryById(categoryId) == null) return@withContext 0
        manualSamplesCache = null
        val now = System.currentTimeMillis()
        dao.upsertCategoryAssignments(pkgs.distinct().map {
            com.usageguard.data.db.AppCategoryAssignment(it, categoryId, "USER", now)
        })
        pkgs.distinct().size
    }
    override suspend fun categoryManagementRows(): List<Pair<AppCategory, Int>> = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        ensureAutoAssignments()
        val installed = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList())
            .filter { it.installed }.map { it.pkg }.toSet()
        val counts = dao.allCategoryAssignments()
            .filter { it.pkg in installed }
            .groupingBy { it.categoryId }.eachCount()
        dao.allAppCategories().map { categoryEntityToModel(it) to (counts[it.id] ?: 0) }
    }
    override suspend fun allAppsForCategoryPicker(includeSystem: Boolean): List<AppRow> {
        return allApps(Range.ALL).filter { includeSystem || !it.isSystem }
    }
    override suspend fun installEvents(limit: Int): List<InstallEventRow> = withContext(Dispatchers.IO) {
        dao.recentInstallEvents(limit).map {
            InstallEventRow(it.pkg, it.label, it.type, it.ts, it.source, it.versionName)
        }
    }
    override suspend fun appInstallEvents(pkg: String, limit: Int): List<InstallEventRow> = withContext(Dispatchers.IO) {
        dao.installEventsOf(pkg, limit).map {
            InstallEventRow(it.pkg, it.label, it.type, it.ts, it.source, it.versionName)
        }
    }
    override suspend fun categoryChart(categoryId: Int, range: Range, includeSystem: Boolean, now: Instant): CategoryChartData =
        withContext(Dispatchers.IO) {
            ensureCategoriesSeeded()
            ensureAutoAssignments()
            val pkgs = dao.allCategoryAssignments().filter { it.categoryId == categoryId }.map { it.pkg }.toSet()
            if (pkgs.isEmpty()) return@withContext CategoryChartData(emptyList(), emptyList(), range == Range.TODAY)
            val assignments = dao.allCategoryAssignments().associate { it.pkg to it.categoryId }
            val today = now.atZone(zone).toLocalDate()
            val snaps = runCatching { systemQuery.snapshots() }.getOrDefault(emptyList()).associateBy { it.pkg }
            val filteredPkgs = pkgs.filter { p ->
                includeSystem || !(assignments[p] == com.usageguard.data.category.CategoryIds.SYSTEM || snaps[p]?.system ?: (com.usageguard.data.category.AppCategoryCatalog.builtinSuggestion(p) == com.usageguard.data.category.CategoryIds.SYSTEM || isSystemPackage(p)))
            }.toSet()
            suspend fun sumBetween(from: LocalDate, to: LocalDate): Long =
                dao.dailyUsageBetween(from.format(fmt), to.format(fmt))
                    .filter { it.pkg in filteredPkgs }.sumOf { it.foregroundMs }
            when (range) {
                Range.TODAY -> {
                    val fromMs = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val toMs = now.toEpochMilli()
                    val events = UsageSessionReader.readEvents(appContext, fromMs, toMs)
                    val minutes = foregroundMinutesByHour(foregroundSessions(events, toMs), today) { it in filteredPkgs }
                    val cur = sumBetween(today, today)
                    val prev = sumBetween(today.minusDays(1), today.minusDays(1))
                    CategoryChartData(
                        labels = (0..23).map { String.format("%02d:00", it) },
                        valuesMinutes = minutes,
                        isHourly = true,
                        previousTotalMs = prev,
                        currentTotalMs = cur,
                    )
                }
                Range.WEEK -> {
                    val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
                    val daily = dao.dailyUsageBetween(monday.format(fmt), monday.plusDays(6).format(fmt))
                        .filter { it.pkg in filteredPkgs }.groupBy { it.date }.mapValues { it.value.sumOf { r -> r.foregroundMs } }
                    val dayLabels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
                    val values = (0..6).map { i ->
                        ((daily[monday.plusDays(i.toLong()).format(fmt)] ?: 0L) / 60_000L).toInt()
                    }
                    val prevStart = monday.minusDays(7)
                    val prev = dao.dailyUsageBetween(prevStart.format(fmt), prevStart.plusDays(6).format(fmt))
                        .filter { it.pkg in filteredPkgs }.sumOf { it.foregroundMs }
                    CategoryChartData(
                        labels = dayLabels, valuesMinutes = values, isHourly = false,
                        previousTotalMs = prev, currentTotalMs = sumBetween(monday, today),
                    )
                }
                Range.MONTH -> {
                    val first = today.withDayOfMonth(1)
                    val days = today.lengthOfMonth()
                    val daily = dao.dailyUsageBetween(first.format(fmt), first.plusDays((days - 1).toLong()).format(fmt))
                        .filter { it.pkg in filteredPkgs }.groupBy { it.date }.mapValues { it.value.sumOf { r -> r.foregroundMs } }
                    val values = (1..days).map { d ->
                        ((daily[first.plusDays((d - 1).toLong()).format(fmt)] ?: 0L) / 60_000L).toInt()
                    }
                    val prevFirst = first.minusMonths(1)
                    val prevDays = prevFirst.lengthOfMonth()
                    val prev = dao.dailyUsageBetween(prevFirst.format(fmt), prevFirst.plusDays((prevDays - 1).toLong()).format(fmt))
                        .filter { it.pkg in filteredPkgs }.sumOf { it.foregroundMs }
                    CategoryChartData(
                        labels = (1..days).map { it.toString() }, valuesMinutes = values, isHourly = false,
                        previousTotalMs = prev, currentTotalMs = sumBetween(first, today),
                    )
                }
                else -> {
                    val rows = dao.allDailyUsage().filter { it.pkg in filteredPkgs }
                    val byWeek = rows.groupBy {
                        LocalDate.parse(it.date).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
                    }.toSortedMap()
                    val weeks = byWeek.entries.toList().takeLast(12)
                    CategoryChartData(
                        labels = weeks.map { it.key.format(DateTimeFormatter.ofPattern("MM-dd")) },
                        valuesMinutes = weeks.map { (it.value.sumOf { r -> r.foregroundMs } / 60_000L).toInt() },
                        isHourly = false, previousTotalMs = null,
                        currentTotalMs = rows.sumOf { it.foregroundMs },
                    )
                }
            }
        }
    override suspend fun storageBreakdown(): StorageBreakdown = withContext(Dispatchers.IO) {
        ensureCategoriesSeeded()
        val dbFile = appContext.getDatabasePath("usage_guard.db")
        fun len(f: File?): Long = if (f != null && f.exists()) f.length() else 0L
        val dbBytes = len(dbFile)
        val walBytes = len(File(dbFile.path + "-wal"))
        val shmBytes = len(File(dbFile.path + "-shm"))
        fun dirSize(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        val backupBytes = dirSize(backupRoot())
        val exportBytes = exportFiles().sumOf { it.second }
        // 自有存储只统计 com.usageguard 自身，与系统 App 信息页同口径（应用大小 + 用户数据 + 缓存）
        val ownSizes = runCatching {
            val stats = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as? android.app.usage.StorageStatsManager
            val ai = appContext.packageManager.getApplicationInfo(appContext.packageName, 0)
            val um = android.os.UserHandle.getUserHandleForUid(android.os.Process.myUid())
            val st = stats?.queryStatsForPackage(ai.storageUuid, appContext.packageName, um)
            Triple(st?.appBytes ?: 0L, st?.dataBytes ?: 0L, st?.cacheBytes ?: 0L)
        }.getOrElse { Triple(0L, 0L, 0L) }
        val tableNames = listOf(
            "permission_event", "net_event", "abnormal_event", "risk_snapshot", "app_daily_usage",
            "daily_counter", "battery_snapshot", "app_battery_snapshot", "notification_daily",
            "app_install_history", "install_event", "standby_record", "app_category", "app_category_assignment",
        )
        val counts = runCatching {
            mapOf(
                "permission_event" to dao.permissionEventCount(),
                "net_event" to dao.netEventCount(),
                "abnormal_event" to dao.abnormalEventCount(),
                "app_daily_usage" to dao.dailyUsageCount(),
                "daily_counter" to dao.dailyCounterCount(),
                "battery_snapshot" to dao.batterySnapshotTotal(),
                "app_battery_snapshot" to dao.appBatterySnapshotCount(),
                "notification_daily" to dao.notificationDailyCount(),
                "app_install_history" to dao.installHistoryCount(),
                "install_event" to dao.installEventCount(),
            )
        }.getOrDefault(emptyMap())
        val tables = tableNames.map { name ->
            val rows = counts[name] ?: runCatching {
                val db = database.openHelper.readableDatabase
                db.query("SELECT COUNT(*) FROM `$name`").use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
            }.getOrDefault(0L)
            val bytes = runCatching {
                val db = database.openHelper.readableDatabase
                db.query("SELECT COALESCE(SUM(pgsize),0) FROM dbstat WHERE name = ?", arrayOf(name)).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrDefault(0L)
            TableStorageRow(name, rows, bytes)
        }
        val total = ownSizes.first + ownSizes.second + ownSizes.third
        StorageBreakdown(dbBytes, walBytes, shmBytes, backupBytes, exportBytes,
            ownSizes.first, ownSizes.third, ownSizes.second, total, tables)
    }
    override suspend fun compressDatabase(): Long = withContext(Dispatchers.IO) {
        runCatching {
            val db = database.openHelper.writableDatabase
            db.execSQL("VACUUM")
            val dbFile = appContext.getDatabasePath("usage_guard.db")
            lenOf(dbFile)
        }.getOrDefault(0L)
    }
    private fun lenOf(f: File?): Long = if (f != null && f.exists()) f.length() else 0L
    /** 用量管家导出到公共下载目录（API29+ MediaStore）或旧版应用外部目录的文件列表：Uri + 大小。 */
    private fun exportFiles(): List<Pair<Any, Long>> {
        val out = ArrayList<Pair<Any, Long>>()
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val uri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val cols = arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.SIZE, android.provider.MediaStore.MediaColumns.DISPLAY_NAME)
                val sel = "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
                val args = arrayOf("用量管家%", "usageguard%")
                appContext.contentResolver.query(uri, cols, sel, args, null)?.use { c ->
                    val idIdx = c.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID)
                    val sizeIdx = c.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.SIZE)
                    while (c.moveToNext()) {
                        val id = c.getLong(idIdx)
                        out += android.content.ContentUris.withAppendedId(uri, id) to c.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        } else {
            val dir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
            dir?.listFiles()?.filter {
                it.isFile && (it.name.startsWith("用量管家") || it.name.startsWith("usageguard", true) ||
                    it.name.startsWith("使用记录", true) || it.name.startsWith("permission", true) || it.name.startsWith("network", true))
            }?.forEach { out += it to it.length() }
        }
        return out
    }
    override suspend fun cleanupStorage(compressDb: Boolean, clearExports: Boolean, clearBackups: Boolean, clearCache: Boolean): StorageCleanupResult =
        withContext(Dispatchers.IO) {
            val before = runCatching { storageBreakdown().totalBytes }.getOrDefault(0L)
            if (compressDb) runCatching {
                val db = database.openHelper.writableDatabase
                db.execSQL("VACUUM")
            }
            if (clearExports) runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    exportFiles().forEach { (uri, _) ->
                        runCatching { appContext.contentResolver.delete(uri as android.net.Uri, null, null) }
                    }
                } else {
                    exportFiles().forEach { (f, _) -> runCatching { (f as File).delete() } }
                }
            }
            if (clearBackups) runCatching {
                backupRoot()?.listFiles()?.forEach { it.deleteRecursively() }
            }
            if (clearCache) runCatching {
                appContext.cacheDir?.listFiles()?.forEach { it.deleteRecursively() }
            }
            val after = runCatching { storageBreakdown().totalBytes }.getOrDefault(0L)
            StorageCleanupResult((before - after).coerceAtLeast(0L), after)
        }
    override suspend fun appStorageRow(pkg: String): AppStorageRow? = withContext(Dispatchers.IO) {
        runCatching {
            val stats = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as? android.app.usage.StorageStatsManager
            val pm = appContext.packageManager
            val um = android.os.UserHandle.getUserHandleForUid(android.os.Process.myUid())
            val ai = pm.getApplicationInfo(pkg, 0)
            val st = stats?.queryStatsForPackage(ai.storageUuid, ai.packageName, um) ?: return@runCatching null
            val last = runCatching {
                val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
                usm?.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, System.currentTimeMillis() - 30L * 86_400_000L, System.currentTimeMillis())
                    .orEmpty().firstOrNull { it.packageName == pkg }?.lastTimeUsed?.takeIf { it > 0L }
            }.getOrNull()
            AppStorageRow(
                pkg = ai.packageName, label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName),
                apkBytes = st.appBytes, dataBytes = st.dataBytes, cacheBytes = st.cacheBytes,
                totalBytes = st.appBytes + st.dataBytes + st.cacheBytes,
                isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, lastUsedAt = last,
            )
        }.getOrNull()
    }
    override suspend fun appStorageRows(): List<AppStorageRow> = withContext(Dispatchers.IO) {
        runCatching {
            val stats = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as? android.app.usage.StorageStatsManager
            val pm = appContext.packageManager
            val um = android.os.UserHandle.getUserHandleForUid(android.os.Process.myUid())
            val usageStats = runCatching {
                val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
                usm?.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, System.currentTimeMillis() - 30L * 86_400_000L, System.currentTimeMillis())
                    .orEmpty().associateBy { it.packageName }
            }.getOrDefault(emptyMap())
            @Suppress("DEPRECATION")
            val list = pm.getInstalledApplications(0)
            list.mapNotNull { ai ->
                val st = stats?.let { s -> runCatching { s.queryStatsForPackage(ai.storageUuid, ai.packageName, um) }.getOrNull() } ?: return@mapNotNull null
                val sys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val last = usageStats[ai.packageName]?.lastTimeUsed?.takeIf { it > 0L }
                AppStorageRow(
                    pkg = ai.packageName, label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName),
                    apkBytes = st.appBytes, dataBytes = st.dataBytes, cacheBytes = st.cacheBytes,
                    totalBytes = st.appBytes + st.dataBytes + st.cacheBytes, isSystem = sys, lastUsedAt = last,
                )
            }.sortedByDescending { it.totalBytes }
        }.getOrDefault(emptyList())
    }
    // ---- 待机耗电监测 ----
    private fun currentBatteryLevel(): Int? = runCatching {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
    }.getOrNull()
    override suspend fun startStandbyMonitor(auto: Boolean): Long = withContext(Dispatchers.IO) {
        val open = dao.latestOpenStandbyRecord()
        if (open != null) return@withContext open.id
        val id = dao.insertStandbyRecord(
            com.usageguard.data.db.StandbyRecordEntity(
                startAt = System.currentTimeMillis(), endAt = null,
                startLevel = currentBatteryLevel(), endLevel = null, auto = auto,
            )
        )
        // 开始时抓一次逐 UID mAh 快照（仅 root / 通道可用时），结束时做差得到区间应用耗电
        runCatching { PowerDumpReader.rawByUid() }
            .getOrNull()?.takeIf { it.isNotEmpty() }
            ?.let { dao.updateStandbyStartSnapshot(id, uidSnapshotJson(it)) }
        id
    }
    override suspend fun stopStandbyMonitor(): Boolean = withContext(Dispatchers.IO) {
        val open = dao.latestOpenStandbyRecord() ?: return@withContext false
        // 结束快照与结束时间在同一事务语义内落库：先取快照，再关闭记录
        val json = runCatching { PowerDumpReader.rawByUid() }
            .getOrNull()?.takeIf { it.isNotEmpty() }
            ?.let { uidSnapshotJson(it) }
        dao.closeStandbyRecordWithSnapshot(open.id, System.currentTimeMillis(), currentBatteryLevel(), json)
        true
    }
    /** 逐 UID mAh 映射转 JSON（保留 2 位小数，uid 作为键）。 */
    private fun uidSnapshotJson(map: Map<String, Double>): String = org.json.JSONObject().apply {
        map.forEach { (k, v) -> runCatching { put(k, kotlin.math.round(v * 100.0) / 100.0) } }
    }.toString()
    /** JSON → uid→mAh；空或解析失败返回 null（不编造 0 值）。 */
    private fun parseUidSnapshot(json: String?): Map<Int, Double>? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = org.json.JSONObject(json)
            val out = HashMap<Int, Double>()
            o.keys().forEach { k -> k.toIntOrNull()?.let { uid -> out[uid] = o.optDouble(k, 0.0) } }
            out
        }.getOrNull()
    }
    /** rawByUid 的字符串键映射转成 uid 整型键（实时兜底用）。 */
    private fun uidMapToInt(map: Map<String, Double>): Map<Int, Double> =
        map.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap()
    override suspend fun standbySummary(): StandbySummary = withContext(Dispatchers.IO) {
        val open = dao.latestOpenStandbyRecord()
        fun rowOf(it: com.usageguard.data.db.StandbyRecordEntity) = StandbyRecordRow(
            it.id, it.startAt, it.endAt, it.startLevel, it.endLevel, it.auto, it.startSnapshot, it.endSnapshot,
        )
        // 历史记录只保留满 10 分钟的：太短的待机没有参考价值，且容易把亮屏切换误当一次待机
        val list = dao.recentStandbyRecords(100).map { rowOf(it) }.filter { it.lastingEnough }
        StandbySummary(list, open?.let { rowOf(it) })
    }
    override suspend fun deleteStandbyRecord(id: Long): Boolean = withContext(Dispatchers.IO) {
        val open = dao.latestOpenStandbyRecord()
        if (open?.id == id) return@withContext false
        dao.deleteStandbyRecord(id)
        true
    }
    override suspend fun standbyAppDetails(startAt: Long, endAt: Long): List<StandbyAppRow> = withContext(Dispatchers.IO) {
        if (endAt <= startAt) return@withContext emptyList()
        runCatching {
            val span = endAt - startAt
            val pm = appContext.packageManager
            // 1) 系统使用事件：该时段出现过任何事件的包都算「有活动」，不设秒数门槛，系统应用一并列出
            val fgStart = HashMap<String, Long>()
            val fgTotal = HashMap<String, Long>()
            val seen = LinkedHashSet<String>()
            runCatching {
                val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
                val events = usm?.queryEvents(startAt, endAt) ?: return@runCatching
                val ev = android.app.usage.UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev)
                    val pkg = ev.packageName ?: continue
                    seen.add(pkg)
                    when (ev.eventType) {
                        android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED -> {
                            if (!fgStart.containsKey(pkg)) fgStart[pkg] = ev.timeStamp
                        }
                        android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED,
                        android.app.usage.UsageEvents.Event.ACTIVITY_STOPPED -> {
                            val s = fgStart.remove(pkg)
                            if (s != null) fgTotal[pkg] = (fgTotal[pkg] ?: 0L) + (ev.timeStamp - s).coerceAtLeast(0L)
                        }
                    }
                }
            }
            // 2) 起止逐 UID 快照做差；记录仍在进行（无结束快照）时用当前系统统计实时兜底
            val rec = dao.standbyRecordAt(startAt)
            val startMap = parseUidSnapshot(rec?.startSnapshot)
            val endMap = parseUidSnapshot(rec?.endSnapshot)
                ?: uidMapToInt(runCatching { PowerDumpReader.rawByUid() }.getOrDefault(emptyMap()))
            val uidDiff = HashMap<Int, Double>()
            if (startMap != null && endMap.isNotEmpty()) {
                endMap.forEach { (uid, v) ->
                    val diff = v - (startMap[uid] ?: 0.0)
                    if (diff > 0.0) uidDiff[uid] = diff
                }
            }
            val totalDiff = uidDiff.values.sum()
            // 3) 快照里有、事件里没有的 UID（全程后台的常驻服务与系统进程）也补进来
            uidDiff.keys.forEach { uid ->
                runCatching { pm.getPackagesForUid(uid) }.getOrNull()?.forEach { seen.add(it) }
            }
            val rows = seen.map { pkg ->
                val fg = (fgTotal[pkg] ?: 0L) + (fgStart[pkg]?.let { (endAt - it).coerceAtLeast(0L) } ?: 0L)
                val bg = (span - fg).coerceAtLeast(0L)
                val uid = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull()
                val diff = uid?.let { uidDiff[it] }
                val mah = diff?.takeIf { it >= 0.5 }?.let { kotlin.math.round(it).toLong() }
                val pct = if (mah != null && diff != null && totalDiff > 0.0) {
                    kotlin.math.round(diff * 100.0 / totalDiff).toInt().coerceIn(1, 100)
                } else null
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(pkg)
                StandbyAppRow(pkg, label, bg, mah, pct)
            }
            rows.sortedWith(
                compareByDescending<StandbyAppRow> { it.powerMah ?: -1L }.thenByDescending { it.backgroundMs }
            )
        }.getOrDefault(emptyList())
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
