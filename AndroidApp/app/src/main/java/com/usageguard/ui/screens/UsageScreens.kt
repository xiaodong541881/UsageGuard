package com.usageguard.ui.screens

import androidx.compose.foundation.background
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.BgAppRow
import com.usageguard.data.repo.BgCallDay
import com.usageguard.data.repo.CounterDay
import com.usageguard.data.repo.FUNCTIONAL_CATEGORIES
import com.usageguard.data.repo.FunctionalCategory
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.UsageAppRow
import com.usageguard.data.repo.UsageDay
import com.usageguard.data.repo.UsageLimitConfig
import com.usageguard.data.repo.functionalCategoryOf
import com.usageguard.domain.TrendPoint
import com.usageguard.monitor.NotificationAccess
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.CategoryIcon
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.ListRow
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.TrendBars
import com.usageguard.ui.common.UsageBars
import com.usageguard.ui.common.UsageHeader
import com.usageguard.ui.common.UsageMode
import com.usageguard.ui.common.UsageModeSwitcher
import com.usageguard.ui.common.UsageProgressBar
import com.usageguard.ui.common.dayBarLabel
import com.usageguard.ui.common.fmtDelta
import com.usageguard.ui.common.fmtDeltaCount
import com.usageguard.ui.common.fmtAxisMin
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.rangeLabel
import com.usageguard.ui.theme.Bg
import com.usageguard.ui.theme.Card as CardColor
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------- 内部数据 ----------

private data class DayVal(val date: String, val value: Long)

private data class TopAppRow(val pkg: String, val label: String, val usageMs: Long, val bgCalls: Int)

private data class NameRow(val pkg: String, val label: String, val usageMs: Long, val bgCalls: Int, val launches: Int)

private data class CatRow(val cat: FunctionalCategory, val total: Long)

private data class CatAppRow(val pkg: String, val label: String, val usageMs: Long, val bgCalls: Int)

// ---------- 周期辅助 ----------

private fun periodStart(range: Range, offset: Int, today: LocalDate): LocalDate = when (range) {
    Range.TODAY -> today.plusDays(offset.toLong())
    Range.WEEK -> today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
    Range.MONTH -> today.withDayOfMonth(1).plusMonths(offset.toLong())
    Range.ALL -> LocalDate.of(1970, 1, 1)
}

private fun periodEnd(range: Range, offset: Int, today: LocalDate): LocalDate = when (range) {
    Range.TODAY -> periodStart(range, offset, today)
    Range.WEEK -> periodStart(range, offset, today).plusDays(6)
    Range.MONTH -> periodStart(range, offset, today).withDayOfMonth(periodStart(range, offset, today).lengthOfMonth())
    Range.ALL -> today
}

private fun periodLabel(range: Range, offset: Int, start: LocalDate, end: LocalDate): String {
    val mdd = DateTimeFormatter.ofPattern("M月d日")
    return when (range) {
        Range.TODAY -> if (offset == 0) "今日" else start.format(mdd)
        Range.WEEK -> if (offset == 0) "本周" else "${start.format(mdd)}-${end.format(mdd)}"
        Range.MONTH -> if (offset == 0) "本月" else start.format(DateTimeFormatter.ofPattern("yyyy年M月"))
        Range.ALL -> "累计"
    }
}

private fun fillDays(raw: List<DayVal>, start: LocalDate, end: LocalDate): List<DayVal> {
    val map = raw.associateBy { it.date }
    val out = ArrayList<DayVal>()
    var d = start
    while (!d.isAfter(end)) {
        out.add(map[d.toString()] ?: DayVal(d.toString(), 0L))
        d = d.plusDays(1)
    }
    return out
}

private fun compactDelta(cur: Int, prev: Int): String = when {
    prev < 0 -> "无上期可比"
    cur > prev -> "+${cur - prev}"
    cur < prev -> "-${prev - cur}"
    else -> "持平"
}

