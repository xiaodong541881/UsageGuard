package com.usageguard.ui.screens

import android.content.Context
import android.widget.Toast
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.util.Range
import com.usageguard.data.repo.AppStorageRow
import com.usageguard.data.repo.BatteryAppRow
import com.usageguard.data.repo.BatteryDayRow
import com.usageguard.data.repo.InstallEventRow
import com.usageguard.data.repo.NetRecordRow
import com.usageguard.data.repo.StandbyRecordRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.notify.ReportAlarms
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.theme.Field
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.common.dayGroupLabel
import com.usageguard.ui.common.fmtAxisMin
import com.usageguard.ui.common.fmtDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Danger = Color(0xFFD64545)

@Composable
private fun SubTopBar(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
    }
}

@Composable
private fun SelectRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Filled.Check, null, tint = Primary, modifier = Modifier.size(20.dp))
    }
}

// ================= 显示 D =================

@Composable
fun DisplayScreen(themeMode: String, onThemeMode: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("显示", onBack)
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text(
                    "深色模式", fontSize = 12.sp, color = TextFaint,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
                SelectRow("跟随系统", themeMode == "system") { onThemeMode("system") }
                InsetDivider()
                SelectRow("浅色", themeMode == "light") { onThemeMode("light") }
                InsetDivider()
                SelectRow("深色", themeMode == "dark") { onThemeMode("dark") }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "切换后立即生效。隐藏最近任务仍在「设置 › 界面」中调整。",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ================= 语言 C =================

@Composable
fun LanguageScreen(language: String, onLanguage: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("语言", onBack)
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth()) {
            Column {
                SelectRow("跟随系统", language == "system") { onLanguage("system") }
                InsetDivider()
                SelectRow("简体中文", language == "zh") { onLanguage("zh") }
                InsetDivider()
                SelectRow("English", language == "en") { onLanguage("en") }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "选择「跟随系统」时：系统为中文显示简体中文，系统为英文显示 English，其他语言回落为简体中文。切换后立即生效。",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp), lineHeight = 17.sp,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ================= 联网详情（39）：仅展示该应用 TCP/UDP 记录，按小时分块，默认折叠 =================

@Composable
fun NetworkDetailScreen(pkg: String, repo: UsageRepository, onBack: () -> Unit) {
    var range by remember { mutableStateOf(Range.TODAY) }
    val records by produceState<List<NetRecordRow>>(emptyList(), pkg, range) {
        value = runCatching { repo.netRecords(range, Instant.now()).filter { it.pkg == pkg } }.getOrDefault(emptyList())
    }
    var expanded by remember(range) { mutableStateOf<Set<String>>(emptySet()) }
    val label = records.firstOrNull()?.label ?: remember(pkg) {
        runCatching {
            val ctxLabel = pkg
            ctxLabel
        }.getOrDefault(pkg)
    }
    val grouped = remember(records) {
        val zone = ZoneId.systemDefault()
        records.sortedByDescending { it.startTime }.groupBy { r ->
            val ts = if (r.startTime > 0) r.startTime else r.endTime
            val d = Instant.ofEpochMilli(ts).atZone(zone)
            "${d.year}-${d.monthValue}-${d.dayOfMonth} ${"%02d".format(d.hour)}:00"
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("联网详情", onBack)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            AppIcon(pkg, label, 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text("仅显示本地已采集的 TCP / UDP 连接记录", fontSize = 12.sp, color = TextFaint)
            }
        }
        Spacer(Modifier.height(8.dp))
        RangeSwitcher(range = range, onChange = { range = it })
        Spacer(Modifier.height(10.dp))
        when {
            grouped.isEmpty() -> EmptyState("所选时间范围内，该应用没有本地 TCP/UDP 连接记录")
            else -> grouped.forEach { (hour, list) ->
                val isOpen = hour in expanded
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                expanded = if (isOpen) expanded - hour else expanded + hour
                            }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(hourLabel(hour), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                                Text("${list.size} 条连接记录", fontSize = 12.sp, color = TextFaint)
                            }
                            Icon(
                                if (isOpen) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                                if (isOpen) "收起" else "展开", tint = TextFaint,
                            )
                        }
                        if (isOpen) {
                            InsetDivider()
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                list.forEach { r -> NetEventCard(r) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun hourLabel(key: String): String {
    val parts = key.split(" ")
    if (parts.size != 2) return key
    val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return key
    val today = LocalDate.now()
    val day = when (date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${date.monthValue}月${date.dayOfMonth}日"
    }
    return "$day ${parts[1]}"
}

@Composable
private fun NetEventCard(r: NetRecordRow) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(r.pkg, r.label, 32.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("${r.proto.uppercase()}  ${r.remoteAddr}:${r.port}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextMain)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (!r.foreground) "后台 · " else "",
                        fontSize = 10.sp, color = TextSub,
                        modifier = Modifier.background(Field, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                    if (!r.foreground) Spacer(Modifier.width(4.dp))
                    val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")
                    val s = if (r.startTime > 0) Instant.ofEpochMilli(r.startTime).atZone(ZoneId.systemDefault()).format(fmt) else "--:--:--"
                    val e = if (r.endTime > 0) Instant.ofEpochMilli(r.endTime).atZone(ZoneId.systemDefault()).format(fmt) else "--:--:--"
                    Text("$s – $e", fontSize = 11.sp, color = TextFaint)
                }
                if (r.tracker != null) {
                    Text("命中追踪器：${r.tracker}", fontSize = 11.sp, color = TextSub)
                }
            }
        }
    }
}

// ================= 安装 / 卸载 / 更新时间线 =================

@Composable
fun InstallTimelineScreen(repo: UsageRepository, onBack: () -> Unit) {
    val events by produceState<List<InstallEventRow>?>(null) {
        value = runCatching { repo.installEvents(300) }.getOrNull()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("安装与卸载时间线", onBack)
        Text(
            "记录本机捕获到的应用安装、更新与卸载事件。", fontSize = 12.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(6.dp))
        val list = events
        when {
            list == null -> LoadingState("正在读取安装历史…")
            list.isEmpty() -> EmptyState("暂无安装、卸载或更新记录")
            else -> {
                val now = System.currentTimeMillis()
                val grouped = list.groupBy { dayGroupLabel(it.ts, now) }
                grouped.forEach { (day, rows) ->
                    Text(day, fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Column {
                            rows.forEachIndexed { idx, e ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(e.pkg, e.label, 38.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(e.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                        val t = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(e.ts).atZone(ZoneId.systemDefault()))
                                        Text(
                                            buildString {
                                                append(t)
                                                if (!e.versionName.isNullOrBlank()) append(" · v${e.versionName}")
                                                if (!e.source.isNullOrBlank()) append(" · ${e.source}")
                                            },
                                            fontSize = 11.sp, color = TextFaint,
                                        )
                                    }
                                    val (typeLabel, color) = when (e.type) {
                                        "INSTALL" -> "安装" to Primary
                                        "UNINSTALL" -> "卸载" to Danger
                                        "UPDATE" -> "更新" to Color(0xFF1B8A5A)
                                        else -> e.type to TextSub
                                    }
                                    Text(
                                        typeLabel, fontSize = 11.sp, color = color,
                                        modifier = Modifier.background(Field, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                                if (idx != rows.lastIndex) InsetDivider()
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ================= 应用存储占用 =================

@Composable
fun AppStorageScreen(repo: UsageRepository, onBack: () -> Unit) {
    val rows by produceState<List<AppStorageRow>?>(null) {
        value = runCatching { repo.appStorageRows() }.getOrNull()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("应用存储占用", onBack)
        val list = rows
        when {
            list == null -> LoadingState("正在统计应用存储占用…")
            list.isEmpty() -> EmptyState("没有读取到应用的存储占用信息")
            else -> {
                val total = list.sumOf { it.totalBytes }
                Text(
                    "共 ${list.size} 个应用 · 合计 ${fmtAxisMinOf(total)}（APK + 数据 + 缓存）",
                    fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
                Spacer(Modifier.height(6.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column {
                        list.forEachIndexed { idx, a ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(a.pkg, a.label, 38.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(a.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                    Text(
                                        "安装包 ${fmtAxisMinOf(a.apkBytes)} · 数据 ${fmtAxisMinOf(a.dataBytes)} · 缓存 ${fmtAxisMinOf(a.cacheBytes)}",
                                        fontSize = 11.sp, color = TextFaint,
                                    )
                                }
                                Text(fmtAxisMinOf(a.totalBytes), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextMain)
                            }
                            if (idx != list.lastIndex) InsetDivider()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("数据来自系统存储统计；部分应用或系统组件受限时显示为 0。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun fmtAxisMinOf(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "${bytes} B" else "%.2f %s".format(v, units[i])
}

// ================= 待机耗电监测 B =================

@Composable
fun StandbyScreen(repo: UsageRepository, onBack: () -> Unit, refreshKey: Long = 0L) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val summary by produceState<com.usageguard.data.repo.StandbySummary?>(null, tick, refreshKey) {
        value = runCatching { repo.standbySummary() }.getOrNull()
    }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("待机耗电监测", onBack)
        Text(
            "熄屏且未充电时自动开始记录，亮屏或接通电源时结束；只读取系统电量变化，不修改系统设置。",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp), lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val s = summary
                if (s == null) {
                    LoadingState("正在读取待机记录…")
                } else {
                    val active = s.active
                    if (active != null) {
                        Text("正在监测中", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Primary)
                        Spacer(Modifier.height(4.dp))
                        val dur = (System.currentTimeMillis() - active.startAt).coerceAtLeast(0L)
                        Text(
                            "开始 ${fmtTime(active.startAt)} · 已持续 ${fmtDuration(dur)} · 起始电量 ${active.startLevel?.let { "$it%" } ?: "未知"}",
                            fontSize = 12.sp, color = TextSub,
                        )
                    } else {
                        Text("当前未在监测", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Spacer(Modifier.height(4.dp))
                        Text("可手动开始一次待机记录；自动监测依赖系统熄屏广播。", fontSize = 12.sp, color = TextSub)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (active == null) {
                            Button(
                                onClick = {
                                    if (busy) return@Button
                                    busy = true
                                    scope.launch {
                                        val id = repo.startStandbyMonitor(false)
                                        busy = false
                                        tick++
                                        Toast.makeText(context, if (id > 0) "已开始监测" else "开始失败，请检查电池权限", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = !busy, modifier = Modifier.weight(1f),
                            ) { Text("手动开始", fontSize = 13.sp) }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    if (busy) return@OutlinedButton
                                    busy = true
                                    scope.launch {
                                        repo.stopStandbyMonitor()
                                        busy = false
                                        tick++
                                        Toast.makeText(context, "已结束本次监测", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = !busy, modifier = Modifier.weight(1f),
                            ) { Text("结束监测", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val s = summary
        val done = s?.records?.filter { it.endAt != null } ?: emptyList()
        Text("历史记录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
        if (s == null) {
            LoadingState("正在读取待机记录…")
        } else if (done.isEmpty()) {
            EmptyState("暂无已完成的待机记录")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column {
                    done.forEachIndexed { idx, r ->
                        StandbyRow(r) {
                            scope.launch {
                                repo.deleteStandbyRecord(r.id)
                                tick++
                            }
                        }
                        if (idx != done.lastIndex) InsetDivider()
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("电量差值来自系统电量广播/快照；期间若发生充电，记录会自动结束并标为「充电中断」。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(24.dp))
    }
}

private fun fmtTime(ts: Long): String =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()))

@Composable
private fun StandbyRow(r: StandbyRecordRow, onDelete: () -> Unit) {
    val dur = ((r.endAt ?: System.currentTimeMillis()) - r.startAt).coerceAtLeast(0L)
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${fmtTime(r.startAt)} – ${fmtTime(r.endAt ?: System.currentTimeMillis())}", fontSize = 13.sp, color = TextMain)
            val level = if (r.startLevel != null && r.endLevel != null) {
                val d = r.startLevel - r.endLevel
                "${r.startLevel}% → ${r.endLevel}% · ${if (d >= 0) "耗电 $d%" else "电量 +${-d}%"}"
            } else "电量变化未知"
            Text("持续 ${fmtDuration(dur)} · $level · ${if (r.auto) "自动" else "手动"}", fontSize = 11.sp, color = TextFaint)
        }
        TextButton(onClick = onDelete) { Text("删除", fontSize = 12.sp, color = Danger) }
    }
}

// ================= 耗电诊断 A =================

@Composable
fun BatteryDiagnosisScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    refreshKey: Long = 0L,
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now() }
    val from = remember { today.minusDays(6).toString() }
    val to = remember { today.toString() }
    var tick by remember { mutableStateOf(0) }
    val data by produceState<Pair<List<BatteryDayRow>, List<BatteryAppRow>>?>(null, tick, refreshKey) {
        value = runCatching {
            val days = repo.batteryDaysBetween(from, to, Instant.now())
            val apps = runCatching { repo.batteryAppsBetween(to, Instant.now()) }.getOrDefault(emptyList())
            days to apps
        }.getOrNull()
    }
    val power by produceState<List<BatteryAppRow>?>(null, tick, refreshKey, advanced) {
        value = if (advanced) runCatching { repo.appPowerUsage(Instant.now()) }.getOrNull() else emptyList()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("耗电诊断", onBack)
        Text(
            "基于系统电量快照与电池统计的只读估算，不修改系统省电策略，也不编造系统模块耗电。",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp), lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        val d = data
        if (d == null) {
            LoadingState("正在读取耗电数据…")
        } else {
            val days = d.first
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("整机每日耗电（近 7 天）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    if (days.isEmpty()) {
                        Text("暂无足够电量快照计算每日耗电。", fontSize = 12.sp, color = TextFaint)
                    } else {
                        days.forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(row.dayId.takeLast(5), fontSize = 12.sp, color = TextSub, modifier = Modifier.width(48.dp))
                                Text(
                                    when {
                                        row.drainPercent == null -> "无法估算（快照不足）"
                                        row.estimated -> "约 ${row.drainPercent}%（估算）"
                                        else -> "${row.drainPercent}%"
                                    },
                                    fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${row.firstLevel?.toString()?.plus("%") ?: "--"} → ${row.lastLevel?.toString()?.plus("%") ?: "--"}",
                                    fontSize = 11.sp, color = TextFaint,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("今日应用耗电", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    val apps = d.second.filter { it.pkg != "screen_est" }
                    if (apps.isEmpty()) {
                        Text("今日还没有可用的应用耗电数据；请保持高级采集或等待系统生成电池统计。", fontSize = 12.sp, color = TextFaint)
                    } else {
                        apps.sortedByDescending { it.totalMah ?: -1L }.take(12).forEach { a ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(a.pkg, a.label, 30.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(a.label, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                                Text(
                                    if (a.totalMah != null) "${a.totalMah} mAh${a.totalPercent?.let { " · $it%" } ?: ""}" else "未知",
                                    fontSize = 12.sp, color = TextSub,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("系统 / 模块耗电估算", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    Text("只列系统能按组件给出的实际耗电数据，不可得时说明原因，不用应用耗电倒推。", fontSize = 11.sp, color = TextFaint)
                    Spacer(Modifier.height(8.dp))
                    val p = power
                    when {
                        !advanced -> Text("处于基础模式，系统未提供模块级耗电数据；启用高级采集后可按系统电池统计查看。", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                        p == null -> Text("正在读取系统电池统计…", fontSize = 12.sp, color = TextFaint)
                        p.isEmpty() -> Text("系统电池统计暂未返回可用的模块耗电数据。", fontSize = 12.sp, color = TextSub)
                        else -> p.take(15).forEach { a ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(a.pkg, a.label, 28.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(a.label, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                                Text(
                                    if (a.sysTotalMah != null) "${a.sysTotalMah} mAh${a.sysTotalPercent?.let { " · $it%" } ?: ""}"
                                    else if (a.totalMah != null) "${a.totalMah} mAh${a.totalPercent?.let { " · $it%" } ?: ""}"
                                    else "未知",
                                    fontSize = 12.sp, color = TextSub,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ================= 每日 / 每周总结（站内报告页） =================

@Composable
fun DailyReportScreen(repo: UsageRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var tick by remember { mutableStateOf(0) }
    val now = remember(tick) { Instant.now() }
    val today = remember(tick) { LocalDate.now().toString() }
    val home by produceState<com.usageguard.data.repo.HomeOverview?>(null, tick) {
        value = runCatching { repo.home(Range.TODAY, now) }.getOrNull()
    }
    val apps by produceState<List<com.usageguard.data.repo.AppRow>?>(null, tick) {
        value = runCatching { repo.allApps(Range.TODAY, now) }.getOrNull()
    }
    val cats by produceState<List<com.usageguard.data.repo.CategoryStat>?>(null, tick) {
        value = runCatching {
            repo.categoryStats(Range.TODAY, false, now).stats.filter { it.totalMs > 0 }.sortedByDescending { it.totalMs }
        }.getOrNull()
    }
    val battery by produceState<com.usageguard.data.repo.BatteryDayRow?>(null, tick) {
        value = runCatching { repo.batteryDaysBetween(today, today, now).firstOrNull() }.getOrNull()
    }
    var dailyEnabled by remember { mutableStateOf(prefs.getBoolean("report_daily_enabled", true)) }
    var weeklyEnabled by remember { mutableStateOf(prefs.getBoolean("report_weekly_enabled", true)) }
    var editTime by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun persist() {
        prefs.edit()
            .putBoolean("report_daily_enabled", dailyEnabled)
            .putBoolean("report_weekly_enabled", weeklyEnabled)
            .apply()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SubTopBar("使用总结", onBack)
        Text(
            "${LocalDate.now().monthValue}月${LocalDate.now().dayOfMonth}日 · 今日使用报告",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val h = home
                if (h == null) {
                    LoadingState("正在生成今日报告…")
                } else {
                    Text("今日屏幕使用", fontSize = 12.sp, color = TextFaint)
                    Spacer(Modifier.height(4.dp))
                    Text(fmtDuration(h.totalUsageMs), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    val b = battery
                    Text(
                        when {
                            b == null || b.drainPercent == null -> "今日整机耗电：暂无足够电量快照估算"
                            b.estimated -> "今日整机耗电：约 ${b.drainPercent}%（估算）"
                            else -> "今日整机耗电：${b.drainPercent}%"
                        },
                        fontSize = 12.sp, color = TextSub,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("使用最多的应用", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                val list = apps?.filter { it.usageMs > 0 }?.sortedByDescending { it.usageMs }?.take(5)
                if (list == null) Text("正在读取应用使用情况…", fontSize = 12.sp, color = TextFaint)
                else if (list.isEmpty()) Text("今天还没有应用使用记录。", fontSize = 12.sp, color = TextSub)
                else list.forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(a.pkg, a.label, 30.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(a.label, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text(fmtDuration(a.usageMs), fontSize = 12.sp, color = TextSub)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("分类用时排行", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                val list = cats
                if (list == null) Text("正在统计分类用时…", fontSize = 12.sp, color = TextFaint)
                else if (list.isEmpty()) Text("今天还没有分类使用记录。", fontSize = 12.sp, color = TextSub)
                else list.take(5).forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(Color(c.category.color), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(c.category.name, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text(fmtDuration(c.totalMs), fontSize = 12.sp, color = TextSub)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("定时总结通知", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(4.dp))
                Text("到点后在本机发送一条通知，点击可打开本页。不常驻通知栏。", fontSize = 11.sp, color = TextFaint)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("每日总结", fontSize = 14.sp, color = TextMain)
                        Text("每天 ${prefs.getString("report_daily_time", "22:30")}", fontSize = 11.sp, color = TextFaint)
                    }
                    TextButton(onClick = { editTime = "daily" to "" }) { Text("改时间", fontSize = 12.sp, color = Primary) }
                    androidx.compose.material3.Switch(checked = dailyEnabled, onCheckedChange = {
                        dailyEnabled = it
                        persist()
                        ReportAlarms.sync(context)
                        Toast.makeText(context, if (it) "已开启每日总结通知" else "已关闭每日总结通知", Toast.LENGTH_SHORT).show()
                    })
                }
                InsetDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("每周总结", fontSize = 14.sp, color = TextMain)
                        Text("每周日 ${prefs.getString("report_weekly_time", "20:30")}", fontSize = 11.sp, color = TextFaint)
                    }
                    TextButton(onClick = { editTime = "weekly" to "" }) { Text("改时间", fontSize = 12.sp, color = Primary) }
                    androidx.compose.material3.Switch(checked = weeklyEnabled, onCheckedChange = {
                        weeklyEnabled = it
                        persist()
                        ReportAlarms.sync(context)
                        Toast.makeText(context, if (it) "已开启每周总结通知" else "已关闭每周总结通知", Toast.LENGTH_SHORT).show()
                    })
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    editTime?.let { (kind, _) ->
        val key = if (kind == "daily") "report_daily_time" else "report_weekly_time"
        val cur = prefs.getString(key, if (kind == "daily") "22:30" else "20:30") ?: "22:30"
        var hh by remember(kind) { mutableStateOf(cur.substringBefore(":").padStart(2, '0')) }
        var mm by remember(kind) { mutableStateOf(cur.substringAfter(":").padStart(2, '0')) }
        AlertDialog(
            onDismissRequest = { editTime = null },
            title = { Text(if (kind == "daily") "每日总结时间" else "每周总结时间（周日）") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = hh, onValueChange = { if (it.length <= 2 && it.all(Char::isDigit)) hh = it }, label = { Text("时") }, singleLine = true, modifier = Modifier.width(100.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(":", fontSize = 18.sp, color = TextMain)
                        Spacer(Modifier.width(10.dp))
                        OutlinedTextField(value = mm, onValueChange = { if (it.length <= 2 && it.all(Char::isDigit)) mm = it }, label = { Text("分") }, singleLine = true, modifier = Modifier.width(100.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("24 小时制，例如 22:30。系统可能为省电小幅延迟触发。", fontSize = 11.sp, color = TextFaint)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val h = hh.toIntOrNull()?.takeIf { it in 0..23 }
                    val m = mm.toIntOrNull()?.takeIf { it in 0..59 }
                    if (h == null || m == null) {
                        Toast.makeText(context, "请输入有效时间", Toast.LENGTH_SHORT).show()
                    } else {
                        prefs.edit().putString(key, "%02d:%02d".format(h, m)).apply()
                        editTime = null
                        ReportAlarms.sync(context)
                        tick++
                    }
                }) { Text("保存", color = Primary) }
            },
            dismissButton = { TextButton(onClick = { editTime = null }) { Text("取消") } },
        )
    }
}

private fun colorOfHex(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color(0xFF9E9E9E))



