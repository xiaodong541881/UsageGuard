package com.usageguard.ui.screens

import androidx.compose.material3.Text

import com.usageguard.ui.common.appTextFieldColors
import com.usageguard.ui.common.AppSwitch
import android.content.Intent
import com.usageguard.ui.common.rememberPersistentScrollState
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.usageguard.data.repo.AppProfileRow
import com.usageguard.data.repo.AppRuntimeInfo
import com.usageguard.data.repo.BatteryAppDayRow
import com.usageguard.data.repo.RiskScoreRow
import com.usageguard.data.repo.UsageLimitConfig
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.behaviorCategory
import com.usageguard.domain.BatteryMath
import com.usageguard.domain.RiskLevel
import com.usageguard.domain.TrendPoint
import com.usageguard.domain.eventKeyOf
import com.usageguard.domain.hourBucketLabel
import com.usageguard.domain.mergeEventGroups
import com.usageguard.data.repo.RiskTrendPoint
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppLabel
import com.usageguard.ui.common.AppFilterChip
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.EventCard
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.SectionTitle
import com.usageguard.ui.common.TimelineCurve
import com.usageguard.ui.common.TrendBars
import com.usageguard.ui.common.UsageBars
import com.usageguard.ui.common.UsageMode
import com.usageguard.ui.common.UsageModeSwitcher
import com.usageguard.ui.common.fmtDateTime
import com.usageguard.ui.common.fmtDelta
import com.usageguard.ui.common.fmtDeltaCount
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.rangeLabel
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import com.usageguard.ui.theme.riskColor
import com.usageguard.util.Range
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- 4A-2：统一应用详情页（替代原 DetailScreen 与 usage/app/{pkg}） ----------
/** 轻量束：概览/趋势/按小时/明细/使用限制（先渲染页面框架用）。 */
private data class AppDetailBundle(
    val d: com.usageguard.data.repo.AppDetail?,
    val rangeScreen: Long,
    val rangePrevScreen: Long,
    val rangeBg: Int,
    val rangePrevBg: Int,
    val hourlyScreen: IntArray,
    val hourlyBg: IntArray,
    val limit: UsageLimitConfig,
)
/** 重束：画像/运行时（异步到达后填充对应区块；停用/启用后经 mgmtTick 快速重查）。 */
private data class AppDetailHeavy(
    val profile: AppProfileRow?,
    val runtime: AppRuntimeInfo?,
)
/** 电池束：当日耗电 + 近 7 天（独立异步，不拖累画像/徽章/管理卡）。 */
private data class AppDetailBattery(
    val batteryDays: List<BatteryAppDayRow>,
    val batteryTodayMah: Long?,
    /** true=能读到系统 batterystats；false=通道不可用/解析失败。 */
    val channelAvailable: Boolean,
)
/** 上一期窗口 [startMs, endMs)（TODAY→昨日；WEEK→上周一~本周一；MONTH→上月；ALL 无上一期）。 */
private fun prevWindow(range: Range, now: Instant, zone: ZoneId): Pair<Long, Long>? {
    val today = LocalDate.now(zone)
    return when (range) {
        Range.TODAY -> {
            val y = today.minusDays(1)
            y.atStartOfDay(zone).toInstant().toEpochMilli() to today.atStartOfDay(zone).toInstant().toEpochMilli()
        }
        Range.WEEK -> {
            val thisStart = today.with(java.time.DayOfWeek.MONDAY).atStartOfDay(zone).toInstant().toEpochMilli()
            (thisStart - 7L * 86_400_000L) to thisStart
        }
        Range.MONTH -> {
            val thisStart = today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
            (thisStart - (today.dayOfMonth - 1L) * 86_400_000L) to thisStart
        }
        Range.ALL -> null
    }
}
private fun dateStrOf(ms: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
/** 来源标签：与列表/画像共用同一套分类器结果，识别不了统一显示「来源未知」。 */
private fun sourceLabelOf(p: AppProfileRow?): String =
    p?.source?.label ?: "来源未知"
@Composable
fun AppDetailScreen(
    pkg: String,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onOpenBatteryApp: (String) -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenData: () -> Unit = {},
    onOpenPerms: () -> Unit = {},
    onOpenExport: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit = { _, _, _, _ -> },
    monitor: MonitorManager? = null,
    refreshKey: Long = 0,
    onOpenAdvanced: () -> Unit = {},
) {
    val advanced = rememberAdvancedMode(monitor)
    var range by rememberSaveable { mutableStateOf(Range.TODAY) }
    var mode by rememberSaveable { mutableStateOf(UsageMode.SCREEN) }
    LaunchedEffect(advanced) { if (!advanced) mode = UsageMode.SCREEN }
    var trendRange by rememberSaveable { mutableStateOf(Range.TODAY) }
    var selectedHour by remember { mutableStateOf<Int?>(null) }
    var tick by remember { mutableStateOf(0) }
    var mgmtTick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val zone = remember { ZoneId.systemDefault() }
    // 返回前台立即刷新（二级页/管理操作后回到本页即时取数，不等 3 秒 ticker）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val bundle by produceState<AppDetailBundle?>(null, pkg, range, refreshKey, tick) {
        val now = Instant.now()
        val z = ZoneId.systemDefault()
        val today = LocalDate.now(z)
        val todayStr = today.toString()
        val prev = prevWindow(range, now, z)
        val d = repo.detail(pkg, range, now)
        value = AppDetailBundle(
            d = d,
            rangeScreen = d?.usageMs ?: 0L,
            rangePrevScreen = prev?.let { (a, b) ->
                repo.usageAppsBetween(dateStrOf(a, z), dateStrOf(b, z), now).firstOrNull { it.pkg == pkg }?.usageMs ?: 0L
            } ?: 0L,
            rangeBg = repo.permissionEventRows(pkg, range.start(now, z).toEpochMilli(), now.toEpochMilli(), false).size,
            rangePrevBg = prev?.let { (a, b) -> repo.permissionEventRows(pkg, a, b, false).size } ?: 0,
            hourlyScreen = repo.appUsageByHourOf(pkg, todayStr, now).toIntArray(),
            hourlyBg = repo.bgCallsByHourOfApp(pkg, todayStr, now),
            limit = repo.usageLimit(pkg),
        )
    }
    val heavy by produceState<AppDetailHeavy?>(null, pkg, range, refreshKey, tick, mgmtTick) {
        val now = Instant.now()
        val z = ZoneId.systemDefault()
        value = AppDetailHeavy(
            profile = repo.appProfile(pkg),
            runtime = repo.appRuntimeInfo(pkg),
        )
    }
    val battery by produceState<AppDetailBattery?>(null, pkg, refreshKey, tick, advanced) {
        if (!advanced) {
            value = null
            return@produceState
        }
        val now = Instant.now()
        val z = ZoneId.systemDefault()
        val today = LocalDate.now(z)
        val todayStr = today.toString()
        val days = repo.batteryAppDaysBetween(pkg, today.minusDays(6).toString(), todayStr, now)
        val powerCard = runCatching { repo.appPowerUsageCard(now) }.getOrNull()
        val todayMah = repo.batteryAppsBetween(todayStr, now).firstOrNull { it.pkg == pkg }?.totalMah
            ?: powerCard?.rows?.firstOrNull { it.pkg == pkg || pkg in it.groupPkgs }?.totalMah
        value = AppDetailBattery(
            batteryDays = days,
            batteryTodayMah = todayMah,
            channelAvailable = powerCard?.channelAvailable == true,
        )
    }
    // 风险分快速路径：与 detail() 同口径，独立异步（徽章恒显，不等待 bundle/电池）
    val risk by produceState<RiskScoreRow?>(null, pkg, range, refreshKey, tick, advanced) {
        if (!advanced) {
            value = null
            return@produceState
        }
        value = repo.appRiskOf(pkg, range, Instant.now())
    }
    // v2.3.0：应用用途分类（点击行弹出同一分类选择器，立即生效）
    val appCategoryId by produceState<Int?>(null, pkg, mgmtTick) {
        value = runCatching { repo.categoryOfApp(pkg) }.getOrNull()
    }
    val appCategories by produceState<List<com.usageguard.data.repo.AppCategory>>(emptyList(), mgmtTick) {
        value = runCatching { repo.appCategories() }.getOrDefault(emptyList())
    }
    var showCategorySheet by remember { mutableStateOf(false) }
    // 标签筛选区数据
    var tab by rememberSaveable { mutableStateOf("TIMELINE") }
    var bgOnly by remember { mutableStateOf(false) }
    var activeCat by remember { mutableStateOf<String?>(null) }
    val groups by produceState<List<com.usageguard.domain.EventGroupRow>>(emptyList(), pkg, range, tab, bgOnly, activeCat, tick, advanced) {
        if (!advanced) {
            value = emptyList()
            return@produceState
        }
        val now = Instant.now()
        val z = ZoneId.systemDefault()
        val from = range.start(now, z).toEpochMilli()
        val to = now.toEpochMilli()
        val fg = if (bgOnly) false else null
        value = withContext(Dispatchers.Default) {
            when (tab) {
                "NET" -> mergeEventGroups(repo.eventLogRange(pkg, from, to, fg, 0, 200).filter { it.type == "network" }, z, now)
                "CATEGORY" -> emptyList()
                else -> if (activeCat != null) {
                    mergeEventGroups(repo.permissionEventRows(pkg, from, to, fg).filter { behaviorCategory(it.op ?: "其他") == activeCat }, z, now)
                } else {
                    mergeEventGroups(repo.eventLogRange(pkg, from, to, fg, 0, 200), z, now)
                }
            }
        }
    }
    val catStats by produceState<List<CatStatRow>>(emptyList(), pkg, range, bgOnly, tick, tab, advanced) {
        if (tab != "CATEGORY" || !advanced) {
            value = emptyList()
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val now = Instant.now()
            val z = ZoneId.systemDefault()
            val from = range.start(now, z).toEpochMilli()
            val fg = if (bgOnly) false else null
            val rows = repo.permissionEventRows(pkg, from, now.toEpochMilli(), fg)
            rows.groupBy { behaviorCategory(it.op ?: "其他") }
                .map { (cat, list) -> CatStatRow(cat, list.size, list.count { !it.foreground }) }
                .sortedByDescending { it.count }
        }
    }
    // 使用限制弹窗
    var showLimitDialog by remember { mutableStateOf(false) }
    var dailyStr by rememberSaveable { mutableStateOf("") }
    var workdayStr by rememberSaveable { mutableStateOf("") }
    var holidayStr by rememberSaveable { mutableStateOf("") }
    // 保存/切换开关后立即以本地配置为准刷新卡片，并触发 tick 重读，避免沿用旧 bundle 丢设置
    var limitOverride by remember(pkg) { mutableStateOf<UsageLimitConfig?>(null) }
    val curLimit = limitOverride ?: bundle?.limit ?: UsageLimitConfig()
    // 应用管理刷新
    Column(Modifier.fillMaxSize()) {
        // 顶栏：返回 + 图标 + 两行文字（完整应用名 + 可复制包名）；来源/风险/状态移到下方独立小标签行，不挤在应用名右侧
        val b = bundle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            val label = AppLabel.readable(b?.d?.label ?: heavy?.profile?.label ?: pkg, pkg)
            AppIcon(pkg = pkg, label = label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(pkg))
                            Toast.makeText(context, "已复制包名", Toast.LENGTH_SHORT).show()
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        pkg, fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        // 来源 / 风险分 / 状态独立小标签行（统一样式：等高 28dp、同圆角 9dp、同字号 12sp、语义底色）
        val h = heavy
        if (h != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailBadge(sourceLabelOf(h.profile), bg = Field, fg = TextSub)
                if (advanced) {
                    val rl = risk?.level ?: RiskLevel.NORMAL
                    DetailBadge(
                        "${risk?.score ?: 0} 分 · ${rl.label}",
                        bg = riskColor(rl).copy(alpha = 0.14f),
                        fg = riskColor(rl),
                    )
                }
                val statusText = when {
                    h.profile != null && !h.profile.installed -> "已卸载"
                    h.runtime?.suspended == true || h.profile?.suspended == true -> "已冻结"
                    h.runtime?.enabled == false || h.profile?.disabled == true -> "已停用"
                    else -> "正常"
                }
                val statusAbnormal = statusText != "正常"
                DetailBadge(
                    statusText,
                    bg = if (statusAbnormal) Primary.copy(alpha = 0.1f) else Field,
                    fg = if (statusAbnormal) Primary else TextSub,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        val bd = bundle
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("AppDetailScreen.AppDetailScreen.$pkg", ready = bundle != null))
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
        ) {
            // 应用管理卡：进入详情页立即固定渲染（骨架/占位），异步数据回来原位填充；不迟到插入、不重叠、不跳动
            AppManageCard(
                pkg = pkg,
                label = AppLabel.readable(b?.d?.label ?: heavy?.profile?.label ?: pkg, pkg),
                profile = heavy?.profile,
                monitor = monitor,
                advanced = advanced,
                repo = repo,
                onChanged = { mgmtTick++ },
            )
            Spacer(Modifier.height(12.dp))
            // 功能管理卡（基础模式：依赖高级采集的入口置灰并标注）
            val exclCtx = LocalContext.current
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text("功能管理", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    val curCat = appCategories.firstOrNull { it.id == appCategoryId }
                    DetailFeatureRow(
                        "应用分类",
                        curCat?.let { com.usageguard.data.category.AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "未分类",
                        true,
                    ) { showCategorySheet = true }
                    DetailFeatureRow("权限管理", "一键禁用 / 恢复敏感权限", advanced, onOpenPerms)
                    DetailFeatureRow("隐私仪表盘", "应用敏感权限矩阵", advanced, onOpenPrivacy)
                    // 应用画像：只导航到 app_profile/{pkg}（数据在档案页异步读取）
                    DetailFeatureRow("应用画像", "版本 / 签名 / 组件等档案", true) { onOpenProfile(pkg) }
                    DetailFeatureRow("导出记录", "导出权限 / 网络记录", advanced, onOpenExport)
                    // 备份 APK：普通跳转项（系统预装应用隐藏该行）
                    if (heavy?.profile?.preinstalled != true) {
                        DetailFeatureRow("备份 APK", "保存当前安装包", advanced, onOpenBackup)
                    }
                    // 监控白名单：加入后该应用不入库、不提醒
                    var inExcl by remember { mutableStateOf(false) }
                    val whitelistEnabled = monitor != null && advanced
                    LaunchedEffect(monitor, pkg, mgmtTick) {
                        inExcl = monitor?.exclusions()?.contains(pkg) ?: false
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .alpha(if (whitelistEnabled) 1f else 0.45f)
                            .clickable(enabled = whitelistEnabled) {
                                val cur = monitor?.exclusions()?.toMutableSet() ?: return@clickable
                                inExcl = !inExcl
                                if (inExcl) cur.add(pkg) else cur.remove(pkg)
                                monitor?.setExclusions(cur)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("监控白名单", fontSize = 15.sp, color = if (whitelistEnabled) TextMain else TextSub)
                            Text(
                                when {
                                    !advanced -> "需开启高级采集"
                                    monitor == null -> "请先开启监控"
                                    else -> "加入后该应用不入库、不提醒"
                                },
                                fontSize = 12.sp, color = TextFaint
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        AppSwitch(
                            checked = inExcl,
                            onCheckedChange = null,
                            enabled = whitelistEnabled
                        )
                    }
                    // 系统应用信息（跳转系统设置）
                    DetailFeatureRow("系统应用信息", "打开系统设置详情", true) {
                        runCatching {
                            exclCtx.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", pkg, null)
                                )
                            )
                        }.onFailure {
                            Toast.makeText(exclCtx, "无法打开系统设置", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            RangeSwitcher(range, onChange = { range = it; selectedHour = null })
            Spacer(Modifier.height(12.dp))
            if (bd == null) {
                LoadingState(text = "正在加载应用数据…")
                Spacer(Modifier.height(12.dp))
            } else {
                // 概览大卡（屏幕/后台口径 + 上一期增减）
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        if (advanced) {
                            UsageModeSwitcher(mode, { mode = it; selectedHour = null })
                            Spacer(Modifier.height(12.dp))
                        }
                        val effectiveMode = if (advanced) mode else UsageMode.SCREEN
                        val d = bd.d
                        val mainText = when (effectiveMode) {
                            UsageMode.SCREEN -> fmtDuration(bd.rangeScreen)
                            UsageMode.BACKGROUND -> "${bd.rangeBg} 次"
                        }
                        Text(
                            mainText, style = tnum(TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Primary)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        val prevPrefix = when (range) {
                            Range.TODAY -> "较昨日"
                            Range.WEEK -> "较上周"
                            Range.MONTH -> "较上月"
                            Range.ALL -> null
                        }
                        if (prevPrefix != null) {
                            val deltaText = when (effectiveMode) {
                                UsageMode.SCREEN -> fmtDelta(prevPrefix, bd.rangeScreen - bd.rangePrevScreen)
                                UsageMode.BACKGROUND -> fmtDeltaCount(prevPrefix, (bd.rangeBg - bd.rangePrevBg).toLong())
                            }
                            Text(deltaText, style = tnum(TextStyle(fontSize = 13.sp, color = TextSub)))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            OverviewStat("启动次数", "${d?.launches ?: 0} 次", Modifier.weight(1f))
                            OverviewStat(
                                "敏感调用",
                                if (advanced) "${d?.sensitiveCalls ?: 0} 次" else "未开启",
                                Modifier.weight(1f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 趋势 + 按小时分布（仅今日显示按小时柱状图，气泡格式与第 2 批统一）
                val trendState by produceState<List<TrendPoint>>(emptyList(), pkg, trendRange, tick) {
                    value = repo.detail(pkg, trendRange, Instant.now())?.trend ?: emptyList()
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("趋势", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                            Spacer(Modifier.width(12.dp))
                            AppSegmentedControl(
                                labels = listOf("今天", "本周", "本月"),
                                selectedIndex = listOf(Range.TODAY, Range.WEEK, Range.MONTH).indexOf(trendRange),
                                onSelect = { trendRange = listOf(Range.TODAY, Range.WEEK, Range.MONTH)[it] },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (trendState.size == 24) {
                            TimelineCurve(
                                trendState.map { it.ms.toInt() }.toIntArray(),
                                emptyText = "该时间范围暂无使用数据",
                                valueLabel = "使用时长",
                                valueFormatter = { v -> fmtDuration(v.toLong()) },
                            )
                        } else {
                            TrendBars(trendState)
                        }
                    }
                }
                val hourMode = if (advanced) mode else UsageMode.SCREEN
                if (range == Range.TODAY && (advanced || hourMode == UsageMode.SCREEN)) {
                    Spacer(Modifier.height(12.dp))
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                when (hourMode) {
                                    UsageMode.SCREEN -> "按小时前台使用分钟数（屏幕口径）"
                                    UsageMode.BACKGROUND -> "按小时后台调用次数（次数口径，非时长）"
                                },
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub
                            )
                            Spacer(Modifier.height(10.dp))
                            UsageBars(
                                values = if (hourMode == UsageMode.SCREEN) bd.hourlyScreen else bd.hourlyBg,
                                valueLabel = if (hourMode == UsageMode.SCREEN) "屏幕使用时长" else "后台调用次数",
                                valueOf = { v ->
                                    if (hourMode == UsageMode.SCREEN) fmtDuration(v * 60_000L) else "$v 次"
                                },
                                selectedHour = selectedHour,
                                onSelect = { selectedHour = it },
                                maxCap = if (hourMode == UsageMode.SCREEN) 60 else null
                            )
                        }
                    }
                }
                if (!advanced) {
                    Spacer(Modifier.height(12.dp))
                    AppDetailAdvancedGuideCard()
                    Spacer(Modifier.height(12.dp))
                    UsageLimitCard(
                        limit = curLimit,
                        onToggle = { enabled ->
                            val cfg = curLimit.copy(enabled = enabled)
                            limitOverride = cfg
                            scope.launch {
                                repo.setUsageLimit(pkg, cfg)
                                tick++
                            }
                        },
                        onEdit = {
                            dailyStr = curLimit.dailyMs?.div(60_000L)?.toString() ?: ""
                            workdayStr = curLimit.workdayMs?.div(60_000L)?.toString() ?: ""
                            holidayStr = curLimit.holidayMs?.div(60_000L)?.toString() ?: ""
                            showLimitDialog = true
                        }
                    )
                    Spacer(Modifier.height(24.dp))
                } else {
                val d = bd.d
                if (d != null && d.permBreakdown.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("权限调用明细", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                            Spacer(Modifier.height(4.dp))
                            d.permBreakdown.forEach { pc ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(pc.permLabel, fontSize = 15.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(
                                        "前台 ${pc.foreground} · 后台 ${pc.background}",
                                        style = tnum(TextStyle(fontSize = 13.sp, color = TextSub))
                                    )
                                }
                            }
                        }
                    }
                }
                if (d != null && d.behaviorBreakdown.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("行为分类明细", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                            Spacer(Modifier.height(4.dp))
                            d.behaviorBreakdown.forEach { pc ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(pc.permLabel, fontSize = 15.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text("前台 ${pc.foreground} · 后台 ${pc.background}", style = tnum(TextStyle(fontSize = 13.sp, color = TextSub)))
                                }
                            }
                        }
                    }
                }
                // 标签筛选区：时间线 / 联网 / 分类 + 全部/后台
                Spacer(Modifier.height(12.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppSegmentedControl(
                                labels = listOf("时间线", "联网", "分类"),
                                selectedIndex = listOf("TIMELINE", "NET", "CATEGORY").indexOf(tab),
                                onSelect = { tab = listOf("TIMELINE", "NET", "CATEGORY")[it] },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            AppFilterChip("全部", !bgOnly) { bgOnly = false }
                            Spacer(Modifier.width(6.dp))
                            AppFilterChip("后台", bgOnly) { bgOnly = true }
                        }
                        if (tab == "TIMELINE" && activeCat != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("分类：$activeCat", fontSize = 12.sp, color = Primary)
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = { activeCat = null },
                                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                ) { Text("清除", fontSize = 12.sp) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        when (tab) {
                            "NET" -> if (groups.isEmpty()) {
                                EmptyState(text = if (bgOnly) "这段时间没有这个应用的网络记录（后台）。" else "这段时间没有这个应用的网络记录。")
                            } else {
                                TimelineFlow(groups, zone, onOpenEvent)
                            }
                            "CATEGORY" -> {
                                if (catStats.isEmpty()) {
                                    EmptyState(text = "这段时间没有可分类的权限调用。")
                                } else {
                                    val maxCat = catStats.maxOfOrNull { it.count } ?: 1
                                    catStats.forEach { c ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { activeCat = c.cat; tab = "TIMELINE" }
                                                .padding(vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(c.cat, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    "${c.count} 次 · 后台 ${c.bgCount} 次",
                                                    style = tnum(TextStyle(fontSize = 12.sp, color = TextSub))
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.width(72.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Field)) {
                                                    Box(
                                                        Modifier
                                                            .fillMaxWidth(c.count.toFloat() / maxCat)
                                                            .height(6.dp)
                                                            .clip(RoundedCornerShape(3.dp))
                                                            .background(Primary)
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Chevron()
                                        }
                                    }
                                }
                            }
                            else -> {
                                if (groups.isEmpty()) {
                                    EmptyState(
                                        text = if (activeCat != null) "该分类下这段时间没有记录。"
                                        else if (bgOnly) "这段时间没有这个应用的后台记录。"
                                        else "这段时间没有这个应用的记录。"
                                    )
                                } else {
                                    TimelineFlow(groups, zone, onOpenEvent)
                                }
                            }
                        }
                    }
                }
                // 使用限制（沿用第二批：本地 SharedPreferences，不执行拦截）
                Spacer(Modifier.height(12.dp))
                UsageLimitCard(
                    limit = curLimit,
                    onToggle = { enabled ->
                        val cfg = curLimit.copy(enabled = enabled)
                        limitOverride = cfg
                        scope.launch {
                            repo.setUsageLimit(pkg, cfg)
                            tick++
                        }
                    },
                    onEdit = {
                        dailyStr = curLimit.dailyMs?.div(60_000L)?.toString() ?: ""
                        workdayStr = curLimit.workdayMs?.div(60_000L)?.toString() ?: ""
                        holidayStr = curLimit.holidayMs?.div(60_000L)?.toString() ?: ""
                        showLimitDialog = true
                    }
                )
                // 耗电区块（第 3 批同源口径：当日估算（系统累计）+ 近 7 天 + 较平均；未知显示「未知」）
                BatterySection(
                    battery = battery,
                    advanced = advanced,
                    zone = zone,
                    onOpenBatteryApp = { onOpenBatteryApp(pkg) }
                )
                // 风险分趋势 + 明细账单（保留页尾）
                val riskTrend by produceState<List<RiskTrendPoint>>(emptyList(), pkg, tick) {
                    value = repo.riskTrend(pkg)
                }
                if (riskTrend.any { it.score > 0 }) {
                    Spacer(Modifier.height(12.dp))
                    SectionTitle("风险分趋势（近 12 周）")
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            TimelineCurve(
                                riskTrend.map { it.score }.toIntArray(),
                                labels = riskTrend.map { it.label },
                                emptyText = "该时间范围暂无风险记录",
                                valueLabel = "风险分",
                                valueFormatter = { v -> "$v 分" },
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(riskTrend.first { it.score > 0 }.label, style = tnum(TextStyle(fontSize = 11.sp, color = TextFaint)))
                                Text("近 12 周风险峰值（${riskTrend.maxOf { it.score }} 分）", style = tnum(TextStyle(fontSize = 11.sp, color = TextFaint)))
                            }
                        }
                    }
                }
                if (d != null && d.bill.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    SectionTitle("风险分明细账单")
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            d.bill.forEach { b ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(b.name, fontSize = 15.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("触发 ${b.count} 次", style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)))
                                    }
                                    Text("+${b.points}", style = tnum(TextStyle(fontSize = 15.sp, color = riskColor(d.level), fontWeight = FontWeight.Bold)))
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                                Spacer(Modifier.height(4.dp))
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("总分", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
                                Text(
                                    "${d.score} 分 · ${d.level.label}",
                                    style = tnum(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = riskColor(d.level)))
                                )
                            }
                        }
                    }
                }
                }
                Spacer(Modifier.height(12.dp))
                SectionTitle("系统管理")
                val sysCtx = LocalContext.current
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        val actions = listOf(
                            Triple("权限", "打开系统应用权限页", android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
                            Triple("通知", "打开系统通知设置页", android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS),
                            Triple("存储", "打开系统应用信息页查看存储", android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
                            Triple("电池优化", "打开系统电池优化列表", android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                            Triple("安装信息", "打开系统应用信息页", android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
                        )
                        actions.forEachIndexed { i, (title, desc, action) ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    val intent = android.content.Intent(action).apply {
                                        if (action == android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                                            data = android.net.Uri.parse("package:$pkg")
                                        }
                                        if (action == android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg)
                                        }
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching { sysCtx.startActivity(intent) }
                                }.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                    Text(desc, fontSize = 11.sp, color = TextFaint)
                                }
                                Text("打开 ›", fontSize = 12.sp, color = TextSub)
                            }
                            if (i != actions.lastIndex) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Line))
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    // 使用限制编辑弹窗
    if (showLimitDialog) {
        AlertDialog(
            onDismissRequest = { showLimitDialog = false },
            title = { Text("设置使用限制（分钟）") },
            text = {
                Column {
                    Text("留空表示不设置该项；超过设定时长后会发送通知提醒，不会强制拦截应用。", fontSize = 12.sp, color = TextFaint)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(colors = appTextFieldColors(),value = dailyStr, onValueChange = { dailyStr = it }, label = { Text("每日可用时长（分钟）") }, singleLine = true)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(colors = appTextFieldColors(),value = workdayStr, onValueChange = { workdayStr = it }, label = { Text("工作日可用时长（分钟）") }, singleLine = true)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(colors = appTextFieldColors(),value = holidayStr, onValueChange = { holidayStr = it }, label = { Text("节假日可用时长（分钟）") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showLimitDialog = false
                    val base = limitOverride ?: bundle?.limit ?: UsageLimitConfig()
                    val cfg = UsageLimitConfig(
                        enabled = base.enabled,
                        dailyMs = dailyStr.trim().toLongOrNull()?.takeIf { it > 0L }?.times(60_000L),
                        workdayMs = workdayStr.trim().toLongOrNull()?.takeIf { it > 0L }?.times(60_000L),
                        holidayMs = holidayStr.trim().toLongOrNull()?.takeIf { it > 0L }?.times(60_000L),
                    )
                    limitOverride = cfg
                    scope.launch {
                        repo.setUsageLimit(pkg, cfg)
                        tick++
                        Toast.makeText(context, "使用限制已保存", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("保存", color = Primary) }
            },
            dismissButton = {
                TextButton(onClick = { showLimitDialog = false }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
    if (showCategorySheet) {
        AppCategoryAssignSheet(
            pkg = pkg,
            repo = repo,
            currentId = appCategoryId,
            onDismiss = { showCategorySheet = false },
            onChanged = { mgmtTick++ },
        )
    }
}
// ---------- 私有组件 ----------
private data class CatStatRow(val cat: String, val count: Int, val bgCount: Int)
/** 基础模式应用详情的高级采集说明卡（禁用态：不提供点击入口）。 */
@Composable
private fun AppDetailAdvancedGuideCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp).alpha(0.45f)) {
            Text("高级采集未开启", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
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
@Composable
private fun DetailFeatureRow(
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 15.sp, color = if (enabled) TextMain else TextSub, modifier = Modifier.weight(1f))
        Text(
            if (enabled) subtitle else "需开启高级采集",
            fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(8.dp))
        Chevron()
    }
}
@Composable
private fun DetailBadge(text: String, bg: Color, fg: Color) {
    Text(
        text, style = tnum(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg)),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .defaultMinSize(minHeight = 28.dp)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}
/** 时间线卡片流（2C 统一卡片流；按小时桶折叠，组标题含条数，展开后 EventCard 逐条，点击进独立事件详情页）。 */
@Composable
private fun TimelineFlow(
    groups: List<com.usageguard.domain.EventGroupRow>,
    zone: ZoneId,
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit,
) {
    val now = remember { Instant.now() }
    var expandedHour by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        val byBucket = groups.groupBy { hourBucketLabel(it.firstTs, now, zone) }
        byBucket.forEach { (bucket, rows) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clickable {
                        expandedHour = if (expandedHour == bucket) null else bucket
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(bucket, style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)), modifier = Modifier.weight(1f))
                Text(
                    if (expandedHour == bucket) "收起" else "${rows.size} 条记录",
                    style = tnum(TextStyle(fontSize = 11.sp, color = if (expandedHour == bucket) Primary else TextSub))
                )
            }
            if (expandedHour == bucket) {
                rows.forEach { g ->
                    EventCard(
                        g = g, now = now, zone = zone,
                        onClick = { onOpenEvent(g.type, g.pkg, eventKeyOf(g.type, g.op, g.detail), g.firstTs) }
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}
@Composable
private fun OverviewStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, fontSize = 12.sp, color = TextFaint)
        Spacer(Modifier.height(4.dp))
        Text(value, style = tnum(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)))
    }
}
/** 使用限制卡（沿用第二批 UI：开关 + 每日/工作日/节假日三行 + 编辑弹窗）。 */
@Composable
private fun UsageLimitCard(limit: UsageLimitConfig, onToggle: (Boolean) -> Unit, onEdit: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("应用使用限制", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub, modifier = Modifier.weight(1f))
                AppSwitch(checked = limit.enabled, onCheckedChange = onToggle)
            }
            Spacer(Modifier.height(4.dp))
            Text("超过设定时长后发送通知提醒（只提醒，不会强制拦截应用）；周末按节假日规则计算。", fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(8.dp))
            LimitRow("每日可用时长", limit.dailyMs?.let { fmtDuration(it) } ?: "未设置", onEdit)
            LimitRow("工作日可用时长", limit.workdayMs?.let { fmtDuration(it) } ?: "未设置", onEdit)
            LimitRow("节假日可用时长", limit.holidayMs?.let { fmtDuration(it) } ?: "未设置", onEdit)
        }
    }
}
@Composable
private fun LimitRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = TextSub, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = TextMain)
        Spacer(Modifier.width(6.dp))
        Chevron()
    }
}
/** 应用管理卡（进入详情页立即固定渲染骨架，异步数据原位填充；操作按钮严格三个：强行停止 / 停用 / 卸载）。 */
@Composable
private fun AppManageCard(
    pkg: String,
    label: String,
    profile: AppProfileRow?,
    monitor: MonitorManager?,
    advanced: Boolean = true,
    repo: UsageRepository,
    onChanged: () -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    SectionTitle("应用管理")
    val running by (monitor?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MonitorManager.UiState()) }).collectAsState()
    val isSystemApp = profile?.preinstalled == true || profile?.source == com.usageguard.data.source.AppSource.SYSTEM_PREINSTALLED ||
        profile?.source == com.usageguard.data.source.AppSource.SYSTEM_COMPONENT ||
        profile?.source == com.usageguard.data.source.AppSource.SYSTEM_MODULE
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                when {
                    !advanced -> "需开启高级采集"
                    running.running -> "强行停止 / 停用 / 卸载操作（监控运行中）"
                    else -> "强行停止 / 停用 / 卸载操作（需先开启监控）"
                },
                fontSize = 12.sp, color = TextFaint
            )
            Spacer(Modifier.height(8.dp))
            val mgmtCtx = LocalContext.current
            val mgmtScope = rememberCoroutineScope()
            var confirmAction by remember { mutableStateOf<String?>(null) }
            var riskChecked by remember(confirmAction) { mutableStateOf(false) }
            var managing by remember { mutableStateOf(false) }
            val canManage = monitor != null && advanced && !managing && profile != null
            fun doManage(action: String) {
                if (managing) return
                managing = true
                mgmtScope.launch {
                    try {
                        val res = repo.manageAppDetailed(pkg, action)
                        val act = manageActionLabel(action)
                        val msg = if (res.ok) "${act}成功" else "${act}失败：${res.reason ?: "未知原因"}"
                        Toast.makeText(mgmtCtx, msg, Toast.LENGTH_SHORT).show()
                        if (res.ok) onChanged()
                    } finally {
                        managing = false
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { doManage("force_stop") },
                    enabled = canManage,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("强行停止", fontSize = 13.sp, maxLines = 1) }
                if (profile?.disabled == true) {
                    OutlinedButton(
                        onClick = { doManage("enable") },
                        enabled = canManage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("启用", fontSize = 13.sp, maxLines = 1) }
                } else {
                    OutlinedButton(
                        onClick = {
                            if (isSystemApp && profile?.installed != false) confirmAction = "disable" else confirmAction = "disable"
                        },
                        enabled = canManage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("停用", fontSize = 13.sp, maxLines = 1) }
                }
                if (profile?.installed == false) {
                    OutlinedButton(
                        onClick = { doManage("restore") },
                        enabled = canManage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("恢复", fontSize = 13.sp, maxLines = 1) }
                } else {
                    OutlinedButton(
                        onClick = { confirmAction = "uninstall" },
                        enabled = canManage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("卸载", fontSize = 13.sp, maxLines = 1) }
                }
            }
            confirmAction?.let { action ->
                val systemRisk = isSystemApp && (action == "disable" || action == "uninstall")
                if (systemRisk) {
                    AlertDialog(
                        onDismissRequest = { confirmAction = null },
                        title = { Text("系统应用风险确认") },
                        text = {
                            Column {
                                Text(
                                    "警告：您正在对系统应用 / 系统组件执行${manageActionLabel(action)}操作。停用或卸载系统关键应用可能导致系统功能异常、界面崩溃、数据丢失甚至无法正常开机，相关风险需由您自行承担。",
                                    fontSize = 14.sp, color = androidx.compose.ui.graphics.Color(0xFFD32F2F), lineHeight = 21.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    Modifier.fillMaxWidth().clickable { riskChecked = !riskChecked },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = riskChecked, onCheckedChange = { riskChecked = it })
                                    Text("我已了解风险", fontSize = 14.sp, color = TextMain)
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = { confirmAction = null; doManage(action) },
                                enabled = riskChecked,
                            ) {
                                Text(
                                    "确认${manageActionLabel(action)}",
                                    color = if (riskChecked) androidx.compose.ui.graphics.Color(0xFFD32F2F) else TextFaint,
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmAction = null }) { Text("取消") }
                        }
                    )
                } else {
                    AlertDialog(
                        onDismissRequest = { confirmAction = null },
                        title = { Text("确认${manageActionLabel(action)}") },
                        text = {
                            Text(
                                when {
                                    action == "uninstall" ->
                                        "确定要卸载「$label」吗？请先在「备份 APK」页保存当前安装包，否则卸载后可能无法恢复。"
                                    else ->
                                        "确定要对「$label」执行${manageActionLabel(action)}操作吗？该操作可能影响应用的使用。"
                                }
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { confirmAction = null; doManage(action) }) {
                                Text("确定", color = Primary)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmAction = null }) { Text("取消") }
                        }
                    )
                }
            }
        }
    }
}
/** 耗电区块：当日估算（系统累计） + 近 7 天柱状图 + 较平均 + 查看电池详情。 */
@Composable
private fun BatterySection(
    battery: AppDetailBattery?,
    advanced: Boolean,
    zone: ZoneId,
    onOpenBatteryApp: () -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    SectionTitle("电池用量")
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            val days = battery?.batteryDays
            when {
                !advanced -> {
                    // 基础模式：明确提示需高级采集，不再停在“正在读取…”
                    EmptyState(text = "基础模式下不采集应用耗电明细，需开启高级采集并保证无线调试或 Root 通道可用。")
                }
                battery == null -> {
                    EmptyState(text = "正在读取系统电池统计数据…")
                }
                days.isNullOrEmpty() && battery.batteryTodayMah == null && !battery.channelAvailable -> {
                    EmptyState(text = "电池统计通道当前不可用，无法读取系统 batterystats（需无线调试或 Root 通道可用）。")
                }
                days.isNullOrEmpty() && battery.batteryTodayMah == null -> {
                    EmptyState(text = "系统当前耗电周期暂无该应用记录，近 7 天也暂无已保存的历史快照。")
                }
                else -> {
                    if (!days.isNullOrEmpty()) {
                        val labels = days.map { it.dayId.substring(5) }
                        val values = days.map { it.totalMah?.toInt() }
                        DayDrainBars(
                            labels = labels,
                            values = values,
                            valueLabel = "耗电",
                            valueOf = { v -> "$v mAh" }
                        )
                    } else {
                        Text("近 7 天历史快照不足，暂无趋势图。", fontSize = 12.sp, color = TextSub)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("当日估算（系统累计）", fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
                        val todayText = battery.batteryTodayMah?.let { "$it mAh" } ?: when {
                            !battery.channelAvailable -> "通道不可用"
                            else -> "当前周期暂无记录"
                        }
                        Text(todayText, style = tnum(TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextMain)))
                    }
                    val avgMah = BatteryMath.averageOfLast(days?.map { it.totalMah?.toInt() } ?: emptyList())
                    if (avgMah != null && battery.batteryTodayMah != null) {
                        val vs = BatteryMath.vsAverage(battery.batteryTodayMah.toInt(), avgMah)
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("较近 7 天平均", fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
                            Text(vs.text, style = tnum(TextStyle(fontSize = 13.sp, color = TextMain)))
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenBatteryApp, modifier = Modifier.fillMaxWidth()) {
                Text("查看电池详情", fontSize = 13.sp)
            }
        }
    }
}
private fun fmtBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format("%.1f GB", b.toDouble() / (1L shl 30))
    b >= 1L shl 20 -> String.format("%.1f MB", b.toDouble() / (1L shl 20))
    b >= 1L shl 10 -> String.format("%.1f KB", b.toDouble() / (1L shl 10))
    else -> "$b B"
}
private fun manageActionLabel(action: String): String = when (action) {
    "disable" -> "停用"
    "enable" -> "启用"
    "uninstall" -> "卸载"
    "restore" -> "恢复"
    "force_stop" -> "强行停止"
    else -> action
}
