package com.usageguard.ui.screens
import com.usageguard.ui.common.InsetDivider

import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp

import com.usageguard.ui.common.appTextFieldColors
import android.Manifest
import android.content.Context
import com.usageguard.ui.common.rememberPersistentLazyListState
import com.usageguard.ui.common.rememberPersistentScrollState
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.usageguard.core.adb.AirModePairingManager.PairingState
import com.usageguard.core.adb.AirModePairingManager.PairingTrustState
import com.usageguard.core.adb.AirPairingFailure
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.usageguard.crash.CrashReporter
import com.usageguard.data.repo.BEHAVIOR_CATEGORIES
import com.usageguard.data.repo.AppCategory
import com.usageguard.data.category.AppCategoryCatalog
import com.usageguard.data.category.CategoryIds
import com.usageguard.data.repo.AppTrafficRow
import com.usageguard.data.repo.AppRow
import com.usageguard.data.repo.AppSort
import com.usageguard.data.repo.TrafficSummary
import com.usageguard.data.repo.trendForFilter
import com.usageguard.data.repo.ChargingStatus
import com.usageguard.data.repo.BatteryDayRow
import com.usageguard.data.repo.BatteryStateRow
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.HeatmapRow
import com.usageguard.data.repo.HomeOverview
import com.usageguard.data.repo.SyncInfo
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.behaviorCategory
import com.usageguard.data.repo.appSourceOf
import com.usageguard.data.source.AppSource
import com.usageguard.data.repo.AbnormalRow
import com.usageguard.data.repo.TopRow
import com.usageguard.domain.AbnormalType
import com.usageguard.domain.BatteryMath
import com.usageguard.domain.EventGroupRow
import com.usageguard.domain.RiskLevel
import com.usageguard.domain.TrendPoint
import com.usageguard.domain.eventKeyOf
import com.usageguard.domain.fmtHMS
import com.usageguard.domain.fmtEventTime
import com.usageguard.domain.hourBucketLabel
import com.usageguard.domain.mergeHomeRecent
import com.usageguard.domain.mergeEventGroups
import com.usageguard.monitor.MonitorManager
import com.usageguard.monitor.opShortLabel
import com.usageguard.ui.common.AppFilterChip
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppLabel
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.BgEventBadge
import com.usageguard.ui.common.fmtAxisMin
import com.usageguard.ui.common.CategoryIcon
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.EventCard
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.SectionTitle
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.SettingsSectionRow
import com.usageguard.ui.common.SwitchRow
import com.usageguard.ui.common.TimelineCurve
import com.usageguard.ui.common.TrendBars
import com.usageguard.ui.common.UsageBars
import com.usageguard.ui.common.UsageHeader
import com.usageguard.ui.common.UsageProgressBar
import com.usageguard.ui.common.niceTickMaxLong
import com.usageguard.ui.common.fmtDateTime
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.BgBadgeBg
import com.usageguard.ui.theme.BgBadgeFg
import com.usageguard.ui.theme.Card as CardColor
import com.usageguard.ui.theme.EventBgStrip
import com.usageguard.ui.theme.EventAbnormalStrip
import com.usageguard.ui.theme.EventFgStrip
import com.usageguard.ui.theme.EventNetStrip
import com.usageguard.ui.theme.FgBadgeBg
import com.usageguard.ui.theme.FgBadgeFg
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.HomeStatusRunningBg
import com.usageguard.ui.theme.HomeStatusRunningDot
import com.usageguard.ui.theme.HomeStatusRunningText
import com.usageguard.ui.theme.HomeStatusStoppedBg
import com.usageguard.ui.theme.HomeStatusStoppedDot
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.PrimaryDark
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.UpdateRed
import com.usageguard.ui.theme.ChargeColor
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

