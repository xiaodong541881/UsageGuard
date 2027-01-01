package com.usageguard.ui.screens

import android.content.BroadcastReceiver

import com.usageguard.ui.theme.Field
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.usageguard.data.repo.AppPowerUsageDisplay
import com.usageguard.data.repo.AppProfileRow
import com.usageguard.data.repo.BatteryAppDayRow
import com.usageguard.data.repo.BatteryAppRow
import com.usageguard.data.repo.BatteryDayRow
import com.usageguard.data.repo.BatteryHealth
import com.usageguard.data.repo.PowerCaliberInfo
import com.usageguard.data.repo.BatteryStateRow
import com.usageguard.data.repo.ChargingStatus
import com.usageguard.data.repo.PowerRawBase
import com.usageguard.data.repo.buildPowerRows
import com.usageguard.data.repo.resolveAppActivityDisplay
import com.usageguard.data.repo.UsageRepository
import com.usageguard.domain.BatteryMath
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.ChartBubbleContent
import com.usageguard.ui.common.ChartBubbleZone
import com.usageguard.ui.common.ChartGrid
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.UsageBars
import com.usageguard.ui.common.UsageHeader
import com.usageguard.ui.common.UsageProgressBar
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.niceTickMax
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.ChargeColor
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 电池主页：电量头部卡 + 每日用量卡 + 应用活动卡 + 入口行。 */
@Composable
fun BatteryHomeScreen(
    repo: UsageRepository,
    onOpenBatteryUsage: () -> Unit,
    onOpenApp: (String) -> Unit,
    refreshKey: Long,
    now: Instant = Instant.now(),
    onOpenAdvanced: () -> Unit = {},
    monitor: MonitorManager? = null,
    onOpenDiagnosis: () -> Unit = {},
    onOpenStandby: () -> Unit = {},
) {
    val advanced = rememberAdvancedMode(monitor)
    val zone: ZoneId = remember { ZoneId.systemDefault() }
    val pageNow = remember { now }
    val today: String = remember { BatteryMath.DAY_FMT.format(pageNow.atZone(zone).toLocalDate()) }
    val weekStart: String = remember(today) { BatteryMath.DAY_FMT.format(java.time.LocalDate.parse(today).minusDays(6)) }
    val context = LocalContext.current
    // 进入页面加载一次电量与电池统计；停留期间不重查重数据，仅靠系统电量广播轻量更新顶部电量卡
    var state by remember { mutableStateOf<BatteryStateRow?>(null) }
    LaunchedEffect(refreshKey, repo) {
        val loaded = runCatching { repo.currentBatteryState(pageNow) }.getOrNull()
        if (loaded != null) state = loaded
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                if (intent?.action != android.content.Intent.ACTION_BATTERY_CHANGED) return
                val lv = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val sc = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                val level = if (lv >= 0 && sc > 0) lv * 100 / sc else null
                val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == android.os.BatteryManager.BATTERY_STATUS_FULL
                val plug = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
                state = state?.copy(level = level, charging = charging, plugType = plug)
                    ?: BatteryStateRow(level, charging, plug, null, null)
            }
        }
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        val registered = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }.getOrNull()
        onDispose {
            if (registered != null) runCatching { context.unregisterReceiver(receiver) }
        }
    }
    val days by produceState<List<BatteryDayRow>?>(null, refreshKey, today) {
        value = runCatching { repo.batteryDaysBetween(weekStart, today, pageNow) }.getOrNull()
    }
    val powerCard by produceState<AppPowerUsageDisplay?>(null, refreshKey, advanced) {
        if (!advanced) {
            value = null
            return@produceState
        }
        value = runCatching { repo.appPowerUsageCard(pageNow) }.getOrNull()
    }
    val health by produceState<BatteryHealth?>(null, refreshKey) {
        value = runCatching { repo.batteryHealth(pageNow) }.getOrNull()
    }
    var caliber by remember { mutableStateOf("full") }
    var calInfo by remember { mutableStateOf<PowerCaliberInfo?>(null) }
    LaunchedEffect(refreshKey, advanced) {
        if (!advanced) {
            calInfo = null
            return@LaunchedEffect
        }
        caliber = runCatching { repo.powerCaliber() }.getOrDefault("full")
        calInfo = runCatching { repo.powerCaliberInfo(pageNow) }.getOrNull()
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("BatteryScreens.BatteryHomeScreen.1"))
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        BatteryLevelCard(state)
        Spacer(Modifier.height(12.dp))
        if (advanced || health != null) {
            BatteryHealthCard(health)
        } else {
            BatteryGuideCard(title = "电池健康")
        }
        Spacer(Modifier.height(12.dp))
        // v2.4.0：电池健康与每日耗电之间放双入口卡（耗电诊断 / 待机耗电监测），原首页工具箱删除
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.weight(1f).clickable { onOpenDiagnosis() }.padding(vertical = 14.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("耗电诊断", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(3.dp))
                    Text("应用 / 系统耗电", fontSize = 11.sp, color = TextFaint)
                }
                Box(Modifier.width(1.dp).height(46.dp).background(Field).align(Alignment.CenterVertically))
                Column(
                    Modifier.weight(1f).clickable { onOpenStandby() }.padding(vertical = 14.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("待机耗电监测", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(3.dp))
                    Text("熄屏待机记录", fontSize = 11.sp, color = TextFaint)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        DailyDrainCard(days, today, pageNow, zone)
        Spacer(Modifier.height(12.dp))
        if (advanced) {
            val card = powerCard
            val lastUnplugText = calInfo?.lastUnplugAt?.let { fmtDateTime(it) }
            val activityNote = when {
                card == null -> null
                card.fallbackFromFull ->
                    "刚充满电，暂展示自上次拔电以来累计" + (lastUnplugText?.let { "（基准 $it）" } ?: "")
                card.effectiveCaliber == "unplug" ->
                    "自上次拔电以来累计" + (lastUnplugText?.let { "（基准 $it）" } ?: "")
                else -> "自上次充满以来累计"
            }
            val activityEmptyText = if (card?.justFullPlugged == true) {
                "刚充满电，暂无自上次充满后的耗电；可在应用电池用量页切换「上次拔电」查看"
            } else {
                "暂无逐应用耗电明细（请确认已授予 Root 且 dumpsys batterystats 可用）"
            }
            AppActivityCard(
                apps = card?.rows,
                onOpenApp = onOpenApp,
                caliber = card?.effectiveCaliber ?: caliber,
                caliberNote = activityNote,
                emptyText = activityEmptyText,
            )
        } else {
            AppActivityCard(
                apps = null,
                onOpenApp = onOpenApp,
                caliber = "full",
                caliberNote = null,
                emptyText = "",
                locked = true,
            )
        }
        Spacer(Modifier.height(12.dp))
        BatteryEntriesRow(onOpenBatteryUsage)
        Spacer(Modifier.height(24.dp))
    }
}