private fun fmtTime(ts: Long, zone: ZoneId): String =
    if (ts <= 0L) "暂无记录"
    else Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))

private fun catTotalText(total: Long): String = when {
    total <= 0L -> "0 分钟"
    total < 60_000L -> "小于1分钟"
    else -> fmtDuration(total)
}

private fun modeLabelOf(mode: UsageMode): String = if (mode == UsageMode.SCREEN) "屏幕使用" else "后台使用"

// =====================================================================
// 一、使用统计总览页（屏幕 / 后台 口径对等）
// =====================================================================

@Composable
fun UsageOverviewScreen(
    mode: UsageMode,
    onModeChange: (UsageMode) -> Unit,
    range: Range,
    onRangeChange: (Range) -> Unit,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenApp: (String) -> Unit,
    refreshKey: Long,
    showModeSwitcher: Boolean = true,
    onOpenCategories: () -> Unit = {},
) {
    val zone = remember { ZoneId.systemDefault() }
    val context = LocalContext.current
    var dateOffset by rememberSaveable { mutableStateOf(0) }
    var selectedHour by remember { mutableStateOf<Int?>(null) }
    var appSort by remember { mutableStateOf(0) } // 0 按时长/次数，1 按名称
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(refreshKey) {
        while (true) {
            delay(30_000)
            tick++
        }
    }
    LaunchedEffect(mode, range, dateOffset) { selectedHour = null }

    val today = LocalDate.now()
    val pStart = periodStart(range, dateOffset, today)
    val pEnd = periodEnd(range, dateOffset, today)

    // 每日汇总（屏幕=分钟时长，后台=次数）
    val days by produceState<List<DayVal>>(emptyList(), mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, dateOffset, t)
        val e = periodEnd(range, dateOffset, t)
        value = if (mode == UsageMode.SCREEN)
            repo.usageDaysBetween(s.toString(), e.toString(), now).map { DayVal(it.date, it.foregroundMs) }
        else
            repo.bgCallDaysBetween(s.toString(), e.toString(), now).map { DayVal(it.date, it.count.toLong()) }
    }
    val filledDays = fillDays(days, pStart, pEnd)
    val total = days.sumOf { it.value }

    val prevTotal by produceState<Long>(0L, mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, dateOffset - 1, t)
        val e = periodEnd(range, dateOffset - 1, t)
        value = if (mode == UsageMode.SCREEN)
            repo.usageDaysBetween(s.toString(), e.toString(), now).sumOf { it.foregroundMs }
        else
            repo.bgCallDaysBetween(s.toString(), e.toString(), now).sumOf { it.count.toLong() }
    }
    val delta = total - prevTotal

    // 按小时分布（仅日视图；周/月用按天汇总柱状图）
    val hourBars by produceState<IntArray?>(null, mode, range, dateOffset, refreshKey, tick) {
        if (range == Range.TODAY) {
            val now = Instant.now()
            val t = now.atZone(zone).toLocalDate()
            val anchor = t.plusDays(dateOffset.toLong())
            value = if (mode == UsageMode.SCREEN) repo.usageByHourOf(anchor.toString(), now).toIntArray()
            else repo.bgCallsByHourOf(anchor.toString(), now)
        }
    }

    // 应用排行（屏幕=时长，后台=次数）
    val topApps by produceState<List<TopAppRow>>(emptyList(), mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, dateOffset, t)
        val e = periodEnd(range, dateOffset, t)
        value = if (mode == UsageMode.SCREEN)
            repo.usageAppsBetween(s.toString(), e.toString(), now).map { TopAppRow(it.pkg, it.label, it.usageMs, 0) }
        else
            repo.bgAppsBetween(s.toString(), e.toString(), now).map { TopAppRow(it.pkg, it.label, 0, it.bgCalls) }
    }
    // 只看前几个（Top 5）且不列含 0 的应用，其余通过"查看更多应用数据 >"进入完整列表
    val nonzeroTop = topApps.filter { if (mode == UsageMode.SCREEN) it.usageMs > 0 else it.bgCalls > 0 }
    val shownApps = if (appSort == 1) nonzeroTop.sortedBy { it.label } else nonzeroTop
    val hasMoreApps = nonzeroTop.size > 5
    val visibleApps = shownApps.take(5)
    val maxApp = shownApps.maxOfOrNull { if (mode == UsageMode.SCREEN) it.usageMs else it.bgCalls.toLong() } ?: 0L

    // 次数卡片（屏幕口径；仅日视图或今日）
    val counter by produceState<CounterDay?>(null, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        value = repo.counterDay(t.plusDays(dateOffset.toLong()).toString())
    }
    val prevCounter by produceState<CounterDay?>(null, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        value = repo.counterDay(t.plusDays(dateOffset.toLong() - 1).toString())
    }
    val notifTotal by produceState<Long>(0L, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val anchor = t.plusDays(dateOffset.toLong())
        value = repo.notificationCountsBetween(anchor.toString(), anchor.toString(), now).sumOf { it.count.toLong() }
    }
    val notifPrev by produceState<Long>(0L, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val anchor = t.plusDays(dateOffset.toLong() - 1)
        value = repo.notificationCountsBetween(anchor.toString(), anchor.toString(), now).sumOf { it.count.toLong() }
    }
    // 后台敏感调用（后台口径汇总卡片）
    val bgSensitive by produceState<Int>(0, mode, range, dateOffset, refreshKey, tick) {
        if (mode == UsageMode.BACKGROUND) {
            val now = Instant.now()
            val t = now.atZone(zone).toLocalDate()
            val s = periodStart(range, dateOffset, t)
            val e = periodEnd(range, dateOffset, t)
            value = repo.bgSensitiveCallsBetween(s.toString(), e.toString(), now)
        }
    }
    val prevSensitive by produceState<Int>(0, mode, range, dateOffset, refreshKey, tick) {
        if (mode == UsageMode.BACKGROUND) {
            val now = Instant.now()
            val t = now.atZone(zone).toLocalDate()
            val s = periodStart(range, dateOffset - 1, t)
            val e = periodEnd(range, dateOffset - 1, t)
            value = repo.bgSensitiveCallsBetween(s.toString(), e.toString(), now)
        }
    }
    val notifAuthorized = remember { NotificationAccess.isAuthorized(context) }
    // 按小时解锁分布：直接读取系统 UsageStats 的真实解锁事件
    val unlockHours by produceState<IntArray?>(null, range, dateOffset, refreshKey, tick) {
        if (range == Range.TODAY) {
            val now = Instant.now()
            val t = now.atZone(zone).toLocalDate()
            value = repo.unlockByHourOf(t.plusDays(dateOffset.toLong()).toString(), now)
        }
    }

    val deltaPrefix = when (range) {
        Range.TODAY -> "较昨日"
        Range.WEEK -> "较上周"
        Range.MONTH -> "较上月"
        Range.ALL -> "较上一期"
    }
    val periodTitle = periodLabel(range, dateOffset, pStart, pEnd)
    val anchorLabel = if (dateOffset == 0) "今日" else pStart.format(DateTimeFormatter.ofPattern("M月d日"))

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberPersistentScrollState("UsageScreens.UsageOverviewScreen.1"))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(onBack, "屏幕使用", periodTitle)
        Spacer(Modifier.height(4.dp))
        AppSegmentedControl(
            labels = listOf("屏幕使用", "后台使用", "应用分类"),
            selectedIndex = if (mode == UsageMode.SCREEN) 0 else 1,
            onSelect = { idx ->
                when (idx) {
                    0 -> onModeChange(UsageMode.SCREEN)
                    1 -> onModeChange(UsageMode.BACKGROUND)
                    else -> onOpenCategories()
                }
            },
        )
        Spacer(Modifier.height(12.dp))
        RangeSwitcher(range, onRangeChange, options = listOf(Range.TODAY, Range.WEEK, Range.MONTH))
        Spacer(Modifier.height(12.dp))

        // 日期切换条 + 总览
        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { dateOffset-- }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一周期", tint = TextMain)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "$periodTitle${if (mode == UsageMode.SCREEN) "屏幕使用时长" else "后台调用次数"}",
                        style = tnum(TextStyle(fontSize = 16.sp)), fontWeight = FontWeight.SemiBold, color = TextMain,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (mode == UsageMode.SCREEN) fmtDuration(total) else "$total 次",
                        style = tnum(TextStyle(fontSize = 28.sp)), fontWeight = FontWeight.Bold, color = Primary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (mode == UsageMode.SCREEN) fmtDelta(deltaPrefix, delta) else fmtDeltaCount(deltaPrefix, delta),
                        style = tnum(TextStyle(fontSize = 12.sp)), color = TextSub
                    )
                }
                IconButton(onClick = { dateOffset++ }, enabled = dateOffset < 0) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一周期",
                        tint = if (dateOffset < 0) TextMain else TextFaint
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // 按小时 / 按天柱状图
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (range == Range.TODAY) "$anchorLabel 每小时分布" else "$periodTitle 按天汇总",
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain
                )
                Spacer(Modifier.height(12.dp))
                if (range == Range.TODAY) {
                    val bars = hourBars
                    if (bars == null) {
                        LoadingState()
                    } else {
                        UsageBars(
                            bars,
                            if (mode == UsageMode.SCREEN) "屏幕使用时长" else "后台调用次数",
                            if (mode == UsageMode.SCREEN) { m -> fmtDuration(m * 60_000L) } else { c -> "$c 次" },
                            selectedHour,
                            { selectedHour = it },
                            maxCap = if (mode == UsageMode.SCREEN) 60 else null
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (mode == UsageMode.SCREEN) "按小时前台使用分钟数" else "按小时后台调用次数（次数口径，非时长）",
                        fontSize = 11.sp, color = TextFaint
                    )
                } else {
                    val dayCount = ChronoUnit.DAYS.between(pStart, pEnd) + 1
                    val avg = total / dayCount
                    val prevAvg = prevTotal / dayCount
                    val deltaAvg = avg - prevAvg
                    if (avg == 0L && prevAvg == 0L) {
                        EmptyState("暂无数据")
                    } else {
                        Text(
                            if (mode == UsageMode.SCREEN) "日均 ${fmtDuration(avg)} · ${fmtDelta(deltaPrefix, deltaAvg)}"
                            else "后台日均 $avg 次 · ${fmtDeltaCount(deltaPrefix, deltaAvg)}",
                            style = tnum(TextStyle(fontSize = 12.sp)), color = TextSub
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    TrendBars(
                        filledDays.map { TrendPoint(dayBarLabel(it.date, range), it.value) },
                        valueLabel = if (mode == UsageMode.SCREEN) "屏幕使用时长" else "后台调用次数",
                        valueOf = if (mode == UsageMode.SCREEN) { ms -> fmtDuration(ms) } else { c -> "$c 次" },
                        tickBaseMs = if (mode == UsageMode.SCREEN) 60_000L else null,
                        axisValueOf = if (mode == UsageMode.SCREEN) { v -> fmtAxisMin(v / 60_000) } else { v -> "$v" }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("按天汇总 · 无数据日期显示为空", fontSize = 11.sp, color = TextFaint)
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // 应用使用情况 / 后台应用排行
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (mode == UsageMode.SCREEN) "${periodTitle}应用使用情况" else "${periodTitle}后台应用排行",
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                AppSegmentedControl(
                    labels = listOf(if (mode == UsageMode.SCREEN) "按时长" else "按次数", "按名称"),
                    selectedIndex = appSort,
                    onSelect = { appSort = it },
                    containerColor = Field,
                )
                Spacer(Modifier.height(6.dp))
                if (visibleApps.isEmpty()) {
                    EmptyState("该时间范围暂无${if (mode == UsageMode.SCREEN) "使用" else "后台调用"}记录")
                } else {
                    visibleApps.forEach { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenApp(app.pkg) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(app.pkg, app.label, 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        app.label, fontSize = 15.sp, color = TextMain,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        if (mode == UsageMode.SCREEN) fmtDuration(app.usageMs) else "${app.bgCalls} 次",
                                        style = tnum(TextStyle(fontSize = 13.sp)), color = TextSub
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                UsageProgressBar(
                                    if (mode == UsageMode.SCREEN) app.usageMs else app.bgCalls.toLong(),
                                    maxApp
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Chevron()
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (hasMoreApps) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clickable { onOpenApps() },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            "查看更多应用数据 >",
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Primary,
                        )
                    }
                }
            }
        }

        if (mode == UsageMode.SCREEN && (range == Range.TODAY || dateOffset == 0)) {
            Spacer(Modifier.height(10.dp))
            ScreenCountersCard(
                anchorLabel = if (dateOffset == 0) "今日" else pStart.format(DateTimeFormatter.ofPattern("M月d日")),
                counter = counter, prevCounter = prevCounter,
                notifTotal = notifTotal, notifPrev = notifPrev,
                notifAuthorized = notifAuthorized,
                unlockHours = unlockHours,
                zone = zone, onAuthorize = { NotificationAccess.openSettings(context) }
            )
        } else if (mode == UsageMode.BACKGROUND) {
            Spacer(Modifier.height(10.dp))
            BgSummaryCard(
                total = total.toInt(), prevTotal = prevTotal.toInt(),
                bgSensitive = bgSensitive, prevSensitive = prevSensitive,
                appCount = topApps.size
            )
        }
    Spacer(Modifier.height(24.dp))
    }
}


@Composable
private fun ScreenCountersCard(
    anchorLabel: String,
    counter: CounterDay?,
    prevCounter: CounterDay?,
    notifTotal: Long,
    notifPrev: Long,
    notifAuthorized: Boolean,
    unlockHours: IntArray?,
    zone: ZoneId,
    onAuthorize: () -> Unit,
) {
    var selectedUnlockHour by remember(anchorLabel) { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("次数统计（$anchorLabel）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("解锁", counter?.unlock ?: 0, compactDelta(counter?.unlock ?: 0, prevCounter?.unlock ?: -1), modifier = Modifier.weight(1f))
                StatTile("亮屏", counter?.screenOn ?: 0, compactDelta(counter?.screenOn ?: 0, prevCounter?.screenOn ?: -1), modifier = Modifier.weight(1f))
                StatTile("息屏", counter?.screenOff ?: 0, compactDelta(counter?.screenOff ?: 0, prevCounter?.screenOff ?: -1), modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            InfoRow("首次解锁", fmtTime(counter?.firstUnlockAt ?: 0L, zone))
            InfoRow("首次亮屏", fmtTime(counter?.firstScreenOnAt ?: 0L, zone))
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("通知次数", fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
                if (notifAuthorized) {
                    Text(
                        "$notifTotal 次 · ${fmtDeltaCount("较昨日", notifTotal - notifPrev)}",
                        style = tnum(TextStyle(fontSize = 14.sp)), fontWeight = FontWeight.SemiBold, color = TextMain
                    )
                } else {
                    Text("未授权", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                }
            }
            if (!notifAuthorized) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "通知未授权：请在系统设置中开启「通知使用权」，授权后自动统计通知次数（仅计数，不读取通知内容）。",
                        fontSize = 12.sp, color = TextSub, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onAuthorize) { Text("去授权", color = Primary) }
                }
            } else {
                Text(
                    "仅统计通知次数（日期/包名/次数），不读取标题、正文或验证码。",
                    fontSize = 11.sp, color = TextFaint
                )
            }
            Spacer(Modifier.height(12.dp))
            Text("按小时解锁分布", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            if (unlockHours != null) {
                UsageBars(
                    values = unlockHours,
                    valueLabel = "解锁次数",
                    valueOf = { "$it 次" },
                    selectedHour = selectedUnlockHour,
                    onSelect = { selectedUnlockHour = it },
                )
                Text(
                    "按小时统计系统记录的真实解锁次数。",
                    fontSize = 11.sp, color = TextFaint
                )
            } else {
                Text("正在读取解锁记录…", fontSize = 12.sp, color = TextFaint)
            }
        }
    }
}

@Composable
private fun BgSummaryCard(total: Int, prevTotal: Int, bgSensitive: Int, prevSensitive: Int, appCount: Int) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("后台统计", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("后台调用", total, compactDelta(total, prevTotal), modifier = Modifier.weight(1f))
                StatTile("敏感调用", bgSensitive, compactDelta(bgSensitive, prevSensitive), modifier = Modifier.weight(1f))
                StatTile("涉及应用", appCount, "应用数", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "后台使用按调用次数统计（应用处于后台时的权限访问次数），不折算为时长。",
                fontSize = 12.sp, color = TextSub
            )
        }
    }
}