// ---------- 首页 ----------
/** 首页上次成功数据快照：返回首页先展示完整旧数据，转场结束后再后台刷新，避免首帧空白与查询抖动。 */
private data class HomeSnapshot(
    val range: Range,
    val home: HomeOverview? = null,
    val sync: SyncInfo? = null,
    val daily: List<TrendPoint> = emptyList(),
    val recentEvents: List<EventLogRow> = emptyList(),
    val batteryState: BatteryStateRow? = null,
    val batteryDays: List<BatteryDayRow>? = null,
    val savedAt: Long = 0L,
)
/** 冷启动首屏加载提示状态：仅在进程内首次加载时展示「刷新中/正在读取」，之后切换页面或自动刷新不再闪现。 */
internal object ColdStartHintState {
    @Volatile var homeFirstLoadDone = false
    @Volatile var appsFirstLoadDone = false
    @Volatile var categoryAssignFirstLoadDone = false
}
private object HomeSnapshotCache {
    // 按「仓库 + 时间范围」分别缓存，切到总共再切回不用重新等待
    private val cache = java.util.WeakHashMap<UsageRepository, MutableMap<Range, HomeSnapshot>>()
    @Synchronized
    fun get(repo: UsageRepository, range: Range): HomeSnapshot? =
        cache[repo]?.get(range)
    @Synchronized
    fun put(repo: UsageRepository, snapshot: HomeSnapshot) {
        val map = cache.getOrPut(repo) { HashMap() }
        map[snapshot.range] = snapshot
    }
}
/** 冷启动同步门控：App 启动后的本地库/通道同步完成前，首页先展示磁盘快照；同步完成只放行一次加载，避免两套重活互相抢占。 */
internal object ColdStartSync {
    private val done = MutableStateFlow(true)
    @Volatile var running: Boolean = false
        private set
    fun begin() {
        running = true
        done.value = false
    }
    fun finish() {
        running = false
        done.value = true
    }
    suspend fun await() {
        if (!done.value) done.first { it }
    }
}
/** 首页磁盘快照：冷启动首帧直接显示上次真实数据，随后静默加载最新数据；仅接受 24 小时内且「今天」为同一天的缓存。 */
private object HomeDiskCache {
    private const val PREFS = "usageguard_home_cache"
    private const val KEY_PREFIX = "home_"
    private const val MAX_AGE_MS = 24L * 3600_000L
    fun load(context: Context, range: Range): HomeSnapshot? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PREFIX + range.name, null) ?: return null
        val root = JSONObject(raw)
        val savedAt = root.optLong("savedAt", 0L)
        if (savedAt <= 0L) return null
        val nowMs = System.currentTimeMillis()
        if (nowMs - savedAt !in 0 until MAX_AGE_MS) return null
        if (range == Range.TODAY) {
            val z = ZoneId.systemDefault()
            val savedDay = Instant.ofEpochMilli(savedAt).atZone(z).toLocalDate()
            val today = Instant.ofEpochMilli(nowMs).atZone(z).toLocalDate()
            if (savedDay != today) return null
        }
        HomeSnapshot(
            range = range,
            home = root.optJSONObject("home")?.let(::parseHome),
            sync = root.optJSONObject("sync")?.let(::parseSync),
            daily = root.optJSONArray("daily")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { TrendPoint(it.optString("label"), it.optLong("ms")) }
                }
            } ?: emptyList(),
            recentEvents = root.optJSONArray("recentEvents")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    EventLogRow(
                        type = o.optString("type"), ts = o.optLong("ts"), pkg = o.optString("pkg"),
                        label = o.optString("label"), op = o.optString("op").takeIf { it.isNotEmpty() },
                        detail = o.optString("detail"), foreground = o.optBoolean("foreground"),
                    )
                }
            } ?: emptyList(),
            batteryState = root.optJSONObject("batteryState")?.let(::parseBatteryState),
            batteryDays = root.optJSONArray("batteryDays")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    BatteryDayRow(
                        dayId = o.optString("dayId"),
                        drainPercent = o.optInt("drainPercent", -1).takeIf { it >= 0 },
                        estimated = o.optBoolean("estimated"),
                        snapshotCount = o.optInt("snapshotCount"),
                        chargeTransitions = o.optInt("chargeTransitions"),
                        firstLevel = o.optInt("firstLevel", -1).takeIf { it >= 0 },
                        lastLevel = o.optInt("lastLevel", -1).takeIf { it >= 0 },
                    )
                }
            },
            savedAt = savedAt,
        )
    }.getOrNull()
    fun save(context: Context, s: HomeSnapshot) {
        runCatching {
            val root = JSONObject()
            root.put("savedAt", s.savedAt)
            s.home?.let { h ->
                val a = JSONArray()
                h.top5.forEach { t ->
                    a.put(JSONObject().put("pkg", t.pkg).put("label", t.label).put("usageMs", t.usageMs))
                }
                val ab = JSONArray()
                h.recentAbnormal.forEach { r ->
                    ab.put(
                        JSONObject().put("pkg", r.pkg).put("label", r.label).put("permLabel", r.permLabel)
                            .put("type", r.type.name).put("timestamp", r.timestamp)
                    )
                }
                val hr = JSONArray()
                h.hourly.forEach { hr.put(it) }
                root.put(
                    "home",
                    JSONObject().put("rangeLabel", h.rangeLabel).put("totalUsageMs", h.totalUsageMs)
                        .put("appCount", h.appCount).put("permissionCalls", h.permissionCalls)
                        .put("backgroundCalls", h.backgroundCalls).put("riskAppCount", h.riskAppCount)
                        .put("maxRiskScore", h.maxRiskScore).put("top5", a)
                        .put("recentAbnormal", ab).put("hourly", hr),
                )
            }
            s.sync?.let { y ->
                root.put(
                    "sync",
                    JSONObject().put("lastSyncTs", y.lastSyncTs ?: -1L).put("eventCount", y.eventCount)
                        .put("abnormalCount", y.abnormalCount).put("dbBytes", y.dbBytes),
                )
            }
            root.put("daily", JSONArray().also { arr ->
                s.daily.forEach { arr.put(JSONObject().put("label", it.label).put("ms", it.ms)) }
            })
            root.put("recentEvents", JSONArray().also { arr ->
                s.recentEvents.forEach { e ->
                    arr.put(
                        JSONObject().put("type", e.type).put("ts", e.ts).put("pkg", e.pkg)
                            .put("label", e.label).put("op", e.op ?: "").put("detail", e.detail)
                            .put("foreground", e.foreground)
                    )
                }
            })
            s.batteryState?.let { b ->
                root.put(
                    "batteryState",
                    JSONObject().put("level", b.level ?: -1).put("charging", b.charging)
                        .put("plugType", b.plugType ?: -1).put("lastFullChargeAt", b.lastFullChargeAt ?: -1L)
                        .put("capacityMah", b.capacityMah ?: -1L),
                )
            }
            s.batteryDays?.let { list ->
                root.put("batteryDays", JSONArray().also { arr ->
                    list.forEach { d ->
                        arr.put(
                            JSONObject().put("dayId", d.dayId).put("drainPercent", d.drainPercent ?: -1)
                                .put("estimated", d.estimated).put("snapshotCount", d.snapshotCount)
                                .put("chargeTransitions", d.chargeTransitions)
                                .put("firstLevel", d.firstLevel ?: -1).put("lastLevel", d.lastLevel ?: -1)
                        )
                    }
                })
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PREFIX + s.range.name, root.toString()).apply()
        }
    }
    private fun parseHome(o: JSONObject): HomeOverview {
        val top = o.optJSONArray("top5")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val x = arr.optJSONObject(i) ?: return@mapNotNull null
                TopRow(x.optString("pkg"), x.optString("label"), x.optLong("usageMs"))
            }
        } ?: emptyList()
        val abnormal = o.optJSONArray("recentAbnormal")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val x = arr.optJSONObject(i) ?: return@mapNotNull null
                val type = runCatching { AbnormalType.valueOf(x.optString("type")) }.getOrDefault(AbnormalType.BACKGROUND)
                AbnormalRow(
                    x.optString("pkg"), x.optString("label"), x.optString("permLabel"),
                    type, x.optLong("timestamp"),
                )
            }
        } ?: emptyList()
        val hourly = IntArray(24)
        o.optJSONArray("hourly")?.let { arr ->
            for (i in 0 until minOf(24, arr.length())) hourly[i] = arr.optInt(i)
        }
        return HomeOverview(
            rangeLabel = o.optString("rangeLabel"), totalUsageMs = o.optLong("totalUsageMs"),
            appCount = o.optInt("appCount"), permissionCalls = o.optInt("permissionCalls"),
            backgroundCalls = o.optInt("backgroundCalls"), riskAppCount = o.optInt("riskAppCount"),
            maxRiskScore = o.optInt("maxRiskScore"), top5 = top, recentAbnormal = abnormal, hourly = hourly,
        )
    }
    private fun parseSync(o: JSONObject): SyncInfo = SyncInfo(
        lastSyncTs = o.optLong("lastSyncTs", -1L).takeIf { it >= 0 },
        eventCount = o.optLong("eventCount"), abnormalCount = o.optLong("abnormalCount"),
        dbBytes = o.optLong("dbBytes"),
    )
    private fun parseBatteryState(o: JSONObject): BatteryStateRow = BatteryStateRow(
        level = o.optInt("level", -1).takeIf { it >= 0 },
        charging = if (o.has("charging") && !o.isNull("charging")) o.optBoolean("charging") else null,
        plugType = o.optInt("plugType", -1).takeIf { it >= 0 },
        lastFullChargeAt = o.optLong("lastFullChargeAt", -1L).takeIf { it >= 0 },
        capacityMah = o.optLong("capacityMah", -1L).takeIf { it >= 0 },
    )
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    range: Range,
    repo: UsageRepository,
    onRangeChange: (Range) -> Unit = {},
    onOpenApp: (String) -> Unit,
    onOpenApps: () -> Unit,
    onOpenRecords: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenBattery: () -> Unit = {},
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit = { _, _, _, _ -> },
    refreshKey: Long = 0,
    monitor: MonitorManager? = null,
    onOpenAdvanced: () -> Unit = {},
    onOpenCategories: () -> Unit = {},
    onOpenBatteryDiagnosis: () -> Unit = {},
    onOpenStandby: () -> Unit = {},
    onOpenStorage: () -> Unit = {},
) {
    val advanced = rememberAdvancedMode(monitor)
    val appContext = LocalContext.current
    // 首帧直接使用上次快照（进程内缓存优先，其次磁盘快照），冷启动不先空白等待
    val initialSnapshot = remember(repo, range) {
        HomeSnapshotCache.get(repo, range) ?: runCatching {
            HomeDiskCache.load(appContext.applicationContext, range)
        }.getOrNull()?.also { HomeSnapshotCache.put(repo, it) }
    }
    var state by remember(repo, range) { mutableStateOf(initialSnapshot?.home) }
    var sync by remember(repo, range) { mutableStateOf(initialSnapshot?.sync) }
    var daily by remember(repo, range) { mutableStateOf(initialSnapshot?.daily ?: emptyList()) }
    var permDaily by remember(repo, range) { mutableStateOf<List<com.usageguard.domain.TrendPoint>>(emptyList()) }
    var recentEvents by remember(repo, range) { mutableStateOf(initialSnapshot?.recentEvents ?: emptyList()) }
    var batteryState by remember(repo, range) { mutableStateOf(initialSnapshot?.batteryState) }
    var batteryDays by remember(repo, range) { mutableStateOf(initialSnapshot?.batteryDays) }
    var lastLoadedAt by remember(repo, range) { mutableStateOf(initialSnapshot?.savedAt ?: 0L) }
    val zone = remember { ZoneId.systemDefault() }
    val lifecycleOwner = LocalLifecycleOwner.current
    // 时间基准跟随本次加载统一更新，避免列表 item 重组时反复取 Instant.now 导致卡片频繁刷新
    val homeNow = remember(range, refreshKey, lastLoadedAt) { Instant.now() }
    // 首帧先显示快照，随后在前台每 2 秒静默重读；不重置筛选、展开项和滚动位置。
    var pendingInstallPkgs by remember { mutableStateOf<List<String>>(emptyList()) }
    val homeScope = rememberCoroutineScope()
    LaunchedEffect(repo) {
        // 新装待分类提示只在进入首页时读取一次本地 prefs，不在停留期间轮询
        pendingInstallPkgs = runCatching { repo.pendingNewInstallApps() }.getOrDefault(emptyList())
    }
    val saveSnapshot: () -> Unit = {
        val snap = HomeSnapshot(
            range = range,
            home = state,
            sync = sync,
            daily = daily,
            recentEvents = recentEvents,
            batteryState = batteryState,
            batteryDays = batteryDays,
            savedAt = System.currentTimeMillis(),
        )
        HomeSnapshotCache.put(repo, snap)
        runCatching { HomeDiskCache.save(appContext.applicationContext, snap) }
    }
    // 冷启动：先等同步闸门（最多 15 秒）→ 有缓存先显示旧快照 → 静默拉最新数据；
    // 前台停留期间每 2 秒静默刷新一次：只替换数值，不清空旧值、不显示刷新/加载字样、不重建列表、不回顶部；
    // 切到后台时暂停页面刷新，回到前台立即补一次后继续。
    val silentTicks = remember { intArrayOf(0) }
    LaunchedEffect(range, repo, lifecycleOwner) {
        suspend fun loadSilently(initial: Boolean) {
            val now = Instant.now()
            val coreT0 = System.currentTimeMillis()
            // 第一段：只等首页总览，先让首屏主数据出现/更新
            val loadedHome = runCatching { repo.home(range, now) }.getOrNull()
            if (loadedHome != null) {
                state = loadedHome
            }
            lastLoadedAt = System.currentTimeMillis()
            if (initial) {
                ColdStartHintState.homeFirstLoadDone = true
                android.util.Log.w("UsageGuardPerf", "HomeScreen core ${System.currentTimeMillis() - coreT0}ms")
            }
            // 磁盘快照约 30 秒落一次盘（每 15 个 2 秒节拍），避免频繁写 JSON 卡主线程
            if (initial || silentTicks[0] % 15 == 0) saveSnapshot()
            silentTicks[0]++
            // 第二段：同步摘要、趋势、最近事件、电池数据并行静默补齐
            coroutineScope {
                val s = async { runCatching { repo.syncInfo() }.getOrNull() }
                val d = async {
                    if (range != Range.TODAY) runCatching { repo.dailyUsage(range, now) }.getOrNull() else null
                }
                val pd = async {
                    if (range != Range.TODAY) runCatching { repo.dailyPermissionCounts(range, now) }.getOrNull() else null
                }
                val e = async {
                    runCatching { repo.eventLogRange(null, 0, System.currentTimeMillis(), null, 0, 50) }.getOrNull()
                }
                val bs = async { runCatching { repo.currentBatteryState(now) }.getOrNull() }
                val bd = async {
                    val zoneId = ZoneId.systemDefault()
                    val todayId = BatteryMath.DAY_FMT.format(now.atZone(zoneId).toLocalDate())
                    val weekStart = BatteryMath.DAY_FMT.format(java.time.LocalDate.parse(todayId).minusDays(6))
                    runCatching { repo.batteryDaysBetween(weekStart, todayId, now) }.getOrNull()
                }
                s.await()?.let { sync = it }
                d.await()?.let { daily = it }
                pd.await()?.let { permDaily = it }
                e.await()?.let { recentEvents = it }
                bs.await()?.let { batteryState = it }
                bd.await()?.let { batteryDays = it }
                lastLoadedAt = System.currentTimeMillis()
            }
        }
        withTimeoutOrNull(15_000L) { ColdStartSync.await() }
        val hasCache = HomeSnapshotCache.get(repo, range)?.home != null
        var firstRun = true
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (firstRun) {
                if (hasCache) delay(280) // 等转场动画结束再静默更新，避免抢主线程帧
                loadSilently(initial = true)
                firstRun = false
            } else {
                // 从后台回前台：立即静默补一次，不重置页面
                loadSilently(initial = false)
            }
            while (true) {
                delay(2_000L)
                loadSilently(initial = false)
            }
        }
    }
    // 首页专用合并（第 2 批第 3.4 项）：先取最近 50 条原始事件，再按同应用同秒同类合并
    val recentGroups = remember(recentEvents) {
        mergeHomeRecent(recentEvents, ZoneId.systemDefault())
    }
    // 合并卡片展开状态：按组 key 记忆；切日期重置（3s 刷新同一组仍保持展开）
    var expandedRecent by remember(range) { mutableStateOf<Set<String>>(emptySet()) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val ov = state
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp),
    state = rememberPersistentLazyListState("Screens.Home.1")
) {
                item { Spacer(Modifier.height(10.dp)) }
                item {
                    // 与「应用 / 记录」统一的无返回箭头大标题顶栏
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("首页", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
                        Spacer(Modifier.weight(1f))
                    }
                }
                item { Spacer(Modifier.height(4.dp)) }
                if (pendingInstallPkgs.isNotEmpty()) {
                    item(key = "new-install-category-tip") {
                        Card(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpenCategories() },
                            colors = CardDefaults.cardColors(containerColor = Primary.copy(alpha = 0.08f)),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "有 ${pendingInstallPkgs.size} 个新装应用待分类",
                                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text("点击前往应用分类，给新应用归类", fontSize = 11.sp, color = TextSub)
                                }
                                Text("去分类", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Primary, modifier = Modifier.padding(horizontal = 6.dp))
                                Box(
                                    Modifier.size(28.dp).clip(CircleShape).clickable {
                                        pendingInstallPkgs = emptyList()
                                        homeScope.launch {
                                            runCatching { repo.dismissNewInstallApps() }
                                        }
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Close, "关闭提示", tint = TextSub, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
                item { HomeStatusBar(sync, monitor, advanced = advanced, onClick = onOpenSettings, onOpenAdvanced = onOpenAdvanced) }
                item { RangeSwitcher(range, onChange = onRangeChange) }
                item {
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MiniStat("应用", ov?.let { "${it.appCount} 个" } ?: "加载中", onClick = onOpenApps, modifier = Modifier.weight(1f))
                        MiniStat(
                            "权限调用",
                            if (!advanced) "不可用" else ov?.let { "${it.permissionCalls} 次" } ?: "加载中",
                            onClick = onOpenRecords,
                            modifier = Modifier.weight(1f),
                            enabled = advanced,
                        )
                        MiniStat(
                            "风险应用",
                            if (!advanced) "不可用" else ov?.let { "${it.riskAppCount} 个" } ?: "加载中",
                            onClick = onOpenApps,
                            modifier = Modifier.weight(1f),
                            enabled = advanced,
                        )
                    }
                }
                item {
                    // 首页大卡：使用统计（顶部标题行 + 大字总时长 + 副标题行）——复测要求删蓝条与小字，
                    // 卡片只保留三部分，上下间距紧凑整齐
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenUsage() }
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "使用统计",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextMain,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "查看 >",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Primary, fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                ov?.let { fmtDuration(it.totalUsageMs) } ?: "—",
                                style = tnum(MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)),
                                color = TextMain
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                ov?.let {
                                    val period = if (range == Range.TODAY) "今日" else if (range == Range.WEEK) "本周" else "本月"
                                    if (advanced) {
                                        "$period · 涉及 ${it.appCount} 个应用 · 后台调用 ${it.backgroundCalls} 次"
                                    } else {
                                        "$period · 涉及 ${it.appCount} 个应用"
                                    }
                                } ?: "正在加载…",
                                style = tnum(MaterialTheme.typography.labelMedium),
                                color = TextFaint
                            )
                        }
                    }
                }
                item {
                    // v2.4.0：存储占用卡（使用统计卡之后）——显示手机存储已用/总共 + 蓝灰占比条，点击进全机应用占用页
                    val stat = remember {
                        runCatching { android.os.StatFs(android.os.Environment.getDataDirectory().path) }.getOrNull()
                    }
                    val total = stat?.totalBytes ?: 0L
                    val used = (total - (stat?.availableBytes ?: 0L)).coerceAtLeast(0L)
                    val ratio = if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenStorage() }
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("存储占用", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                                Text("查看 >", style = MaterialTheme.typography.labelMedium, color = Primary, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (total > 0) "已用 ${android.text.format.Formatter.formatShortFileSize(appContext, used)}，总共 ${android.text.format.Formatter.formatShortFileSize(appContext, total)}" else "系统未提供存储信息",
                                fontSize = 14.sp, color = TextMain
                            )
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Field)
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(ratio).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Primary)
                                )
                            }
                        }
                    }
                }
                item {
                    // 电池统计入口卡（第三批）：电量 + 今日耗电 + 查看 >
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenBattery() }
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "电池统计",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextMain,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "查看 >",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Primary, fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            // 直接订阅全局充电状态源：插电/拔电、电量变化时只重组这一行文字，
                            // 不等首页整体刷新、不触发整页重绘（用户要求电池卡随状态即时更新）
                            val chargeOn by ChargingStatus.charging.collectAsState()
                            val levelNow by ChargingStatus.level.collectAsState()
                            val plugTypeNow by ChargingStatus.plugged.collectAsState()
                            val level = if (levelNow >= 0) levelNow else batteryState?.level
                            // ChargingStatus 没拿到真实广播（如刚启动/未初始化）时回退到仓库快照，避免把「充电中」显示成「未充电」
                            val liveKnown = levelNow >= 0 || plugTypeNow != 0
                            val chargeNow = if (liveKnown) chargeOn else (batteryState?.charging ?: chargeOn)
                            val plugNow = if (plugTypeNow != 0) plugTypeNow else (batteryState?.plugType ?: 0)
                            // 复测修正：充电时不带括号（避免"（交流）"被折行）——主行只到"充电中"，
                            // 插头类型作为行内小标签紧随其后；充电/未充电主行位置字重一致、高度不抖动
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "电量 ${level?.let { "$it%" } ?: "—"} · ${plugShort(chargeNow)}",
                                    style = tnum(MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)),
                                    color = TextMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (chargeNow && plugNow != 0) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        plugTypeName(plugNow),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Primary.copy(alpha = 0.12f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            val todayId = BatteryMath.DAY_FMT.format(homeNow.atZone(zone).toLocalDate())
                            val yesterdayId = BatteryMath.DAY_FMT.format(homeNow.atZone(zone).toLocalDate().minusDays(1))
                            val todayRow = batteryDays?.firstOrNull { it.dayId == todayId }
                            val cur = todayRow?.drainPercent
                            val prev = batteryDays?.firstOrNull { it.dayId == yesterdayId }?.drainPercent
                            val delta = BatteryMath.deltaPoints(cur, prev)
                            Text(
                                buildString {
                                    append("今日耗电 ")
                                    when {
                                        cur != null -> append("$cur%")
                                        todayRow?.rising == true -> append("未耗电（充电，电量上升）")
                                        chargeNow -> append("充电中，暂未产生放电")
                                        else -> append("电量快照不足，暂无今日耗电")
                                    }
                                    delta?.let {
                                        append(" · 较昨日全天 ")
                                        append(if (it > 0) "+$it" else if (it == 0) "持平" else "$it")
                                        if (it != 0) append("%")
                                    }
                                },
                                style = tnum(MaterialTheme.typography.labelMedium),
                                color = TextFaint
                            )
                        }
                    }
                }
                if (range == Range.TODAY && ov != null && advanced) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "今日权限访问（按小时）",
                                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                TimelineCurve(ov.hourly, valueLabel = "权限访问", valueFormatter = { "$it 次" })
                            }
                        }
                    }
                } else if (range != Range.TODAY) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        when (range) {
                                            Range.WEEK -> "本周权限访问（按天）"
                                            Range.MONTH -> "本月权限访问（按天）"
                                            else -> "总共权限访问（按天）"
                                        },
                                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                // 与「今日权限访问」同一套曲线样式：按天统计权限访问次数（单位：次）
                                val points = permDaily
                                TimelineCurve(
                                    values = IntArray(points.size) { points[it].ms.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt() },
                                    labels = points.map { it.label },
                                    emptyText = "该时间范围暂无权限访问记录",
                                    valueLabel = "权限访问",
                                    valueFormatter = { c -> "$c 次" },
                                    axisFormatter = { c -> "$c" },
                                )
                            }
                        }
                    }
                }
                item { SectionTitle("最近活动", action = if (advanced) "查看全部" else null, onAction = onOpenRecords) }
                if (!advanced) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp).alpha(0.45f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "需开启高级采集",
                                    fontSize = 13.sp,
                                    color = TextSub,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(recentGroups, key = { "h-${it.group.type}-${it.group.pkg}-${it.group.firstTs}-${it.group.op ?: ""}" }) { hg ->
                        val g = hg.group
                        val key = "h-${g.type}-${g.pkg}-${g.firstTs}-${g.op ?: ""}"
                        HomeRecentCard(
                            g = g,
                            now = homeNow,
                            zone = zone,
                            onClick = if (g.count > 1) {
                                {
                                    android.util.Log.d("HomeToggle", "toggle key=$key in=${key in expandedRecent} size=${expandedRecent.size}")
                                    expandedRecent = if (key in expandedRecent) expandedRecent - key else expandedRecent + key
                                }
                            } else eventClick(g, onOpenEvent),
                            expanded = key in expandedRecent,
                            detailRows = hg.rows,
                            onOpenDetail = { r ->
                                onOpenEvent(r.type, r.pkg, eventKeyOf(r.type, r.op, r.detail), r.ts)
                            },
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
    }
}
/**
 * 首页「最近活动」专用事件卡（仅首页使用；记录页时间线仍用 EventCard，不受影响）。
 * 第 2 批第 3 项调整：
 *  - 时间列显示「今天 HH:mm:ss」等（fmtEventTime），字号 12sp，主题次要文字色，列宽 96dp、右对齐、垂直居中；
 *  - 卡片左右内边距 16dp（对称），固定高度 58dp，32dp 图标；
 *  - 右侧固定列：可选紧凑「后台」胶囊（按首页字号比例缩放）+ 单个时间（固定宽度、右对齐）；
 *  - 同应用同秒同类合并卡片（count>1）：副标题直接含 ×N（如「TCP ×4」，不带地址），
 *    点击在卡片正下方展开明细（逐条完整副标题 + HH:mm:ss，每条可点进事件详情），再点收起；
 *    单条卡片点击行为不变（直接进事件详情）。
 * 第二批 UI 收尾轮（2026-12-22）调整：
 *  - 去掉卡片最左侧彩色细竖条（EventFg/Net/AbnormalStrip 仅保留给应用来源圆点使用），
 *    卡片最左即应用图标，左右内边距对称一致（16dp）；
 *  - 卡片放大：行高 54→58dp、图标 24→32dp、应用名 12→14sp 加粗、副标题 9→11sp、时间 9→12sp（右对齐）；
 *  - 列表垂直间距 8→10dp。
 * 列表稳定唯一 key（带 pkg/type/秒/op）防 3s 刷新重复 key 崩溃。
 */
@Composable
private fun HomeRecentCard(
    g: EventGroupRow,
    now: Instant,
    zone: ZoneId,
    onClick: (() -> Unit)?,
    expanded: Boolean = false,
    detailRows: List<EventLogRow> = emptyList(),
    onOpenDetail: ((EventLogRow) -> Unit)? = null,
) {
    val title = g.label.ifBlank { g.pkg }
    val netDetail = if (g.detail.startsWith("${g.op?.uppercase()} · ")) g.detail
    else "${g.op?.uppercase()} · ${g.detail}"
    // 合并卡片（count>1）：副标题直接用合并文案（已含 ×N）；单条卡片保持原样（不出现 ×1）
    val subtitle = if (g.count > 1) g.detail else when (g.type) {
        "network" -> netDetail
        else -> g.detail
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp)),
    ) {
        Column {
        Row(
            Modifier
                .fillMaxWidth()
                .height(58.dp)
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 应用图标
            AppIcon(g.pkg, title, 32.dp)
            Spacer(Modifier.width(8.dp))
            // 中间内容区：占满剩余宽度，两行整体垂直居中
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                // 行1：应用名（加粗、单行省略）
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                // 行2：事件名（合并卡片含 ×N）；后台标签统一移到右侧时间前，避免随描述长短漂移
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = TextSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            // 右侧固定列：后台紧凑胶囊（按首页字号比例略大）→ 单个时间（固定宽度、右对齐）
            if (!g.foreground) {
                BgEventBadge(
                    fontSize = 10.sp,
                    horizontalPadding = 4.dp,
                    corner = 7.5.dp,
                    height = 16.dp,
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                fmtEventTime(g.firstTs, now, zone),
                fontSize = 12.sp,
                color = TextFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.width(96.dp),
            )
        }
            // 合并卡片展开明细：逐条完整副标题 + 右侧 HH:mm:ss，每条可点进事件详情（同列表项内，不跳页）
            if (expanded && detailRows.isNotEmpty()) {
                InsetDivider()
                detailRows.forEach { r ->
                    val detail = when (r.type) {
                        "network" -> if (r.detail.startsWith("${r.op?.uppercase()} · ")) r.detail
                        else "${r.op?.uppercase()} · ${r.detail}"
                        else -> r.detail
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(if (onOpenDetail != null) Modifier.clickable { onOpenDetail(r) } else Modifier)
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            detail,
                            fontSize = 10.sp,
                            color = TextSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(fmtHMS(r.ts, zone), fontSize = 10.sp, color = TextFaint)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
// ---------- 应用列表 ----------
@Composable
fun AppsScreen(
    range: Range,
    repo: UsageRepository,
    onRangeChange: (Range) -> Unit = {},
    onOpenApp: (String) -> Unit,
    refreshKey: Long = 0,
    monitor: MonitorManager? = null,
    onManageCategories: () -> Unit = {},
) {
    val advanced = rememberAdvancedMode(monitor)
    // 排序下拉：默认使用时长；选中项蓝色高亮并带对勾
    var sort by rememberSaveable { mutableStateOf(AppSort.USAGE) }
    var sortOpen by remember { mutableStateOf(false) }
    val availableSorts = remember(advanced) { if (advanced) AppSort.entries.toList() else AppSort.entries.filter { it != AppSort.RISK } }
    LaunchedEffect(advanced) {
        if (!advanced && sort == AppSort.RISK) sort = AppSort.USAGE
    }
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("ALL") }
    var sourceFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val cacheKey = range.name + "_" + java.time.LocalDate.now()
    val cached = remember(cacheKey) { AppsSnapshotCache.get(cacheKey) }
    // 其他用户应用也做内存缓存：从详情/管理页返回时先显示上次快照，不再闪整页「正在读取」或把列表顶回顶部
    val cachedOther = remember(cacheKey) { AppsOtherCache.get(cacheKey) }
    // 磁盘快照：进程刚起（内存缓存为空）时先用上次真实列表铺满首屏，再在后台静默更新一次
    val appCtx = LocalContext.current.applicationContext
    val diskSnapshot = remember { AppsDiskCache.load(appCtx) }
    val initialOverview = cached ?: diskSnapshot?.let { it.all to it.uninstalled }
    val initialOther = cachedOther ?: diskSnapshot?.other
    val overviewState by produceState<Pair<List<AppRow>, List<AppRow>>?>(
        initialValue = initialOverview, initialOverview, range, refreshKey
    ) {
        runCatching { repo.appsOverview(range, Instant.now()) }.getOrNull()?.let {
            value = it
            AppsSnapshotCache.put(cacheKey, it)
        }
        ColdStartHintState.appsFirstLoadDone = true
    }
    val all = overviewState?.first ?: emptyList()
    val allLoaded = overviewState != null
    val allPkgs = remember(all) { all.map { it.pkg } }
    val uninstalled = overviewState?.second ?: emptyList()
    val uninstalledLoaded = overviewState != null
    val otherState by produceState<List<AppRow>?>(initialValue = initialOther, initialOther, range, refreshKey) {
        runCatching { repo.otherUserApps(range, Instant.now()) }.getOrNull()?.let {
            value = it
            AppsOtherCache.put(cacheKey, it)
        }
    }
    val otherUsers = otherState ?: emptyList()
    val otherLoaded = otherState != null
    // 两份都拿到后落一次盘（不阻塞 UI，失败忽略）
    val diskContext = LocalContext.current.applicationContext
    LaunchedEffect(overviewState, otherState) {
        val ov = overviewState ?: return@LaunchedEffect
        val other = otherState ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { AppsDiskCache.save(diskContext, ov.first, ov.second, other) }
    }
    val totalPkgCount = remember(all, uninstalled, otherUsers) {
        (all.map { it.pkg } + uninstalled.map { it.pkg } + otherUsers.map { it.pkg }).toSet().size
    }
    // v2.3.0 应用分类：分类列表、归属映射与筛选
    var categoryFilterId by rememberSaveable { mutableStateOf<Int?>(null) }
    var categorySheet by remember { mutableStateOf(false) }
    val categories by produceState<List<AppCategory>>(emptyList(), refreshKey) {
        value = runCatching { repo.appCategories() }.getOrDefault(emptyList())
    }
    val categoryMap by produceState<Map<String, Int>>(emptyMap(), refreshKey) {
        value = runCatching { repo.categoryAssignmentMap() }.getOrDefault(emptyMap())
    }
    val categoryCounts = remember(categoryMap, all) {
        // 分类数量只按当前已安装应用统计，排除已卸载/历史残留，保证各分类之和 = 当前已安装总数
        val known = all.map { it.pkg }.toSet()
        categoryMap.filterKeys { it in known }.values.groupingBy { it }.eachCount()
    }
    // 「已停用」筛选依据：实时 PackageManager 应用级停用集合（不依赖快照缓存的旧 enabled 字段）
    val disabledPkgs by produceState<Set<String>>(emptySet(), allPkgs, refreshKey, status) {
        if (status != "DISABLED") {
            value = emptySet()
            return@produceState
        }
        value = withContext(Dispatchers.IO) { repo.disabledAppPkgs(allPkgs) }
    }
    // 来源统计只按「当前状态 Tab + 搜索条件」后的列表计算，不受来源筛选影响，五格之和 == 共 N 个应用
    val baseRows = remember(all, uninstalled, otherUsers, disabledPkgs, status, query, categoryFilterId, categoryMap) {
        var rows = when (status) {
            "UNINSTALLED" -> uninstalled
            "OTHER" -> otherUsers
            else -> all
        }
        if (status == "DISABLED") rows = rows.filter { it.pkg in disabledPkgs }
        if (categoryFilterId != null && status != "OTHER") rows = rows.filter { categoryMap[it.pkg] == categoryFilterId }
        if (query.isNotBlank()) {
            rows = rows.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
        }
        rows
    }
    val state = remember(baseRows, sourceFilter, sort, advanced) {
        var rows = baseRows
        if (sourceFilter != null) rows = rows.filter { appSourceOf(it) == sourceFilter }
        val effectiveSort = if (!advanced && sort == AppSort.RISK) AppSort.USAGE else sort
        when (effectiveSort) {
            AppSort.USAGE -> rows.sortedByDescending { it.usageMs }
            AppSort.RISK -> rows.sortedByDescending { it.score }
            AppSort.NAME -> rows.sortedBy { AppLabel.readable(it.label, it.pkg) }
        }
    }
    val sourceCounts = remember(baseRows) {
        baseRows.groupingBy { appSourceOf(it) }.eachCount()
    }
    val grouped = remember(state) { state.groupBy { appSourceOf(it) } }
    val sourceOrder = remember(grouped) {
        SOURCE_STATS_ORDER.map { it.label }.filter { grouped.containsKey(it) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        // 1. 顶部标题行：左「应用」，右「N 个包」
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("应用", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.weight(1f))
            Text(
                if (allLoaded || otherLoaded) "共 ${totalPkgCount} 个包" else "",
                fontSize = 13.sp, color = TextSub
            )
        }
        Spacer(Modifier.height(8.dp))
        // 4. 状态切换：全宽四等分蓝白分段条（全部 / 已停用 / 已卸载 / 其他用户）
        AppSegmentedControl(
            labels = listOf("全部", "已停用", "已卸载", "其他用户"),
            selectedIndex = when (status) {
                "DISABLED" -> 1
                "UNINSTALLED" -> 2
                "OTHER" -> 3
                else -> 0
            },
            onSelect = { idx -> status = listOf("ALL", "DISABLED", "UNINSTALLED", "OTHER")[idx] }
        )
        Spacer(Modifier.height(3.dp))
        Text(
            when (status) {
                "DISABLED" -> "已停用按系统当前状态统计"
                "UNINSTALLED" -> "已卸载含系统保留数据、安装历史与本地事件记录"
                "OTHER" -> if (advanced) "其他用户、应用分身或工作资料下的应用（图标/名称取不到时显示包名，使用时长不可得）" else "基础模式下无法读取其他用户 / 分身应用（需高级采集）"
                else -> "来源按系统安装信息归类"
            },
            fontSize = 10.sp, color = TextFaint
        )
        Spacer(Modifier.height(6.dp))
        // 5. 搜索框：圆角浅灰底（共享 SearchField，与全局一致）
        SearchField(query, { query = it }, "搜索应用名称 / 包名")
        Spacer(Modifier.height(8.dp))
        // 6. 来源统计条：严格 5 项（应用商店/自行安装/系统预装/系统组件/系统模块，无「其他」），
        //    每项上方数字、下方小色点+标签；数字与分组数量一致，五列之和 == 已安装总数；点击联动筛选，再点取消
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                SOURCE_STATS_ORDER.forEachIndexed { i, src ->
                    if (i > 0) Box(Modifier.width(1.dp).height(34.dp).background(Line))
                    val sel = sourceFilter == src.label
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { sourceFilter = if (sel) null else src.label }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            if (!allLoaded) "…" else "${sourceCounts[src.label] ?: 0}", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            color = if (sel) Primary else TextMain
                        )
                        Spacer(Modifier.height(1.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(sourceColor(src)))
                            Spacer(Modifier.width(4.dp))
                            Text(src.label, fontSize = 10.sp, color = if (sel) Primary else TextFaint)
                        }
                    }
                }
            }
        }
        if (allLoaded && otherLoaded) {
            Spacer(Modifier.height(4.dp))
            Text(
                "当前用户已安装 ${all.size} · 其他用户 ${otherUsers.size} · 已卸载残留 ${uninstalled.size}",
                fontSize = 11.sp, color = TextFaint,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        // 8. 列表控制行：左「共 N 个应用」，右排序下拉入口（选中项蓝色高亮 + 对勾；点外部/返回键关闭）
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(if (!allLoaded) "—" else "共 ${baseRows.size} 个应用", fontSize = 13.sp, color = TextFaint)
            Spacer(Modifier.weight(1f))
            // v2.3.0：分类筛选按钮（选中后显示分类名，可清除；按钮文案不写「全部分类」）
            val selectedCat = categories.firstOrNull { it.id == categoryFilterId }
            Row(
                Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selectedCat != null) Primary.copy(alpha = 0.12f) else Field)
                    .clickable { categorySheet = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedCat != null) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(selectedCat.color)))
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    selectedCat?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "分类",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = if (selectedCat != null) Primary else TextMain,
                    maxLines = 1,
                )
                if (selectedCat != null) {
                    Spacer(Modifier.width(4.dp))
                    Text("×", fontSize = 14.sp, color = Primary, modifier = Modifier.clickable { categoryFilterId = null })
                }
            }
            Spacer(Modifier.width(8.dp))
            Box {
                Row(
                    Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Field)
                        .clickable { sortOpen = !sortOpen }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${sortLabel(sort)} ⇅", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain
                    )
                }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    availableSorts.forEach { s ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    sortLabel(s), fontSize = 14.sp,
                                    color = if (s == sort) Primary else TextMain,
                                    fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            trailingIcon = {
                                if (s == sort) Icon(Icons.Filled.Check, contentDescription = "已选", tint = Primary)
                            },
                            onClick = { sort = s; sortOpen = false },
                            modifier = Modifier.height(48.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 9. 所有应用放在一个白色大圆角容器内，按来源分组；组与组、行与行之间用细分割线。
        //    搜索/筛选无结果时不渲染空容器，显示统一空态文案
        // 只有连磁盘快照都没有（首次安装/清数据后）才出加载态；有旧列表时直接铺满再静默更新
        if (!allLoaded && !otherLoaded) {
            LoadingState("正在读取已安装、其他用户与已卸载应用…", modifier = Modifier.fillMaxWidth().padding(top = 40.dp))
        } else if (state.isEmpty()) {
            EmptyState("暂无匹配应用：换个关键词或清空筛选。", modifier = Modifier.fillMaxWidth())
        } else {
            Card(Modifier.fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxWidth(),
    state = rememberPersistentLazyListState("Screens.AppsScreen.1", ready = allLoaded)
) {
                    var firstGroup = true
                    sourceOrder.forEach { src ->
                        val rows = grouped[src] ?: return@forEach
                        if (!firstGroup) {
                            item(key = "div-hdr-$src") {
                                InsetDivider()
                            }
                        }
                        firstGroup = false
                        item(key = "hdr-$src") {
                            Text(
                                "$src · ${rows.size}",
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextFaint,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                        rows.forEachIndexed { i, a ->
                            if (i > 0) {
                                item(key = "div-${a.pkg}") {
                                    InsetDivider()
                                }
                            }
                            item(key = a.pkg) {
                                val cid = categoryMap[a.pkg]
                                val cat = categories.firstOrNull { it.id == cid }
                                AppListRow(
                                    a, onOpenApp,
                                    categoryLabel = cat?.takeIf { it.id != CategoryIds.UNCLASSIFIED }?.let { AppCategoryCatalog.displayName(it.id, it.name, false) },
                                    categoryColor = cat?.color,
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
    if (categorySheet) {
        CategoryFilterSheet(
            categories = categories,
            counts = categoryCounts,
            selectedId = categoryFilterId,
            onSelect = { id -> categoryFilterId = id; categorySheet = false },
            onManage = onManageCategories,
            onDismiss = { categorySheet = false },
        )
    }
}
/** 排序项显示名。 */
private object AppsSnapshotCache {
    private var key: String = ""
    private var data: Pair<List<AppRow>, List<AppRow>>? = null
    @Synchronized fun get(k: String): Pair<List<AppRow>, List<AppRow>>? = if (key == k) data else null
    @Synchronized fun put(k: String, v: Pair<List<AppRow>, List<AppRow>>) { key = k; data = v }
}
private object AppsOtherCache {
    private var key: String = ""
    private var data: List<AppRow>? = null
    @Synchronized fun get(k: String): List<AppRow>? = if (key == k) data else null
    @Synchronized fun put(k: String, v: List<AppRow>) { key = k; data = v }
}

/**
 * 应用页磁盘快照：进程刚启动时内存缓存必然为空，这里落盘一份（24 小时内有效），
 * 冷启动首帧直接用上次真实列表铺满，再在后台静默更新一次，不再整页转圈。
 * 跨天仍先显示旧列表（不空白），随后由静默更新替换。
 */
private object AppsDiskCache {
    private const val PREFS = "usageguard_apps_cache"
    private const val KEY = "apps_v1"
    private const val MAX_AGE_MS = 24L * 3600_000L

    data class Snapshot(
        val all: List<AppRow>,
        val uninstalled: List<AppRow>,
        val other: List<AppRow>,
        val savedAt: Long,
    )

    fun load(context: Context): Snapshot? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null) ?: return null
        val root = JSONObject(raw)
        val savedAt = root.optLong("savedAt", 0L)
        if (savedAt <= 0L) return null
        if (System.currentTimeMillis() - savedAt !in 0 until MAX_AGE_MS) return null
        Snapshot(
            all = rowsFromJson(root.optJSONArray("all")),
            uninstalled = rowsFromJson(root.optJSONArray("uninstalled")),
            other = rowsFromJson(root.optJSONArray("other")),
            savedAt = savedAt,
        ).takeIf { it.all.isNotEmpty() }
    }.getOrNull()

    fun save(context: Context, all: List<AppRow>, uninstalled: List<AppRow>, other: List<AppRow>) = runCatching {
        val root = JSONObject()
        root.put("savedAt", System.currentTimeMillis())
        root.put("all", rowsToJson(all))
        root.put("uninstalled", rowsToJson(uninstalled))
        root.put("other", rowsToJson(other))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, root.toString()).apply()
    }

    private fun rowsToJson(rows: List<AppRow>): JSONArray {
        val arr = JSONArray()
        rows.forEach { r ->
            arr.put(JSONObject().apply {
                put("pkg", r.pkg)
                put("label", r.label)
                put("usageMs", r.usageMs)
                put("launches", r.launches)
                put("score", r.score)
                put("level", r.level.name)
                r.installer?.let { put("installer", it) }
                put("isSystem", r.isSystem)
                put("isDisabled", r.isDisabled)
                put("isSuspended", r.isSuspended)
                put("lastUsedAt", r.lastUsedAt)
                r.source?.let { put("source", it.name) }
                put("bgCalls", r.bgCalls)
                put("userId", r.userId)
            })
        }
        return arr
    }

    private fun rowsFromJson(arr: JSONArray?): List<AppRow> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val pkg = o.optString("pkg").ifBlank { return@mapNotNull null }
            AppRow(
                pkg = pkg,
                label = o.optString("label", pkg),
                usageMs = o.optLong("usageMs", 0L),
                launches = o.optInt("launches", 0),
                score = o.optInt("score", 0),
                level = runCatching { RiskLevel.valueOf(o.optString("level", "NORMAL")) }.getOrDefault(RiskLevel.NORMAL),
                installer = o.optString("installer").ifBlank { null },
                isSystem = o.optBoolean("isSystem", false),
                isDisabled = o.optBoolean("isDisabled", false),
                isSuspended = o.optBoolean("isSuspended", false),
                lastUsedAt = o.optLong("lastUsedAt", 0L),
                source = runCatching { AppSource.valueOf(o.optString("source", "")) }.getOrNull(),
                bgCalls = o.optInt("bgCalls", 0),
                userId = o.optInt("userId", 0),
            )
        }
    }
}
private fun sortLabel(s: AppSort): String = when (s) {
    AppSort.USAGE -> "使用时长"
    AppSort.RISK -> "风险分"
    AppSort.NAME -> "名称"
}
/** 来源统计固定 6 项（应用商店/自行安装/系统预装/系统组件/系统模块/来源未知；六格之和 == 共 N 个应用）。 */
private val SOURCE_STATS_ORDER: List<AppSource> = listOf(
    AppSource.APP_STORE,
    AppSource.SIDELOADED,
    AppSource.SYSTEM_PREINSTALLED,
    AppSource.SYSTEM_COMPONENT,
    AppSource.SYSTEM_MODULE,
    AppSource.OTHER,
)
/** 来源小色点配色（复用主题变量，不写死色值）。 */
@Composable
private fun sourceColor(src: AppSource): Color = when (src) {
    AppSource.APP_STORE -> Primary
    AppSource.SIDELOADED -> EventFgStrip
    AppSource.SYSTEM_PREINSTALLED -> ChargeColor
    AppSource.SYSTEM_COMPONENT -> EventNetStrip
    AppSource.SYSTEM_MODULE -> EventAbnormalStrip
    AppSource.OTHER -> TextFaint
}
/** 4A-1 返工：应用列表项（图标 + 两行文字 + 箭头；无右侧来源胶囊与多余摘要；整行热区 ≥44dp）。 */
@Composable
private fun AppListRow(
    a: AppRow,
    onOpenApp: (String) -> Unit,
    categoryLabel: String? = null,
    categoryColor: Int? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable { onOpenApp(a.pkg) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(a.pkg, a.label, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                AppLabel.readable(a.label, a.pkg), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (a.userId != 0) {
                    Text("用户 ${a.userId}", fontSize = 11.sp, color = TextSub, maxLines = 1)
                    Text(" · ", fontSize = 11.sp, color = TextFaint)
                }
                if (categoryLabel != null && categoryColor != null) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color(categoryColor)))
                    Spacer(Modifier.width(4.dp))
                    Text(categoryLabel, fontSize = 11.sp, color = TextSub, maxLines = 1)
                    Text(" · ", fontSize = 11.sp, color = TextFaint)
                }
                Text(
                    a.pkg, fontSize = 12.sp, color = TextFaint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Chevron()
    }
}
@Composable
fun FilterChip(text: String, selected: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Primary else CardColor)
            .clickable { onToggle() }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text, fontSize = 14.sp,
            color = if (selected) Color.White else TextSub,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
// ---------- 记录 ----------
/** v2.3.0：时间线事件内存缓存（返回记录页立即显示旧数据，配合滚动位置恢复）。
 * v2.5.0：同时缓存已合并好的小时桶（后台线程完成）、应用/分类聚合与流量，切回记录页首帧直接渲染，不重新计算。 */
private object RecordsEventCache {
    val data = HashMap<String, List<EventLogRow>>()
    val flow = HashMap<String, RecordFlowState>()
    val appRows = HashMap<String, List<AppViewRow>>()
    val catRows = HashMap<String, List<CatViewRow>>()
    val traffic = HashMap<String, TrafficSummary>()
}
@Composable
fun RecordsScreen(
    range: Range,
    repo: UsageRepository,
    onRangeChange: (Range) -> Unit = {},
    onOpenApp: (String) -> Unit,
    onBack: () -> Unit = {},
    onOpenCategory: (String) -> Unit = {},
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit = { _, _, _, _ -> },
    monitor: MonitorManager? = null,
    onOpenAdvanced: () -> Unit = {},
    onOpenNet: (String) -> Unit = {},
    refreshKey: Long = 0,
) {
    val advanced = rememberAdvancedMode(monitor)
    var view by rememberSaveable { mutableStateOf("TIMELINE") }
    // 实时记录仅今日时间线 2 秒静默重读；周/月/全部及其他聚合视图保持进入或切换时加载，避免每 2 秒全量重算。
    val todayTick = if (range == Range.TODAY) refreshKey else 0L
    val timelineTick = if (range == Range.TODAY && view == "TIMELINE") refreshKey else 0L
    // 0=全部 1=前台 2=后台；仅时间线/应用/分类生效，流量页不显示
    var fgMode by rememberSaveable { mutableStateOf(0) }
    val fgFilter: Boolean? = when (fgMode) { 1 -> true; 2 -> false; else -> null }
    val zone = remember { ZoneId.systemDefault() }
    var fromMs by remember(range) { mutableStateOf(range.start(Instant.now(), zone).toEpochMilli()) }
    var total by remember { mutableStateOf(0) }
    var totalLoaded by remember { mutableStateOf(false) }
    val cacheKey = "${range.name}_${fgMode}_$advanced"
    var events by remember { mutableStateOf<List<EventLogRow>>(RecordsEventCache.data[cacheKey] ?: emptyList()) }
    var flowState by remember { mutableStateOf<RecordFlowState?>(RecordsEventCache.flow[cacheKey]) }
    var eventsLoaded by remember { mutableStateOf(RecordsEventCache.data.containsKey(cacheKey)) }
    var loadingEvents by remember { mutableStateOf(false) }
    var appRows by remember { mutableStateOf<List<AppViewRow>>(RecordsEventCache.appRows[cacheKey] ?: emptyList()) }
    var appLoaded by remember { mutableStateOf(RecordsEventCache.appRows.containsKey(cacheKey)) }
    var catRows by remember { mutableStateOf<List<CatViewRow>>(RecordsEventCache.catRows[cacheKey] ?: emptyList()) }
    var catLoaded by remember { mutableStateOf(RecordsEventCache.catRows.containsKey(cacheKey)) }
    var traffic by remember { mutableStateOf<TrafficSummary?>(RecordsEventCache.traffic[range.name]) }
    var appShown by remember { mutableStateOf(20) }
    // 进入页面/切范围筛选时静默加载一次；停留当前页不再因 ON_RESUME 重复拉取，避免列表闪动与位置顶回顶部
    LaunchedEffect(range, fgMode, advanced) {
        appShown = 20
        totalLoaded = false
        appRows = RecordsEventCache.appRows[cacheKey] ?: emptyList()
        appLoaded = RecordsEventCache.appRows.containsKey(cacheKey)
        catRows = RecordsEventCache.catRows[cacheKey] ?: emptyList()
        catLoaded = RecordsEventCache.catRows.containsKey(cacheKey)
        events = RecordsEventCache.data[cacheKey] ?: emptyList()
        flowState = RecordsEventCache.flow[cacheKey]
        eventsLoaded = RecordsEventCache.data.containsKey(cacheKey)
        traffic = RecordsEventCache.traffic[range.name]
    }
    LaunchedEffect(range, fgMode, advanced, todayTick) {
        fromMs = range.start(Instant.now(), zone).toEpochMilli()
        if (!advanced) {
            events = emptyList()
            flowState = RecordFlowState(emptyList())
            eventsLoaded = true
            total = 0
            totalLoaded = true
            return@LaunchedEffect
        }
        val cached = RecordsEventCache.data[cacheKey]
        if (cached == null) {
            events = emptyList()
            flowState = null
            eventsLoaded = false
        } else {
            events = cached
            flowState = RecordsEventCache.flow[cacheKey]
            eventsLoaded = true
        }
        total = withContext(Dispatchers.IO) { repo.eventLogCount(null, fromMs, System.currentTimeMillis(), fgFilter) }
        totalLoaded = true
    }
    // 时间线全量读取当前范围记录：小时桶计数与顶部总数一致，不再固定 500 条截断；
    // 刷新期间保留旧列表；合并与分桶全部在后台线程完成并缓存，切回记录页不再在主线程重算。
    LaunchedEffect(range, fgMode, advanced, timelineTick) {
        if (!advanced) {
            loadingEvents = false
            return@LaunchedEffect
        }
        if (!eventsLoaded) loadingEvents = true
        try {
            val toMs = System.currentTimeMillis()
            val loaded = repo.eventLogRange(null, fromMs, toMs, fgFilter, 0, Int.MAX_VALUE)
            val prepared = withContext(Dispatchers.Default) {
                val z = ZoneId.systemDefault()
                val now = Instant.now()
                val groups = mergeEventGroups(loaded, z, now)
                val map = LinkedHashMap<String, MutableList<EventGroupRow>>()
                for (g in groups) map.getOrPut(hourBucketLabel(g.firstTs, now, z)) { mutableListOf() }.add(g)
                RecordFlowState(map.toList())
            }
            events = loaded
            flowState = prepared
            RecordsEventCache.data[cacheKey] = loaded
            RecordsEventCache.flow[cacheKey] = prepared
            eventsLoaded = true
        } finally {
            loadingEvents = false
        }
    }
    // 流量视图：系统 NetworkStats 按应用汇总上传/下载 + 本地连接地址数；保留缓存静默刷新
    LaunchedEffect(range, view) {
        if (view != "TRAFFIC") return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { runCatching { repo.networkTraffic(range, Instant.now()) }.getOrNull() }
        if (loaded != null) {
            traffic = loaded
            RecordsEventCache.traffic[range.name] = loaded
        }
    }
    // 应用视图：权限事件按 pkg 聚合（序号/权限摘要/总次数/后台次数/Top 事件）；保留缓存静默刷新
    LaunchedEffect(range, fgMode, view, advanced) {
        if (view != "APPS") return@LaunchedEffect
        if (!advanced) {
            appRows = emptyList()
            appLoaded = true
            return@LaunchedEffect
        }
        if (!appLoaded) appRows = emptyList()
        val computed = withContext(Dispatchers.Default) {
            val now = Instant.now()
            val z = ZoneId.systemDefault()
            val from = range.start(now, z).toEpochMilli()
            val rows = repo.permissionEventRows(null, from, now.toEpochMilli(), fgFilter)
            val labels = repo.allApps(range, now).associate { it.pkg to it.label }
            rows.filter { AppLabel.isPackageName(it.pkg) }.groupBy { it.pkg }.map { (pkg, list) ->
                val byOp = list.groupBy { it.op }
                val byCat = list.groupBy { behaviorCategory(it.op ?: "其他") }
                AppViewRow(
                    pkg = pkg,
                    label = labels[pkg] ?: pkg,
                    total = list.size,
                    bg = list.count { !it.foreground },
                    topOp = byOp.maxByOrNull { it.value.size }?.key,
                    topCount = byOp.values.maxOfOrNull { it.size } ?: 0,
                    catSummary = byCat.entries.sortedByDescending { it.value.size }.take(3).map { it.key },
                )
            }.sortedByDescending { it.total }
        }
        appRows = computed
        RecordsEventCache.appRows[cacheKey] = computed
        appLoaded = true
    }
    // 分类视图：权限事件按行为大类聚合；保留缓存静默刷新
    LaunchedEffect(range, fgMode, view, advanced) {
        if (view != "CATEGORIES") return@LaunchedEffect
        if (!advanced) {
            catRows = emptyList()
            catLoaded = true
            return@LaunchedEffect
        }
        if (!catLoaded) catRows = emptyList()
        val computed = withContext(Dispatchers.Default) {
            val now = Instant.now()
            val z = ZoneId.systemDefault()
            val from = range.start(now, z).toEpochMilli()
            val rows = repo.permissionEventRows(null, from, now.toEpochMilli(), fgFilter)
            buildCategoryViewRows(rows)
        }
        catRows = computed
        RecordsEventCache.catRows[cacheKey] = computed
        catLoaded = true
    }
    var timelineExpandedHour by rememberSaveable(range, fgMode) { mutableStateOf<String?>(null) }
    val emptyScope = when (fgMode) { 1 -> "前台"; 2 -> "后台"; else -> "" }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        // 底部一级页统一为大标题 + 右侧灰字统计，无返回箭头；子页面仍保留返回箭头
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("记录", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.weight(1f))
            Text(if (!advanced) "不可用" else if (!totalLoaded) "正在读取记录…" else if (loadingEvents) "共 $total 条 · 刷新中…" else "共 $total 条记录", fontSize = 13.sp, color = TextSub)
        }
        Spacer(Modifier.height(6.dp))
        if (!advanced && view != "TRAFFIC") {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp).alpha(0.45f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "不可用", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            color = TextSub, modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "需开启高级采集",
                            fontSize = 13.sp, color = TextSub, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        } else {
            Column(Modifier.padding(horizontal = 16.dp)) {
                if (totalLoaded || advanced) {
                    AppSegmentedControl(
                        labels = listOf("时间线", "应用", "分类", "流量"),
                        selectedIndex = when (view) { "APPS" -> 1; "CATEGORIES" -> 2; "TRAFFIC" -> 3; else -> 0 },
                        onSelect = { view = listOf("TIMELINE", "APPS", "CATEGORIES", "TRAFFIC")[it] },
                    )
                    Spacer(Modifier.height(10.dp))
                    RangeSwitcher(range, onChange = onRangeChange)
                    Spacer(Modifier.height(10.dp))
                    if (view != "TRAFFIC") {
                        // 统一分段样式：全部 / 前台 / 后台；流量页不做前后台拆分，不显示该筛选
                        AppSegmentedControl(
                            labels = listOf("全部", "前台", "后台"),
                            selectedIndex = fgMode,
                            onSelect = { fgMode = it },
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            if (totalLoaded || advanced) {
                when (view) {
                    "APPS" -> RecordsAppView(
                        rows = appRows,
                        shown = appShown,
                        emptyText = "该时间范围暂无${emptyScope}应用记录",
                        onShowMore = { appShown += 20 },
                        onOpenApp = onOpenApp,
                        stateKey = "RecordsAppView.${range.name}.$fgMode",
                        ready = appLoaded,
                    )
                    "CATEGORIES" -> RecordsCategoriesView(
                        rows = catRows,
                        emptyText = "该时间范围暂无${emptyScope}分类记录",
                        onOpenCategory = onOpenCategory,
                        stateKey = "RecordsCategoriesView.${range.name}.$fgMode",
                        ready = catLoaded,
                    )
                    "TRAFFIC" -> RecordsTrafficView(
                        traffic = traffic,
                        range = range,
                        onOpenNet = onOpenNet,
                        stateKey = "Screens.RecordsTrafficView.${range.name}.${if (advanced) "A" else "B"}",
                    )
                    else -> if (!eventsLoaded && flowState == null) {
                        LoadingState("正在读取时间线记录…", modifier = Modifier.fillMaxSize())
                    } else {
                        RecordsTimelineFlow(
                            events = events,
                            hasMore = false,
                            loadingMore = loadingEvents,
                            emptyText = "该时间范围暂无${emptyScope}记录",
                            onLoadMore = {},
                            onOpenEvent = onOpenEvent,
                            expandedHour = timelineExpandedHour,
                            onExpandedHourChange = { timelineExpandedHour = it },
                            stateKey = "RecordsTimeline.${range.name}.$fgMode",
                            ready = eventsLoaded,
                            preparedFlow = flowState,
                        )
                    }
                }
            }
        }
    }
}
/** 应用视图行数据（4B：记录页按 pkg 聚合权限事件）。 */
internal data class AppViewRow(
    val pkg: String,
    val label: String,
    val total: Int,
    val bg: Int,
    val topOp: String?,
    val topCount: Int,
    val catSummary: List<String>,
)
/** 分类视图行数据（4B：记录页按行为大类聚合权限事件）。 */
internal data class CatViewRow(
    val cat: String,
    val apps: Int,
    val total: Int,
    val bg: Int,
    val lastTs: Long,
)
/** 记录页分类视图聚合：固定输出 24 类；有记录的按总次数降序在前，0 次按固定分类顺序排后。 */
internal fun buildCategoryViewRows(rows: List<EventLogRow>): List<CatViewRow> {
    val grouped = rows.groupBy { behaviorCategory(it.op ?: "其他") }
    val active = grouped.map { (cat, list) ->
        CatViewRow(
            cat = cat,
            apps = list.map { it.pkg }.filter { AppLabel.isPackageName(it) }.distinct().size,
            total = list.size,
            bg = list.count { !it.foreground },
            lastTs = list.maxOf { it.ts },
        )
    }.sortedWith(
        compareByDescending<CatViewRow> { it.total }
            .thenBy { row -> BEHAVIOR_CATEGORIES.indexOf(row.cat).let { if (it < 0) Int.MAX_VALUE else it } }
    )
    val emptyCats = BEHAVIOR_CATEGORIES.filter { it !in grouped }.map { cat ->
        CatViewRow(cat = cat, apps = 0, total = 0, bg = 0, lastTs = 0L)
    }
    return active + emptyCats
}
/** 2C 时间线卡片流的合并组与小时桶状态（宿主需为 @Composable）。 */
@Composable
internal fun rememberRecordFlowState(events: List<EventLogRow>): RecordFlowState {
    val zone = ZoneId.systemDefault()
    val now = remember(events) { Instant.now() }
    val groups = remember(events) { mergeEventGroups(events, zone, now) }
    // 第 2 批第 1 项：不再顶部单列最新几条，全部按小时折叠（第一条即最新小时折叠行）
    val buckets = remember(groups) {
        val map = LinkedHashMap<String, MutableList<EventGroupRow>>()
        for (g in groups) {
            map.getOrPut(hourBucketLabel(g.firstTs, now, zone)) { mutableListOf() }.add(g)
        }
        map.toList()
    }
    return RecordFlowState(buckets)
}
/** 时间线卡片流的状态载体。 */
internal class RecordFlowState(
    val buckets: List<Pair<String, List<EventGroupRow>>>,
)
/** 2C 时间线卡片流的 LazyList 内容（小时折叠 + 加载更多 + 空态），供记录页/单应用/单分类共用，行为与 2C 完全一致。 */
internal fun LazyListScope.timelineFlowItems(
    state: RecordFlowState,
    expandedHour: String?,
    onToggleHour: (String?) -> Unit,
    hasMore: Boolean,
    loadingMore: Boolean,
    emptyText: String,
    onLoadMore: () -> Unit,
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit,
) {
    if (state.buckets.isEmpty()) {
        item { EmptyState(emptyText, modifier = Modifier.fillMaxWidth()) }
    } else {
        state.buckets.forEach { (label, gs) ->
            item(key = "b-$label") {
                val expanded = expandedHour == label
                HourSummaryRow(
                    label = label,
                    count = gs.sumOf { it.count },
                    summary = gs.first().let { "首条：${it.label} · ${it.detail}" },
                    expanded = expanded,
                    onToggle = { onToggleHour(if (expanded) null else label) },
                )
            }
            if (expandedHour == label) {
                items(gs, key = { "g-${it.type}-${it.pkg}-${eventKeyOf(it.type, it.op, it.detail)}-${it.firstTs}" }) { g ->
                    EventCard(
                        g, Instant.now(), ZoneId.systemDefault(),
                        onClick = eventClick(g, onOpenEvent)
                    )
                }
            }
        }
        if (hasMore) {
            item(key = "load-more") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    // 热区 ≥44dp：整颗按钮可点，不被底部导航/其它层挡住
                    TextButton(
                        enabled = !loadingMore,
                        onClick = onLoadMore,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                    ) {
                        Text(if (loadingMore) "加载中…" else "加载更多", fontSize = 13.sp, color = Primary)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
/** 记录页/单应用/单分类共用的 2C 时间线卡片流包装（行为与 2C 完全一致）。 */
@Composable
internal fun RecordsTimelineFlow(
    events: List<EventLogRow>,
    hasMore: Boolean,
    loadingMore: Boolean,
    emptyText: String,
    onLoadMore: () -> Unit,
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit,
    expandedHour: String?,
    onExpandedHourChange: (String?) -> Unit,
    stateKey: String,
    horizontalPadding: Dp = 16.dp,
    ready: Boolean = true,
    preparedFlow: RecordFlowState? = null,
) {
    val flow = preparedFlow ?: rememberRecordFlowState(events)
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        state = rememberPersistentLazyListState(stateKey, ready),
    ) {
        timelineFlowItems(flow, expandedHour, onExpandedHourChange, hasMore, loadingMore, emptyText, onLoadMore, onOpenEvent)
    }
}
/** 流量视图：系统 NetworkStats 汇总上传/下载 + 本地联网记录的去重地址数；不可用时明确说明原因。 */
@Composable
internal fun RecordsTrafficView(traffic: TrafficSummary?, onOpenNet: (String) -> Unit = {}, stateKey: String = "Screens.RecordsTrafficView.1", range: Range = Range.TODAY) {
    if (traffic == null) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("正在读取系统流量统计…", fontSize = 13.sp, color = TextSub)
        }
        return
    }
    // 只做降序：0=总流量 1=下载 2=上传 3=连接次数，默认总流量降序
    var sortMode by rememberSaveable { mutableStateOf(0) }
    var netFilter by rememberSaveable { mutableStateOf(0) } // 0全部 1Wi-Fi 2移动
    var selectedHour by rememberSaveable { mutableStateOf<Int?>(null) }
    val sortedRows = remember(traffic.rows, sortMode) {
        when (sortMode) {
            1 -> traffic.rows.sortedWith(compareByDescending<AppTrafficRow> { it.rxBytes }.thenByDescending { it.rxBytes + it.txBytes })
            2 -> traffic.rows.sortedWith(compareByDescending<AppTrafficRow> { it.txBytes }.thenByDescending { it.rxBytes + it.txBytes })
            3 -> traffic.rows.sortedWith(compareByDescending<AppTrafficRow> { it.connectionEvents }.thenByDescending { it.connections }.thenByDescending { it.rxBytes + it.txBytes })
            else -> traffic.rows.sortedByDescending { it.rxBytes + it.txBytes }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        state = rememberPersistentLazyListState(stateKey, ready = traffic != null),
    ) {
        if (traffic.unavailableReason == null) {
            item(key = "summary") {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text("本区间流量合计", fontSize = 11.sp, color = TextFaint)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                formatTrafficBytes(traffic.totalRxBytes + traffic.totalTxBytes),
                                fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "下载 ${formatTrafficBytes(traffic.totalRxBytes)} · 上传 ${formatTrafficBytes(traffic.totalTxBytes)}",
                                fontSize = 12.sp, color = TextSub, modifier = Modifier.padding(bottom = 3.dp)
                            )
                        }
                        if (traffic.sourceNote.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(traffic.sourceNote, fontSize = 10.sp, color = TextFaint)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        AppSegmentedControl(
                            labels = listOf("全部", "Wi-Fi", "移动网络"),
                            selectedIndex = netFilter,
                            onSelect = { netFilter = it },
                        )
                        Spacer(Modifier.height(8.dp))
                        val rx = when (netFilter) { 1 -> traffic.wifiRxBytes; 2 -> traffic.mobileRxBytes; else -> traffic.totalRxBytes }
                        val tx = when (netFilter) { 1 -> traffic.wifiTxBytes; 2 -> traffic.mobileTxBytes; else -> traffic.totalTxBytes }
                        Text(
                            when (netFilter) {
                                1 -> "Wi-Fi 流量：下载 ${formatTrafficBytes(rx)} · 上传 ${formatTrafficBytes(tx)}"
                                2 -> "移动网络流量：下载 ${formatTrafficBytes(rx)} · 上传 ${formatTrafficBytes(tx)}"
                                else -> "全部网络：Wi-Fi ${formatTrafficBytes(traffic.wifiRxBytes + traffic.wifiTxBytes)} · 移动 ${formatTrafficBytes(traffic.mobileRxBytes + traffic.mobileTxBytes)}"
                            },
                            fontSize = 12.sp, color = TextSub,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            when (range) {
                                Range.TODAY -> "今天 · 每小时流量趋势"
                                Range.WEEK -> "本周 · 每天流量趋势"
                                Range.MONTH -> "本月 · 每天流量趋势"
                                Range.ALL -> "总共 · 每周流量趋势"
                            },
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                        )
                        Spacer(Modifier.height(6.dp))
                        val selectedTrend = traffic.trendForFilter(netFilter)
                        if (selectedTrend.isEmpty()) {
                            Text("该时间范围暂无流量记录。", fontSize = 11.sp, color = TextFaint)
                        } else if (range == Range.TODAY) {
                            val totals = LongArray(24) { i ->
                                selectedTrend.getOrNull(i)?.let { it.rxBytes + it.txBytes } ?: 0L
                            }
                            if (totals.all { it == 0L }) {
                                Text("该时间范围暂无流量记录。", fontSize = 11.sp, color = TextFaint)
                            } else {
                                UsageBars(
                                    values = totals,
                                    valueLabel = " 流量",
                                    valueOf = { bytes -> formatTrafficBytes(bytes) },
                                    selectedHour = selectedHour,
                                    onSelect = { selectedHour = it },
                                    axisValueOf = { v -> formatTrafficBytes(v.toLong().coerceAtLeast(0L)) },
                                    labelWidth = 44.dp,
                                )
                            }
                        } else {
                            val points = selectedTrend.map { TrendPoint(it.label, it.rxBytes + it.txBytes) }
                            TrendBars(
                                points = points,
                                valueLabel = "流量",
                                valueOf = { bytes -> formatTrafficBytes(bytes) },
                                tickBaseMs = null,
                                axisValueOf = { bytes -> formatTrafficBytes(bytes) },
                                tickMaxOf = { raw -> niceTickMaxLong(raw) },
                                yAxisWidth = 44.dp,
                            )
                        }
                    }
                }
            }
            if (sortedRows.isNotEmpty()) {
                item(key = "sort") {
                    // 四个排序项全部只做降序，点击即切换；不提供升序
                    AppSegmentedControl(
                        labels = listOf("总流量", "下载", "上传", "连接次数"),
                        selectedIndex = sortMode,
                        onSelect = { sortMode = it },
                    )
                }
            }
        }
        if (traffic.unavailableReason != null) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("流量统计暂不可用", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Spacer(Modifier.height(6.dp))
                        Text(traffic.unavailableReason, fontSize = 12.sp, color = TextSub, textAlign = TextAlign.Center)
                    }
                }
            }
        } else if (sortedRows.isEmpty()) {
            item { EmptyState("该时间范围暂无流量记录：换更长时间范围，或确认监控已开启。", modifier = Modifier.fillMaxWidth()) }
        } else {
            items(sortedRows, key = { it.pkg }) { row -> TrafficRowItem(row, sortMode, onClick = { onOpenNet(row.pkg) }) }
            item {
                Text(
                    "注：系统 NetworkStats 的流量统计可能不含本机回环/局域网直连流量，具体以系统记录为准。",
                    fontSize = 10.sp, color = TextFaint, modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
@Composable
private fun TrafficRowItem(row: AppTrafficRow, sortMode: Int, onClick: () -> Unit) {
    // v2.3.0：卡片按当前排序项只显示对应指标，不夹带其他指标
    val (mainValue, subText) = when (sortMode) {
        1 -> formatTrafficBytes(row.rxBytes) to "下载"
        2 -> formatTrafficBytes(row.txBytes) to "上传"
        3 -> {
            if (row.connectionEvents > 0) "${row.connectionEvents} 次" to "连接次数"
            else "未采集" to "连接次数（本地暂无连接记录）"
        }
        else -> formatTrafficBytes(row.rxBytes + row.txBytes) to "总流量"
    }
    Card(Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(pkg = row.pkg, label = row.label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    subText, fontSize = 11.sp, color = TextSub
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                mainValue,
                fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Primary
            )
        }
    }
}
internal fun formatTrafficBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var idx = -1
    while (value >= 1024.0 && idx < units.size - 1) {
        value /= 1024.0
        idx++
    }
    return if (value >= 100.0) String.format(java.util.Locale.US, "%.0f %s", value, units[idx])
    else String.format(java.util.Locale.US, "%.1f %s", value, units[idx])
}
/** 4B 记录页应用视图：按 pkg 聚合权限事件（Top 20 + 查看更多）。 */
@Composable
internal fun RecordsAppView(
    rows: List<AppViewRow>,
    shown: Int,
    emptyText: String,
    onShowMore: () -> Unit,
    onOpenApp: (String) -> Unit,
    stateKey: String = "Screens.RecordsAppView.1",
    ready: Boolean = true,
) {
    val visible = rows.take(shown)
    val maxTotal = rows.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        state = rememberPersistentLazyListState(stateKey, ready = ready),
    ) {
        if (rows.isEmpty()) {
            item { EmptyState(emptyText, modifier = Modifier.fillMaxWidth()) }
        } else {
            visible.forEachIndexed { i, row ->
                item(key = row.pkg) {
                    AppViewRowItem(rank = i + 1, row = row, maxTotal = maxTotal, onOpenApp = onOpenApp)
                }
            }
            if (rows.size > shown) {
                item(key = "more") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = onShowMore) {
                            Text("查看更多", fontSize = 13.sp, color = Primary)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
/** 4B 记录页应用视图行：序号 / 图标 / 名称 / 权限摘要 / 总次数 / 进度条 / 后台次数 / Top 事件 / 箭头。 */
@Composable
private fun AppViewRowItem(rank: Int, row: AppViewRow, maxTotal: Int, onOpenApp: (String) -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onOpenApp(row.pkg) }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$rank", fontSize = 12.sp, color = TextFaint, modifier = Modifier.width(26.dp))
            AppIcon(pkg = row.pkg, label = row.label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Text("${row.total} 次", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Primary)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    buildString {
                        if (row.catSummary.isNotEmpty()) append(row.catSummary.joinToString(" · "))
                        if (row.bg > 0) append(if (isNotEmpty()) " · " else "").append("后台 ${row.bg} 次")
                    },
                    fontSize = 11.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                UsageProgressBar(value = row.total.toLong(), maxValue = maxTotal.toLong())
                Spacer(Modifier.height(4.dp))
                Text(
                    row.topOp?.let { "${opShortLabel(it)} ×${row.topCount}" } ?: "",
                    fontSize = 11.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Chevron()
        }
    }
}
/** 4B 记录页分类视图：按 categoryOpsShort 行为大类聚合权限事件。 */
@Composable
internal fun RecordsCategoriesView(
    rows: List<CatViewRow>,
    emptyText: String,
    onOpenCategory: (String) -> Unit,
    stateKey: String = "Screens.RecordsCategoriesView.1",
    ready: Boolean = true,
) {
    val maxTotal = rows.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        state = rememberPersistentLazyListState(stateKey, ready = ready),
    ) {
        item(key = "hint") {
            Text(
                "权限行为大类", fontSize = 11.sp, color = TextFaint,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
        if (rows.isEmpty()) {
            item { EmptyState(emptyText, modifier = Modifier.fillMaxWidth()) }
        } else {
            items(rows, key = { it.cat }) { row ->
                CatViewRowItem(row = row, maxTotal = maxTotal, onOpenCategory = onOpenCategory)
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
/** 4B 记录页分类视图行：主题色首字图标 / 分类名 / 覆盖应用数 / 总次数 / 进度条 / 后台次数 / 最近时间 / 箭头。 */
@Composable
private fun CatViewRowItem(row: CatViewRow, maxTotal: Int, onOpenCategory: (String) -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onOpenCategory(row.cat) }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CatCharIcon(row.cat)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.cat, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                        modifier = Modifier.weight(1f)
                    )
                    Chevron()
                }
                Spacer(Modifier.height(2.dp))
                Text("覆盖 ${row.apps} 个应用 · 总 ${row.total} 次", fontSize = 11.sp, color = TextFaint)
                Spacer(Modifier.height(6.dp))
                UsageProgressBar(value = row.total.toLong(), maxValue = maxTotal.toLong())
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (row.lastTs > 0L) "最近 ${fmtEventTime(row.lastTs, Instant.now(), ZoneId.systemDefault())}"
                        else "最近 暂无记录",
                        fontSize = 11.sp, color = TextSub
                    )
                    if (row.bg > 0) {
                        Spacer(Modifier.width(8.dp))
                        // 后台次数移到「最近时间」之后，统一黄色圆角徽标
                        Text(
                            "后台 ${row.bg} 次",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BgBadgeFg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(BgBadgeBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
/** 分类图标：浅主题色圆角底 + 蓝色单色类别图标（不硬编码色值）。 */
@Composable
private fun CatCharIcon(cat: String) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        CategoryIcon(cat, Modifier.size(22.dp), Primary)
    }
}
private fun eventClick(
    g: EventGroupRow,
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit,
): (() -> Unit)? =
    if (g.pkg.startsWith("system:")) null
    else {
        {
            onOpenEvent(
                g.type, g.pkg,
                eventKeyOf(g.type, g.op, g.detail),
                g.firstTs
            )
        }
    }
/** 记录页小时折叠摘要条：时段 / 记录数 / 主要应用事件摘要；展开只影响当前时段。 */
@Composable
private fun HourSummaryRow(
    label: String,
    count: Int,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onToggle() }
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(2.dp))
                Text(
                    "$count 条记录 · $summary",
                    fontSize = 12.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                if (expanded) "收起 ▴" else "展开 ▾",
                fontSize = 12.sp, color = Primary, fontWeight = FontWeight.SemiBold
            )
        }
    }
}
@Composable
fun FgBgBadge(foreground: Boolean) {
    val (bg, fg, txt) = if (foreground) {
        Triple(FgBadgeBg, FgBadgeFg, "前台")
    } else {
        Triple(BgBadgeBg, BgBadgeFg, "后台")
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(txt, fontSize = 11.sp, color = fg, fontWeight = FontWeight.Bold)
    }
}
// ---------- 设置 ----------
@Composable
fun SettingsScreen(
    repo: UsageRepository,
    onRules: () -> Unit,
    monitor: MonitorManager?,
    onPairing: () -> Unit,
    onHistory: () -> Unit = {},
    onPerms: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onExclusions: () -> Unit = {},
    onCapture: () -> Unit = {},
    onNotifications: () -> Unit = {},
    onData: () -> Unit = {},
    onWeekly: () -> Unit = {},
    onAbout: () -> Unit = {},
    themeMode: String = "system",
    onThemeMode: (String) -> Unit = {},
    hideRecent: Boolean = false,
    onHideRecent: (Boolean) -> Unit = {},
    hasNewVersion: Boolean = false,
    onAdvanced: () -> Unit = {},
    onDisplay: () -> Unit = {},
    onLanguage: () -> Unit = {},
    language: String = "system",
    onPrivacyRiskScan: () -> Unit = {},
    onNotificationStats: () -> Unit = {},
    onReminders: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val info by produceState<SyncInfo?>(null) { value = repo.syncInfo() }
    val mon by monitor?.state?.collectAsState() ?: remember { mutableStateOf(MonitorManager.UiState()) }
    val advanced = rememberAdvancedMode(monitor)
    val context = LocalContext.current
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "?"
    }
    var autostart by remember { mutableStateOf(monitor?.autostartEnabled ?: true) }
    LaunchedEffect(advanced) {
        autostart = monitor?.autostartEnabled ?: false
    }
    // 回到设置页即自愈：监控被系统清理/广播丢失停摆时，无需手动点「开始监控」
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, monitor) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) monitor?.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("Screens.SettingsScreen.1")).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Text("设置", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(8.dp))
        // ---- 组1：高级采集 ----
        if (monitor != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("高级采集", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    if (!advanced) {
                        Text("未开启", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Spacer(Modifier.height(4.dp))
                        Text("仅统计使用时长，权限与后台活动未采集", fontSize = 12.sp, color = TextFaint)
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onAdvanced,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("开启高级采集", fontSize = 15.sp) }
                    } else {
                        Text(
                            "当前通道：${methodLabel(mon.method)}",
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = onAdvanced,
                                modifier = Modifier.weight(1f),
                            ) { Text("高级采集设置", fontSize = 14.sp) }
                            Button(
                                onClick = {
                                    monitor.stop()
                                    android.widget.Toast.makeText(context, "已停止高级采集，回到基础模式", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !mon.starting
                            ) { Text("停止监控", fontSize = 14.sp) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        // ---- 组2：采集与白名单 ----
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("采集与白名单", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                SettingsSectionRow(
                    label = "监控白名单",
                    secondLine = if (advanced) "忽略这些应用的采集与提醒" else "需开启高级采集",
                    onClick = onExclusions,
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "采集开关",
                    secondLine = if (advanced) "权限访问 · 网络连接 · 异常检测" else "需开启高级采集",
                    onClick = onCapture,
                    enabled = advanced,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // ---- 组3：提醒与自启 ----
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("提醒与自启", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                SettingsSectionRow(
                    label = "提醒设置",
                    secondLine = if (advanced) "常驻通知 · 风险阈值 · 免打扰时段" else "需开启高级采集",
                    onClick = onNotifications,
                    enabled = advanced,
                )
                SettingsDivider()
                SwitchRow(
                    label = "监控自启",
                    secondLine = if (advanced) "开机后自动开始监控" else "需开启高级采集",
                    checked = if (advanced) autostart else false,
                    onCheckedChange = { enabled ->
                        autostart = enabled
                        monitor?.autostartEnabled = enabled
                    },
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "提醒与目标",
                    secondLine = "屏幕时间目标、夜间使用、休息提醒、久未使用与新装提示等（默认关闭）",
                    onClick = onReminders,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // ---- 组4：数据 ----
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("数据", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                info?.let {
                    val last = it.lastSyncTs?.let { ts -> fmtDateTime(ts) } ?: "从未同步"
                    Text("上次同步：$last · 记录 ${it.eventCount} 条 · 异常 ${it.abnormalCount} 条",
                        fontSize = 12.sp, color = TextFaint,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                SettingsSectionRow(
                    label = "数据管理",
                    secondLine = "导出记录、应用备份、数据保留与清空",
                    onClick = onData
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "隐私周报",
                    secondLine = if (advanced) "每周隐私健康报告与深夜活动" else "需开启高级采集",
                    onClick = onWeekly,
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "系统历史",
                    secondLine = if (advanced) "系统自己保留的权限访问记录（监测开始前）" else "需开启高级采集",
                    onClick = onHistory,
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "隐私仪表盘",
                    secondLine = if (advanced) "按权限类别总览与一键管理" else "需开启高级采集",
                    onClick = onPrivacy,
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "应用敏感权限",
                    secondLine = "查看应用被授予的敏感权限，一键跳转系统设置",
                    onClick = onPerms
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "通知统计",
                    secondLine = if (advanced) "按应用统计通知数量与最频繁应用" else "需开启高级采集",
                    onClick = onNotificationStats,
                    enabled = advanced,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "隐私风险扫描",
                    secondLine = if (advanced) "已声明敏感权限 + 调用次数与风险分" else "已声明敏感权限清单与风险等级",
                    onClick = onPrivacyRiskScan
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // ---- 组5：界面（v2.3.0：深色模式移入独立「显示」页，新增「语言」入口） ----
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("界面", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                SettingsSectionRow(
                    label = "显示",
                    secondLine = "深色模式",
                    onClick = onDisplay,
                )
                SettingsDivider()
                SettingsSectionRow(
                    label = "语言",
                    secondLine = when (language) {
                        "zh" -> "简体中文"
                        else -> "跟随系统（简体中文）"
                    },
                    onClick = onLanguage,
                )
                SettingsDivider()
                SwitchRow(
                    label = "隐藏最近任务",
                    secondLine = "最近任务与截图不显示本应用内容",
                    checked = hideRecent,
                    onCheckedChange = onHideRecent,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // ---- 组6：关于 ----
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("关于", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                SettingsSectionRow(label = "风险分计算规则", secondLine = "查看完整加分规则", onClick = onRules)
                SettingsDivider()
                SettingsSectionRow(
                    label = "关于本应用",
                    secondLine = "版本 v$versionName",
                    onClick = onAbout,
                    trailing = {
                        if (hasNewVersion) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .background(UpdateRed, CircleShape)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("有新版本", fontSize = 12.sp, color = UpdateRed)
                            }
                        }
                    },
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
/** 设置分组内分隔线：与组标题/行文字左缘对齐，左右各留 16dp。 */
@Composable
private fun SettingsDivider() {
    InsetDivider()
}
// ---------- 无线调试配对 ----------
@Composable
fun PairingScreen(
    monitor: MonitorManager,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state by monitor.pairingState.collectAsState()
    val trust by monitor.pairingTrust.collectAsState()
    val failure by monitor.pairingFailure.collectAsState()
    var code by rememberSaveable { mutableStateOf("") }
    var autoSubmitted by rememberSaveable { mutableStateOf("") }
    var confirmUnpair by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 授权结果在用户下一次点击「开始配对」时生效 */ }
    val inFlow = state == PairingState.DISCOVERING || state == PairingState.AWAITING_CODE || state == PairingState.PAIRING
    val connectionFailed = failure in setOf(
        AirPairingFailure.LOCAL_ADB_CONNECTION_FAILED, AirPairingFailure.ADB_CONNECTION_FAILED,
        AirPairingFailure.ADB_ENDPOINT_UNREACHABLE, AirPairingFailure.WIRELESS_DEBUGGING_OFF,
        AirPairingFailure.WIFI_UNAVAILABLE
    )
    // 自动配对：应用在后台排队提交，规避 MIUI 切页杀配对会话。
    LaunchedEffect(state, code, failure, trust) {
        if (code.length == 6 && trust != PairingTrustState.PAIRED) {
            val canAuto = autoSubmitted != code ||
                (failure != null && state == PairingState.DISCOVERING)
            if (canAuto) {
                if (state == PairingState.IDLE) {
                    monitor.pairing.startRequiredPairing(
                        com.usageguard.core.adb.AirModePairingManager.PairingInput.APP
                    )
                }
                if (state == PairingState.DISCOVERING || state == PairingState.AWAITING_CODE) {
                    if (monitor.pairing.submitInAppPairingCode(code)) autoSubmitted = code
                }
            }
        }
    }
    fun openDeveloperOptions() {
        runCatching {
            val highlight = "toggle_adb_wireless"
            val args = Bundle().apply { putString(":settings:fragment_args_key", highlight) }
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .putExtra(":settings:fragment_args_key", highlight)
                    .putExtra(":settings:show_fragment_args", args)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
    fun startNotificationPairing() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (monitor.startPairing(
                com.usageguard.core.adb.AirModePairingManager.PairingInput.NOTIFICATION
            )
        ) {
            monitor.preparePairingSettings()
            openDeveloperOptions()
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("无线调试配对", fontSize = 15.sp, color = TextSub)
                Spacer(Modifier.height(6.dp))
                val trustText = when (trust) {
                    PairingTrustState.PAIRED -> "已配对"
                    PairingTrustState.PAIRING_REQUIRED -> "需要重新配对"
                    else -> "未配对"
                }
                Text("状态：${trustText}（${state.name}）", fontSize = 13.sp, color = TextMain)
                Spacer(Modifier.height(4.dp))
                val statusText = when {
                    trust == PairingTrustState.PAIRED -> "配对成功，可以开始监控了"
                    trust == PairingTrustState.PAIRING_REQUIRED -> "检测到调试密钥已失效，请重新配对"
                    state == PairingState.DISCOVERING -> "正在查找配对服务…"
                    state == PairingState.AWAITING_CODE -> "请在系统「无线调试」弹窗出现后，在通知里输入配对码"
                    state == PairingState.PAIRING -> "正在配对…"
                    state == PairingState.CONNECTING -> "正在连接…"
                    else -> "点击下方「开始配对」"
                }
                Text(statusText, fontSize = 13.sp, color = TextSub)
                failure?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("失败：${it.name}", fontSize = 12.sp, color = PrimaryDark)
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(
                                android.content.Context.CLIPBOARD_SERVICE
                            ) as android.content.ClipboardManager
                            cm.setPrimaryClip(
                                android.content.ClipData.newPlainText(
                                    "pairing", monitor.pairingDiagnostics()
                                )
                            )
                            android.widget.Toast.makeText(
                                context, "诊断信息已复制", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) { Text("复制诊断信息", fontSize = 13.sp) }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "1. 打开手机「开发者选项 → 无线调试」并确认开启\n" +
                        "2. 点「使用配对码配对设备」，记下 6 位配对码\n" +
                        "3. 在通知里输入配对码（应用在后台自动完成配对）",
                    fontSize = 13.sp, color = TextSub, lineHeight = 20.sp
                )
                Spacer(Modifier.height(10.dp))
                // 手动输入入口（备用）：与自动提交互补
                OutlinedTextField(colors = appTextFieldColors(),
                    value = code,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) code = it },
                    label = { Text("配对码（备用）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                val ok = monitor.pairing.startRequiredPairing(com.usageguard.core.adb.AirModePairingManager.PairingInput.APP)
                                if (ok && code.length == 6) monitor.pairing.submitInAppPairingCode(code)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("配对", fontSize = 15.sp) }
                    Button(onClick = { monitor.pairing.stopInAppPairing() }, modifier = Modifier.weight(1f)) {
                        Text("取消", fontSize = 15.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // 底部动作：配对中→取消；连接失败→重试；已配对→完成；否则→开始配对
        when {
            inFlow -> Button(
                onClick = { monitor.cancelPairing() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("取消配对", fontSize = 15.sp) }
            connectionFailed && trust != PairingTrustState.PAIRED -> Button(
                onClick = { monitor.retryWirelessConnection() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("重试连接", fontSize = 15.sp) }
            trust == PairingTrustState.PAIRED -> {
                Button(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("完成", fontSize = 15.sp) }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { confirmUnpair = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("解除配对", fontSize = 14.sp, color = PrimaryDark) }
            }
            else -> Button(
                onClick = { startNotificationPairing() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("开始配对（通知输入）", fontSize = 15.sp) }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (confirmUnpair) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            title = { Text("解除配对？") },
            text = { Text("解除后需重新配对才能通过无线调试启动监控。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        monitor.unpair()
                        confirmUnpair = false
                    }
                ) { Text("解除", color = PrimaryDark) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpair = false }) { Text("取消") }
            }
        )
    }
}
// ---------- 主页辅助（v1.5.1） ----------
/** 监控状态条：有数据=运行中（绿点+上次同步），无数据=未运行（灰点，点击去设置）。 */
@Composable
private fun HomeStatusBar(
    sync: SyncInfo?,
    monitor: MonitorManager?,
    advanced: Boolean = true,
    onClick: () -> Unit,
    onOpenAdvanced: () -> Unit = {},
) {
    val monState by monitor?.state?.collectAsState()
        ?: remember { mutableStateOf(MonitorManager.UiState()) }
    var showBasicInfo by remember { mutableStateOf(false) }
    if (!advanced) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Primary.copy(alpha = 0.08f))
                .clickable { showBasicInfo = true }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Primary)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "基础模式 · 仅统计使用时长",
                style = tnum(TextStyle(fontSize = 13.sp)),
                color = PrimaryDark,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text("了解", fontSize = 13.sp, color = Primary)
        }
        if (showBasicInfo) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showBasicInfo = false },
                title = { Text("基础模式", fontSize = 17.sp) },
                text = {
                    Text(
                        "基础模式只使用系统「使用情况访问」统计屏幕使用时长、应用列表和电量，不采集权限调用与网络活动。\n\n" +
                            "开启高级采集后，可以查看权限调用记录、后台行为、网络活动、风险分析，以及逐应用 mAh 耗电统计（需要 Root / 无线调试 / Shizuku 之一）。",
                        fontSize = 14.sp, color = TextMain, lineHeight = 21.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showBasicInfo = false
                        onOpenAdvanced()
                    }) { Text("去开启高级采集", color = Primary) }
                },
                dismissButton = {
                    TextButton(onClick = { showBasicInfo = false }) { Text("关闭") }
                }
            )
        }
        return
    }
    // 以真实运行态为准：进程被杀 / 未开始监控时如实显示「未运行」，
    // 不再仅凭历史同步时间（lastSyncTs）判定运行中（那会在重启后残留“监控运行中”假象）。
    val running = monState.running
    var showDetail by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (running) HomeStatusRunningBg else HomeStatusStoppedBg)
            .clickable { showDetail = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (running) HomeStatusRunningDot else HomeStatusStoppedDot)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (running) "监控运行中 · 累计已采集 ${sync?.eventCount ?: 0} 条"
                else monState.problem?.let { "监控已停止：$it" } ?: "监控未运行 · 点击查看监控详情",
                style = tnum(TextStyle(fontSize = 13.sp)),
                color = if (running) HomeStatusRunningText else TextSub,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (running) {
                val updatedAt = monState.lastSyncAt.takeIf { it > 0L } ?: sync?.lastSyncTs?.takeIf { it > 0L }
                Text(
                    if (updatedAt != null) "更新于 ${fmtDateTime(updatedAt)}" else "等待采集数据",
                    style = tnum(TextStyle(fontSize = 11.sp)), color = HomeStatusRunningText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (running) {
            Text("详情", fontSize = 13.sp, color = Primary)
        }
    }
    if (showDetail) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDetail = false },
            title = { Text("监控详情", fontSize = 17.sp) },
            text = {
                Column {
                    Text("通道：${methodLabel(monState.method)}", fontSize = 14.sp, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    Text("状态：${if (running) "运行中" else "未运行"}", fontSize = 14.sp, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    if (!running && monState.problem != null) {
                        Text("问题：${monState.problem}", fontSize = 14.sp, color = TextMain)
                        Spacer(Modifier.height(6.dp))
                    }
                    Text("累计已采集：${sync?.eventCount ?: 0} 条记录 · 本次运行 ${monState.eventCount} 条事件", fontSize = 14.sp, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    val lastSync = monState.lastSyncAt.takeIf { it > 0L } ?: sync?.lastSyncTs?.takeIf { it > 0L }
                    Text("上次同步：${lastSync?.let { fmtDateTime(it) } ?: "尚未同步"}", fontSize = 14.sp, color = TextMain)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDetail = false
                    if (running) {
                        monitor?.stop()
                        android.widget.Toast.makeText(context, "已停止监控", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch { monitor?.start() }
                        android.widget.Toast.makeText(context, "正在启动监控…", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text(
                        if (running) "停止监控" else "开始监控",
                        color = if (running) com.usageguard.ui.theme.riskColor(com.usageguard.domain.RiskLevel.DANGEROUS) else Primary
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDetail = false }) { Text("关闭") }
            }
        )
    }
}
private fun methodLabel(m: MonitorManager.Method?): String = when (m) {
    MonitorManager.Method.ROOT -> "Root"
    MonitorManager.Method.WIRELESS -> "无线调试"
    MonitorManager.Method.SHIZUKU -> "Shizuku"
    else -> "未选择"
}
/** 主页三数据小统计（应用 / 权限调用 / 风险应用）。 */
@Composable
private fun MiniStat(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Card(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).alpha(if (enabled) 1f else 0.45f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(4.dp))
            Text(value, style = tnum(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)), color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
@Composable
private fun plugShort(charging: Boolean?): String = when (charging) {
    true -> "充电中"
    false -> "未充电"
    else -> "读取中…"
}
private fun plugTypeName(plugType: Int?): String = when (plugType) {
    1 -> "交流"
    2 -> "USB"
    4 -> "无线"
    8 -> "底座"
    else -> "充电"
}