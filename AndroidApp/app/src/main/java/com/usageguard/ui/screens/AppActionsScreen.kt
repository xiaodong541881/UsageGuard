package com.usageguard.ui.screens

import android.content.Intent
import com.usageguard.ui.common.rememberPersistentScrollState
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.usageguard.data.repo.AppProfileRow
import com.usageguard.data.repo.BackupRow
import com.usageguard.data.repo.ExportFormat
import com.usageguard.data.repo.ExportKind
import com.usageguard.data.repo.RealUsageRepository
import com.usageguard.data.repo.UsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 导出记录独立页：时间范围 + 格式（CSV/JSON/文本）+ 导出权限/网络记录，保存到系统下载目录。 */
@Composable
fun ExportScreen(
    pkg: String,
    repo: UsageRepository,
    onBack: () -> Unit,
    refreshKey: Long = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf<String?>(null) }
    var rangeSel by rememberSaveable { mutableStateOf(Range.ALL.name) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.CSV.name) }
    val bundle by produceState<com.usageguard.data.repo.AppDetail?>(null, pkg, refreshKey) {
        value = repo.detail(pkg, Range.TODAY)
    }
    val exportProfile by produceState<AppProfileRow?>(null, pkg) {
        value = repo.appProfile(pkg)
    }
    val label = com.usageguard.ui.common.AppLabel.readable(bundle?.label ?: exportProfile?.label ?: pkg, pkg)

    fun doExport(kind: ExportKind) {
        exporting = "${kind.name}-${rangeSel}-${format}"
        scope.launch {
            val real = repo as? RealUsageRepository
            val now = Instant.now()
            val z = ZoneId.systemDefault()
            val today = LocalDate.now(z)
            val (from, to) = when (Range.valueOf(rangeSel)) {
                Range.TODAY -> today.atStartOfDay(z).toInstant().toEpochMilli() to now.toEpochMilli()
                Range.WEEK -> {
                    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
                    monday.atStartOfDay(z).toInstant().toEpochMilli() to now.toEpochMilli()
                }
                Range.MONTH -> today.withDayOfMonth(1).atStartOfDay(z).toInstant().toEpochMilli() to now.toEpochMilli()
                Range.ALL -> 0L to now.toEpochMilli()
            }
            val path = real?.exportCsv(kind, from, to, ExportFormat.valueOf(format), pkgFilter = pkg)
            exporting = null
            Toast.makeText(
                context,
                if (path != null) "已导出到 $path" else "导出失败（请检查监控通道）",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            AppIcon(pkg = pkg, label = label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(pkg, fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AppActionsScreen.doExport.1")).padding(horizontal = 16.dp)) {
            Text("导出记录", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text("按所选时间范围与格式导出该应用的相关记录，保存到系统下载目录。", fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("时间范围", fontSize = 13.sp, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    AppSegmentedControl(
                        labels = listOf("今天", "本周", "本月", "总共"),
                        selectedIndex = listOf(Range.TODAY, Range.WEEK, Range.MONTH, Range.ALL)
                            .indexOfFirst { it.name == rangeSel }.coerceAtLeast(0),
                        onSelect = { rangeSel = listOf(Range.TODAY, Range.WEEK, Range.MONTH, Range.ALL)[it].name },
                        optionTag = { "export_range_${listOf(Range.TODAY, Range.WEEK, Range.MONTH, Range.ALL)[it].name.lowercase()}" }
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("导出格式", fontSize = 13.sp, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    AppSegmentedControl(
                        labels = listOf("CSV", "JSON", "文本"),
                        selectedIndex = listOf(ExportFormat.CSV, ExportFormat.JSON, ExportFormat.TEXT)
                            .indexOfFirst { it.name == format }.coerceAtLeast(0),
                        onSelect = { format = listOf(ExportFormat.CSV, ExportFormat.JSON, ExportFormat.TEXT)[it].name },
                        optionTag = { "export_format_${listOf(ExportFormat.CSV, ExportFormat.JSON, ExportFormat.TEXT)[it].name.lowercase()}" }
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { doExport(ExportKind.PERMISSIONS) },
                        enabled = exporting == null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (exporting?.startsWith("PERMISSIONS") == true) "正在导出权限记录…" else "导出权限记录",
                            fontSize = 14.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { doExport(ExportKind.NETWORK) },
                        enabled = exporting == null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (exporting?.startsWith("NETWORK") == true) "正在导出网络记录…" else "导出网络记录",
                            fontSize = 14.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 备份 APK 独立页：应用信息 + 选择目录（SAF）+ 文件名 + 开始备份/进度 + 分享/打开目录 + 本地备份列表。 */
@Composable
fun BackupAppScreen(
    pkg: String,
    repo: UsageRepository,
    onBack: () -> Unit,
    refreshKey: Long = 0,
    monitor: MonitorManager? = null,
) {
    val advanced = rememberAdvancedMode(monitor)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var askOverwrite by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<BackupRow>>(emptyList()) }
    var loadTick by remember { mutableStateOf(0) }
    var targetUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var donePath by remember { mutableStateOf<String?>(null) }
    val bundle by produceState<com.usageguard.data.repo.AppDetail?>(null, pkg, refreshKey) {
        value = repo.detail(pkg, Range.TODAY)
    }
    val profile by produceState<AppProfileRow?>(null, pkg, refreshKey) {
        value = repo.appProfile(pkg)
    }
    val label = com.usageguard.ui.common.AppLabel.readable(bundle?.label ?: profile?.label ?: pkg, pkg)
    val defaultDir = remember(context) {
        context.getExternalFilesDir(null)?.let { java.io.File(it, "backups") }
    }
    val fileName = remember(label, profile?.versionName) {
        sanitizeFileName("$label-v${profile?.versionName ?: "0"}")
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            targetUri = uri
        }
    }

    suspend fun refresh() {
        backups = repo.backups().filter { it.pkg == pkg }
    }
    LaunchedEffect(pkg, loadTick) { refresh() }

    fun runBackup(overwrite: Boolean) {
        if (busy != null) return
        busy = "backup"
        scope.launch {
            val row = repo.backupApp(pkg)
            if (row == null) {
                busy = null
                Toast.makeText(context, "备份失败（请检查监控通道）", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val exists = targetUri?.let { uri ->
                DocumentFile.fromTreeUri(context, uri)?.findFile(fileName) != null
            } ?: (defaultDir?.let { java.io.File(it, fileName).exists() } ?: false)
            if (exists && !overwrite) {
                askOverwrite = true
                busy = null
                return@launch
            }
            busy = "export"
            val result = runCatching {
                val srcDir = java.io.File(defaultDir, pkg)
                val base = srcDir.listFiles { f -> f.name.endsWith(".apk") }?.firstOrNull()
                    ?: throw java.io.FileNotFoundException("备份文件不存在")
                val target = targetUri
                if (target != null) {
                    val doc = DocumentFile.fromTreeUri(context, target)
                        ?.createFile("application/vnd.android.package-archive", fileName)
                        ?: throw SecurityException("无写入权限")
                    context.contentResolver.openOutputStream(doc.uri)?.use { out ->
                        base.inputStream().use { it.copyTo(out) }
                    } ?: throw SecurityException("无写入权限")
                    doc.uri.toString()
                } else {
                    val dir = defaultDir ?: throw SecurityException("无存储目录")
                    val f = java.io.File(dir, fileName)
                    f.outputStream().use { out -> base.inputStream().use { it.copyTo(out) } }
                    f.absolutePath
                }
            }
            busy = null
            loadTick++
            result.onSuccess { p ->
                donePath = p
                Toast.makeText(context, "已保存到 $p", Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                Toast.makeText(context, "保存失败：${failureReason(e)}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun shareApk() {
        if (busy != null) return
        scope.launch {
            val srcDir = defaultDir?.let { java.io.File(it, pkg) }
            val base = srcDir?.listFiles { f -> f.name.endsWith(".apk") }?.firstOrNull()
            if (base == null) {
                Toast.makeText(context, "暂无本地备份可分享", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val shareFile = java.io.File(context.cacheDir, fileName)
            runCatching { base.copyTo(shareFile, overwrite = true) }.onFailure {
                Toast.makeText(context, "分享失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", shareFile
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(intent, "分享 APK")) }
                .onFailure { Toast.makeText(context, "无法分享", Toast.LENGTH_SHORT).show() }
        }
    }

    fun openDir() {
        val target = targetUri
        if (target != null) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target)) }
                .onFailure { Toast.makeText(context, "系统不支持打开该目录", Toast.LENGTH_SHORT).show() }
        } else {
            Toast.makeText(context, "保存目录：${defaultDir?.absolutePath ?: "尚未选择"}", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            AppIcon(pkg = pkg, label = label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(pkg, fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AppActionsScreen.openDir.1")).padding(horizontal = 16.dp)) {
            Text("备份 APK", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text("将当前安装包备份到本地，卸载后可通过本页或探针通道恢复。", fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(12.dp))
            // 应用信息卡
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg = pkg, label = label, size = 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pkg, fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ProfileLine("版本", profile?.let { "${it.versionName?.takeIf(String::isNotBlank) ?: "系统未提供版本名"} (${it.versionCode})" } ?: "读取中…")
                    ProfileLine("APK 大小", profile?.apkBytes?.let { fmtBytes(it) } ?: "读取中…")
                    ProfileLine("安装来源", sourceLabelOf(profile))
                }
            }
            Spacer(Modifier.height(12.dp))
            // 保存位置区
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("保存位置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        targetUri?.toString() ?: (defaultDir?.absolutePath ?: "尚未选择保存目录"),
                        fontSize = 12.sp, color = TextFaint,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { treeLauncher.launch(null) }) { Text("选择目录", fontSize = 13.sp) }
                        Spacer(Modifier.width(8.dp))
                        Text("默认：应用文档目录", fontSize = 11.sp, color = TextSub)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("文件名：$fileName", fontSize = 12.sp, color = TextSub)
                }
            }
            Spacer(Modifier.height(12.dp))
            // 操作区
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    OutlinedButton(
                        onClick = { runBackup(false) },
                        enabled = busy == null && advanced,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (busy == "backup" || busy == "export") "正在备份…" else "开始备份",
                            fontSize = 14.sp
                        )
                    }
                    if (!advanced) {
                        Spacer(Modifier.height(6.dp))
                        Text("需开启高级采集", fontSize = 12.sp, color = TextFaint)
                    }
                    if (donePath != null) {
                        Spacer(Modifier.height(8.dp))
                        Text("已保存到 $donePath", fontSize = 11.sp, color = TextSub)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { shareApk() }, enabled = busy == null, modifier = Modifier.weight(1f)) {
                            Text("分享 APK", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { openDir() }, enabled = busy == null, modifier = Modifier.weight(1f)) {
                            Text("打开所在目录", fontSize = 13.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // 本地备份列表
            Text("本地备份", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Spacer(Modifier.height(8.dp))
            if (backups.isEmpty()) {
                EmptyState("暂无该应用的本地备份。", modifier = Modifier.fillMaxWidth())
            } else {
                backups.forEach { b ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(b.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${b.apkCount} 个 APK · ${b.totalBytes / 1024L} KB · ${android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", java.util.Date(b.backedUpAt))}",
                                    style = tnum(TextStyle(fontSize = 11.sp)), color = TextFaint
                                )
                            }
                            TextButton(onClick = {
                                if (busy != null || !advanced) return@TextButton
                                busy = "restore"
                                scope.launch {
                                    val ok = repo.restoreBackup(b.pkg)
                                    busy = null
                                    Toast.makeText(
                                        context,
                                        if (ok) "已恢复该应用（如已卸载将自动重装）" else "恢复失败（请检查监控通道）",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }, enabled = advanced) {
                                Text(
                                    when {
                                        !advanced -> "需开启高级采集"
                                        busy == "restore" -> "恢复中…"
                                        else -> "恢复"
                                    },
                                    fontSize = 13.sp,
                                    color = if (advanced) Primary else TextFaint
                                )
                            }
                            TextButton(onClick = { confirm = b.pkg }) {
                                Text("删除", fontSize = 13.sp, color = TextSub)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    confirm?.let { target ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("删除备份？") },
            text = { Text("将删除 ${target} 的本地备份文件，删除后无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    busy = "delete"
                    scope.launch {
                        val ok = repo.deleteBackup(target)
                        busy = null
                        loadTick++
                        Toast.makeText(context, if (ok) "已删除备份" else "删除失败", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("删除", color = Primary) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
    if (askOverwrite) {
        AlertDialog(
            onDismissRequest = { askOverwrite = false },
            title = { Text("目标已存在同名文件") },
            text = { Text("「$fileName」已存在，是否覆盖？") },
            confirmButton = {
                TextButton(onClick = { askOverwrite = false; runBackup(true) }) {
                    Text("覆盖", color = Primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { askOverwrite = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ProfileLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = TextSub, modifier = Modifier.width(72.dp))
        Text(value, style = tnum(TextStyle(fontSize = 14.sp)), color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

private fun sourceLabelOf(p: AppProfileRow?): String =
    p?.source?.label ?: if (p == null) "正在读取应用信息…" else "来源未知"

private fun fmtBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format("%.1f GB", b.toDouble() / (1L shl 30))
    b >= 1L shl 20 -> String.format("%.1f MB", b.toDouble() / (1L shl 20))
    b >= 1L shl 10 -> String.format("%.1f KB", b.toDouble() / (1L shl 10))
    else -> "$b B"
}

private fun sanitizeFileName(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|\s]+"""), "-").trim('-')
        .takeIf { it.isNotBlank() } ?: "backup"

private fun failureReason(e: Throwable): String {
    val msg = e.message ?: ""
    return when {
        e is java.io.FileNotFoundException -> "文件不存在"
        e is SecurityException -> "无权限"
        msg.contains("space", ignoreCase = true) -> "空间不足"
        msg.isNotBlank() -> msg
        else -> e.javaClass.simpleName
    }
}
