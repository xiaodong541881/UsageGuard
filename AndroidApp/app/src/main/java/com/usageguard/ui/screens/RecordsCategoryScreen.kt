package com.usageguard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.usageguard.ui.common.rememberPersistentLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.behaviorCategory
import com.usageguard.domain.fmtEventTime
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppLabel
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.UsageHeader
import com.usageguard.ui.common.UsageProgressBar
import com.usageguard.ui.theme.tnum
import androidx.compose.ui.text.TextStyle
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.TextMain
import com.usageguard.util.Range
import java.time.Instant
import java.time.ZoneId

/** 分类详情搜索匹配：按应用名或包名、不区分大小写；空关键词视为不过滤。 */
internal fun categoryQueryMatches(label: String, pkg: String, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return label.contains(q, ignoreCase = true) || pkg.contains(q, ignoreCase = true)
}

/** 单分类应用排行行数据（4B：该分类下按 pkg 聚合）。 */
internal data class CategoryRankRow(
    val pkg: String,
    val label: String,
    val total: Int,
    val bg: Int,
    val lastTs: Long,
)

/**
 * 4B：单分类记录页（记录页分类视图点击进入）。
 * 上部该分类下应用排行（→ detail/{pkg}），下部该类事件时间线卡片流（→ 事件详情页）。
 */
@Composable
fun RecordsCategoryScreen(
    cat: String,
    range: Range,
    repo: UsageRepository,
    onRangeChange: (Range) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenApp: (String) -> Unit = {},
    onOpenEvent: (type: String, pkg: String, opKey: String, ts: Long) -> Unit = { _, _, _, _ -> },
) {
    var fgMode by rememberSaveable { mutableStateOf(0) }
    val fgFilter: Boolean? = when (fgMode) { 1 -> true; 2 -> false; else -> null }
    var query by rememberSaveable { mutableStateOf("") }
    var rankingDone by remember(cat, range, fgMode) { mutableStateOf(false) }
    var eventsDone by remember(cat, range, fgMode) { mutableStateOf(false) }
    val dataReady = rankingDone && eventsDone
    val zone = ZoneId.systemDefault()

    val ranking by produceState<List<CategoryRankRow>>(emptyList(), cat, range, fgMode) {
        rankingDone = false
        val z = ZoneId.systemDefault()
        val n = Instant.now()
        val from = range.start(n, z).toEpochMilli()
        val rows = repo.permissionEventRows(null, from, n.toEpochMilli(), fgFilter)
            .filter { behaviorCategory(it.op ?: "其他") == cat }
        val labels = runCatching { repo.allApps(range, n) }.getOrNull().orEmpty()
            .associate { it.pkg to it.label }
        value = rows.groupBy { it.pkg }.map { (pkg, list) ->
            CategoryRankRow(
                pkg = pkg,
                label = AppLabel.readable(labels[pkg] ?: pkg, pkg),
                total = list.size,
                bg = list.count { !it.foreground },
                lastTs = list.maxOf { it.ts },
            )
        }.sortedByDescending { it.total }
        rankingDone = true
    }

    val events by produceState<List<EventLogRow>>(emptyList(), cat, range, fgMode) {
        val z = ZoneId.systemDefault()
        val n = Instant.now()
        val from = range.start(n, z).toEpochMilli()
        value = repo.permissionEventRows(null, from, n.toEpochMilli(), fgFilter)
            .filter { behaviorCategory(it.op ?: "其他") == cat }
            .map { it.copy(label = AppLabel.readable(it.label, it.pkg)) }
            .sortedByDescending { it.ts }
        eventsDone = true
    }

    val q = query.trim()
    val searching = q.isNotEmpty()
    val shownRanking = if (!searching) ranking else ranking.filter {
        categoryQueryMatches(it.label, it.pkg, q)
    }
    val shownEvents = if (!searching) events else events.filter {
        categoryQueryMatches(it.label, it.pkg, q)
    }
    val noResult = searching && shownRanking.isEmpty() && shownEvents.isEmpty()

    val maxTotal = shownRanking.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
    val flow = rememberRecordFlowState(shownEvents)
    // 展开状态随页面/日期/筛选/搜索词保存，从事件详情返回后保持展开
    var expandedHour by rememberSaveable(cat, range.name, fgMode, q) { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        UsageHeader(onBack, title = "$cat 记录", subtitle = "权限行为大类")
        Column {
            Spacer(Modifier.height(10.dp))
            RangeSwitcher(range, onChange = onRangeChange)
            Spacer(Modifier.height(10.dp))
            AppSegmentedControl(
                labels = listOf("全部", "前台", "后台"),
                selectedIndex = fgMode,
                onSelect = { fgMode = it },
            )
            Spacer(Modifier.height(10.dp))
            SearchField(query, { query = it }, "搜索应用名或包名")
            Spacer(Modifier.height(12.dp))
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            state = rememberPersistentLazyListState("RecordsCategoryScreen.$cat.${range.name}.$fgMode.$q", ready = dataReady),
        ) {
            if (noResult) {
                item(key = "search-empty") {
                    EmptyState("没有找到匹配的内容", modifier = Modifier.fillMaxWidth())
                }
            } else {
                item(key = "rank-title") {
                    Text(
                        "应用排行", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                    )
                }
                if (shownRanking.isEmpty()) {
                    item(key = "rank-empty") { EmptyState("该分类下暂无应用记录", modifier = Modifier.fillMaxWidth()) }
                } else {
                    items(shownRanking, key = { it.pkg }) { row ->
                        Card(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onOpenApp(row.pkg) }
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(pkg = row.pkg, label = row.label, size = 40.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            row.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                        )
                                        Text("${row.total} 次", style = tnum(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold)), color = Primary)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    UsageProgressBar(value = row.total.toLong(), maxValue = maxTotal.toLong())
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "最近 ${fmtEventTime(row.lastTs, Instant.now(), zone)}",
                                            style = tnum(TextStyle(fontSize = 11.sp)), color = TextSub,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (row.bg > 0) {
                                            Spacer(Modifier.width(8.dp))
                                            // 与分类列表统一：最近时间后放黄色圆角后台次数徽标
                                            Text(
                                                "后台 ${row.bg} 次",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = com.usageguard.ui.theme.BgBadgeFg,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(com.usageguard.ui.theme.BgBadgeBg)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Chevron()
                            }
                        }
                    }
                }
                item(key = "flow-title") {
                    Text(
                        "事件时间线", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextSub,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                    )
                }
                timelineFlowItems(
                    state = flow,
                    expandedHour = expandedHour,
                    onToggleHour = { expandedHour = it },
                    hasMore = false,
                    loadingMore = false,
                    emptyText = if (searching) "没有找到匹配的内容" else "这段时间没有这类记录。",
                    onLoadMore = {},
                    onOpenEvent = onOpenEvent,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}