/** 基础模式电池引导卡（禁用态：不提供点击入口）。 */
@Composable
private fun BatteryGuideCard(title: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp).alpha(0.45f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
            Spacer(Modifier.height(8.dp))
            Text(
                "需开启高级采集",
                fontSize = 13.sp, color = TextSub,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 电量头部卡。 */
@Composable
private fun BatteryLevelCard(state: BatteryStateRow?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("当前电量", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state?.level?.let { "$it%" } ?: "读取中…",
                    style = tnum(MaterialTheme.typography.headlineMedium),
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    plugText(state?.charging, state?.plugType),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state?.charging == true) ChargeColor else TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            UsageProgressBar(
                value = (state?.level ?: 0).toLong(),
                maxValue = 100L,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            val sub = "上次充满时间 " + when {
                state == null -> "读取中…"
                state.lastFullChargeAt != null -> fmtFullChargeTime(state.lastFullChargeAt)
                state.charging == true && state.level == 100 -> "当前已充满（充电中）"
                else -> "系统未记录完整充电时刻"
            }
            Text(sub, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint)
        }
    }
}

/** 电池健康卡：power_supply 节点真实读取（健康度 / 循环次数 / 温度 / 电压 / 状态原文）；
 *  通道不可用或节点不可读时如实显示原因，不编造数值。 */
@Composable
private fun BatteryHealthCard(health: BatteryHealth?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("电池健康", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            if (health == null) {
                Text(
                    "正在读取电池信息…",
                    style = MaterialTheme.typography.labelMedium, color = TextSub
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val hp = health.healthPercent
                    Text(
                        hp?.let { "$it%" } ?: "系统未提供",
                        style = if (hp != null) tnum(MaterialTheme.typography.headlineMedium)
                        else MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (hp != null) TextMain else TextSub,
                    )
                    Spacer(Modifier.width(12.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        healthTextOf(health.healthText),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (health.healthText?.equals("Good", true) == true) Primary else TextSub,
                        maxLines = 1, softWrap = false,
                    )
                }
                Spacer(Modifier.height(6.dp))
                val cycleLine = if (health.cycleCount != null) {
                    "循环次数：${health.cycleCount}次"
                } else {
                    "循环次数：系统未提供"
                }
                Text(
                    cycleLine,
                    style = tnum(MaterialTheme.typography.labelMedium), color = TextSub,
                )
                Spacer(Modifier.height(8.dp))
                val temp = health.tempC?.let { "%.1f℃".format(it) } ?: "系统未提供"
                val volt = health.voltageV?.let { "%.2f V".format(it) } ?: "系统未提供"
                val caps = buildString {
                    append("设计容量 ")
                    if (health.chargeFullDesignMah != null) {
                        append("${health.chargeFullDesignMah} mAh")
                        if (health.chargeFullDesignAltMah != null) append("（出厂）")
                    } else {
                        append("系统未提供")
                    }
                    health.chargeFullDesignAltMah?.let { append(" · $it mAh（系统估算）") }
                    append(" · 当前满充 ${health.chargeFullMah?.let { "$it mAh" } ?: "系统未提供"}")
                    health.chargeCounterMah?.let { append(" · 当前电量 $it mAh") }
                }
                Text(
                    "温度 $temp · 电压 $volt" + (health.technology?.let { " · $it" } ?: ""),
                    style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint
                )
                Spacer(Modifier.height(2.dp))
                Text(caps, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint)
            }
        }
    }
}

/** health 节点原文 → 中文（未知值原样展示）。 */
private fun healthTextOf(raw: String?): String = when (raw?.lowercase()) {
    "good" -> "状态良好"
    "dead" -> "电池损坏"
    "overheat" -> "过热"
    "cold" -> "过冷"
    "over voltage" -> "过压"
    "failure" -> "异常"
    "unknown" -> "状态未提供"
    null -> "状态未提供"
    else -> "状态：$raw"
}

/** 每日用量卡：较昨日增减 + 平均 + 近 7 天柱状图（气泡交互）。 */
@Composable
private fun DailyDrainCard(
    days: List<BatteryDayRow>?,
    today: String,
    now: Instant,
    zone: ZoneId,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("每日耗电", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            if (days.isNullOrEmpty()) {
                EmptyState("暂无电池数据：先在设置里开启高级采集并让无线调试或 Root 通道可用，插拔一次电源后再查看。")
                return@Column
            }
            val cur = days.firstOrNull { it.dayId == today }?.drainPercent
            val todayHasData = cur != null
            // 严格取昨天：不能拿列表里最早一天冒充昨天（首页与应用页必须同一口径）
            val yesterdayId = java.time.LocalDate.parse(today).minusDays(1).format(BatteryMath.DAY_FMT)
            val prev = days.firstOrNull { it.dayId == yesterdayId }?.drainPercent
            val delta = BatteryMath.deltaPoints(cur, prev)
            // 过去 N 天平均不含今天
            val pastDrains = days.filter { it.dayId < today }.map { it.drainPercent }
            val avg = BatteryMath.averageOfLast(pastDrains, 7, 1)
            val vs = if (!todayHasData) null else BatteryMath.vsAverage(cur, BatteryMath.averageOfLast(pastDrains, 7, 3))
            val hourFmt = DateTimeFormatter.ofPattern("HH:mm")
            // 今日还没有耗电记录时明确说明系统尚未生成今日数据，不笼统说“历史不足”
            val vsText = when {
                !todayHasData -> "今天暂无可用的耗电统计（系统尚未生成今日数据）"
                vs == null -> "暂无足够历史数据（需至少 3 天快照）"
                vs.kind == BatteryMath.VsKind.LESS -> "截至 ${hourFmt.format(now.atZone(zone))}，今天使用电量比往常少 ${vs.percent}%"
                vs.kind == BatteryMath.VsKind.MORE -> "截至 ${hourFmt.format(now.atZone(zone))}，今天使用电量比往常多 ${vs.percent}%"
                vs.kind == BatteryMath.VsKind.SAME -> "截至 ${hourFmt.format(now.atZone(zone))}，今天使用电量与往常持平"
                else -> "暂无足够历史数据（需至少 3 天快照）"
            }
            Text(vsText, style = tnum(MaterialTheme.typography.labelMedium), color = TextSub)
            Spacer(Modifier.height(2.dp))
            val deltaText = when {
                !todayHasData -> if (prev != null) "今天暂无数据 · 昨天全天 ${prev}%" else "今天暂无数据 · 昨天也无记录"
                delta == null -> "较昨日全天 暂无足够历史数据"
                delta == 0 -> "较昨日全天 持平"
                else -> "较昨日全天 ${if (delta > 0) "+" else ""}$delta%"
            }
            Text(deltaText, style = tnum(MaterialTheme.typography.labelMedium), color = TextSub)
            avg?.let {
                Spacer(Modifier.height(2.dp))
                Text("近 7 天平均 ${it}%", style = tnum(MaterialTheme.typography.labelMedium), color = TextSub)
            }
            Spacer(Modifier.height(12.dp))
            val dLabels = days.map { if (it.dayId == today) "今天" else it.dayId.takeLast(5) }
            val dValues = days.map { it.drainPercent }
            DayDrainBars(
                labels = dLabels,
                values = dValues,
                valueLabel = "耗电",
                valueOf = { v -> "$v%" },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text("* 今天为截至当前", style = MaterialTheme.typography.labelSmall, color = TextFaint)
        }
    }
}

/** 应用活动 Top 5 卡。 */
@Composable
private fun AppActivityCard(
    apps: List<BatteryAppRow>?,
    onOpenApp: (String) -> Unit,
    caliber: String,
    caliberNote: String?,
    emptyText: String,
    emptyActionText: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    locked: Boolean = false,
) {
    val calLabel = if (caliber == "unplug") "（自上次拔电）" else "（自上次充满）"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp).alpha(if (locked) 0.45f else 1f)) {
            Text(
                "应用活动（耗电估算）",
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                color = if (locked) TextSub else TextMain
            )
            if (locked) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "需开启高级采集",
                    fontSize = 13.sp, color = TextSub,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                )
                return@Column
            }
            if (!caliberNote.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(caliberNote, fontSize = 11.sp, color = TextFaint)
            }
            Spacer(Modifier.height(4.dp))
            if (apps.isNullOrEmpty()) {
                EmptyState(emptyText)
                if (emptyActionText != null && onEmptyAction != null) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onEmptyAction, modifier = Modifier.fillMaxWidth()) {
                        Text(emptyActionText, fontSize = 14.sp)
                    }
                }
                return@Column
            }
            apps.take(5).forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenApp(row.pkg) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(row.pkg, row.label, size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextMain,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        val bgText = row.bgMs?.let { "${fmtDuration(it)}$calLabel" } ?: "系统未提供"
                        val fgText = row.fgMs?.let { "屏幕活跃 ${fmtDuration(it)}" }
                            ?: "耗电 ${row.totalMah?.let { if (row.estimated) "约 $it mAh（估算）" else "$it mAh" } ?: "未计量"}"
                        Text(
                            "$fgText · 后台 $bgText",
                            style = tnum(MaterialTheme.typography.labelSmall),
                            color = TextSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    row.totalPercent?.let {
                        Spacer(Modifier.width(8.dp))
                        Text("$it%", style = tnum(MaterialTheme.typography.labelLarge), fontWeight = FontWeight.Bold, color = TextMain)
                    }
                    Chevron()
                }
            }
        }
    }
}

