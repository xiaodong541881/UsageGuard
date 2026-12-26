package com.usageguard.ui.screens

import android.content.ClipData
import com.usageguard.ui.common.rememberPersistentScrollState
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.AppRuntimeInfo
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.behaviorCategory
import com.usageguard.data.source.opPurpose
import com.usageguard.domain.EventGroupRow
import com.usageguard.domain.eventKeyOf
import com.usageguard.domain.fmtEventTime
import com.usageguard.domain.mergeEventGroups
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.EventTypeBadge
import com.usageguard.ui.common.UsageHeader
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.EventBgStrip
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import java.time.Instant
import java.time.ZoneId

/**
 * 2C：独立事件详情页（记录页卡片点击进入；不再内联展开/弹窗）。
 * 路由 event/{type}/{pkg}/{op}/{ts}，无状态重推导：按 (pkg,type) 当日窗口重查原始行 → 合并 → 取含 ts 的组。
 * 缺字段如实显示「未知」，不编造（屏幕状态未采集恒显示「未知」）。
 */
@Composable
fun EventDetailScreen(
    type: String,
    pkg: String,
    opKey: String,
    ts: Long,
    repo: UsageRepository,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    now: Instant = Instant.now(),
) {
    val zone = remember { ZoneId.systemDefault() }
    var group by remember { mutableStateOf<EventGroupRow?>(null) }
    var allRows by remember { mutableStateOf<List<EventLogRow>>(emptyList()) }
    var info by remember { mutableStateOf<AppRuntimeInfo?>(null) }

    LaunchedEffect(type, pkg, opKey, ts) {
        val zonedTs = Instant.ofEpochMilli(ts).atZone(zone)
        val dayStart = zonedTs.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = dayStart + 86_400_000L
        val rows = repo.eventRows(pkg, type, dayStart, dayEnd)
        val groups = mergeEventGroups(rows, zone, now)
        group = groups.firstOrNull { it.firstTs == ts }
            ?: groups.firstOrNull { it.firstTs <= ts && ts <= it.lastTs }
            ?: groups.firstOrNull { eventKeyOf(it.type, it.op, it.detail) == opKey }
        allRows = rows
        info = repo.appRuntimeInfo(pkg)
    }

    val g = group
    val context = LocalContext.current
    // 屏幕状态：读取系统 UsageEvents 里真实屏幕交互/熄屏/锁屏事件推导（不硬编码）
    var screenState by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(g?.firstTs, g?.lastTs) {
        val first = g?.firstTs ?: return@LaunchedEffect
        screenState = queryScreenState(context, first)
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("EventDetailScreen.EventDetail.$pkg.$type.${opKey.hashCode()}.$ts", ready = group != null || info != null))
            .padding(horizontal = 16.dp)
    ) {
        UsageHeader(onBack, title = if (g != null) g.detail else "事件详情")

        if (g == null) {
            EmptyState(text = "未找到该事件")
            return@Column
        }

        Column {
            OverviewCard(g, now, zone, onOpenApp)
            Spacer(Modifier.height(12.dp))
            TimeCard(g, now, zone)
            Spacer(Modifier.height(12.dp))
            CallerCard(g, pkg, info, context, screenState)
            Spacer(Modifier.height(12.dp))
            BehaviorCard(g)
            Spacer(Modifier.height(12.dp))
            AllRecordsCard(g, allRows, now, zone)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, color = TextFaint)
}

@Composable
private fun OverviewCard(g: EventGroupRow, now: Instant, zone: ZoneId, onOpenApp: (String) -> Unit) {
    val isSystem = g.pkg.startsWith("system:")
    val desc = when (g.type) {
        "permission" -> opPurpose(g.op ?: g.detail)
        "network" -> "应用建立网络连接 ${g.detail}"
        else -> "检测到异常活动：${g.detail}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Card),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.detail, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
                EventTypeBadge(g.type)
            }
            Spacer(Modifier.height(6.dp))
            Text(fmtEventTime(g.firstTs, now, zone), style = tnum(TextStyle(fontSize = 13.sp, color = TextSub)))
            Spacer(Modifier.height(4.dp))
            if (!g.foreground) {
                Text(
                    "在后台进行", fontSize = 11.sp, color = EventBgStrip,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(EventBgStrip.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(desc, fontSize = 13.sp, color = TextSub)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Field)
                    .then(if (!isSystem) Modifier.clickable { onOpenApp(g.pkg) } else Modifier)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(g.pkg, g.label.ifBlank { g.pkg }, 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.label.ifBlank { "系统进程" }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(g.pkg, fontSize = 11.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!isSystem) Text("查看详情 >", fontSize = 12.sp, color = Primary)
            }
        }
    }
}

@Composable
private fun TimeCard(g: EventGroupRow, now: Instant, zone: ZoneId) {
    Card(colors = CardDefaults.cardColors(containerColor = Card), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            SectionLabel("时间")
            Spacer(Modifier.height(8.dp))
            DetailRow("首次时间", fmtEventTime(g.firstTs, now, zone))
            DividerLine()
            DetailRow("最近时间", fmtEventTime(g.lastTs, now, zone))
            DividerLine()
            DetailRow("次数", "×${g.count}")
        }
    }
}

