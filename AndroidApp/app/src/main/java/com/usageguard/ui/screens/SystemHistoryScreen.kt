// 用量管家：系统历史页（Android 系统自己保留的 AppOps 长期聚合，覆盖监测开始之前）
package com.usageguard.ui.screens

import androidx.compose.foundation.layout.Arrangement
import com.usageguard.ui.common.rememberPersistentLazyListState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.SysHistoryOp
import com.usageguard.data.repo.SysHistorySlot
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.AppSort
import com.usageguard.data.repo.aggregateSlotOps
import com.usageguard.data.source.AppOpsParser
import com.usageguard.monitor.MonitorManager
import com.usageguard.util.Range
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.common.fmtDateTime
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.ErrorState
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface HistoryUi {
    data object Loading : HistoryUi
    data class Error(val message: String) : HistoryUi
    data object Empty : HistoryUi
    data class Loaded(val slots: List<SysHistorySlot>, val labels: Map<String, String>) : HistoryUi
}

@Composable
fun SystemHistoryScreen(
    monitor: MonitorManager,
    repo: UsageRepository,
    onBack: () -> Unit,
) {
    var ui by remember { mutableStateOf<HistoryUi>(HistoryUi.Loading) }
    LaunchedEffect(Unit) {
        // 探针 Binder 调用与数据库查询都放到 IO 线程，避免阻塞主线程（进入页面先出框架+占位）
        val (slots, labels) = withContext(Dispatchers.IO) {
            val s = monitor.fetchSystemHistory()
            val l = runCatching { repo.apps(Range.ALL, AppSort.USAGE, false, "") }.getOrNull()
                ?.associate { it.pkg to it.label } ?: emptyMap()
            s to l
        }
        ui = when {
            slots == null -> HistoryUi.Error("探针未连接：请先到设置里「开始监控」")
            slots.isEmpty() -> HistoryUi.Empty
            else -> HistoryUi.Loaded(slots, labels)
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Spacer(Modifier.width(4.dp))
            Text("系统历史", fontSize = 18.sp, color = TextMain, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "系统自己保留的权限访问记录（约一周），覆盖安装和监测开始之前。",
            fontSize = 12.sp, color = TextFaint
        )
        Spacer(Modifier.height(10.dp))
        when (val s = ui) {
            is HistoryUi.Loading -> LoadingState("正在加载…", modifier = Modifier.fillMaxWidth())
            is HistoryUi.Error -> ErrorState(s.message, modifier = Modifier.fillMaxWidth())
            is HistoryUi.Empty -> EmptyState("暂无系统历史记录（可能系统未保留，或需先开始监控）。", modifier = Modifier.fillMaxWidth())
            is HistoryUi.Loaded -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ,
                state = rememberPersistentLazyListState("SystemHistoryScreen.SystemHistoryScreen.1")
            ) {
                items(s.slots, key = { it.from }) { slot ->
                    HistorySlotCard(slot, s.labels)
                }
            }
        }
    }
}

@Composable
private fun HistorySlotCard(slot: SysHistorySlot, labels: Map<String, String>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "${fmtDateTime(slot.from)} – ${fmtDateTime(slot.to)}",
                style = tnum(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)), color = TextMain
            )
            Spacer(Modifier.height(8.dp))
            val ops = aggregateSlotOps(slot)
            if (ops.isEmpty()) {
                Text("无访问记录", fontSize = 13.sp, color = TextFaint)
            } else {
                ops.forEach { op ->
                    HistoryOpRow(op, labels)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun HistoryOpRow(op: SysHistoryOp, labels: Map<String, String>) {
    val parts = buildList {
        if (op.fg > 0) add("前台 ${op.fg}")
        if (op.bg > 0) add("后台 ${op.bg}")
        if (op.fgRejected > 0) add("前台拒绝 ${op.fgRejected}")
        if (op.bgRejected > 0) add("后台拒绝 ${op.bgRejected}")
    }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(
                "${AppOpsParser.opLabel(op.op)} · ${labels[op.pkg] ?: op.pkg}",
                fontSize = 14.sp, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(
                if (parts.isEmpty()) "已记录（无成功访问）" else parts.joinToString(" · "),
                style = tnum(TextStyle(fontSize = 12.sp)), color = TextSub
            )
        }
        if (op.durationMs > 0) {
            Text(
                fmtDuration(op.durationMs),
                style = tnum(TextStyle(fontSize = 12.sp)), color = TextFaint,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}