/** 电池入口行（不做独立页面）。 */
@Composable
private fun BatteryEntriesRow(
    onOpenBatteryUsage: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            BatteryEntry("查看所有电池用量", value = null, onClick = onOpenBatteryUsage)
        }
    }
}

@Composable
private fun BatteryEntry(title: String, value: String?, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = TextMain)
        Spacer(Modifier.weight(1f))
        value?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = TextSub)
            Spacer(Modifier.width(6.dp))
        }
        if (onClick != null) {
            Chevron()
        }
    }
}

/** 电池用量详情：近 7 天 + 按小时（含充电段标记）+ 屏幕活跃/闲置。 */
@Composable
fun BatteryUsageScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenBatteryApps: () -> Unit,
    refreshKey: Long,
    now: Instant = Instant.now(),
) {
    val zone: ZoneId = remember { ZoneId.systemDefault() }
    val today: String = remember(now) { BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate()) }
    val weekStart: String = remember(today) { BatteryMath.DAY_FMT.format(java.time.LocalDate.parse(today).minusDays(6)) }
    val days by produceState<List<BatteryDayRow>?>(null, refreshKey) {
        value = runCatching { repo.batteryDaysBetween(weekStart, today, now) }.getOrNull()
    }
    val hours by produceState<List<BatteryMath.HourDrain>?>(null, refreshKey) {
        value = runCatching { repo.batteryHourRows(today, now) }.getOrNull()
    }
    val activeMs by produceState<Long>(0L, refreshKey) {
        value = runCatching { repo.usageAppsBetween(today, today, now).sumOf { it.usageMs } }.getOrNull() ?: 0L
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("BatteryScreens.BatteryUsageScreen.1"))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(
            onBack = onBack,
            title = "电池用量",
        )
        Column {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("近 7 天每日耗电", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    val dayList = days
                    if (dayList == null || dayList.isEmpty()) {
                        EmptyState("暂无电池数据：先开启高级采集并保持通道可用，插拔一次电源后会自动记录电量快照。")
                    } else {
                        val dLabels = dayList.map { if (it.dayId == today) "今天" else it.dayId.takeLast(5) }
                        val dValues = dayList.map { it.drainPercent }
                        DayDrainBars(
                            labels = dLabels,
                            values = dValues,
                            valueLabel = "耗电",
                            valueOf = { v -> "$v%" },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("* 今天为截至当前；按掉电时段累计，充电电量上升不计", style = MaterialTheme.typography.labelSmall, color = TextFaint)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HourDrainCard(hours)
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("屏幕活跃 / 闲置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    val dayStart = Instant.ofEpochMilli(now.toEpochMilli()).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                    val elapsedMinutes = (now.toEpochMilli() - dayStart) / 60_000L
                    val idle = BatteryMath.screenIdleMinutes(elapsedMinutes, activeMs / 60_000L)
                    Text(
                        "屏幕活跃时长 ${fmtDuration(activeMs)}",
                        style = tnum(MaterialTheme.typography.bodyMedium),
                        color = TextMain,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "屏幕闲置时长 ${if (idle != null) fmtDuration(idle * 60_000L) else "暂无法估算"}（估算）",
                        style = tnum(MaterialTheme.typography.bodyMedium),
                        color = TextSub,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "屏幕闲置 = 今日已过时间 − 应用屏幕活跃合计（估算）",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextFaint,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth().clickable(onClick = onOpenBatteryApps)) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("App 电池用量", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = TextMain)
                        Spacer(Modifier.weight(1f))
                        Chevron()
                    }
                    Text(
                        "每日耗电 = 当天第一次到最后一次电量的差值；末尾电量高于开头（充电）时不计耗电",
                        fontSize = 11.sp,
                        color = TextFaint,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )
                }
            }
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

/** 按小时耗电卡（UsageBars + 充电段标记 + 图例）。 */
@Composable
private fun HourDrainCard(hours: List<BatteryMath.HourDrain>?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("按小时耗电", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            val list = hours
            if (list == null || list.isEmpty() || list.none { it.hasData }) {
                EmptyState("该日暂无按小时数据：选今天，或先开启高级采集，按小时的耗电会逐小时累积。")
                return@Column
            }
            val values = IntArray(24) { h -> list.firstOrNull { it.hour == h }?.drainPercent ?: 0 }
            val charged = list.filter { it.charging }.map { it.hour }.toSet()
            var selected by remember { mutableStateOf<Int?>(null) }
            UsageBars(
                values = values,
                valueLabel = "耗电",
                valueOf = { v -> if (v <= 0) "无数据" else "$v%" },
                selectedHour = selected,
                onSelect = { selected = it },
                chargingHours = charged,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(ChargeColor))
                Spacer(Modifier.width(6.dp))
                Text("充电时段（不计入耗电）", style = MaterialTheme.typography.labelSmall, color = TextFaint)
            }
            Text("0 = 该小时无放电快照", style = MaterialTheme.typography.labelSmall, color = TextFaint)
        }
    }
}