@Composable
private fun CallerCard(g: EventGroupRow, pkg: String, info: AppRuntimeInfo?, context: Context, screenState: String?) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val pm = context.packageManager
    val uidText = info?.uid?.toString() ?: when {
        pkg.startsWith("system:") -> pkg.substringAfter("system:")
        else -> runCatching { pm.getApplicationInfo(pkg, 0).uid.toString() }.getOrNull()
    }
    val statusText = when {
        info == null && pkg.startsWith("system:") -> "系统进程"
        info == null -> "未安装或已卸载"
        info.suspended == true -> "已冻结"
        info.enabled == false -> "已停用"
        info.enabled == true -> "已启用"
        else -> "系统未提供"
    }
    Card(colors = CardDefaults.cardColors(containerColor = Card), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            SectionLabel("调用方")
            Spacer(Modifier.height(8.dp))
            DetailRow("包名", pkg, onClick = {
                clipboard.setPrimaryClip(ClipData.newPlainText("pkg", pkg))
                Toast.makeText(context, "已复制包名", Toast.LENGTH_SHORT).show()
            })
            DividerLine()
            DetailRow("UID", uidText ?: "系统未提供")
            DividerLine()
            DetailRow("应用状态", statusText)
            DividerLine()
            DetailRow("屏幕状态", screenState ?: "当前正在查询…")
        }
    }
}

/** 在系统 UsageEvents 中查找事件时刻最近的屏幕状态事件。 */
private fun queryScreenState(context: Context, ts: Long): String {
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
        ?: return "系统不支持使用情况访问"
    val events = runCatching { usm.queryEvents(maxOf(0L, ts - 24 * 3_600_000L), ts + 60_000L) }.getOrNull()
        ?: return "系统未保留该时段屏幕记录"
    val e = android.app.usage.UsageEvents.Event()
    var state: String? = null
    var lastTs = -1L
    while (events.hasNextEvent()) {
        events.getNextEvent(e)
        val label = when (e.eventType) {
            android.app.usage.UsageEvents.Event.SCREEN_INTERACTIVE -> "屏幕亮起"
            android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE -> "已熄屏"
            android.app.usage.UsageEvents.Event.KEYGUARD_SHOWN -> "锁屏中"
            android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN -> "已解锁"
            android.app.usage.UsageEvents.Event.DEVICE_SHUTDOWN -> "已关机"
            else -> null
        } ?: continue
        if (e.timeStamp <= ts && e.timeStamp >= lastTs) {
            lastTs = e.timeStamp
            state = label
        }
    }
    return state ?: "系统未保留该时段屏幕记录"
}

@Composable
private fun BehaviorCard(g: EventGroupRow) {
    val action = when (g.type) {
        "permission" -> g.op ?: "系统未记录 AppOps 名称"
        "network" -> "网络连接"
        else -> "异常活动"
    }
    val category = when (g.type) {
        "permission" -> g.op?.let { behaviorCategory(it) } ?: "系统未记录"
        "network" -> "网络连接"
        else -> "异常活动"
    }
    val opDetail = when (g.type) {
        "permission" -> g.op?.lowercase() ?: "系统未记录"
        "network" -> g.op?.lowercase() ?: "系统未记录"
        else -> g.detail
    }
    Card(colors = CardDefaults.cardColors(containerColor = Card), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            SectionLabel("行为")
            Spacer(Modifier.height(8.dp))
            DetailRow("动作", action)
            DividerLine()
            DetailRow("大类", category)
            DividerLine()
            DetailRow("数据", g.detail)
            DividerLine()
            DetailRow("权限操作", opDetail)
        }
    }
}

@Composable
private fun AllRecordsCard(g: EventGroupRow, allRows: List<EventLogRow>, now: Instant, zone: ZoneId) {
    val key = eventKeyOf(g.type, g.op, g.detail)
    val rows = allRows
        .filter { eventKeyOf(it.type, it.op, it.detail) == key && it.ts in g.firstTs..g.lastTs }
        .sortedByDescending { it.ts }
    Card(colors = CardDefaults.cardColors(containerColor = Card), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("全部记录 · ${rows.size}", style = tnum(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)))
            Spacer(Modifier.height(8.dp))
            if (rows.isEmpty()) {
                EmptyState(text = "该时间范围暂无记录")
            } else {
                rows.forEachIndexed { i, r ->
                    if (i > 0) DividerLine()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtEventTime(r.ts, now, zone), style = tnum(TextStyle(fontSize = 12.sp, color = TextSub)), modifier = Modifier.weight(1f))
                        Text(
                            if (r.foreground) "前台" else "后台",
                            fontSize = 10.sp,
                            color = if (r.foreground) Primary else EventBgStrip,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(r.detail, fontSize = 12.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.defaultMinSize(minHeight = 44.dp) else Modifier)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = TextSub, modifier = Modifier.width(84.dp))
        Text(
            value, style = tnum(TextStyle(fontSize = 13.sp, color = if (onClick != null) Primary else TextMain)),
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DividerLine() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Line))
}