@Composable
private fun StatTile(title: String, value: Int, deltaText: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Field)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("$value", style = tnum(TextStyle(fontSize = 20.sp)), fontWeight = FontWeight.Bold, color = TextMain)
        Text(title, fontSize = 11.sp, color = TextSub)
        Text(deltaText, style = tnum(TextStyle(fontSize = 10.sp)), color = TextFaint)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
        Text(value, style = tnum(TextStyle(fontSize = 14.sp)), color = TextSub)
    }
}

// =====================================================================
// 二、查看更多应用数据（名称 / 类别）
// =====================================================================

@Composable
fun UsageAppsScreen(
    mode: UsageMode,
    onModeChange: (UsageMode) -> Unit,
    range: Range,
    onRangeChange: (Range) -> Unit,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenCategory: (FunctionalCategory) -> Unit,
    refreshKey: Long,
    showModeSwitcher: Boolean = true,
) {
    val zone = remember { ZoneId.systemDefault() }
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(0) } // 0 名称，1 类别
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(refreshKey) {
        while (true) {
            delay(30_000)
            tick++
        }
    }

    val appRows by produceState<List<UsageAppRow>>(emptyList(), mode, range, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, 0, t)
        val e = periodEnd(range, 0, t)
        if (mode == UsageMode.SCREEN) value = repo.usageAppsBetween(s.toString(), e.toString(), now)
    }
    val bgRows by produceState<List<BgAppRow>>(emptyList(), mode, range, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, 0, t)
        val e = periodEnd(range, 0, t)
        if (mode == UsageMode.BACKGROUND) value = repo.bgAppsBetween(s.toString(), e.toString(), now)
    }
    val nameRows: List<NameRow> = if (mode == UsageMode.SCREEN)
        appRows.map { NameRow(it.pkg, it.label, it.usageMs, 0, it.launches) }
    else
        bgRows.map { NameRow(it.pkg, it.label, 0, it.bgCalls, 0) }
    val catRows = remember(appRows, bgRows, mode) {
        val src = if (mode == UsageMode.SCREEN)
            appRows.map { Triple(it.pkg, it.label, it.usageMs) }
        else
            bgRows.map { Triple(it.pkg, it.label, it.bgCalls.toLong()) }
        src.groupBy { functionalCategoryOf(it.first, it.second) }
            .map { (cat, list) -> CatRow(cat, list.sumOf { it.third }) }
            .sortedWith(compareByDescending<CatRow> { it.total }.thenBy { FUNCTIONAL_CATEGORIES.indexOf(it.cat) })
    }

    val q = query.trim()
    val shownName = if (q.isEmpty()) nameRows
    else nameRows.filter { it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
    val shownCat = if (q.isEmpty()) catRows else catRows.filter { it.cat.label.contains(q, ignoreCase = true) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberPersistentScrollState("UsageScreens.UsageAppsScreen.1"))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(onBack, "应用统计", "${rangeLabel(range)}${if (mode == UsageMode.SCREEN) "使用时长" else "后台调用次数"}")
        Spacer(Modifier.height(4.dp))
        if (showModeSwitcher) {
            UsageModeSwitcher(mode, onModeChange)
            Spacer(Modifier.height(12.dp))
        }
        RangeSwitcher(range, onRangeChange, options = listOf(Range.TODAY, Range.WEEK, Range.MONTH))
        Spacer(Modifier.height(12.dp))
        SearchField(query, { query = it }, "搜索应用名称 / 包名")
        Spacer(Modifier.height(12.dp))
        AppSegmentedControl(
            labels = listOf("名称", "类别"),
            selectedIndex = tab,
            onSelect = { tab = it },
        )
        Spacer(Modifier.height(12.dp))

        if (tab == 0) {
            if (shownName.isEmpty()) {
                EmptyState("该时间范围暂无${if (mode == UsageMode.SCREEN) "使用" else "后台调用"}记录")
            } else {
                shownName.forEach { row ->
                    ListRow(
                        pkg = row.pkg, label = row.label,
                        secondLine = if (mode == UsageMode.SCREEN)
                            "${fmtDuration(row.usageMs)} · 启动 ${row.launches} 次"
                        else
                            "后台调用次数 ${row.bgCalls} 次",
                        trailing = { Chevron() },
                        onClick = { onOpenApp(row.pkg) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        } else {
            if (shownCat.isEmpty()) {
                EmptyState("该时间范围暂无分类记录")
            } else {
                shownCat.forEach { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(CardColor)
                            .clickable { onOpenCategory(row.cat) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CategoryIcon(row.cat.icon, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.cat.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (mode == UsageMode.SCREEN) catTotalText(row.total) else "${row.total} 次",
                                style = tnum(TextStyle(fontSize = 12.sp)), color = TextSub
                            )
                        }
                        Chevron()
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// =====================================================================
// 三、分类详情页
// =====================================================================

@Composable
fun UsageCategoryDetailScreen(
    cat: FunctionalCategory,
    mode: UsageMode,
    onModeChange: (UsageMode) -> Unit,
    range: Range,
    onRangeChange: (Range) -> Unit,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    refreshKey: Long,
    showModeSwitcher: Boolean = true,
) {
    val zone = remember { ZoneId.systemDefault() }
    var dateOffset by rememberSaveable { mutableStateOf(0) }
    var selectedHour by remember { mutableStateOf<Int?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(refreshKey) {
        while (true) {
            delay(30_000)
            tick++
        }
    }
    LaunchedEffect(mode, range, dateOffset) { selectedHour = null }

    val today = LocalDate.now()
    val pStart = periodStart(range, dateOffset, today)
    val pEnd = periodEnd(range, dateOffset, today)
    val anchorLabel = if (dateOffset == 0) "今日" else pStart.format(DateTimeFormatter.ofPattern("M月d日"))

    val catApps by produceState<List<CatAppRow>>(emptyList(), mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, dateOffset, t)
        val e = periodEnd(range, dateOffset, t)
        val src = if (mode == UsageMode.SCREEN)
            repo.usageAppsBetween(s.toString(), e.toString(), now).map { CatAppRow(it.pkg, it.label, it.usageMs, 0) }
        else
            repo.bgAppsBetween(s.toString(), e.toString(), now).map { CatAppRow(it.pkg, it.label, 0, it.bgCalls) }
        value = src.filter { functionalCategoryOf(it.pkg, it.label) == cat }
    }
    val total = catApps.sumOf { if (mode == UsageMode.SCREEN) it.usageMs else it.bgCalls.toLong() }
    val prevTotal by produceState<Long>(0L, mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val s = periodStart(range, dateOffset - 1, t)
        val e = periodEnd(range, dateOffset - 1, t)
        value = if (mode == UsageMode.SCREEN)
            repo.usageAppsBetween(s.toString(), e.toString(), now)
                .filter { functionalCategoryOf(it.pkg, it.label) == cat }
                .sumOf { it.usageMs }
        else
            repo.bgAppsBetween(s.toString(), e.toString(), now)
                .filter { functionalCategoryOf(it.pkg, it.label) == cat }
                .sumOf { it.bgCalls.toLong() }
    }

    val hourBars by produceState<IntArray?>(null, mode, range, dateOffset, refreshKey, tick) {
        val now = Instant.now()
        val t = now.atZone(zone).toLocalDate()
        val anchor = periodStart(range, dateOffset, t)
        value = if (mode == UsageMode.SCREEN) repo.usageByHourOfCategory(cat, anchor.toString(), now).toIntArray()
        else repo.bgCallsByHourOfCategory(cat, anchor.toString(), now)
    }

    val shownApps = if (expanded) catApps else catApps.take(5)
    val deltaPrefix = when (range) {
        Range.TODAY -> "较昨日"
        Range.WEEK -> "较上周"
        Range.MONTH -> "较上月"
        Range.ALL -> "较上一期"
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberPersistentScrollState("UsageScreens.UsageCategoryDetailScreen.${cat.name}"))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(
            onBack,
            "${cat.label} · ${if (mode == UsageMode.SCREEN) "使用时长" else "后台调用次数"}",
            periodLabel(range, dateOffset, pStart, pEnd)
        )
        Spacer(Modifier.height(4.dp))
        if (showModeSwitcher) {
            UsageModeSwitcher(mode, onModeChange)
            Spacer(Modifier.height(12.dp))
        }
        RangeSwitcher(range, onRangeChange, options = listOf(Range.TODAY, Range.WEEK, Range.MONTH))
        Spacer(Modifier.height(12.dp))

        // 第一个卡片：分类概览 + 按小时分布
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryIcon(cat.icon, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(cat.label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                        Spacer(Modifier.height(2.dp))
                        Text("功能分类", fontSize = 11.sp, color = TextFaint)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    if (mode == UsageMode.SCREEN) fmtDuration(total) else "$total 次",
                    style = tnum(TextStyle(fontSize = 26.sp)), fontWeight = FontWeight.Bold, color = Primary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    if (mode == UsageMode.SCREEN) fmtDelta(deltaPrefix, total - prevTotal)
                    else fmtDeltaCount(deltaPrefix, total - prevTotal),
                    fontSize = 12.sp, color = TextSub
                )
                Spacer(Modifier.height(12.dp))
                Text("$anchorLabel 每小时分布", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                val bars = hourBars
                if (bars == null) {
                    LoadingState()
                } else {
                    UsageBars(
                        bars,
                        if (mode == UsageMode.SCREEN) "屏幕使用时长" else "后台调用次数",
                        if (mode == UsageMode.SCREEN) { m -> fmtDuration(m * 60_000L) } else { c -> "$c 次" },
                        selectedHour,
                        { selectedHour = it },
                        maxCap = if (mode == UsageMode.SCREEN) 60 else null
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // 第二个卡片：分类下应用列表
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("应用列表（${catApps.size}）", style = tnum(TextStyle(fontSize = 16.sp)), fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(4.dp))
                if (catApps.isEmpty()) {
                    EmptyState("该分类下暂无应用使用记录")
                } else {
                    shownApps.forEach { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenApp(app.pkg) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(app.pkg, app.label, 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    app.label, fontSize = 15.sp, color = TextMain,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    if (mode == UsageMode.SCREEN) fmtDuration(app.usageMs) else "${app.bgCalls} 次",
                                    style = tnum(TextStyle(fontSize = 12.sp)), color = TextSub
                                )
                            }
                            Chevron()
                        }
                    }
                    if (catApps.size > 5) {
                        Text(
                            if (expanded) "收起" else "展开",
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = !expanded }
                                .padding(vertical = 6.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