/** 应用电池用量排行：搜索 + 排序（耗电降序/按名称）+ 稳定唯一 key。 */
@Composable
fun BatteryAppsScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    refreshKey: Long,
    now: Instant = Instant.now(),
    onOpenAdvanced: () -> Unit = {},
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    val zone: ZoneId = remember { ZoneId.systemDefault() }
    var caliber by remember { mutableStateOf("full") }
    var calInfo by remember { mutableStateOf<PowerCaliberInfo?>(null) }
    // 源数据（IO 一次读取）：raw / base / 状态机标记 / UID→包名 / 标签
    var source by remember { mutableStateOf<PowerRawBase?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var gen by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(refreshKey, advanced) {
        if (!advanced) {
            source = null
            calInfo = null
            loaded = true
            return@LaunchedEffect
        }
        gen++
        val g = gen
        loaded = false
        caliber = runCatching { repo.powerCaliber() }.getOrDefault("full")
        calInfo = runCatching { repo.powerCaliberInfo(now) }.getOrNull()
        val s = runCatching { repo.powerRawBase(now) }.getOrNull()
        if (g == gen) {
            source = s // 过期读取结果丢弃（口径已变 / 离开重进）
            loaded = true
        }
    }
    // 显示数据由 caliber + source 派生：口径变或 raw/base 变立即重算（一次生效，不依赖异步回写）。
    // 与首页应用活动卡共用同一回退规则：口径为「上次充满」且刚充满仍插电时，回退展示「上次拔电」累计并标明口径。
    val activity = remember(caliber, source) {
        resolveAppActivityDisplay(
            caliber,
            source?.raw ?: emptyMap(),
            source?.base ?: emptyMap(),
            source?.armed ?: false,
            source?.plugged ?: false,
        )
    }
    val displayMap = activity.map
    val effectiveCaliber = if (source == null) caliber else activity.caliber
    val fallbackFromFull = source != null && activity.fallbackFromFull
    val apps = remember(displayMap, source, effectiveCaliber) {
        buildPowerRows(
            display = displayMap,
            uidPkgs = source?.uidPkgs ?: emptyMap(),
            labels = source?.labels ?: emptyMap(),
            foreground = source?.foreground ?: emptyMap(),
            // 后台时长/WakeLock 与当前展示口径同窗口：上次拔电用 raw，自上次充满用跨充电周期累计
            statsByUid = source?.appStats ?: emptyMap(),
            systemTotalMah = if (effectiveCaliber == "unplug") source?.systemTotalMah else null,
            extraPkgs = source?.foreground?.keys ?: emptySet(),
            pkgToUid = source?.pkgToUid ?: emptyMap(),
            batteryCapacityMah = source?.batteryCapacityMah,
        )
    }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("耗电降序") }
    val calLabel = if (effectiveCaliber == "unplug") "（自上次拔电）" else "（自上次充满）"

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        UsageHeader(onBack = onBack, title = "应用电池用量")
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("BatteryScreens.BatteryAppsScreen.1"))
        ) {
            if (!advanced) {
                Spacer(Modifier.height(12.dp))
                BatteryGuideCard(title = "应用电池用量")
                Spacer(Modifier.height(24.dp))
                return@Column
            }
            PowerCaliberSwitcher(
                caliber = caliber,
                onChange = { c ->
                    // 口径是单一可观察状态：点击立即切换（列表/说明小字同帧更新）；持久化异步回写不阻塞界面
                    caliber = c
                    scope.launch {
                        repo.setPowerCaliber(c)
                        calInfo = runCatching { repo.powerCaliberInfo(now) }.getOrNull()
                    }
                },
            )
            Spacer(Modifier.height(6.dp))
            val calLine = when {
                fallbackFromFull ->
                    "刚充满电，暂展示自上次拔电以来累计估算 · 上次拔电：${calInfo?.lastUnplugAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
                effectiveCaliber == "unplug" ->
                    "自上次拔电以来累计估算（系统统计，拔电后清零） · 上次拔电：${calInfo?.lastUnplugAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
                else ->
                    "自上次充满电以来累计估算 · 上次充满：${calInfo?.lastFullChargeAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
            }
            Text(
                calLine,
                style = MaterialTheme.typography.labelSmall,
                color = TextFaint,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "屏幕活跃与耗电按同一时间范围统计；「应用统计」页按今天/本周/本月统计，两者口径不同",
                style = MaterialTheme.typography.labelSmall,
                color = TextFaint,
            )
            Spacer(Modifier.height(10.dp))
            SearchField(query, { query = it }, "搜索应用名称 / 包名")
            Spacer(Modifier.height(10.dp))
            BatterySortSwitcher(selected = sort, options = listOf("耗电降序", "按名称"), onChange = { sort = it })
            Spacer(Modifier.height(4.dp))
            val justFullPlugged = caliber == "full" && source?.armed == true && source?.plugged == true
            when {
                !loaded -> LoadingState(text = "正在读取系统电池统计…")
                apps.isEmpty() -> EmptyState(
                    if (justFullPlugged) "刚充满电，暂无自上次充满后的耗电；可切到「上次拔电」查看"
                    else "系统暂未返回逐应用耗电明细（请确认无线调试或 Root 通道已连接，且 dumpsys batterystats 可读）"
                )
                else -> {
                    val filtered = apps.filter { row ->
                        query.isBlank() || row.label.contains(query, ignoreCase = true) || row.pkg.contains(query, ignoreCase = true)
                    }
                    val sorted = if (sort == "按名称") {
                        filtered.sortedBy { it.label }
                    } else {
                        filtered.sortedWith(
                            compareByDescending<BatteryAppRow> { it.totalMah ?: 0L }
                                .thenByDescending { it.fgMs ?: 0L }
                        )
                    }
                    if (sorted.isEmpty()) {
                        EmptyState("没有匹配的应用：换个关键词，或清空搜索看全部。")
                    } else {
                        sorted.forEach { row ->
                            key(row.pkg) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenApp(row.pkg) }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AppIcon(row.pkg, row.label, size = 40.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            row.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = TextMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        val mah = row.totalMah?.let { if (row.estimated) "约 $it mAh（估算）" else "$it mAh" } ?: "未计量"
                                        val pctLabel = if (row.percentWholeDevice) "占整机" else "占已统计"
                                        val percent = row.totalPercent?.let { " · $pctLabel $it%" } ?: ""
                                        Text("总耗电 $mah$percent", style = tnum(MaterialTheme.typography.labelSmall), color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val fgText = row.fgMs?.let { "屏幕活跃 ${fmtDuration(it)}" } ?: "屏幕活跃 系统未提供"
                                        val bgText = row.bgMs?.let { "${fmtDuration(it)}$calLabel" } ?: "后台时长未采集"
                                        Text(
                                            "$fgText · 后台 $bgText",
                                            style = tnum(MaterialTheme.typography.labelSmall),
                                            color = TextFaint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Chevron()
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 单应用电池详情。 */
@Composable
fun BatteryAppDetailScreen(
    pkg: String,
    repo: UsageRepository,
    onBack: () -> Unit,
    refreshKey: Long,
    now: Instant = Instant.now(),
    onOpenAdvanced: () -> Unit = {},
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    val zone: ZoneId = remember { ZoneId.systemDefault() }
    val today: String = remember(now) { BatteryMath.DAY_FMT.format(now.atZone(zone).toLocalDate()) }
    val weekStart: String = remember(today) { BatteryMath.DAY_FMT.format(java.time.LocalDate.parse(today).minusDays(6)) }
    // 与首页应用活动卡 / 应用电池用量页同一数据源：刚充满仍插电时自动回退「上次拔电」累计，避免首页有数、详情未知
    val display by produceState<AppPowerUsageDisplay?>(null, refreshKey, advanced) {
        if (!advanced) {
            value = null
            return@produceState
        }
        value = runCatching { repo.appPowerUsageCard(now) }.getOrNull()
    }
    val row = display?.rows?.firstOrNull { it.pkg == pkg || pkg in it.groupPkgs }
    val batteryProfile by produceState<AppProfileRow?>(null, refreshKey, pkg) {
        value = repo.appProfile(pkg)
    }
    val titleLabel = com.usageguard.ui.common.AppLabel.readable(row?.label ?: batteryProfile?.label ?: pkg, pkg)
    val days by produceState<List<BatteryAppDayRow>?>(null, refreshKey, advanced) {
        if (!advanced) {
            value = null
            return@produceState
        }
        value = runCatching { repo.batteryAppDaysBetween(pkg, weekStart, today, now) }.getOrNull()
    }
    var caliber by remember { mutableStateOf("full") }
    var calInfo by remember { mutableStateOf<PowerCaliberInfo?>(null) }
    LaunchedEffect(refreshKey, advanced) {
        if (!advanced) {
            calInfo = null
            return@LaunchedEffect
        }
        caliber = runCatching { repo.powerCaliber() }.getOrDefault("full")
        calInfo = runCatching { repo.powerCaliberInfo(now) }.getOrNull()
    }
    val effectiveCaliber = display?.effectiveCaliber ?: caliber
    val fallbackFromFull = display?.fallbackFromFull == true
    val calLabel = if (effectiveCaliber == "unplug") "自上次拔电" else "自上次充满"

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("BatteryScreens.BatteryAppDetailScreen.$pkg", ready = !advanced || display != null))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(onBack = onBack, title = titleLabel, subtitle = pkg)
        Column {
            if (!advanced) {
                Spacer(Modifier.height(12.dp))
                BatteryGuideCard(title = "应用耗电详情")
                Spacer(Modifier.height(24.dp))
                return@Column
            }
            val calLine = when {
                fallbackFromFull ->
                    "刚充满电，暂展示自上次拔电以来累计 · 上次拔电：${calInfo?.lastUnplugAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
                effectiveCaliber == "unplug" ->
                    "$calLabel 以来 · 上次拔电：${calInfo?.lastUnplugAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
                else ->
                    "$calLabel 以来 · 上次充满：${calInfo?.lastFullChargeAt?.let { fmtDateTime(it) } ?: "系统未记录"}"
            }
            Text(
                calLine,
                style = MaterialTheme.typography.labelSmall,
                color = TextFaint,
            )
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, titleLabel, size = 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            val wholeDevicePct = row?.percentWholeDevice != false
                            Text(
                                "总耗电 ${row?.totalMah?.let { if (row.estimated) "约 $it mAh（估算）" else "$it mAh" } ?: "未计量"}",
                                style = tnum(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)),
                                color = TextMain,
                            )
                            val pctText = row?.totalPercent?.let { "$it%" } ?: "系统未计量"
                            Text(
                                if (wholeDevicePct) "占整机 $pctText" else "占系统已统计应用合计 $pctText",
                                style = tnum(MaterialTheme.typography.bodyMedium),
                                color = TextSub,
                            )
                            if (!wholeDevicePct && row?.totalPercent != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "系统只统计了部分应用的耗电，这里的百分比不能反推整机耗电或电池容量。",
                                    style = MaterialTheme.typography.labelSmall, color = TextFaint, lineHeight = 15.sp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // 基线断裂产生的 1~4 mAh「假当日值」不参与平均，否则分母被压到 1 会算出「多 999%」
                    val prevValid = days
                        ?.filter { it.dayId != today }
                        ?.mapNotNull { it.totalMah }
                        ?.filter { it >= 5L }
                        ?: emptyList()
                    val prevMah = prevValid.takeIf { it.size >= 3 }?.average()?.toInt()
                    val vs = BatteryMath.vsAverage(row?.totalMah?.toInt(), prevMah)
                    val periodLabel = if (effectiveCaliber == "unplug") "自上次拔电以来" else "自上次充满以来"
                    val vsText = when (vs.kind) {
                        BatteryMath.VsKind.LESS -> "该应用${periodLabel}耗电比过去 7 天平均少 ${vs.percent}%"
                        BatteryMath.VsKind.MORE -> "该应用${periodLabel}耗电比过去 7 天平均多 ${vs.percent}%"
                        BatteryMath.VsKind.SAME -> "该应用${periodLabel}耗电与过去 7 天平均持平"
                        BatteryMath.VsKind.INSUFFICIENT -> "暂无足够历史数据"
                    }
                    if (vs.kind == BatteryMath.VsKind.INSUFFICIENT) {
                        // 采集天数与可靠天数分开说清：低于 5 mAh 的日值是基线断裂产物，不算「可靠的一天」
                        val collectedDays = days?.count { it.dayId != today && it.totalMah != null } ?: 0
                        val histDays = days?.count { it.dayId != today && (it.totalMah ?: 0L) >= 5L } ?: 0
                        val need = (3 - histDays).coerceAtLeast(1)
                        EmptyState(
                            "暂无足够历史数据：已采集 $collectedDays 天，其中可靠 $histDays 天，还需 $need 天" +
                                "（至少 3 天可靠才做平均；低于 5 mAh 的日值多为充电/重启后基线重算，不计入）"
                        )
                    } else {
                        Text(vsText, style = tnum(MaterialTheme.typography.labelMedium), color = TextSub)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("近 7 天该应用耗电", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    val list = days
                    if (display == null) EmptyState("正在读取系统电池统计数据…")
                    else if (list == null || list.isEmpty() || list.none { it.totalMah != null }) {
                        EmptyState("暂无历史日数据：逐应用日统计从首次成功采集当天开始累积，缺失日期不补 0；继续使用 3 天后即可对比。")
                    } else {
                        val dLabels = list.map { if (it.dayId == today) "今天" else it.dayId.takeLast(5) }
                        // 低于 5 mAh 的日值视为基线断裂（充电/重启后系统重算），柱留空并标数据不足，不画假柱
                        val dValues = list.map { it.totalMah?.takeIf { v -> v >= 5L }?.toInt() }
                        DayDrainBars(
                            labels = dLabels,
                            values = dValues,
                            valueLabel = "耗电",
                            valueOf = { v -> "$v mAh" },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "* 今天为截至当前；低于 5 mAh 的日值不计入，柱留空",
                            style = MaterialTheme.typography.labelSmall, color = TextFaint
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("活动", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "屏幕活跃时长 " + (row?.fgMs?.let { fmtDuration(it) }
                            ?: if (display == null) "读取中…" else "系统未记录该窗口内的前台活动"),
                        style = tnum(MaterialTheme.typography.bodyMedium),
                        color = TextMain,
                    )
                    Spacer(Modifier.height(2.dp))
                    val bgText = row?.bgMs?.let { "${fmtDuration(it)}（$calLabel）" }
                        ?: if (display == null) "读取中…" else "后台时长未采集"
                    Text("后台时长 $bgText", style = tnum(MaterialTheme.typography.bodyMedium), color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "屏幕活跃指应用打开且活跃于屏幕上时使用电池的时长（$calLabel），后台指未打开且未在屏幕上显示时使用电池的时长（包括导航、播放音乐、同步照片、抓取邮件等）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextFaint,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("电量明细（$calLabel）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    DetailRow("总耗电 mAh", row?.totalMah?.let { if (row.estimated) "约 $it mAh（估算）" else "$it mAh" } ?: "未计量")
                    DetailRow("$calLabel mAh", row?.sysTotalMah?.let { "$it mAh" } ?: "未计量")
                    DetailRow(if (row?.percentWholeDevice == false) "占已统计" else "占整机", row?.sysTotalPercent?.let { "$it%" } ?: "系统未计量")
                    // 系统未提供 WakeLock 数据时收起，避免永远显示两行占位（自上次充满口径按充电周期累计）
                    if (row?.wakeLockCount != null || row?.wakeLockMs != null) {
                        DetailRow("WakeLock 次数", row?.wakeLockCount?.toString() ?: "系统未提供")
                        DetailRow("WakeLock 时长", row?.wakeLockMs?.let { fmtDuration(it) } ?: "系统未提供")
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 电池近 7 天柱状图（与 UsageBars 统一：自适应柱宽上限 16dp、纵轴 34dp、横轴最多 5 刻度并省略、气泡复用 ChartBubbleZone/Content；数据口径不变）。 */
@Composable
internal fun DayDrainBars(
    labels: List<String>,
    values: List<Int?>,
    valueLabel: String,
    valueOf: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    val nonNull = values.mapNotNull { it }
    if (nonNull.isEmpty() || labels.isEmpty() || labels.size != values.size) {
        Text("暂无数据", fontSize = 13.sp, color = TextFaint)
        return
    }
    val tickMax = niceTickMax(nonNull.max() ?: 1)
    val midTick = if (tickMax % 2 == 0) "${tickMax / 2}" else String.format("%.1f", tickMax / 2.0)
    val barAreaHeight = 96.dp
    val bubbleZone = 52.dp
    val totalHeight = bubbleZone + barAreaHeight + 18.dp
    val labelWidth = 34.dp
    var selected by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(totalHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { selected = null }
    ) {
        val w = maxWidth
        val chartWidth = w - labelWidth
        val slot = chartWidth / values.size
        val barsRowWidth = chartWidth - 2.dp * (values.size - 1).coerceAtLeast(0)
        ChartBubbleZone(
            modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().offset(y = 0.dp),
            chartWidth = w,
            bubbleZone = bubbleZone,
            selected = selected,
            slotWidth = slot,
            testTag = "day_bubble",
            onDismiss = { selected = null }
        ) { i ->
            val raw = values[i]
            ChartBubbleContent(
                firstLine = if (raw == null) labels[i] else labels[i] + valueLabel,
                secondLine = if (raw == null) "暂无数据" else valueOf(raw),
            )
        }
        // 纵轴刻度（0 / 中值 / 最大值）
        Column(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 0.dp, y = bubbleZone)
                .width(labelWidth)
                .height(barAreaHeight)
        ) {
            Text("$tickMax", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text(midTick, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text("0", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
        }
        // 柱状区（网格线在柱后；零值显示最小可见底色条；柱宽自适应但限制最大 16dp）
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = labelWidth, y = bubbleZone)
                .width(barsRowWidth)
                .height(barAreaHeight)
        ) {
            ChartGrid(Modifier.matchParentSize())
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                values.forEachIndexed { i, v ->
                    val frac = (v ?: 0).toFloat() / tickMax
                    // 整列全高可点，视觉柱宽仍上限 16dp
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { selected = if (selected == i) null else i }
                            .testTag("day_bar_$i"),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            Modifier
                                .widthIn(max = 16.dp)
                                .fillMaxWidth()
                                .height(8.dp + 84.dp * frac)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if ((v ?: 0) > 0) Primary else Line)
                        )
                    }
                }
            }
            // 按住横向拖动连续切换日期（仅横向手势，不抢页面纵向滚动）；轻点仍可切换/取消
            Box(
                Modifier.matchParentSize()
                    .pointerInput(values.size) {
                        fun pick(x: Float): Int {
                            val w = size.width
                            if (w <= 0) return 0
                            return ((x / w) * values.size).toInt().coerceIn(0, values.lastIndex)
                        }
                        detectHorizontalDragGestures(
                            onDragStart = { off -> selected = pick(off.x) },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                selected = pick(change.position.x)
                            },
                        )
                    }
                    .pointerInput(values.size) {
                        detectTapGestures { off ->
                            val w = size.width
                            if (w > 0) {
                                val idx = ((off.x / w) * values.size).toInt().coerceIn(0, values.lastIndex)
                                selected = if (selected == idx) null else idx
                            }
                        }
                    }
            )
        }
        // 横轴刻度：7 天及以内全部显示日期，超过 7 天再抽稀为 5 个（首/尾必显）
        val tickIdx = if (labels.size <= 7) {
            labels.indices.toSet()
        } else {
            setOf(0, labels.size / 4, labels.size / 2, labels.size * 3 / 4, labels.size - 1)
        }
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = labelWidth, y = 0.dp)
                .width(barsRowWidth),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            labels.forEachIndexed { i, label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (i in tickIdx) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextFaint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/** 排序胶囊（耗电降序/按名称）。 */
@Composable
private fun BatterySortSwitcher(selected: String, options: List<String>, onChange: (String) -> Unit) {
    AppSegmentedControl(
        labels = options,
        selectedIndex = options.indexOf(selected),
        onSelect = { onChange(options[it]) },
        optionTag = { "battery_sort_$it" },
    )
}

/** 电池耗电口径切换：「上次充满」｜「上次拔电」（风格与 BatterySortSwitcher 一致）。 */
@Composable
private fun PowerCaliberSwitcher(caliber: String, onChange: (String) -> Unit) {
    val options = listOf("full" to "上次充满", "unplug" to "上次拔电")
    AppSegmentedControl(
        labels = options.map { it.second },
        selectedIndex = options.indexOfFirst { it.first == caliber },
        onSelect = { onChange(options[it].first) },
        optionTag = { "caliber_${options[it].first}" },
    )
}

/** 明细行。 */
@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSub)
        Spacer(Modifier.weight(1f))
        Text(value, style = tnum(MaterialTheme.typography.bodyMedium), color = TextMain, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun plugText(charging: Boolean?, plugType: Int?): String = when {
    charging == true -> "充电中" + when (plugType) {
        1 -> "（交流）"
        2 -> "（USB）"
        4 -> "（无线）"
        8 -> "（底座）"
        else -> ""
    }
    charging == false -> "未充电"
    else -> "状态读取中…"
}

private fun fmtDateTime(ts: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(ts).atZone(zone)
    val n = Instant.ofEpochMilli(now).atZone(zone)
    return when {
        dt.toLocalDate() == n.toLocalDate() -> dt.format(DateTimeFormatter.ofPattern("HH:mm"))
        dt.toLocalDate() == n.toLocalDate().minusDays(1) -> "昨天 " + dt.format(DateTimeFormatter.ofPattern("HH:mm"))
        dt.year == n.year -> dt.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
        else -> dt.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
    }
}

/** 上次充满时间展示（24 小时制补零）：当天「今天 HH:mm」/ 昨天「昨天 HH:mm」/ 今年其它「MM-dd HH:mm」/ 跨年「yyyy-MM-dd HH:mm」。 */
private fun fmtFullChargeTime(ts: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(ts).atZone(zone)
    val n = Instant.ofEpochMilli(now).atZone(zone)
    return when {
        dt.toLocalDate() == n.toLocalDate() -> "今天 " + dt.format(DateTimeFormatter.ofPattern("HH:mm"))
        dt.toLocalDate() == n.toLocalDate().minusDays(1) -> "昨天 " + dt.format(DateTimeFormatter.ofPattern("HH:mm"))
        dt.year == n.year -> dt.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        else -> dt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }
}
