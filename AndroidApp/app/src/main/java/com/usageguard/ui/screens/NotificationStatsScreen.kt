package com.usageguard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.AppSort
import com.usageguard.data.repo.NotificationCountRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.monitor.NotificationAccess
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.util.Range
import java.time.Instant
import java.time.LocalDate

private val notifRanges = listOf(Range.TODAY, Range.WEEK, Range.MONTH, Range.ALL)
private val notifRangeLabels = mapOf(
    Range.TODAY to "今天", Range.WEEK to "本周", Range.MONTH to "本月", Range.ALL to "总共",
)

private fun dateRange(range: Range): Pair<String, String> {
    val today = LocalDate.now()
    val (from, to) = when (range) {
        Range.TODAY -> today to today
        Range.WEEK -> today.minusDays(6) to today
        Range.MONTH -> today.withDayOfMonth(1) to today
        Range.ALL -> LocalDate.of(2000, 1, 1) to today
    }
    return from.toString() to to.toString()
}

/** 通知统计独立页：四段时间范围、按应用排行、最频繁应用、使用时长对比与授权入口。 */
@Composable
fun NotificationStatsScreen(repo: UsageRepository, onBack: () -> Unit, refreshKey: Long = 0L) {
    val context = LocalContext.current
    var range by rememberSaveable { mutableStateOf(Range.TODAY) }
    var authorized by remember { mutableStateOf(NotificationAccess.isAuthorized(context)) }
    var listenerConnected by remember { mutableStateOf(NotificationAccess.serviceConnected) }
    var counts by remember { mutableStateOf<List<NotificationCountRow>?>(null) }
    var usage by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                authorized = NotificationAccess.isAuthorized(context)
                listenerConnected = NotificationAccess.serviceConnected
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    // 前台每 2 秒静默刷新通知数字：保留现有内容，只替换数值，不显示加载、不重置页面；
    // 进入页面、返回前台、切换范围或授权状态变化时立即刷新。
    LaunchedEffect(range, authorized, refreshKey) {
        listenerConnected = NotificationAccess.serviceConnected
        if (!authorized) {
            counts = emptyList()
            return@LaunchedEffect
        }
        val (from, to) = dateRange(range)
        val latest = runCatching { repo.notificationCountsBetween(from, to, Instant.now()) }.getOrNull()
        if (latest != null) counts = latest
    }
    // 使用时长只在范围或授权变化时读取，避免每次刷新都重查应用列表。
    LaunchedEffect(range, authorized) {
        if (authorized) {
            usage = runCatching { repo.apps(range, AppSort.USAGE, false, "") }.getOrDefault(emptyList())
                .associate { it.pkg to it.usageMs }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("NotificationStatsScreen.1", ready = counts != null)).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("通知统计", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            notifRanges.forEach { r ->
                val sel = range == r
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(if (sel) Primary else Field)
                        .clickable { range = r }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(notifRangeLabels[r] ?: r.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else TextMain) }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (!authorized) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column(Modifier.padding(16.dp)) {
                    Text("尚未授权通知使用权", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    Text("授权后仅统计通知数量、所属应用与最近时间，不读取通知标题、正文或验证码内容。", fontSize = 12.sp, color = TextSub, lineHeight = 18.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { NotificationAccess.openSettings(context) }) { Text("去系统授权") }
                }
            }
        } else if (counts == null) {
            LoadingState("正在统计通知数量…")
        } else {
            val rows = counts.orEmpty()
            val total = rows.sumOf { it.count }
            val top = rows.maxByOrNull { it.count }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column(Modifier.padding(16.dp)) {
                    Text("累计通知", fontSize = 12.sp, color = TextFaint)
                    Text("$total 条", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (top != null) "通知最频繁：${top.label}（${top.count} 条）" else "该时段暂无通知记录",
                        fontSize = 13.sp, color = TextSub,
                    )
                    if (!listenerConnected && total == 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "通知监听服务暂未连接：请保持用量管家在后台运行，或在系统「通知使用权」中重新开启；收到新通知后会自动恢复。",
                            fontSize = 11.sp, color = TextSub, lineHeight = 16.sp,
                        )
                    }
                    if (range == Range.TODAY) {
                        Spacer(Modifier.height(6.dp))
                        Text("展示每天各应用的通知条数；按小时分布需要系统逐条通知时间，当前系统不提供。", fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (rows.isEmpty()) {
                EmptyState("该时间范围暂无通知统计：先在系统设置里授予「通知使用权」，或换更长时间范围。")
            } else {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                    Column {
                        rows.sortedByDescending { it.count }.forEachIndexed { idx, row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(row.pkg, row.label, 38.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(row.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                    val u = usage[row.pkg] ?: 0L
                                    Text("通知 ${row.count} 条 · 使用时长 ${fmtDuration(u)}", fontSize = 11.sp, color = TextFaint)
                                }
                                Text("${row.count}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Primary)
                            }
                            if (idx != rows.lastIndex) InsetDivider()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("数据来自本机记录，仅记录包名与次数。通知统计依赖系统通知使用权，需要允许用量管家在后台运行；应用被强行停止或被系统限制后台期间，通知不会计入。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(24.dp))
    }
}