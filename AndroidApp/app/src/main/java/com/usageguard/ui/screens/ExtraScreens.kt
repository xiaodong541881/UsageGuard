@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.usageguard.ui.screens

import androidx.compose.material3.Text

import com.usageguard.ui.common.appTextFieldColors
import com.usageguard.ui.common.AppSwitch
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.util.Range
import com.usageguard.data.repo.AppStorageRow
import com.usageguard.data.repo.BatteryDayRow
import com.usageguard.data.repo.BatteryTodayUsage
import com.usageguard.data.repo.InstallEventRow
import com.usageguard.data.repo.NetRecordRow
import com.usageguard.data.repo.StandbyRecordRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.notify.ReportAlarms
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.BgEventBadge
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.theme.Field
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.common.rememberPersistentScrollState
import com.usageguard.ui.common.rememberPersistentLazyListState
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.common.dayGroupLabel
import com.usageguard.ui.common.fmtAxisMin
import com.usageguard.ui.common.fmtDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Danger = Color(0xFFD64545)
/** 一个 Root 模块相关进程：PID、进程名、CPU 占用（%）、内存（RSS，KB）。 */
private data class RootProc(val pid: String, val name: String, val cpu: String?, val memKb: String?)
private data class RootModuleDiag(val modules: List<String>, val processes: List<RootProc>, val error: String?)
/** 系统内固定与 Root 方案自身相关的进程关键字（模块 id 之外的补充匹配）。 */
private val RootFixedKeys = listOf("magisk", "ksud", "zygisk", "ksu")
private fun rootShell(cmd: String): String? = runCatching {
    val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().use { it.readText() }
    val ok = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0
    if (ok) out else null
}.getOrNull()
/**
 * 进程名是否属于模块：模块 id 精确命中，或 id 后面紧跟 `.`/`-`/`_`/`:`/空格 的前缀命中；
 * 再叠加 magisk / ksud / zygisk / ksu 固定关键字。不做任意子串包含，避免把无关系统进程误收进来。
 */
