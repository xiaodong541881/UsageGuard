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
    var bgOnly by rememberSaveable { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    var fromMs by remember(range) { mutableStateOf(range.start(Instant.now(), zone).toEpochMilli()) }
    var title by remember { mutableStateOf(pkg) }
    var events by remember { mutableStateOf<List<EventLogRow>>(emptyList()) }
    var limit by remember { mutableStateOf(500) }
    var hasMore by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }

    // 切范围/筛选/应用：重置分页计数与标题（不在此取列表，避免与下面的取数 effect 重复请求）
    LaunchedEffect(pkg, range, bgOnly) {
        fromMs = range.start(Instant.now(), zone).toEpochMilli()
        limit = 500
        title = repo.allApps(range, Instant.now()).firstOrNull { it.pkg == pkg }?.label ?: pkg
    }

    // 列表数据跟随 limit/范围/筛选 State 重新计算（点「加载更多」只改 limit；异常/取消用 try/finally 复位）
    LaunchedEffect(limit, pkg, range, bgOnly) {
        loadingMore = true
        try {
            val toMs = System.currentTimeMillis()
            val rows = repo.eventLogRange(pkg, fromMs, toMs, if (bgOnly) false else null, 0, limit)
            events = rows
            hasMore = rows.size >= limit
        } finally {
            loadingMore = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        UsageHeader(onBack, title = "$title 记录")
        Column {
            Spacer(Modifier.height(10.dp))
            RangeSwitcher(range, onChange = onRangeChange)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip("全部", selected = !bgOnly) { bgOnly = false }
                FilterChip("后台", selected = bgOnly) { bgOnly = true }
            }
            Spacer(Modifier.height(12.dp))
        }
        RecordsTimelineFlow(
            events = events,
            hasMore = hasMore,
            loadingMore = loadingMore,
            emptyText = if (bgOnly) "这段时间没有这个应用的后台记录。" else "这段时间没有这个应用的记录。",
            onLoadMore = {
                if (!loadingMore && hasMore) {
                    limit += 500
                }
            },
            onOpenEvent = onOpenEvent,
        )
    }
}
