package com.usageguard.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.UsageHeader
import com.usageguard.util.Range
import java.time.Instant
import java.time.ZoneId

/**
 * 4B：单应用记录页（记录页应用视图点击进入）。
 * 复用 2C 时间线卡片流 + 小时折叠，标题「{应用名} 记录」，事件 → 独立事件详情页。
 */
@Composable
fun RecordsAppScreen(
    pkg: String,
    range: Range,
    repo: UsageRepository,
    onRangeChange: (Range) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit = { _, _, _, _ -> },
) {
    // 0=全部 1=前台 2=后台，与其他记录页统一
    var fgMode by rememberSaveable { mutableStateOf(0) }
    val fgFilter: Boolean? = when (fgMode) { 1 -> true; 2 -> false; else -> null }
    val scopeText = when (fgMode) { 1 -> "前台"; 2 -> "后台"; else -> "" }
    var expandedHour by rememberSaveable(pkg, range, fgMode) { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    var fromMs by remember(range) { mutableStateOf(range.start(Instant.now(), zone).toEpochMilli()) }
    var title by remember { mutableStateOf(pkg) }
    var events by remember { mutableStateOf<List<EventLogRow>>(emptyList()) }
    var loadingEvents by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(pkg, range, fgMode) {
        fromMs = range.start(Instant.now(), zone).toEpochMilli()
        title = repo.allApps(range, Instant.now()).firstOrNull { it.pkg == pkg }?.label ?: pkg
    }

    // 全量读取该应用在当前范围的记录，小时桶计数与列表保持一致
    LaunchedEffect(pkg, range, fgMode) {
        loaded = false
        loadingEvents = true
        try {
            val toMs = System.currentTimeMillis()
            events = repo.eventLogRange(pkg, fromMs, toMs, fgFilter, 0, Int.MAX_VALUE)
        } finally {
            loadingEvents = false
            loaded = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 标题与筛选统一 16dp 左右留白；下方时间线由内部按 16dp 留白，不再叠加成 32dp
        Column(Modifier.padding(horizontal = 16.dp)) {
            UsageHeader(onBack, title = "$title 记录")
            Spacer(Modifier.height(10.dp))
            RangeSwitcher(range, onChange = onRangeChange)
            Spacer(Modifier.height(10.dp))
            AppSegmentedControl(
                labels = listOf("全部", "前台", "后台"),
                selectedIndex = fgMode,
                onSelect = { fgMode = it },
            )
            Spacer(Modifier.height(10.dp))
        }
        RecordsTimelineFlow(
            events = events,
            hasMore = false,
            loadingMore = loadingEvents,
            emptyText = "这段时间没有这个应用的${scopeText}记录。",
            onLoadMore = {},
            onOpenEvent = onOpenEvent,
            expandedHour = expandedHour,
            onExpandedHourChange = { expandedHour = it },
            stateKey = "RecordsAppScreen.${pkg}.${range.name}.$fgMode",
            ready = loaded && !loadingEvents,
        )
    }
}