private fun matchesModule(name: String, modules: List<String>): Boolean {
    val n = name.lowercase()
    if (RootFixedKeys.any { n.contains(it) }) return true
    return modules.any { m ->
        val id = m.lowercase()
        n == id || n.startsWith("${id}.") || n.startsWith("${id}-") || n.startsWith("${id}_") ||
            n.startsWith("${id}:") || n.startsWith("$id ")
    }
}
private fun readRootModuleDiag(): RootModuleDiag {
    val ls = rootShell("ls -1 /data/adb/modules 2>/dev/null")
        ?: return RootModuleDiag(emptyList(), emptyList(), "未授予 Root 或读取失败")
    val modules = ls.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(".") }
    val ps = rootShell("ps -A -o PID,NAME,%CPU,RSS 2>/dev/null")
        ?: rootShell("ps -A -o PID,NAME 2>/dev/null")
        ?: rootShell("ps -A 2>/dev/null")
    val procs = ps.orEmpty().lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("PID") }
        .mapNotNull { line ->
            val cols = line.split(Regex("\\s+"))
            val pid = cols.getOrNull(0)?.takeIf { t -> t.isNotEmpty() && t.all { c -> c.isDigit() } }
                ?: return@mapNotNull null
            val name = cols.getOrNull(1) ?: return@mapNotNull null
            RootProc(pid, name, cols.getOrNull(2), cols.getOrNull(3))
        }
        .filter { p -> matchesModule(p.name, modules) }
        .distinctBy { it.pid }
        .take(20)
    return RootModuleDiag(modules, procs, null)
}
/** RSS（KB）转可读内存文本。 */
private fun rssText(kb: String?): String? {
    val v = kb?.toLongOrNull() ?: return null
    if (v <= 0L) return null
    return if (v >= 1024L) "%.1f MB".format(v / 1024.0) else "$v KB"
}
@Composable
private fun SubTopBar(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
    }
}
@Composable
private fun SelectRow(label: String, selected: Boolean, enabled: Boolean = true, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, color = if (enabled) TextMain else TextFaint, modifier = Modifier.weight(1f))
        if (note != null) {
            Text(note, fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(end = 6.dp))
        }
        if (selected && enabled) Icon(Icons.Filled.Check, null, tint = Primary, modifier = Modifier.size(20.dp))
    }
}
// ================= 显示 D =================
@Composable
fun DisplayScreen(themeMode: String, onThemeMode: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.DisplayScreen.1")).padding(horizontal = 16.dp)) {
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.LanguageScreen.1")).padding(horizontal = 16.dp)) {
        SubTopBar("语言", onBack)
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth()) {
            Column {
                SelectRow("跟随系统", language == "system") { onLanguage("system") }
                InsetDivider()
                SelectRow("简体中文", language == "zh") { onLanguage("zh") }
                InsetDivider()
                SelectRow("English", false, enabled = false, note = "暂不可用") { }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "当前版本仅提供简体中文；选择「跟随系统」时统一显示简体中文。English 暂不可用，后续版本重新提供。",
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.NetworkDetail.$pkg")).padding(horizontal = 16.dp)) {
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
            grouped.isEmpty() -> EmptyState("所选时间范围内，该应用没有本地 TCP/UDP 连接记录：换更长时间范围，或确认监控已开启。")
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
                    if (r.foreground) {
                        Text("前台", fontSize = 10.sp, color = TextFaint)
                    } else {
                        BgEventBadge(fontSize = 10.sp, horizontalPadding = 5.dp, corner = 4.dp, height = 16.dp)
                    }
                    Spacer(Modifier.width(6.dp))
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.InstallTimeline.1")).padding(horizontal = 16.dp)) {
        SubTopBar("安装与卸载时间线", onBack)
        Text(
            "记录本机捕获到的应用安装、更新与卸载事件。", fontSize = 12.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(6.dp))
        val list = events
        when {
            list == null -> LoadingState("正在读取安装历史…")
            list.isEmpty() -> EmptyState("暂无安装、卸载或更新记录：之后有应用安装变化会自动记录在这里。")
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
/** v2.5.0：应用存储占用列表内存缓存，返回页面先显示上次数据，不整页重载。 */
private object AppStorageCache {
    @Volatile var rows: List<AppStorageRow>? = null
}
@Composable
fun AppStorageScreen(repo: UsageRepository, onBack: () -> Unit, onOpenDetail: (String) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var sortMode by remember { mutableStateOf(prefs.getInt("app_storage_sort", 0)) } // 0 大小 1 名称 2 上次使用日期
    var rows by remember { mutableStateOf(AppStorageCache.rows) }
    LaunchedEffect(Unit) {
        // 已有缓存先展示，后台静默刷新；首次进入无缓存时才显示加载态
        val loaded = runCatching { repo.appStorageRows() }.getOrNull()
        if (loaded != null) {
            rows = loaded
            AppStorageCache.rows = loaded
        } else if (rows == null) rows = emptyList()
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            SubTopBar("应用存储占用", onBack)
        }
        val list0 = rows
        when {
            list0 == null -> LoadingState("正在统计应用存储占用…")
            list0.isEmpty() -> EmptyState("没有读取到应用的存储占用信息：确认高级采集通道可用后重试。")
            else -> {
                val list = remember(list0, sortMode) {
                    when (sortMode) {
                        1 -> list0.sortedBy { it.label }
                        2 -> list0.sortedByDescending { it.lastUsedAt ?: 0L }
                        else -> list0.sortedByDescending { it.totalBytes }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    state = rememberPersistentLazyListState("ExtraScreens.AppStorageScreen.1", ready = true),
                ) {
                    item(key = "sort") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("大小", "名称", "上次使用日期").forEachIndexed { i, t ->
                                val sel = sortMode == i
                                Box(
                                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                        .background(if (sel) Primary else Field)
                                        .clickable { sortMode = i; prefs.edit().putInt("app_storage_sort", i).apply() }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else TextMain) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val total = list.sumOf { it.totalBytes }
                        Text(
                            "共 ${list.size} 个应用 · 合计 ${fmtAxisMinOf(total)}（APK + 数据 + 缓存）",
                            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    item(key = "list-card") {
                        Card(Modifier.fillMaxWidth()) {
                            Column {
                                list.forEachIndexed { idx, a ->
                                    Row(
                                        Modifier.fillMaxWidth().clickable { onOpenDetail(a.pkg) }.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AppIcon(a.pkg, a.label, 38.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(a.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                            Text("上次使用：${lastUsedLabel(a.lastUsedAt)}", fontSize = 11.sp, color = TextFaint)
                                        }
                                        Text(fmtAxisMinOf(a.totalBytes), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                    }
                                    if (idx != list.lastIndex) InsetDivider()
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("数据来自系统存储统计；部分应用或系统组件受限时显示为 0。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}
private fun lastUsedLabel(ts: Long?): String {
    if (ts == null || ts <= 0L) return "系统未提供"
    val d = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when {
        d == today -> "今天"
        d == today.minusDays(1) -> "昨天"
        else -> d.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
    }
}
@Composable
fun AppStorageDetailScreen(pkg: String, repo: UsageRepository, onBack: () -> Unit, onOpenAppDetail: (String) -> Unit = {}) {
    var row by remember(pkg) { mutableStateOf(AppStorageCache.rows?.firstOrNull { it.pkg == pkg }) }
    var loadedOnce by remember(pkg) { mutableStateOf(row != null) }
    LaunchedEffect(pkg) {
        // 已有列表缓存先显示；后台只查询目标包，不再遍历全机 481 个应用
        val loaded = runCatching { repo.appStorageRow(pkg) }.getOrNull()
        if (loaded != null) row = loaded
        loadedOnce = true
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.AppStorageDetail.$pkg")).padding(horizontal = 16.dp)) {
        SubTopBar("存储详情", onBack)
        val r = row
        when {
            r == null && !loadedOnce -> LoadingState("正在读取应用存储详情…")
            r == null -> EmptyState("系统未提供该应用的存储信息：可换其它应用查看，或稍后重试。")
            else -> {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(r.pkg, r.label, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                                Text(r.pkg, fontSize = 11.sp, color = TextFaint)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        listOf(
                            "应用大小（APK）" to r.apkBytes,
                            "应用数据" to r.dataBytes,
                            "应用缓存" to r.cacheBytes,
                        ).forEach { (k, v) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(k, fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
                                Text(fmtAxisMinOf(v), fontSize = 14.sp, color = TextSub)
                            }
                        }
                        InsetDivider(Modifier)
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text("合计", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                            Text(fmtAxisMinOf(r.totalBytes), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        }
                        Text("上次使用：${lastUsedLabel(r.lastUsedAt)}", fontSize = 12.sp, color = TextFaint)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenAppDetail(r.pkg) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("应用详情", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
                            Spacer(Modifier.height(2.dp))
                            Text("查看应用管理、功能管理与权限信息", fontSize = 12.sp, color = TextFaint)
                        }
                        Icon(Icons.Filled.KeyboardArrowRight, null, tint = TextFaint)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("数据来自系统 StorageStatsManager；第三方应用拿不到的分项不显示。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
// ================= 自有存储占用 + 综合清理 =================
@Composable
fun OwnStorageScreen(repo: UsageRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var showClean by remember { mutableStateOf(false) }
    var cleaning by remember { mutableStateOf(false) }
    val sb by produceState<com.usageguard.data.repo.StorageBreakdown?>(null, tick) {
        value = runCatching { repo.storageBreakdown() }.getOrNull()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.OwnStorageScreen.1")).padding(horizontal = 16.dp)) {
        SubTopBar("存储占用", onBack)
        val s = sb
        if (s == null) {
            LoadingState("正在统计本地存储占用…")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("用量管家", fontSize = 15.sp, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    listOf(
                        "总计" to s.totalBytes,
                        "应用大小" to s.apkBytes,
                        "用户数据" to s.dataBytes,
                        "缓存" to s.cacheBytes,
                    ).forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(k, fontSize = if (k == "总计") 16.sp else 14.sp, fontWeight = if (k == "总计") FontWeight.Bold else FontWeight.Normal, color = TextMain, modifier = Modifier.weight(1f))
                            Text(fmtAxisMinOf(v), fontSize = if (k == "总计") 16.sp else 14.sp, fontWeight = if (k == "总计") FontWeight.Bold else FontWeight.Normal, color = if (k == "总计") TextMain else TextSub)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("用户数据明细（不重复计入总计）", fontSize = 14.sp, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    listOf(
                        "数据库文件" to s.dbBytes,
                        "数据库日志（WAL）" to s.walBytes,
                        "共享内存（SHM）" to s.shmBytes,
                        "应用备份" to s.backupBytes,
                        "导出文件（下载目录）" to s.exportBytes,
                    ).forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(k, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                            Text(fmtAxisMinOf(v), fontSize = 13.sp, color = TextSub)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("数据表行数", fontSize = 12.sp, color = TextFaint)
                    s.tables.filter { it.rows > 0 }.forEach { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(t.name, fontSize = 11.sp, color = TextSub, modifier = Modifier.weight(1f))
                            Text(if (t.bytes > 0) "${t.rows} 行 · ${fmtAxisMinOf(t.bytes)}" else "${t.rows} 行", fontSize = 11.sp, color = TextFaint)
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { showClean = true },
                enabled = !cleaning,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (cleaning) "清理中…" else "清理存储", fontSize = 15.sp) }
            Spacer(Modifier.height(6.dp))
            Text("可清理数据库空闲空间、导出文件、应用备份与自身缓存；清理前可逐项勾选。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
        }
        Spacer(Modifier.height(24.dp))
    }
    if (showClean) {
        val s = sb ?: return
        var cDb by remember { mutableStateOf(false) }
        var cExport by remember { mutableStateOf(false) }
        var cBackup by remember { mutableStateOf(false) }
        var cCache by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!cleaning) showClean = false },
            title = { Text("清理存储") },
            text = {
                Column {
                    Text("请选择要清理的项目（默认全部不选）：", fontSize = 13.sp, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    @Composable
                    fun Opt(label: String, size: String, checked: Boolean, onChange: (Boolean) -> Unit) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onChange)
                            Column(Modifier.weight(1f)) {
                                Text(label, fontSize = 13.sp, color = TextMain)
                                Text(size, fontSize = 11.sp, color = TextFaint)
                            }
                        }
                    }
                    Opt("数据库压缩（VACUUM）", fmtAxisMinOf(s.dbBytes + s.walBytes + s.shmBytes), cDb) { cDb = it }
                    Opt("导出文件（下载目录）", fmtAxisMinOf(s.exportBytes), cExport) { cExport = it }
                    Opt("应用备份（删除后不可恢复）", fmtAxisMinOf(s.backupBytes), cBackup) { cBackup = it }
                    Opt("自身应用缓存", fmtAxisMinOf(s.cacheBytes), cCache) { cCache = it }
                    Spacer(Modifier.height(4.dp))
                    Text("导出文件与应用备份删除后不可恢复；数据库只回收已删除记录的空间，不清除现有记录。", fontSize = 11.sp, color = Danger)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !cleaning && (cDb || cExport || cBackup || cCache),
                    onClick = {
                        cleaning = true
                        showClean = false
                        scope.launch {
                            val r = runCatching { repo.cleanupStorage(cDb, cExport, cBackup, cCache) }.getOrNull()
                            cleaning = false
                            tick++
                            Toast.makeText(
                                context,
                                r?.let { "已清理，释放 ${fmtAxisMinOf(it.freedBytes)}，当前占用 ${fmtAxisMinOf(it.remainingBytes)}" } ?: "清理失败，请重试",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                ) { Text("清理存储") }
            },
            dismissButton = { TextButton(onClick = { showClean = false }, enabled = !cleaning) { Text("取消") } }
        )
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
fun StandbyScreen(repo: UsageRepository, onBack: () -> Unit, refreshKey: Long = 0L, onOpenDetail: (Long) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var autoEnabled by remember { mutableStateOf(prefs.getBoolean("standby_auto_enabled", true)) }
    LaunchedEffect(autoEnabled) {
        if (autoEnabled) com.usageguard.monitor.StandbyMonitorService.ensureRunning(context)
    }
    // 页面在前台时由全局 2 秒 liveTick 驱动原位静默刷新；只更新文字，不重置滚动和按钮状态。
    val summary by produceState<com.usageguard.data.repo.StandbySummary?>(null, refreshKey) {
        value = runCatching { repo.standbySummary() }.getOrNull()
    }
    var tick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.StandbyScreen.1")).padding(horizontal = 16.dp)) {
        SubTopBar("待机耗电监测", onBack)
        Text(
            "熄屏且未充电时自动开始记录，亮屏或接通电源时结束；下面列出每次待机的时长、电量变化和期间后台活动的应用。待机监测需要服务在后台持续运行；被系统清理或强行停止后收不到熄屏/亮屏广播，记录会中断，重新打开应用或开机后恢复。",
            fontSize = 12.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp), lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val s = summary
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
                val active = s?.active
                val hbAt = com.usageguard.monitor.StandbyMonitorService.heartbeatAt(context)
                val serviceOn = com.usageguard.monitor.StandbyMonitorService.serviceOn(context)
                val hbText = if (hbAt > 0L) {
                    val mins = ((System.currentTimeMillis() - hbAt).coerceAtLeast(0L) / 60_000L)
                    if (mins <= 0L) "刚刚更新" else "${mins} 分钟前更新"
                } else ""
                val status = when {
                    active != null -> "正在监测"
                    !autoEnabled -> "自动监测已关闭（可手动开始）"
                    serviceOn -> "运行中 · $hbText"
                    bm?.isCharging == true -> "监听未启动 · 当前充电中不会自动开始"
                    else -> "监听未启动（熄屏广播收不到），点开关重新开启"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动监测", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Text("熄屏且未充电时自动记录", fontSize = 11.sp, color = TextFaint)
                    }
                    AppSwitch(checked = autoEnabled, onCheckedChange = { checked ->
                        autoEnabled = checked
                        // 立即启停前台监听服务，而不是只写偏好等下次生效
                        com.usageguard.monitor.StandbyMonitorService.setAutoEnabled(context, checked)
                        tick++
                    })
                }
                Spacer(Modifier.height(10.dp))
                Text("当前状态：$status", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (active != null) Primary else TextMain)
                Spacer(Modifier.height(6.dp))
                if (s == null) {
                    Text("正在读取待机记录…", fontSize = 12.sp, color = TextFaint)
                } else if (active != null) {
                    val dur = (System.currentTimeMillis() - active.startAt).coerceAtLeast(0L)
                    Text(
                        "开始 ${fmtTime(active.startAt)} · 已持续 ${fmtDuration(dur)} · 起始电量 ${active.startLevel?.let { "$it%" } ?: "未知"}",
                        fontSize = 12.sp, color = TextSub,
                    )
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
        Spacer(Modifier.height(12.dp))
        val s = summary
        val done = s?.records?.filter { it.endAt != null } ?: emptyList()
        Text("历史记录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
        if (s == null) {
            LoadingState("正在读取待机记录…")
        } else if (done.isEmpty()) {
            EmptyState("暂无满 10 分钟的待机记录；熄屏且未充电时会自动开始统计，亮屏结束满 10 分钟后会出现在这里。")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column {
                    done.forEachIndexed { idx, r ->
                        StandbyRow(r, onClick = { onOpenDetail(r.id) }) {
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
        Text("只显示满 10 分钟的记录，时长从熄屏时刻起算；电量差值来自系统电量广播/快照，期间若发生充电，记录会自动结束并标为「充电中断」。", fontSize = 11.sp, color = TextFaint, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(24.dp))
    }
}
private fun fmtTime(ts: Long): String =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()))
@Composable
private fun StandbyRow(r: StandbyRecordRow, onClick: () -> Unit = {}, onDelete: () -> Unit) {
    val dur = ((r.endAt ?: System.currentTimeMillis()) - r.startAt).coerceAtLeast(0L)
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("${fmtTime(r.startAt)} – ${fmtTime(r.endAt ?: System.currentTimeMillis())}", fontSize = 13.sp, color = TextMain)
            val level = if (r.startLevel != null && r.endLevel != null) {
                val d = r.startLevel - r.endLevel
                "${r.startLevel}% → ${r.endLevel}% · ${if (d >= 0) "耗电 $d%" else "电量 +${-d}%"}"
            } else "电量变化未知"
            Text("持续 ${fmtDuration(dur)} · $level · ${if (r.auto) "自动统计" else "手动统计"}", fontSize = 11.sp, color = TextFaint)
            Spacer(Modifier.height(4.dp))
            Text("查看后台运行详情 ›", fontSize = 12.sp, color = Primary)
        }
        TextButton(onClick = onDelete) { Text("删除", fontSize = 12.sp, color = Danger) }
    }
}
/** 64：待机历史记录详情页，展示时段信息、应用后台时长与可得耗电（拿不到时说明原因）。 */
@Composable
fun StandbyDetailScreen(repo: UsageRepository, recordId: Long, onBack: () -> Unit) {
    var rangeMode by remember { mutableStateOf(0) } // 0=后台时长 1=消耗电量
    val summary by produceState<com.usageguard.data.repo.StandbySummary?>(null, recordId) {
        value = runCatching { repo.standbySummary() }.getOrNull()
    }
    val rec = summary?.records?.firstOrNull { it.id == recordId } ?: summary?.active?.takeIf { it.id == recordId }
    val rows by produceState<List<com.usageguard.data.repo.StandbyAppRow>?>(null, recordId, rec?.endAt) {
        val end = rec?.endAt ?: rec?.startAt
        value = if (rec != null && end != null) runCatching { repo.standbyAppDetails(rec.startAt, end) }.getOrDefault(emptyList()) else null
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.StandbyDetail.$recordId")).padding(horizontal = 16.dp)) {
        SubTopBar("待机详情", onBack)
        val r = rec
        if (summary == null) {
            LoadingState("正在读取待机记录…")
        } else if (r == null) {
            EmptyState("该待机记录不存在或已删除：返回列表重新选择。")
        } else {
            val dur = ((r.endAt ?: System.currentTimeMillis()) - r.startAt).coerceAtLeast(0L)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("${fmtTime(r.startAt)} – ${fmtTime(r.endAt ?: System.currentTimeMillis())}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(6.dp))
                    Text("持续 ${fmtDuration(dur)} · ${if (r.auto) "自动记录" else "手动记录"}", fontSize = 12.sp, color = TextSub)
                    val level = if (r.startLevel != null && r.endLevel != null) {
                        "${r.startLevel}% → ${r.endLevel}% · 耗电 ${(r.startLevel - r.endLevel).coerceAtLeast(0)}%"
                    } else "电量变化：系统未提供"
                    Spacer(Modifier.height(4.dp))
                    Text(level, fontSize = 12.sp, color = TextSub)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("后台时长", "消耗电量").forEachIndexed { i, t ->
                    val sel = rangeMode == i
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .background(if (sel) Primary else Field)
                            .clickable { rangeMode = i }.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else TextMain) }
                }
            }
            Spacer(Modifier.height(10.dp))
            val list = rows
            if (list == null) {
                LoadingState("正在统计该时段应用后台运行情况…")
            } else if (list.isEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Text("该时段没有可读取的应用后台运行记录（可能未授予使用情况访问，或时段内没有应用切换事件）。", fontSize = 12.sp, color = TextSub, modifier = Modifier.padding(16.dp), lineHeight = 18.sp)
                }
            } else {
                val sorted = remember(list, rangeMode) {
                    if (rangeMode == 1) list.sortedWith(compareByDescending<com.usageguard.data.repo.StandbyAppRow> { it.powerMah }
                        .thenByDescending { it.backgroundMs })
                    else list.sortedByDescending { it.backgroundMs }
                }
                val totalBg = list.sumOf { it.backgroundMs }.coerceAtLeast(1L)
                Card(Modifier.fillMaxWidth()) {
                    Column {
                        sorted.forEachIndexed { idx, a ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(a.pkg, a.label, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(a.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                                    Text(a.pkg, fontSize = 10.sp, color = TextFaint)
                                    Spacer(Modifier.height(2.dp))
                                    Text("后台运行 ${fmtDuration(a.backgroundMs)} · 占 ${(a.backgroundMs * 100 / totalBg)}%", fontSize = 11.sp, color = TextSub)
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    if (a.powerMah != null && a.powerPercent != null) {
                                        Text("${a.powerMah} mAh", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Primary)
                                        Text("${a.powerPercent}%", fontSize = 11.sp, color = TextSub)
                                    } else {
                                        Text("系统未提供", fontSize = 11.sp, color = TextFaint)
                                        Text("区间 mAh", fontSize = 10.sp, color = TextFaint)
                                    }
                                }
                            }
                            if (idx != sorted.lastIndex) InsetDivider()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "后台时长依据系统使用事件（应用退到后台至重新前台/时段结束）计算；消耗电量按本次记录开始与结束时的系统逐应用耗电快照做差，只有拿到 root 通道才能读到。",
                    fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "应用耗电来自本次记录开始与结束时的系统快照，只保存在本机；没有快照的记录只显示后台时长。",
                fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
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
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now() }
    val from = remember { today.minusDays(6).toString() }
    val to = remember { today.toString() }
    var tick by remember { mutableStateOf(0) }
    val data by produceState<Pair<List<BatteryDayRow>, BatteryTodayUsage>?>(null, tick, refreshKey) {
        value = runCatching {
            val now = Instant.now()
            val days = repo.batteryDaysBetween(from, to, now)
            val usage = runCatching { repo.batteryTodayUsage(now) }
                .getOrDefault(BatteryTodayUsage(available = false))
            days to usage
        }.getOrNull()
    }
    val rootDiag by produceState<RootModuleDiag?>(null, tick, refreshKey, advanced) {
        value = if (advanced) withContext(Dispatchers.IO) { readRootModuleDiag() } else null
    }
    fun clockOf(ms: Long?): String? = ms?.let {
        Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime()
            .format(DateTimeFormatter.ofPattern("HH:mm"))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.BatteryDiagnosis.1")).padding(horizontal = 16.dp)) {
        SubTopBar("耗电诊断", onBack)
        Text(
            "这里展示近 7 天的整机每日耗电、今日应用耗电、系统与模块耗电估算，以及当前的 Root 模块情况。",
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
                                        row.drainPercent == null && row.rising -> "未耗电（充电，电量上升）"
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
            val pm = context.packageManager
            fun isSystemPkg(pkg: String): Boolean {
                if (pkg.startsWith("system:")) return true
                return runCatching {
                    (pm.getApplicationInfo(pkg, 0).flags and 1) != 0
                }.getOrDefault(false)
            }
            val usage = d.second
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("今日应用耗电", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    when {
                        !advanced -> Text("处于基础模式，启用高级采集后可按系统电池统计查看今日应用耗电。", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                        !usage.available -> Text("系统电池统计暂不可用：请确认监控方式（Root / 无线 / Shizuku）可用后重试。", fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp)
                        else -> {
                            val apps = usage.rows.filter { !it.pkg.startsWith("system:") && it.pkg != "screen_est" && !isSystemPkg(it.pkg) }
                            if (apps.isEmpty()) {
                                Text(
                                    when {
                                        usage.reset -> "系统统计今天被清零过，今日应用耗电从清零时刻重新计算；稍后查看。"
                                        usage.baselineStarted -> "今天首次读取，已记录今日统计起点（${clockOf(usage.baselineAt) ?: "--:--"}）；之后显示从起点起的今日耗电增量。"
                                        else -> "今天还没有产生应用耗电增量；使用一段时间后再查看。"
                                    },
                                    fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp,
                                )
                            } else {
                                apps.take(12).forEach { a ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        AppIcon(a.pkg, a.label, 30.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(a.label, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                                        Text(
                                            if (a.totalMah != null) "${if (a.estimated) "约 " else ""}${a.totalMah} mAh${if (a.estimated) "（估算）" else ""}${a.totalPercent?.let { " · $it%" } ?: ""}" else "系统未提供 mAh",
                                            fontSize = 12.sp, color = TextSub,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    when {
                                        usage.reset -> "系统统计今天被清零过，只统计清零之后的增量，不是多天累计。"
                                        usage.baselineAt != null -> "只统计今天（起点 ${clockOf(usage.baselineAt) ?: "--:--"} 起）的耗电增量，不是多天累计。"
                                        else -> "只统计今天的耗电增量，不是多天累计。"
                                    },
                                    fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp,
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
                    Text("只列系统电池统计里能按组件给出的今日耗电增量，不用应用耗电倒推。", fontSize = 11.sp, color = TextFaint)
                    Spacer(Modifier.height(8.dp))
                    if (!advanced) {
                        Text("处于基础模式，系统未提供模块级耗电数据；启用高级采集后可按系统电池统计查看。", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                    } else {
                        Text("系统组件", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                        Spacer(Modifier.height(4.dp))
                        val sysRows = usage.rows.filter { isSystemPkg(it.pkg) }
                        when {
                            !usage.available -> Text("系统电池统计暂不可用，暂时读不到系统组件耗电。", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                            sysRows.isEmpty() -> Text(
                                when {
                                    usage.reset -> "系统统计今天被清零过，清零之后暂无系统组件耗电增量。"
                                    usage.baselineStarted -> "今天首次读取，已记录今日统计起点；稍后查看系统组件耗电增量。"
                                    else -> "从今日统计起点到现在，系统统计里没有系统组件耗电增量。"
                                },
                                fontSize = 12.sp, color = TextSub, lineHeight = 17.sp,
                            )
                            else -> sysRows.take(12).forEach { a ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(a.pkg, a.label, 30.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(a.label, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                                    Text(
                                        if (a.totalMah != null) "${a.totalMah} mAh${a.totalPercent?.let { " · $it%" } ?: ""}" else "系统未提供 mAh",
                                        fontSize = 12.sp, color = TextSub,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Root 模块进程", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                        Spacer(Modifier.height(4.dp))
                        val rd = rootDiag
                        when {
                            rd == null -> Text("正在读取模块与进程列表…", fontSize = 12.sp, color = TextFaint)
                            rd.error != null -> Text("未读取到 Root 模块信息：${rd.error}；确认已授予 Root 后重试。", fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp)
                            rd.modules.isEmpty() && rd.processes.isEmpty() -> Text("未检测到 /data/adb/modules 目录下的模块，也没有匹配的模块进程。", fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp)
                            else -> {
                                if (rd.modules.isNotEmpty()) {
                                    Text("已安装模块", fontSize = 12.sp, color = TextSub)
                                    Spacer(Modifier.height(6.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        rd.modules.forEach { m ->
                                            Box(
                                                Modifier.clip(RoundedCornerShape(8.dp)).background(Field)
                                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                            ) { Text(m, fontSize = 11.sp, color = TextMain) }
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                }
                                Text("相关进程", fontSize = 12.sp, color = TextSub)
                                Spacer(Modifier.height(2.dp))
                                Text("进程不是已安装应用，读不到应用图标，统一使用 Android 默认图标。", fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp)
                                Spacer(Modifier.height(4.dp))
                                if (rd.processes.isEmpty()) {
                                    Text("当前进程列表中未匹配到模块相关进程。", fontSize = 12.sp, color = TextFaint)
                                } else rd.processes.forEach { p ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AppIcon("root:${p.name}", p.name, 30.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(p.name, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                                        Text(
                                            buildString {
                                                append("PID ${p.pid}")
                                                p.cpu?.let { append(" · CPU ${it.removeSuffix("%")}%") }
                                                rssText(p.memKb)?.let { append(" · 内存 $it") }
                                            },
                                            fontSize = 11.sp, color = TextSub,
                                        )
                                    }
                                }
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("ExtraScreens.DailyReport.1")).padding(horizontal = 16.dp)) {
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
                Text("到点后在本机发送一条通知，点击通知可打开用量管家查看总结。不常驻通知栏。", fontSize = 11.sp, color = TextFaint)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("每日总结", fontSize = 14.sp, color = TextMain)
                        Text("每天 ${prefs.getString("report_daily_time", "22:30")}", fontSize = 11.sp, color = TextFaint)
                    }
                    TextButton(onClick = { editTime = "daily" to "" }) { Text("改时间", fontSize = 12.sp, color = Primary) }
                    AppSwitch(checked = dailyEnabled, onCheckedChange = {
                        dailyEnabled = it
                        persist()
                        ReportAlarms.sync(context)
                        Toast.makeText(context, if (it) "已开启每日总结通知" else "已关闭每日总结通知", Toast.LENGTH_SHORT).show()
                    })
                }
                InsetDivider(Modifier)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("每周总结", fontSize = 14.sp, color = TextMain)
                        Text("每周日 ${prefs.getString("report_weekly_time", "20:30")}", fontSize = 11.sp, color = TextFaint)
                    }
                    TextButton(onClick = { editTime = "weekly" to "" }) { Text("改时间", fontSize = 12.sp, color = Primary) }
                    AppSwitch(checked = weeklyEnabled, onCheckedChange = {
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
                        OutlinedTextField(colors = appTextFieldColors(),value = hh, onValueChange = { if (it.length <= 2 && it.all(Char::isDigit)) hh = it }, label = { Text("时") }, singleLine = true, modifier = Modifier.width(100.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(":", fontSize = 18.sp, color = TextMain)
                        Spacer(Modifier.width(10.dp))
                        OutlinedTextField(colors = appTextFieldColors(),value = mm, onValueChange = { if (it.length <= 2 && it.all(Char::isDigit)) mm = it }, label = { Text("分") }, singleLine = true, modifier = Modifier.width(100.dp))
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
