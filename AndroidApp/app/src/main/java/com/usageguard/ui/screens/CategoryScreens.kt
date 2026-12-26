package com.usageguard.ui.screens

import androidx.compose.material3.Text

import com.usageguard.data.repo.OnlineBatch
import com.usageguard.ui.common.appTextFieldColors
import com.usageguard.ui.common.AppSwitch
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.category.AppCategoryCatalog
import com.usageguard.data.category.CategoryIds
import com.usageguard.data.repo.AppCategory
import com.usageguard.data.repo.CategoryAppStat
import com.usageguard.data.repo.CategoryChartData
import com.usageguard.data.repo.CategoryStat
import com.usageguard.data.repo.CategoryStatsResult
import com.usageguard.data.repo.RealUsageRepository
import com.usageguard.data.repo.UsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.common.rememberPersistentLazyListState
import com.usageguard.ui.common.rememberPersistentScrollState
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.SettingsSectionRow
import com.usageguard.ui.common.fmtDateTime
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.util.Range
import kotlinx.coroutines.launch
import java.time.Instant

private fun catColor(argb: Int): Color = Color(argb)
private fun catFmtBytes(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format("%.1f KB", b / 1024.0)
    b < 1024L * 1024L * 1024L -> String.format("%.1f MB", b / 1024.0 / 1024.0)
    else -> String.format("%.2f GB", b / 1024.0 / 1024.0 / 1024.0)
}
private fun niceMaxMinutes(v: Int): Int {
    if (v <= 0) return 10
    val candidates = listOf(5, 10, 15, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720, 1440, 2880, 4320, 10080, 20160, 43200, 100000)
    return candidates.firstOrNull { it >= v } ?: ((v + 59) / 60 * 60)
}
private fun fmtMinutesAxis(m: Int): String = if (m >= 120) {
    val h = m / 60
    val rem = m % 60
    if (rem == 0) "${h}小时" else "${h}小时${rem}分"
} else "${m}分钟"
// ==================== 首页应用分类卡片 ====================
@Composable
fun HomeCategoryCard(
    repo: UsageRepository,
    range: Range,
    refreshKey: Long,
    onOpen: () -> Unit,
) {
    val stats by produceState<CategoryStatsResult?>(null, range, refreshKey) {
        value = runCatching { repo.categoryStats(range, includeSystem = false, now = Instant.now()) }.getOrNull()
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
        colors = CardDefaults.cardColors(containerColor = Card),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("应用分类", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                Text("查看 ›", fontSize = 13.sp, color = TextSub)
            }
            Spacer(Modifier.height(4.dp))
            val s = stats
            if (s == null) {
                Text("正在统计分类用量…", fontSize = 12.sp, color = TextFaint)
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(52.dp))
            } else {
                Text("${range.label} · 已统计 ${fmtDuration(s.totalMs)}", fontSize = 12.sp, color = TextFaint)
                val top = s.stats.filter { it.totalMs > 0 }.take(3)
                Spacer(Modifier.height(10.dp))
                if (top.isEmpty()) {
                    Text("暂无分类使用数据", fontSize = 13.sp, color = TextFaint)
                } else {
                    top.forEach { st ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(catColor(st.category.color)))
                            Spacer(Modifier.width(8.dp))
                            Text(AppCategoryCatalog.displayName(st.category.id, st.category.name, false), fontSize = 14.sp, color = TextMain, modifier = Modifier.width(74.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Field)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(st.percent.coerceIn(0f, 1f)).clip(RoundedCornerShape(3.dp)).background(catColor(st.category.color)))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(String.format("%.0f%%", st.percent * 100), fontSize = 12.sp, color = TextSub, modifier = Modifier.width(38.dp))
                        }
                    }
                }
            }
        }
    }
}
// ==================== 分类统计页 ====================
@Composable
fun CategoryStatsScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenCategory: (Int) -> Unit,
    onManage: () -> Unit,
    onOpenOnlineResult: () -> Unit = {},
    refreshKey: Long = 0L,
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    val scope = rememberCoroutineScope()
    var range by rememberSaveable { mutableStateOf(Range.TODAY) }
    var includeSystem by rememberSaveable { mutableStateOf(false) }
    var localTick by remember { mutableStateOf(0) }
    var autoRunning by remember { mutableStateOf(false) }
    var autoDone by remember { mutableStateOf(0) }
    var autoTotal by remember { mutableStateOf(0) }
    var autoSummary by remember { mutableStateOf("") }
    var lastBatch by remember { mutableStateOf<OnlineBatch?>(null) }
    var autoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit, resumeTick, refreshKey) {
        autoSummary = runCatching { repo.lastOnlineClassifySummary() }.getOrDefault("")
        lastBatch = runCatching { repo.lastOnlineBatch() }.getOrNull()
    }
    val result by produceState<CategoryStatsResult?>(null, range, includeSystem, refreshKey, advanced, localTick) {
        value = runCatching { repo.categoryStats(range, includeSystem, Instant.now()) }.getOrNull()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("CategoryScreens.CategoryStatsScreen.1", ready = result != null)).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("应用分类", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            TextButton(onClick = onManage) { Text("管理分类", fontSize = 14.sp, color = Primary) }
        }
        RangeSwitcher(range = range, onChange = { range = it })
        Spacer(Modifier.height(10.dp))
        val s = result
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Column(Modifier.padding(16.dp)) {
                Text("总使用时长", fontSize = 12.sp, color = TextFaint)
                Spacer(Modifier.height(2.dp))
                Text(if (s == null) "统计中…" else fmtDuration(s.totalMs), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("包含系统应用", fontSize = 14.sp, color = TextMain)
                        Text(if (includeSystem) "系统应用计入总时长与分类排行" else "系统应用已从总时长与排行中剔除", fontSize = 11.sp, color = TextFaint)
                    }
                    AppSwitch(checked = includeSystem, onCheckedChange = { includeSystem = it })
                }
                if (!advanced) {
                    Spacer(Modifier.height(6.dp))
                    Text("当前为基础模式：展示前台时长、占比、启动次数与使用天数；开启高级采集后可查看后台、流量、电量与通知次数。", fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 一键自动联网分类：仅处理未分类用户应用，不动已有分类
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Row(
                Modifier.fillMaxWidth().clickable {
                    if (autoRunning) {
                        autoJob?.cancel(); autoJob = null
                    } else if (autoJob?.isActive != true) {
                        autoRunning = true
                        autoDone = 0
                        autoTotal = 0
                        autoSummary = "正在联网分类…"
                        val startedAt = System.currentTimeMillis()
                        autoJob = scope.launch {
                            var lastDone = 0
                            var lastTotal = 0
                            var openResult = false
                            try {
                                val r = repo.classifyUncategorizedOnline { done, total, label ->
                                    autoDone = done
                                    autoTotal = total
                                    lastDone = done
                                    lastTotal = total
                                    if (total > 0) autoSummary = "正在联网分类 $done/$total：$label"
                                }
                                if (r.total > 0) {
                                    autoSummary = "共 ${r.total} 个未分类应用：自动归类 ${r.autoClassified} 个，待确认建议 ${r.suggested} 个，未识别 ${r.failed} 个" +
                                        if (r.canceled) "（已停止）" else ""
                                    openResult = true
                                } else {
                                    autoSummary = "当前没有未分类应用，无需联网分类"
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                val latest = runCatching { repo.lastOnlineBatch() }.getOrNull()
                                if (latest != null && latest.total > 0 && latest.timestamp >= startedAt) {
                                    autoSummary = "共 ${latest.total} 个未分类应用：自动归类 ${latest.autoClassified} 个，待确认建议 ${latest.suggested} 个，未识别 ${latest.failed} 个（已停止）"
                                    openResult = true
                                } else {
                                    autoSummary = "已停止：已处理 $lastDone/$lastTotal 个未分类应用，已有归类结果已保留"
                                }
                            } catch (t: Throwable) {
                                autoSummary = "联网分类未完成：${t.message ?: "未知错误"}"
                            } finally {
                                autoRunning = false
                                autoJob = null
                                localTick++
                                if (openResult) onOpenOnlineResult()
                            }
                        }
                    }
                }.padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (autoRunning) "正在联网分类 ${autoDone}/${autoTotal.coerceAtLeast(1)}…（点击停止）" else "一键自动联网分类",
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Primary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (autoSummary.isNotEmpty()) autoSummary else "自动识别未分类应用，仅查询应用宝 / 酷安公开页面，不修改已有分类",
                        fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp,
                    )
                }
                if (!autoRunning) {
                    Spacer(Modifier.width(8.dp))
                    Text("开始 ›", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Primary)
                }
            }
            val batch = lastBatch
            if (batch != null) {
                InsetDivider()
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !autoRunning) { onOpenOnlineResult() }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("最近一次分类结果", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextMain)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "共 ${batch.total} 个：自动归类 ${batch.autoClassified} · 待确认建议 ${batch.suggested} · 未识别 ${batch.failed}" +
                                if (batch.canceled) "（中途停止）" else "",
                            fontSize = 11.sp, color = TextSub, lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("查看结果 ›", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Primary)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (s == null) {
            LoadingState("正在统计分类用量…")
        } else {
            val rows = s.stats.filter { it.totalMs > 0 }
            if (rows.isEmpty()) {
                EmptyState("${range.label}暂无使用记录")
            } else {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        rows.forEachIndexed { idx, st ->
                            CategoryRankRow(st = st, onClick = { onOpenCategory(st.category.id) })
                            if (idx != rows.lastIndex) InsetDivider()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable
private fun CategoryRankRow(st: CategoryStat, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(catColor(st.category.color)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.width(92.dp)) {
            Text(AppCategoryCatalog.displayName(st.category.id, st.category.name, false), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${st.appCount} 个应用", fontSize = 11.sp, color = TextFaint)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(Field)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(st.percent.coerceIn(0f, 1f)).clip(RoundedCornerShape(4.dp)).background(catColor(st.category.color)))
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(String.format("%.1f%%", st.percent * 100), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Text(fmtDuration(st.totalMs), fontSize = 11.sp, color = TextFaint)
        }
    }
}
// ==================== 分类详情页 ====================
@Composable
fun CategoryDetailScreen(
    categoryId: Int,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    onManage: () -> Unit = {},
    refreshKey: Long = 0L,
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    var range by rememberSaveable { mutableStateOf(Range.TODAY) }
    var includeSystem by rememberSaveable { mutableStateOf(false) }
    var detailTick by remember { mutableStateOf(0) }
    val stats by produceState<CategoryStatsResult?>(null, range, includeSystem, refreshKey, advanced, detailTick) {
        value = runCatching { repo.categoryStats(range, includeSystem, Instant.now()) }.getOrNull()
    }
    val chart by produceState<CategoryChartData?>(null, categoryId, range, includeSystem, refreshKey, detailTick) {
        value = runCatching { repo.categoryChart(categoryId, range, includeSystem, Instant.now()) }.getOrNull()
    }
    val cat = stats?.stats?.firstOrNull { it.category.id == categoryId }?.category
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("CategoryScreens.CategoryDetail.$categoryId.$range", ready = stats != null)).padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text(
                cat?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "分类详情",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f),
            )
        }
        RangeSwitcher(range = range, onChange = { range = it })
        Spacer(Modifier.height(10.dp))
        val st = stats?.stats?.firstOrNull { it.category.id == categoryId }
        val allTotal = stats?.totalMs ?: 0L
        val color = catColor(st?.category?.color ?: 0xFF9AA0A6.toInt())
        // 概览卡
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(color))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        cat?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "…",
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                        modifier = Modifier.weight(1f),
                    )
                    if (categoryId == CategoryIds.UNCLASSIFIED) {
                        Text("系统兜底", fontSize = 11.sp, color = TextFaint)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(fmtDuration(st?.totalMs ?: 0L), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = TextMain)
                val pct = if (allTotal > 0 && st != null) st.totalMs.toFloat() / allTotal * 100 else 0f
                Spacer(Modifier.height(2.dp))
                Text("占全部统计时长 ${String.format("%.1f%%", pct)} · ${st?.appCount ?: 0} 个应用", fontSize = 12.sp, color = TextSub)
                val ch = chart
                if (ch != null && ch.previousTotalMs != null) {
                    val diff = ch.currentTotalMs - ch.previousTotalMs
                    val prevLabel = when (range) {
                        Range.TODAY -> "昨日"; Range.WEEK -> "上周"; Range.MONTH -> "上月"; else -> "上周期"
                    }
                    val cmp = when {
                        diff < 0 -> "较$prevLabel 减少 ${fmtDuration(-diff)}"
                        diff > 0 -> "较$prevLabel 增加 ${fmtDuration(diff)}"
                        else -> "与$prevLabel 持平"
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(cmp, fontSize = 12.sp, color = TextFaint)
                }
                if (!advanced) {
                    Spacer(Modifier.height(8.dp))
                    Text("基础模式：统计前台使用时长；高级模式将补充后台时长、流量、电量与通知次数。", fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 分布图卡
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Column(Modifier.padding(vertical = 14.dp)) {
                val chartTitle = when (range) {
                    Range.TODAY -> "今天 · 每小时使用"
                    Range.WEEK -> "本周 · 每天使用"
                    Range.MONTH -> "本月 · 每天使用"
                    Range.ALL -> "总共 · 每周使用"
                }
                Text(chartTitle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.height(8.dp))
                val ch = chart
                if (ch == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        Text("正在读取分布数据…", fontSize = 12.sp, color = TextFaint)
                    }
                } else if (ch.valuesMinutes.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        Text("暂无分布数据", fontSize = 13.sp, color = TextFaint)
                    }
                } else {
                    CategoryBars(
                        labels = ch.labels,
                        values = ch.valuesMinutes,
                        color = color,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 应用列表
        val apps = st?.apps.orEmpty()
        if (apps.isEmpty()) {
            EmptyState("${range.label}该分类暂无应用使用记录")
        } else {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    apps.forEachIndexed { idx, app ->
                        CategoryAppRow(
                            app = app,
                            categoryTotal = st?.totalMs ?: 0L,
                            advanced = advanced,
                            onClick = { onOpenApp(app.pkg) },
                            repo = repo,
                            showSuggestion = categoryId == CategoryIds.UNCLASSIFIED,
                            onSuggestionChanged = { detailTick++ },
                            refreshKey = detailTick,
                        )
                        if (idx != apps.lastIndex) InsetDivider()
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable
private fun CategoryBars(
    labels: List<String>,
    values: List<Int>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    var selected by remember(labels, values) { mutableStateOf<Int?>(null) }
    val maxVal = values.maxOrNull() ?: 0
    val tickMax = niceMaxMinutes(maxVal)
    val n = values.size
    val bubbleZone = 42.dp
    val barHeight = 104.dp
    val labelZone = 18.dp
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(bubbleZone), contentAlignment = Alignment.Center) {
            if (selected != null && selected in values.indices) {
                val i = selected!!
                Box(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("${labels[i]} · ${fmtDuration(values[i] * 60_000L)}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextMain)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(barHeight + labelZone)) {
            // 纵轴刻度
            Column(Modifier.width(52.dp).height(barHeight), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                Text(fmtMinutesAxis(tickMax), fontSize = 10.sp, color = TextFaint, maxLines = 1)
                Text(fmtMinutesAxis(tickMax / 2), fontSize = 10.sp, color = TextFaint, maxLines = 1)
                Text("0", fontSize = 10.sp, color = TextFaint, maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                BoxWithConstraints(Modifier.fillMaxWidth().height(barHeight)) {
                    // 网格线
                    Column(Modifier.matchParentSize(), verticalArrangement = Arrangement.SpaceBetween) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Line.copy(alpha = 0.6f)))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Line.copy(alpha = 0.35f)))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Line.copy(alpha = 0.6f)))
                    }
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(if (n > 16) 1.dp else 3.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        values.forEachIndexed { i, v ->
                            val frac = if (tickMax > 0) v.toFloat() / tickMax else 0f
                            Box(
                                Modifier.weight(1f).fillMaxHeight().clickable { selected = if (selected == i) null else i },
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                if (v > 0) {
                                    Box(
                                        Modifier
                                            .let { if (n == 1) it.width(22.dp) else it.fillMaxWidth(if (n > 20) 0.78f else 0.62f) }
                                            .fillMaxHeight(frac.coerceIn(0.02f, 1f))
                                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                            .background(if (selected == i) color else color.copy(alpha = 0.92f))
                                    )
                                }
                            }
                        }
                    }
                }
                // 横轴标签：24 小时每 6 格显示、30 天取首尾与中点、其余全显
                Row(Modifier.fillMaxWidth().height(labelZone), verticalAlignment = Alignment.CenterVertically) {
                    values.indices.forEach { i ->
                        val show = when {
                            n == 24 -> i == 0 || i == 6 || i == 12 || i == 18
                            n > 16 -> i == 0 || i == n / 2 || i == n - 1
                            else -> true
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (show) {
                                Text(
                                    labels.getOrElse(i) { "" }.let { if (n == 24) it.take(2) else it },
                                    fontSize = 9.sp, color = TextFaint, maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun CategoryAppRow(
    app: CategoryAppStat,
    categoryTotal: Long,
    advanced: Boolean,
    onClick: () -> Unit,
    repo: UsageRepository? = null,
    showSuggestion: Boolean = false,
    onSuggestionChanged: () -> Unit = {},
    refreshKey: Int = 0,
) {
    val scope = rememberCoroutineScope()
    val suggestion by produceState<Pair<Int, String>?>(null, app.pkg, showSuggestion, refreshKey) {
        value = if (showSuggestion && repo != null) runCatching { repo.onlineCategorySuggestion(app.pkg) }.getOrNull() else null
    }
    val sugCat by produceState<AppCategory?>(null, suggestion?.first) {
        val cid = suggestion?.first
        value = if (cid != null && repo != null) runCatching { repo.appCategories().firstOrNull { it.id == cid } }.getOrNull() else null
    }
    Column {
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app.pkg, app.label, 42.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(app.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (!app.installed) {
                    Spacer(Modifier.width(6.dp))
                    Text("已卸载", fontSize = 10.sp, color = TextFaint, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Field).padding(horizontal = 4.dp, vertical = 1.dp))
                }
            }
            val basic = "启动 ${app.launches} 次 · 使用 ${app.usedDays} 天"
            Spacer(Modifier.height(2.dp))
            Text(basic, fontSize = 11.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (advanced) {
                val adv = buildString {
                    append("后台 ").append(app.bgMs?.let { fmtDuration(it) } ?: "不可得")
                    append(" · 流量 ").append(app.trafficBytes?.let { catFmtBytes(it) } ?: "不可得")
                    append(" · 电量 ").append(app.mah?.let { String.format("%.1f mAh", it) } ?: "不可得")
                    append(" · 通知 ").append(app.notifCount?.let { "${it} 次" } ?: "未授权")
                }
                Spacer(Modifier.height(1.dp))
                Text(adv, fontSize = 10.sp, color = TextFaint, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(fmtDuration(app.usageMs), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextMain)
            val p = if (categoryTotal > 0) app.usageMs.toFloat() / categoryTotal * 100 else 0f
            Text(String.format("%.1f%%", p), fontSize = 10.sp, color = TextFaint)
        }
    }
    val sg = suggestion
    if (showSuggestion && sg != null && repo != null) {
        val cid = sg.first
        val src = sg.second
        Row(
            Modifier.fillMaxWidth().padding(start = 66.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "建议：${sugCat?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "#$cid"}（$src）",
                fontSize = 11.sp, color = Primary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = {
                scope.launch {
                    repo.assignAppCategory(app.pkg, cid)
                    onSuggestionChanged()
                }
            }) { Text("确认", fontSize = 12.sp, color = Primary) }
            TextButton(onClick = {
                scope.launch {
                    repo.ignoreOnlineCategorySuggestion(app.pkg)
                    onSuggestionChanged()
                }
            }) { Text("忽略", fontSize = 12.sp, color = TextSub) }
        }
    }
    }
}
// ==================== 分类管理页 ====================
@Composable
fun CategoryManageScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenAssign: (Int) -> Unit,
    onOpenDetail: (Int) -> Unit,
    refreshKey: Long = 0L,
) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val cats by produceState<List<AppCategory>>(emptyList(), tick, refreshKey) { value = repo.appCategories() }
    val counts by produceState<Map<Int, Int>>(emptyMap(), tick, refreshKey) {
        value = repo.categoryManagementRows().associate { it.first.id to it.second }
    }
    val stats by produceState<CategoryStatsResult?>(null, tick, refreshKey) {
        value = runCatching { repo.categoryStats(Range.ALL, includeSystem = true, Instant.now()) }.getOrNull()
    }
    var showCreate by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<AppCategory?>(null) }
    var deleteTarget by remember { mutableStateOf<AppCategory?>(null) }
    var reclassifyCount by remember { mutableStateOf<Int?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("CategoryScreens.CategoryManageScreen.1", ready = cats.isNotEmpty())).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("管理分类", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            TextButton(onClick = { showCreate = true }) { Text("新建分类", fontSize = 14.sp, color = Primary) }
        }
        Text("预置分类不可删除；未分类为系统兜底项，不可改名、换色或删除。", fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Column {
                cats.forEachIndexed { idx, c ->
                    val total = stats?.stats?.firstOrNull { it.category.id == c.id }?.totalMs ?: 0L
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenAssign(c.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(catColor(c.color)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(AppCategoryCatalog.displayName(c.id, c.name, false), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
                            Text("${counts[c.id] ?: 0} 个应用 · ${fmtDuration(total)}", fontSize = 11.sp, color = TextFaint)
                        }
                        if (c.id != CategoryIds.UNCLASSIFIED) {
                            TextButton(onClick = { editTarget = c }) { Text("⋯", fontSize = 16.sp, color = TextSub) }
                        }
                        if (c.id != CategoryIds.UNCLASSIFIED && !c.isPreset) {
                            TextButton(onClick = { deleteTarget = c }) { Text("删除", fontSize = 12.sp, color = TextFaint) }
                        }
                    }
                    if (idx != cats.lastIndex) InsetDivider()
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
            Column(Modifier.padding(14.dp)) {
                Text("重新按建议归类", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(4.dp))
                Text("只处理未分类与自动归类的应用，不会改动你手动归类的应用；执行前会先显示受影响数量。", fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val n = repo.reclassifyApps(dryRun = true)
                            reclassifyCount = n
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("检查可重新归类的应用", fontSize = 14.sp) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (showCreate || editTarget != null) {
        CategoryEditDialog(
            initial = editTarget,
            onDismiss = { showCreate = false; editTarget = null },
            onConfirm = { name, color ->
                scope.launch {
                    val ok = if (editTarget == null) {
                        repo.createAppCategory(name, color) > 0
                    } else {
                        repo.updateAppCategory(editTarget!!.id, name, color)
                    }
                    if (!ok) {
                        android.widget.Toast.makeText(context, "分类名称不能为空或与其他分类重复", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        showCreate = false; editTarget = null; tick++
                    }
                }
            },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除分类？") },
            text = { Text("删除「${AppCategoryCatalog.displayName(target.id, target.name, false)}」后，其下应用会按内置建议/系统类别重新自动归类（不保留手动归属）。") },
            confirmButton = {
                TextButton(onClick = {
                    val id = target.id
                    deleteTarget = null
                    scope.launch { repo.deleteAppCategory(id); tick++ }
                }) { Text("删除", color = Primary) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
    reclassifyCount?.let { n ->
        AlertDialog(
            onDismissRequest = { reclassifyCount = null },
            title = { Text("重新按建议归类？") },
            text = {
                Text(if (n == 0) "当前没有需要重新归类的应用（未分类与自动归类应用都已符合建议）。" else "预计调整 $n 个应用的分类（仅处理未分类与自动归类项，手动归类保持不变）。")
            },
            confirmButton = {
                if (n > 0) {
                    TextButton(onClick = {
                        reclassifyCount = null
                        scope.launch {
                            val changed = repo.reclassifyApps(dryRun = false)
                            android.widget.Toast.makeText(context, "已重新归类 $changed 个应用", android.widget.Toast.LENGTH_SHORT).show()
                            tick++
                        }
                    }) { Text("执行归类", color = Primary) }
                } else {
                    TextButton(onClick = { reclassifyCount = null }) { Text("知道了") }
                }
            },
            dismissButton = { if (n > 0) TextButton(onClick = { reclassifyCount = null }) { Text("取消") } },
        )
    }
}
@Composable
private fun CategoryEditDialog(
    initial: AppCategory?,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var color by remember(initial) { mutableStateOf(initial?.color ?: AppCategoryCatalog.customColors.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建分类" else "编辑分类") },
        text = {
            Column {
                OutlinedTextField(colors = appTextFieldColors(),
                    value = name, onValueChange = { if (it.length <= 12) name = it },
                    label = { Text("分类名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text("颜色", fontSize = 13.sp, color = TextSub)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppCategoryCatalog.customColors.forEach { c ->
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(catColor(c))
                                .border(if (color == c) 2.dp else 0.dp, if (color == c) TextMain else Color.Transparent, CircleShape)
                                .clickable { color = c }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onConfirm(name.trim(), color) }) { Text("保存", color = Primary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
// ==================== 分类应用管理（搜索/多选/全选） ====================
@Composable
fun CategoryAssignScreen(
    categoryId: Int,
    repo: UsageRepository,
    onBack: () -> Unit,
    refreshKey: Long = 0L,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val allApps by produceState<List<com.usageguard.data.repo.AppRow>?>(null, tick, refreshKey) {
        value = runCatching { repo.allApps(Range.ALL) }.getOrNull()
        ColdStartHintState.categoryAssignFirstLoadDone = true
    }
    var assignMap by remember { mutableStateOf<Map<String, Int>?>(null) }
    LaunchedEffect(tick, refreshKey) {
        assignMap = runCatching { repo.categoryAssignmentMap() }.getOrDefault(emptyMap())
    }
    val cats by produceState<List<AppCategory>>(emptyList(), tick) { value = repo.appCategories() }
    val category = cats.firstOrNull { it.id == categoryId }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var initialized by remember { mutableStateOf(false) }
    val initialAssigned = remember(assignMap) { assignMap.orEmpty().filterValues { it == categoryId }.keys }
    LaunchedEffect(assignMap) {
        if (!initialized) {
            assignMap?.let {
                selected = it.filterValues { v -> v == categoryId }.keys
                initialized = true
            }
        }
    }
    val filtered = remember(allApps, query, initialAssigned, assignMap) {
        allApps.orEmpty()
            .filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
            .sortedWith(compareByDescending<com.usageguard.data.repo.AppRow> { it.pkg in initialAssigned }.thenBy { it.label })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Column(Modifier.weight(1f)) {
                Text("管理应用", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text(
                    category?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "",
                    fontSize = 12.sp, color = TextFaint,
                )
            }
        }
        SearchField(
            value = query, onValueChange = { query = it },
            placeholder = "搜索应用名或包名",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("共 ${filtered.size} 个应用 · 已选 ${selected.size} 个", fontSize = 12.sp, color = TextFaint, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                selected = if (filtered.isNotEmpty() && filtered.all { it.pkg in selected }) emptySet() else filtered.map { it.pkg }.toSet()
            }) {
                Text(if (filtered.isNotEmpty() && filtered.all { it.pkg in selected }) "取消全选" else "全选当前结果", fontSize = 12.sp, color = Primary)
            }
        }
        val list = allApps
        if (list == null) {
            if (!ColdStartHintState.categoryAssignFirstLoadDone) LoadingState("正在读取应用列表…", Modifier.weight(1f))
            else Box(Modifier.weight(1f))
        } else if (filtered.isEmpty()) {
            EmptyState("没有匹配的应用", Modifier.weight(1f))
        } else {
            LazyColumn(
                state = rememberPersistentLazyListState("CategoryScreens.CategoryAssign.$categoryId", ready = list.isNotEmpty()),
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            ) {
                items(filtered, key = { it.pkg }) { app ->
                    val checked = app.pkg in selected
                    val curCat = assignMap?.get(app.pkg)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (checked) selected - app.pkg else selected + app.pkg
                        }.padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(app.pkg, app.label, 38.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (cats.firstOrNull { it.id == curCat }?.let { AppCategoryCatalog.displayName(it.id, it.name, false) } ?: "未分类") + " · " + fmtDuration(app.usageMs),
                                fontSize = 11.sp, color = TextFaint, maxLines = 1,
                            )
                        }
                        AppSwitch(
                            checked = checked,
                            onCheckedChange = { c -> selected = if (c) selected + app.pkg else selected - app.pkg },
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    val pkgs = selected.toList()
                    if (pkgs.isEmpty()) return@OutlinedButton
                    assignMap = assignMap.orEmpty() + pkgs.associateWith { CategoryIds.UNCLASSIFIED }
                    selected = emptySet()
                    scope.launch {
                        repo.assignAppsCategory(pkgs, CategoryIds.UNCLASSIFIED)
                        android.widget.Toast.makeText(context, "已移出分类（${pkgs.size} 个）", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("移出分类", fontSize = 14.sp) }
            Button(
                onClick = {
                    val pkgs = selected.toList()
                    if (pkgs.isEmpty()) return@Button
                    assignMap = assignMap.orEmpty() + pkgs.associateWith { categoryId }
                    selected = emptySet()
                    scope.launch {
                        repo.assignAppsCategory(pkgs, categoryId)
                        android.widget.Toast.makeText(context, "已归入分类（${pkgs.size} 个）", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("归入此分类", fontSize = 14.sp) }
        }
    }
}
// ==================== 底部选择器：应用页筛选 / 应用详情归类 ====================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryFilterSheet(
    categories: List<AppCategory>,
    counts: Map<Int, Int>,
    selectedId: Int?,
    onSelect: (Int?) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Card) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text("选择分类", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(null) }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("全部", fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text("${counts.values.sum()}", fontSize = 12.sp, color = TextFaint)
                        if (selectedId == null) { Spacer(Modifier.width(8.dp)); Text("✓", color = Primary) }
                    }
                }
                items(categories, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(c.id) }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(catColor(c.color)))
                        Spacer(Modifier.width(10.dp))
                        Text(AppCategoryCatalog.displayName(c.id, c.name, false), fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text("${counts[c.id] ?: 0}", fontSize = 12.sp, color = TextFaint)
                        if (selectedId == c.id) { Spacer(Modifier.width(8.dp)); Text("✓", color = Primary) }
                    }
                }
                item {
                    InsetDivider()
                    TextButton(onClick = { onDismiss(); onManage() }, modifier = Modifier.fillMaxWidth()) {
                        Text("管理分类", fontSize = 14.sp, color = Primary)
                    }
                }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCategoryAssignSheet(
    pkg: String,
    repo: UsageRepository,
    currentId: Int?,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var cats by remember { mutableStateOf<List<AppCategory>>(emptyList()) }
    var showCreate by remember { mutableStateOf(false) }
    LaunchedEffect(pkg) { cats = repo.appCategories() }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Card) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text("应用分类", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 500.dp)) {
                items(cats, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                repo.assignAppCategory(pkg, c.id)
                                onChanged(); onDismiss()
                            }
                        }.padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(catColor(c.color)))
                        Spacer(Modifier.width(10.dp))
                        Text(AppCategoryCatalog.displayName(c.id, c.name, false), fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                        if (currentId == c.id) Text("✓", color = Primary)
                    }
                }
                item {
                    InsetDivider()
                    TextButton(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("＋ 新建分类…", fontSize = 14.sp, color = Primary)
                    }
                }
            }
        }
    }
    if (showCreate) {
        CategoryEditDialog(
            initial = null,
            onDismiss = { showCreate = false },
            onConfirm = { name, color ->
                scope.launch {
                    val id = repo.createAppCategory(name, color)
                    if (id > 0) {
                        repo.assignAppCategory(pkg, id)
                        cats = repo.appCategories()
                        showCreate = false; onChanged(); onDismiss()
                    }
                }
            },
        )
    }
}
