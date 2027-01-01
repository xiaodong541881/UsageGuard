package com.usageguard.ui.screens

import androidx.compose.material3.Text

import com.usageguard.ui.common.appTextFieldColors
import com.usageguard.ui.common.AppSwitch
import android.Manifest
import com.usageguard.ui.common.rememberPersistentLazyListState
import com.usageguard.ui.common.rememberPersistentScrollState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Switch
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.time.Instant
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.usageguard.data.repo.AppDetail
import com.usageguard.data.repo.AppRow
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.AppProfileRow
import com.usageguard.data.repo.BackupRow
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.ExportKind
import com.usageguard.ui.common.AppLabel
import com.usageguard.data.repo.NightReport
import com.usageguard.data.repo.PermissionRecordRow
import com.usageguard.data.repo.PermGrantRow
import com.usageguard.data.repo.RiskTrendPoint
import com.usageguard.data.repo.RealUsageRepository
import com.usageguard.data.repo.SyncResult
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.repo.WeeklyReport
import com.usageguard.data.repo.behaviorCategory
import com.usageguard.data.repo.labelCategory
import com.usageguard.data.repo.matrixApps
import com.usageguard.data.source.UsageStatsCollector
import com.usageguard.domain.RiskLevel
import com.usageguard.domain.RiskRules
import com.usageguard.domain.TrendPoint
import com.usageguard.monitor.MonitorManager
import com.usageguard.monitor.ALL_OPS_SHORT
import com.usageguard.monitor.NotificationAccess
import com.usageguard.monitor.categoryOpsShort
import com.usageguard.monitor.opShortLabel
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.rememberAdvancedMode
import com.usageguard.ui.common.GroupFooter
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.ListRow
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.RangeSwitcher
import com.usageguard.ui.common.SectionTitle
import com.usageguard.ui.common.SearchField
import com.usageguard.ui.common.SettingsSectionRow
import com.usageguard.ui.common.SwitchRow
import com.usageguard.ui.common.fmtDateTime
import com.usageguard.ui.common.fmtDuration
import com.usageguard.ui.theme.Bg
import com.usageguard.ui.theme.Card as CardColor
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.PrimaryDark
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.riskColor
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import com.usageguard.core.adb.AirModePairingManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DENIED_MODES = setOf("ignore", "deny", "errored")
// ---------- 风险分说明 ----------
@Composable
fun RulesScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("风险分计算规则", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("MoreScreens.RulesScreen.1"))
                .padding(horizontal = 16.dp)
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("等级分档", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    RiskLevel.entries.forEach { l ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(riskColor(l))
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("${l.minScore} - ${if (l == RiskLevel.DANGEROUS) 100 else l.minScore + 19} 分", fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
                            Text(l.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = riskColor(l))
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("加分项（总分封顶 100 分）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    RuleLine("后台调用敏感权限", "定位/相机/麦克风 每次 +15 分", "通讯录/短信 每次 +12 分", "其他敏感权限 每次 +8 分", "同一权限每天封顶 +20 分，后台项合计封顶 +45 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("深夜无人后台调用（0:00 - 5:00）", "仅统计后台敏感调用，每次 +10 分", "每天封顶 +10 分，合计封顶 +20 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("高频后台调用", "同一权限 5 分钟内后台连续 3 次以上", "每组 +4 分，每天封顶 +8 分，合计封顶 +12 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("长期后台运行", "真实后台运行 ≥ 30 分钟且后台占比 > 70%", "+10 分（仅一次；无真实后台数据时不计分）")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("申请非常用权限", "短信 / 通话记录 / 身体传感器 / 管理所有文件", "每类仅 +1 分，最多 +4 分（轻量提示）")
                }
            }
            Spacer(Modifier.height(14.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("说明", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    Text("· 系统应用不计入风险分", fontSize = 14.sp, color = TextMain)
                    Text("· 正常前台使用、用户主动发起的相机/麦克风/定位等调用不加分", fontSize = 14.sp, color = TextMain)
                    Text("· 同一访问记录去重，每项都有上限，总分最高 100 分", fontSize = 14.sp, color = TextMain)
                    Text("· 分数越高代表该应用的后台敏感行为越可疑，≥ 60 分计入\"风险应用\"", fontSize = 14.sp, color = TextMain)
                    Text("· 每次同步会重新计算所有应用的分数", fontSize = 14.sp, color = TextMain)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
@Composable
private fun RuleLine(title: String, vararg detail: String) {
    Column(Modifier.padding(vertical = 7.dp)) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        detail.forEach { d ->
            Text(d, fontSize = 12.sp, color = TextSub)
        }
    }
}
/** 第一步到第 N 步：圆点 + 标题 + 描述；完成打勾，当前步高亮，点击展开详情。 */
@Composable
internal fun FirstRunStep(
    index: Int,
    title: String,
    desc: String,
    status: Int, // 0=后续 1=当前 2=完成
    expanded: Boolean,
    onToggle: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            when {
                                status == 2 -> Primary
                                status == 1 -> Primary.copy(alpha = 0.15f)
                                else -> CardColor
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (status == 2) {
                        Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    } else {
                        Text(
                            "${index + 1}", fontSize = 14.sp,
                            color = if (status == 1) Primary else TextFaint,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title, fontSize = 15.sp,
                        color = if (status == 2) TextFaint else TextMain,
                        fontWeight = if (status == 1) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (expanded) {
                        Spacer(Modifier.height(4.dp))
                        Text(desc, fontSize = 12.sp, color = TextSub)
                    }
                }
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                extra()
            }
        }
    }
}
internal fun isDeveloperOptionsEnabled(context: Context): Boolean = try {
    Settings.Global.getInt(context.contentResolver, "development_settings_enabled", 0) == 1
} catch (_: Exception) {
    false
}
/** 打开开发者选项，并尝试把「无线调试」开关高亮（MIUI 可能忽略高亮参数，至少能到达该页）。 */
internal fun openWirelessDebugging(context: Context) {
    runCatching {
        val fragmentArgs = android.os.Bundle().apply {
            putString(":settings:fragment_args_key", "toggle_adb_wireless")
        }
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                .putExtra(":settings:show_fragment_args", fragmentArgs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }
}
internal fun openAboutPhone(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }
}
internal fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }
}
/** 尝试打开已安装的 Root 管理器（KernelSU/SukiSU/Magisk/MMRL）；未找到时提示用户手动前往。
 *  复测问题二-1：授权被拒/无响应后给出一条可操作路径，而不是只停留在文案。 */
internal fun openRootManager(context: Context) {
    val candidates = listOf(
        "io.github.kitsunebi.kitsunemagisk",
        "com.kernel.su",
        "com.sukimo.app",
        "com.topjohnwu.magisk",
        "com.dergoogler.mmrl",
    )
    val pm = context.packageManager
    val target = candidates.firstOrNull {
        runCatching { pm.getPackageInfo(it, 0) }.isSuccess
    }
    val ok = target != null && runCatching {
        val li = pm.getLaunchIntentForPackage(target) ?: return@runCatching
        context.startActivity(
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }.isSuccess
    if (!ok) {
        Toast.makeText(
            context,
            "未找到 Root 管理器：请手动打开 KernelSU/SukiSU/Magisk，为本应用授予 Root 权限",
            Toast.LENGTH_LONG,
        ).show()
    }
}
internal fun copyPairingDiagnostics(context: Context, monitor: MonitorManager) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("pairing-diagnostics", monitor.pairingDiagnostics()))
    Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
}
// ---------- 权限管理 ----------
@Composable
fun PermissionsScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
) {
    // 首次进入先出框架+占位，权限扫描放到 IO 线程异步加载，避免阻塞主线程
    val state by produceState<List<PermGrantRow>>(emptyList()) {
        value = withContext(Dispatchers.IO) { repo.permissionGrants() }
    }
    val context = LocalContext.current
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
            Column(Modifier.weight(1f)) {
                Text("权限管理", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("${state.size} 个应用持有敏感权限（含系统预授权，用户应用优先）", style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)))
            }
        }
        if (state.isEmpty()) {
            LoadingState(text = "正在读取应用权限…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ,
                state = rememberPersistentLazyListState("MoreScreens.PermissionsScreen.1")
            ) {
                items(state, key = { it.pkg }) { g ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${g.pkg}")
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(pkg = g.pkg, label = g.label, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(2.dp))
                                Text(g.perms.joinToString("、"), fontSize = 12.sp, color = TextSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("${g.perms.size} 项", style = tnum(TextStyle(fontSize = 13.sp, color = TextFaint)))
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
// ---------- 隐私仪表盘 ----------
/** 按行为类别总览今日权限访问与被禁情况，支持单应用开关与全部恢复（经探针 Binder，需监控运行）。 */
@Composable
fun PrivacyScreen(
    monitor: MonitorManager?,
    repo: UsageRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pm = context.packageManager
    var records by remember { mutableStateOf<List<PermissionRecordRow>>(emptyList()) }
    var grants by remember { mutableStateOf<List<PermGrantRow>>(emptyList()) }
    var overview by remember(monitor) { mutableStateOf<Map<String, List<String>>?>(null) }
    var overviewLoading by remember(monitor) { mutableStateOf(true) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var expandedAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    val monitorRunning by (monitor?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MonitorManager.UiState()) }).collectAsState()
    suspend fun reload() {
        overviewLoading = true
        val ov = withContext(Dispatchers.IO) { monitor?.appOpsOverview() }
        val nowTs = java.time.Instant.now()
        val recs = withContext(Dispatchers.IO) { repo.permissionRecords(Range.TODAY, nowTs) }
        val grs = withContext(Dispatchers.IO) { repo.permissionGrants() }
        overview = ov
        records = recs
        grants = grs
        overviewLoading = false
    }
    // 只在进入页面或本页操作后加载/刷新；停留当前页不再每 15 秒自动重查
    LaunchedEffect(monitor) { reload() }
    val catStats = remember(records) {
        val map = categoryOpsShort.keys.associateWith { cat ->
            val rows = records.filter { behaviorCategory(it.op) == cat }
            rows.size to rows.map { it.pkg }.distinct()
        }.toMutableMap()
        // 保持唤醒 / 本地网络 / 启动前台服务等无法归入受管权限类的记录计入「其他」，保证分类合计 == 总调用数
        val other = records.filter { behaviorCategory(it.op) == "其他" }
        map["其他"] = other.size to other.map { it.pkg }.distinct()
        map
    }
    suspend fun setAppCategory(pkg: String, ops: List<String>, deny: Boolean) {
        val m = monitor ?: return
        val uid = withContext(Dispatchers.IO) { runCatching { pm.getPackageUid(pkg, 0) }.getOrNull() } ?: return
        val cur = m.appOpsQuery(pkg, uid, ops) ?: return
        var failed = false
        for (op in ops) {
            val denied = (cur[op] ?: "default") in DENIED_MODES
            if (deny == denied) continue
            if (!m.appOpsSet(pkg, uid, op, deny)) failed = true
        }
        if (failed) Toast.makeText(context, "部分权限受系统限制，无法修改", Toast.LENGTH_SHORT).show()
        reload()
    }
    suspend fun restoreAll() {
        val m = monitor ?: return
        val all = overview ?: return
        var failed = false
        for ((op, pkgs) in all) {
            for (pkg in pkgs) {
                val uid = withContext(Dispatchers.IO) { runCatching { pm.getPackageUid(pkg, 0) }.getOrNull() } ?: continue
                if (!m.appOpsSet(pkg, uid, op, deny = false)) failed = true
            }
        }
        if (failed) Toast.makeText(context, "部分权限受系统限制，无法恢复", Toast.LENGTH_SHORT).show()
        reload()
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
            Column(Modifier.weight(1f)) {
                Text("隐私仪表盘", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("按权限类别总览与一键管理", fontSize = 12.sp, color = TextFaint)
            }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("MoreScreens.restoreAll.1"))
                .padding(horizontal = 16.dp)
        ) {
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val dotColor = when {
                        !monitorRunning.running -> TextFaint
                        overview != null -> Primary
                        else -> Primary.copy(alpha = 0.45f)
                    }
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            !monitorRunning.running -> "监控未运行 · 请先开启监控"
                            overviewLoading && overview == null -> "监控运行中 · 正在读取权限状态…"
                            overview != null -> "监控运行中 · 权限状态可管理"
                            else -> "监控运行中 · 权限状态读取失败，点按重试"
                        },
                        fontSize = 13.sp, color = TextMain
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("今日权限访问", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(4.dp))
                    Text("共 ${records.size} 次调用", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
                    Spacer(Modifier.height(8.dp))
                    categoryOpsShort.forEach { (cat, _) ->
                        val (count, apps) = catStats[cat] ?: (0 to emptyList())
                        if (count > 0) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(cat, fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
                                Text("$count 次 · ${apps.size} 个应用", fontSize = 12.sp, color = TextSub)
                            }
                        }
                    }
                    val (otherCount, otherApps) = catStats["其他"] ?: (0 to emptyList())
                    if (otherCount > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("其他", fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f))
                            Text("$otherCount 次 · ${otherApps.size} 个应用", fontSize = 12.sp, color = TextSub)
                        }
                    }
                }
            }
            val totalDisabled = overview?.values?.sumOf { it.size } ?: 0
            if (totalDisabled > 0) {
                Spacer(Modifier.height(12.dp))
                if (confirmRestore) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("确认恢复全部被禁权限？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                            Spacer(Modifier.height(2.dp))
                            Text("将把 $totalDisabled 项被禁权限恢复为允许状态。", fontSize = 12.sp, color = TextSub)
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { confirmRestore = false }, enabled = !busy) {
                                    Text("取消", fontSize = 13.sp)
                                }
                                Button(
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            restoreAll()
                                            busy = false
                                            confirmRestore = false
                                        }
                                    },
                                    enabled = !busy
                                ) {
                                    if (busy) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("确认恢复", fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { confirmRestore = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy
                    ) {
                        Text("全部恢复被禁权限（$totalDisabled 项）", fontSize = 14.sp)
                    }
                }
            }
        Spacer(Modifier.height(12.dp))
        // 展开矩阵里的应用标签也放到 IO 异步取，组合期间不做同步 PackageManager 调用
        val matrixPkgs = remember(grants, overview, records) {
            (grants.map { it.pkg } + (overview?.values?.flatten().orEmpty()) + records.map { it.pkg }).distinct()
        }
        val matrixLabels by produceState<Map<String, String>>(emptyMap(), matrixPkgs) {
            value = withContext(Dispatchers.IO) {
                matrixPkgs.associate { p ->
                    p to runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 6.dp)) {
                    categoryOpsShort.forEach { (cat, ops) ->
                        val (count, apps) = catStats[cat] ?: (0 to emptyList())
                        val disabled = overview
                            ?.filterKeys { it in ops }
                            ?.values?.flatten()?.distinct().orEmpty()
                        val catGrants = grants.filter { row -> row.perms.any { labelCategory(it) == cat } }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    expanded = if (expanded == cat) null else cat
                                    expandedAll = false
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(cat, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                                Text(
                                    "今日 $count 次 · 已禁用 ${disabled.size} 个 · ${catGrants.size} 个应用已请求",
                                    fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(if (expanded == cat) "收起" else "管理", fontSize = 13.sp, color = Primary)
                        }
                        if (expanded == cat) {
                            val all = matrixApps(catGrants, disabled, apps)
                            if (all.isEmpty()) {
                                EmptyState(text = "该类暂无应用：换个分类，或先把应用归类。")
                            } else {
                                val shown = if (expandedAll) all else all.take(8)
                                shown.forEach { pkg ->
                                    val label = matrixLabels[pkg] ?: pkg
                                    val appDisabled = disabled.contains(pkg)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AppIcon(pkg = pkg, label = label, size = 32.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(label, fontSize = 14.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(pkg, fontSize = 11.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            if (appDisabled) "已禁用" else "允许",
                                            fontSize = 12.sp,
                                            color = if (appDisabled) riskColor(RiskLevel.DANGEROUS) else TextFaint
                                        )
                                        TextButton(
                                            onClick = {
                                                busy = true
                                                scope.launch {
                                                    setAppCategory(pkg, ops, deny = !appDisabled)
                                                    busy = false
                                                }
                                            },
                                            enabled = !busy
                                        ) {
                                            Text(if (appDisabled) "恢复" else "禁用", fontSize = 12.sp)
                                        }
                                    }
                                }
                                if (all.size > shown.size) {
                                    TextButton(
                                        onClick = { expandedAll = true },
                                        modifier = Modifier.padding(start = 6.dp)
                                    ) {
                                        Text("展开全部（${all.size} 个）", fontSize = 12.sp)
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
}
// ---------- 设置子页：监控白名单 ----------
@Composable
fun ExclusionsScreen(repo: UsageRepository, monitor: MonitorManager, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var exclusions by remember { mutableStateOf(monitor.exclusions()) }
    val all by produceState<List<AppRow>?>(null) {
        value = runCatching { repo.allApps(Range.TODAY, Instant.now()) }.getOrNull()
    }
    val allPkgs = remember(all) { all.orEmpty().map { it.pkg }.toSet() }
    // 只统计当前已安装且有效的白名单应用；读取时清理已卸载或残留包名，避免出现“没加过却显示 1 个”
    val validExclusions = remember(exclusions, allPkgs) { exclusions.filter { it in allPkgs }.toSet() }
    LaunchedEffect(all, exclusions) {
        if (all != null) {
            val cleaned = exclusions.filter { it in allPkgs }.toSet()
            if (cleaned != exclusions) {
                monitor.setExclusions(cleaned)
                exclusions = cleaned
            }
        }
    }
    val filtered = remember(all, query) {
        val sorted = all.orEmpty().sortedBy { AppLabel.readable(it.label, it.pkg) }
        if (query.isBlank()) sorted
        else sorted.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("监控白名单", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Text(
            "白名单中的应用不再采集权限访问 / 网络记录，也不会触发异常提醒。",
            fontSize = 13.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )
        Spacer(Modifier.height(8.dp))
        SearchField(query, { query = it }, "搜索应用名称 / 包名")
        Spacer(Modifier.height(8.dp))
        Text(
            "共 ${filtered.size} 个应用 · 已加入白名单 ${validExclusions.size} 个",
            fontSize = 12.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(10.dp))
        if (all == null) {
            LoadingState("正在读取应用列表…")
        } else if (filtered.isEmpty()) {
            EmptyState(text = "暂无匹配应用：换个关键词，或清空搜索看全部。")
        } else {
            LazyColumn(
                state = rememberPersistentLazyListState("MoreScreens.ExclusionsScreen.1"),
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            ) {
                items(filtered, key = { it.pkg }) { app ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = CardColor),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(app.pkg, app.label, 40.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    AppLabel.readable(app.label, app.pkg),
                                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    app.pkg,
                                    fontSize = 12.sp, color = TextFaint,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            AppSwitch(
                                checked = app.pkg in validExclusions,
                                onCheckedChange = { on ->
                                    val next = if (on) validExclusions + app.pkg else validExclusions - app.pkg
                                    monitor.setExclusions(next)
                                    exclusions = next
                                }
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
// ---------- 设置子页：采集开关 ----------
@Composable
fun CaptureScreen(monitor: MonitorManager, repo: UsageRepository, onBack: () -> Unit, refreshKey: Long = 0L) {
    var captureAccess by remember { mutableStateOf(monitor.captureAccess) }
    var captureNet by remember { mutableStateOf(monitor.captureNet) }
    var captureAbnormal by remember { mutableStateOf(monitor.captureAbnormal) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("MoreScreens.CaptureScreen.1")).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("采集开关", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "按需开关各采集通道。关闭后不再记录新数据，历史数据保留。权限访问、网络连接和异常检测需要用量管家在后台保持运行；从最近任务划掉、强行停止或被系统清理后采集会暂停，重新打开应用或开机后恢复。",
            fontSize = 13.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )
        Card(Modifier.fillMaxWidth()) {
            Column {
                SwitchRow(
                    label = "权限访问记录",
                    secondLine = "应用每次访问敏感权限都记入本地",
                    checked = captureAccess,
                    onCheckedChange = {
                        captureAccess = it
                        monitor.captureAccess = it
                    }
                )
                InsetDivider()
                SwitchRow(
                    label = "网络连接记录",
                    secondLine = "应用发起的网络连接（每 2 秒采样）",
                    checked = captureNet,
                    onCheckedChange = {
                        captureNet = it
                        monitor.captureNet = it
                    }
                )
                InsetDivider()
                SwitchRow(
                    label = "异常检测",
                    secondLine = "后台 / 深夜 / 高频调用检测与提醒",
                    checked = captureAbnormal,
                    onCheckedChange = {
                        captureAbnormal = it
                        monitor.captureAbnormal = it
                    }
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        // 通知统计（阶段二）：仅日期/包名/次数；未授权显示「未授权」并给出授权入口
        val context = LocalContext.current
        var notifiedAuthorized by remember { mutableStateOf(NotificationAccess.isAuthorized(context)) }
        var notifiedCount by remember { mutableStateOf(0L) }
        var listenerConnected by remember { mutableStateOf(NotificationAccess.serviceConnected) }
        val lifecycle = LocalLifecycleOwner.current
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME) {
                    notifiedAuthorized = NotificationAccess.isAuthorized(context)
                    listenerConnected = NotificationAccess.serviceConnected
                }
            }
            lifecycle.lifecycle.addObserver(observer)
            onDispose { lifecycle.lifecycle.removeObserver(observer) }
        }
        // 前台每 2 秒静默刷新今日通知数（只更新文字，不重置页面）；进入与返回时也立即查一次。
        LaunchedEffect(notifiedAuthorized, refreshKey) {
            listenerConnected = NotificationAccess.serviceConnected
            if (notifiedAuthorized) {
                val today = java.time.LocalDate.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                val rows = runCatching {
                    repo.notificationCountsBetween(today, today, java.time.Instant.now())
                }.getOrNull()
                if (rows != null) notifiedCount = rows.sumOf { it.count.toLong() }
            } else {
                notifiedCount = 0L
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable { NotificationAccess.openSettings(context) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("通知统计", fontSize = 14.sp, color = TextMain)
                    Text(
                        when {
                            !notifiedAuthorized -> "未授权 · 点击授权"
                            !listenerConnected && notifiedCount == 0L -> "已授权 · 监听未连接 · 今日 $notifiedCount 条"
                            else -> "已授权 · 今日 $notifiedCount 条"
                        },
                        style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text("授权设置 ＞", fontSize = 12.sp, color = TextFaint)
            }
        }
        GroupFooter("通知统计依赖系统通知使用权，需要允许用量管家在后台运行；应用被强行停止或被系统限制后台期间，通知不会计入。")
        GroupFooter("修改采集开关后需重启监控（停止再开始）才生效。")
        Spacer(Modifier.height(16.dp))
    }
}
// ---------- 设置子页：提醒设置 ----------
@Composable
fun NotificationsScreen(monitor: MonitorManager, onBack: () -> Unit) {
    var dndStart by rememberSaveable { mutableStateOf(monitor.dndStart) }
    var dndEnd by rememberSaveable { mutableStateOf(monitor.dndEnd) }
    var persistent by remember { mutableStateOf(monitor.notifyPersistent) }
    var threshold by remember { mutableStateOf(monitor.notifyThreshold) }
    var dailyLimit by remember { mutableStateOf(monitor.notifyDailyLimit) }
    val context = LocalContext.current
    val running by monitor.state.collectAsState()
    // 系统没给通知权限时，开关点了也不会出现条目，必须当面说明并提供跳转
    val notifGranted = remember {
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }
            .getOrDefault(true)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("MoreScreens.NotificationsScreen.1")).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("提醒设置", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Card(Modifier.fillMaxWidth()) {
            Column {
                SwitchRow(
                    label = "常驻监控通知",
                    secondLine = when {
                        !notifGranted -> "系统未授予通知权限，开关不会生效"
                        persistent && running.running -> "通知栏与锁屏常驻显示监控和待机监测状态"
                        persistent -> "监控与待机都未运行时显示「监控未运行」"
                        else -> "监控与待机监测照常运行，只是不在通知栏显示"
                    },
                    checked = persistent,
                    onCheckedChange = {
                        persistent = it
                        monitor.notifyPersistent = it
                    }
                )
                if (!notifGranted) {
                    Text(
                        "去系统通知设置开启本应用通知 →",
                        fontSize = 12.sp, color = Primary, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 16.dp, top = 6.dp, bottom = 8.dp)
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                        ).apply {
                                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                    )
                }
                InsetDivider()
                Text("风险提醒阈值", fontSize = 14.sp, color = TextMain,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                Text("仅当应用风险分达到所选档位才弹异常提醒", fontSize = 12.sp, color = TextFaint,
                    modifier = Modifier.padding(start = 16.dp, top = 2.dp))
                Spacer(Modifier.height(10.dp))
                val thresholdOptions = listOf(0 to "全部", 50 to "≥50", 70 to "≥70", 90 to "≥90")
                AppSegmentedControl(
                    labels = thresholdOptions.map { it.second },
                    selectedIndex = thresholdOptions.indexOfFirst { it.first == threshold }.coerceAtLeast(0),
                    onSelect = { i ->
                        threshold = thresholdOptions[i].first
                        monitor.notifyThreshold = threshold
                    }
                )
                InsetDivider()
                Text("每应用每日提醒上限", fontSize = 14.sp, color = TextMain,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                Text("同一应用当天最多弹 N 次异常提醒，跨天自动重置", fontSize = 12.sp, color = TextFaint,
                    modifier = Modifier.padding(start = 16.dp, top = 2.dp))
                Spacer(Modifier.height(10.dp))
                val limitOptions = listOf(3 to "3 条", 10 to "10 条", 30 to "30 条", 0 to "不限")
                AppSegmentedControl(
                    labels = limitOptions.map { it.second },
                    selectedIndex = limitOptions.indexOfFirst { it.first == dailyLimit }.coerceAtLeast(0),
                    onSelect = { i ->
                        dailyLimit = limitOptions[i].first
                        monitor.notifyDailyLimit = dailyLimit
                    }
                )
                InsetDivider()
                Text("免打扰时段", fontSize = 14.sp, color = TextMain,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                Text("该时段内不弹异常提醒（常驻通知仍显示）", fontSize = 12.sp, color = TextFaint,
                    modifier = Modifier.padding(start = 16.dp, top = 2.dp))
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(colors = appTextFieldColors(),
                        value = dndStart, onValueChange = {
                            dndStart = it
                            if (it.matches(Regex("\\d{1,2}:\\d{2}"))) monitor.dndStart = it
                        },
                        label = { Text("开始", fontSize = 14.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        placeholder = { Text("23:00", style = tnum(TextStyle(fontSize = 14.sp))) }
                    )
                    OutlinedTextField(colors = appTextFieldColors(),
                        value = dndEnd, onValueChange = {
                            dndEnd = it
                            if (it.matches(Regex("\\d{1,2}:\\d{2}"))) monitor.dndEnd = it
                        },
                        label = { Text("结束", fontSize = 14.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        placeholder = { Text("07:00", style = tnum(TextStyle(fontSize = 14.sp))) }
                    )
                }
            }
        }
        GroupFooter("阈值与免打扰只对异常提醒生效；监控常驻通知与采集不受影响。异常提醒和常驻监控通知依赖用量管家在后台运行，被系统清理或强行停止后不会提醒或显示，重新打开应用并恢复监控后生效。")
        Spacer(Modifier.height(16.dp))
    }
}
// ---------- 设置子页：数据管理 ----------
@Composable
fun DataScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
    monitor: MonitorManager? = null,
    onOpenStorage: () -> Unit = {},
    onOpenTimeline: () -> Unit = {},
    onOpenReport: () -> Unit = {},
) {
    val advanced = rememberAdvancedMode(monitor)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var busy by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var keepDays by remember {
        mutableStateOf(if (prefs.contains("data_retention")) prefs.getInt("data_retention", 90) else 90)
    }
    var hintDismissed by remember { mutableStateOf(prefs.getBoolean("retention_tip_dismissed", false)) }
    var storage by remember { mutableStateOf<com.usageguard.data.repo.StorageBreakdown?>(null) }
    var storageTick by remember { mutableStateOf(0) }
    var compressing by remember { mutableStateOf(false) }
    LaunchedEffect(storageTick) {
        storage = runCatching { repo.storageBreakdown() }.getOrNull()
    }
    var backupsTick by remember { mutableStateOf(0) }
    val backups by produceState<List<BackupRow>>(emptyList(), backupsTick) { value = repo.backups() }
    var confirmRestore by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("MoreScreens.DataScreen.1")).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("数据管理", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "所有记录只存在本机，可随时导出或清理。",
            fontSize = 13.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )
        // v2.3.0：老用户保留原保留期设置，仅在页面顶部显示一次可关闭提示
        if (keepDays != 90 && !hintDismissed) {
            Card(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("建议将数据保留设为 3 个月（90 天）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    Spacer(Modifier.height(4.dp))
                    Text("当前保留设置为${if (keepDays == 0) "全部" else "${keepDays} 天"}。90 天既能保留近期对比，又能避免本地记录长期堆积占用空间；原有设置不会自动修改。", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = {
                            hintDismissed = true
                            prefs.edit().putBoolean("retention_tip_dismissed", true).apply()
                        }) { Text("不再提示", fontSize = 12.sp, color = TextFaint) }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = {
                            keepDays = 90
                            prefs.edit().putInt("data_retention", 90).apply()
                            hintDismissed = true
                            prefs.edit().putBoolean("retention_tip_dismissed", true).apply()
                            val real = repo as? RealUsageRepository ?: return@TextButton
                            scope.launch {
                                val cutoff = System.currentTimeMillis() - 90 * 86_400_000L
                                val date = java.time.Instant.ofEpochMilli(cutoff)
                                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                                real.pruneOlderThan(cutoff, date)
                                storageTick++
                                Toast.makeText(context, "已改为保留 90 天并清理更早记录", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("改为 90 天", fontSize = 12.sp, color = Primary) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("备份与导出", fontSize = 15.sp, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                SettingsSectionRow(
                    label = "导出权限记录",
                    secondLine = "全部权限访问记录为 CSV（下载目录）",
                    onClick = {
                        val real = repo as? RealUsageRepository ?: return@SettingsSectionRow
                        busy = true
                        scope.launch {
                            val r = real.exportCsv(ExportKind.PERMISSIONS)
                            busy = false
                            Toast.makeText(context, r?.let { "已导出到 $it" } ?: "导出失败，请重试", Toast.LENGTH_SHORT).show()
                        }
                    },
                    trailing = { if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                )
                InsetDivider()
                SettingsSectionRow(
                    label = "导出网络记录",
                    secondLine = "全部网络连接记录为 CSV（下载目录）",
                    onClick = {
                        val real = repo as? RealUsageRepository ?: return@SettingsSectionRow
                        busy = true
                        scope.launch {
                            val r = real.exportCsv(ExportKind.NETWORK)
                            busy = false
                            Toast.makeText(context, r?.let { "已导出到 $it" } ?: "导出失败，请重试", Toast.LENGTH_SHORT).show()
                        }
                    },
                    trailing = { if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                )
                InsetDivider()
                SettingsSectionRow(
                    label = "分享周报",
                    secondLine = "生成隐私周报文本并分享",
                    onClick = {
                        scope.launch {
                            val real = repo as? RealUsageRepository
                            if (real == null) {
                                Toast.makeText(context, "当前为演示数据，无法生成周报", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val w = real.weeklyReport()
                            val text = buildString {
                                appendLine("用量管家隐私周报")
                                appendLine("周期：${fmtDateTime(w.from)} ~ ${fmtDateTime(w.to)}")
                                appendLine("权限访问 ${w.eventCount} 次（后台 ${w.backgroundCount} 次）")
                                appendLine("异常事件 ${w.abnormalCount} 次，高风险应用 ${w.riskApps} 个")
                                appendLine("平均风险分 ${w.avgRisk}")
                                if (w.topApps.isNotEmpty()) {
                                    appendLine("主要访问来源：")
                                    w.topApps.forEach { appendLine("  · ${it.label} ${it.usageMs} 次") }
                                }
                            }
                            shareText(context, "用量管家隐私周报", text)
                        }
                    }
                )
                InsetDivider()
                SettingsSectionRow(
                    label = "安装 / 卸载 / 更新时间线",
                    secondLine = "查看应用安装、卸载与版本更新历史",
                    onClick = onOpenTimeline,
                )
                InsetDivider()
                SettingsSectionRow(
                    label = "使用总结与报告",
                    secondLine = "每日 / 每周总结、定时提醒时间设置",
                    onClick = onOpenReport,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth()) {
            Column {
                Text("应用备份", fontSize = 15.sp, color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                if (backups.isEmpty()) {
                    EmptyState(text = "还没有备份。在应用详情的「应用管理」中可备份 APK 到此。")
                } else {
                    backups.forEach { b ->
                        Column {
                            ListRow(
                                pkg = b.pkg, label = b.label,
                                secondLine = "${fmtDateTime(b.backedUpAt)} · ${fmtBytes(b.totalBytes)} · ${b.apkCount} 个文件",
                                onClick = null
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(
                                    onClick = { if (advanced) confirmRestore = b.pkg to b.label },
                                    enabled = advanced,
                                ) {
                                    Text(
                                        if (advanced) "恢复" else "需开启高级采集",
                                        fontSize = 13.sp,
                                        color = if (advanced) Primary else TextFaint
                                    )
                                }
                                TextButton(onClick = { confirmDelete = b.pkg to b.label }) { Text("删除", fontSize = 13.sp, color = TextSub) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("数据保留", fontSize = 15.sp, color = TextSub)
                Spacer(Modifier.height(6.dp))
                Text("自动清理超出时长的旧记录（应用打开时执行）", fontSize = 12.sp, color = TextFaint)
                Spacer(Modifier.height(10.dp))
                val retentionOptions = listOf(30 to "1个月", 90 to "3个月", 180 to "6个月", 365 to "12个月", 0 to "全部")
                AppSegmentedControl(
                    labels = retentionOptions.map { it.second },
                    selectedIndex = retentionOptions.indexOfFirst { it.first == keepDays }.coerceAtLeast(0),
                    onSelect = { i ->
                        keepDays = retentionOptions[i].first
                        prefs.edit().putInt("data_retention", keepDays).apply()
                        val real = repo as? RealUsageRepository ?: return@AppSegmentedControl
                        scope.launch {
                            if (keepDays > 0) {
                                val cutoff = System.currentTimeMillis() - keepDays * 86_400_000L
                                val date = java.time.Instant.ofEpochMilli(cutoff)
                                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                                    .toString()
                                real.pruneOlderThan(cutoff, date)
                            }
                            Toast.makeText(context, if (keepDays > 0) "已清理更早的记录" else "已保留全部记录", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // v2.4.0：数据管理页只保留「存储占用 >」入口，进入自有存储占用页查看明细与清理
        Card(Modifier.fillMaxWidth()) {
            Column {
                SettingsSectionRow(
                    label = "存储占用",
                    secondLine = "查看本应用存储明细与清理",
                    onClick = onOpenStorage
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(Modifier.fillMaxWidth()) {
            Column {
                SettingsSectionRow(
                    label = "清空全部记录",
                    secondLine = "删除所有权限 / 网络 / 异常 / 用量数据",
                    onClick = { showClear = true }
                )
            }
        }
        GroupFooter("清空不可恢复，请先导出备份。")
        Spacer(Modifier.height(24.dp))
    }
    if (showClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text("清空全部记录？") },
            text = { Text("将删除本机全部权限访问、网络连接、异常与用量数据，此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showClear = false
                    val real = repo as? RealUsageRepository ?: return@TextButton
                    scope.launch {
                        real.clearAllRecords()
                        Toast.makeText(context, "已清空全部记录", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("清空", color = com.usageguard.ui.theme.riskColor(RiskLevel.DANGEROUS)) }
            },
            dismissButton = {
                TextButton(onClick = { showClear = false }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
    confirmRestore?.let { (pkg, label) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("恢复应用？") },
            text = { Text("将重新安装「${com.usageguard.ui.common.AppLabel.readable(label, pkg)}」的备份 APK（需监控运行中，会替换当前版本）。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    scope.launch {
                        val ok = repo.restoreBackup(pkg)
                        Toast.makeText(context, if (ok) "已发起恢复安装" else "恢复失败（请检查监控通道）", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("恢复", color = Primary) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = null }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
    confirmDelete?.let { (pkg, label) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除备份？") },
            text = { Text("将删除「${com.usageguard.ui.common.AppLabel.readable(label, pkg)}」的本地备份文件，此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        val ok = repo.deleteBackup(pkg)
                        backupsTick++
                        Toast.makeText(context, if (ok) "已删除备份" else "删除失败", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("删除", color = com.usageguard.ui.theme.riskColor(RiskLevel.DANGEROUS)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
}
// ---------- 设置子页：隐私周报 ----------
@Composable
fun WeeklyReportScreen(repo: UsageRepository, onBack: () -> Unit) {
    val weekly by produceState<WeeklyReport?>(null) { value = repo.weeklyReport() }
    val night by produceState<NightReport?>(null) { value = repo.nightReport() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("MoreScreens.WeeklyReportScreen.1")).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("隐私周报", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        val w = weekly
        if (w == null) {
            LoadingState(text = "正在生成…")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("上周（${fmtDateTime(w.from)} ~ ${fmtDateTime(w.to)}）", style = tnum(TextStyle(fontSize = 13.sp, color = TextFaint)))
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatBox("事件", "${w.eventCount}")
                        StatBox("后台访问", "${w.backgroundCount}")
                        StatBox("异常", "${w.abnormalCount}")
                        StatBox("风险应用", "${w.riskApps}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("平均风险分 ${w.avgRisk}", style = tnum(TextStyle(fontSize = 13.sp, color = TextSub)))
                    Spacer(Modifier.height(6.dp))
                    Text("权限访问 TOP5", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                    w.topApps.forEach { row ->
                        ListRow(
                            pkg = row.pkg, label = row.label,
                            secondLine = "${row.usageMs} 次访问",
                            onClick = null
                        )
                    }
                    if (w.topAbnormal.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("异常 TOP", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        w.topAbnormal.forEach { row ->
                            ListRow(
                                pkg = row.pkg, label = row.label,
                                secondLine = "${row.usageMs} 次异常",
                                onClick = null
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        val n = night
        if (n != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("深夜活动（23:00 ~ 06:00）", style = tnum(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)))
                    Spacer(Modifier.height(6.dp))
                    Text("昨晚共 ${n.eventCount} 次后台访问", style = tnum(TextStyle(fontSize = 14.sp, color = TextMain)))
                    n.topApps.forEach { row ->
                        ListRow(
                            pkg = row.pkg, label = row.label,
                            secondLine = "${row.usageMs} 次访问",
                            onClick = null
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable
private fun StatBox(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = tnum(TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Primary)))
        Text(label, fontSize = 11.sp, color = TextFaint)
    }
}
// ---------- 详情页辅助 ----------
@Composable
private fun ProfileLine(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(key, fontSize = 13.sp, color = TextSub, modifier = Modifier.width(96.dp))
        Text(value, fontSize = 13.sp, color = TextMain)
    }
}
private fun fmtBytes(b: Long): String = when {
    b >= 1024L * 1024 * 1024 -> String.format("%.1f GB", b / 1024f / 1024 / 1024)
    b >= 1024L * 1024 -> String.format("%.1f MB", b / 1024f / 1024)
    b >= 1024L -> "${b / 1024} KB"
    else -> "$b B"
}
private fun shareText(context: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
// ---------- 设置子页：隐私风险扫描（v2.4.0，基础/高级两档都可用） ----------
private data class PrivacyScanRow(
    val pkg: String,
    val label: String,
    val perms: List<String>,
    val level: String,
    val score: Int,
    val bgCalls: Int,
)
@Composable
fun PrivacyRiskScanScreen(repo: UsageRepository, monitor: MonitorManager?, onBack: () -> Unit) {
    val context = LocalContext.current
    val advanced = rememberAdvancedMode(monitor)
    var tick by remember { mutableStateOf(0) }
    val rows by produceState<List<PrivacyScanRow>?>(null, tick, advanced) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val apps = repo.allApps(Range.WEEK, Instant.now())
                val pm = context.packageManager
                apps.mapNotNull { app ->
                    val declared = runCatching {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(app.pkg, PackageManager.GET_PERMISSIONS).requestedPermissions?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    val sensitive = declared.filter { p ->
                        val info = runCatching { pm.getPermissionInfo(p, 0) }.getOrNull()
                        info != null && (info.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) != 0
                    }
                    if (sensitive.isEmpty()) return@mapNotNull null
                    val labels = sensitive.map { p ->
                        runCatching { pm.getPermissionInfo(p, 0).loadLabel(pm).toString() }.getOrDefault(p.substringAfterLast('.'))
                    }.distinct()
                    val level = when {
                        sensitive.size >= 5 -> "高"
                        sensitive.size >= 3 -> "中"
                        else -> "低"
                    }
                    PrivacyScanRow(app.pkg, app.label, labels, level, app.score, app.bgCalls)
                }.sortedWith(compareByDescending<PrivacyScanRow> { it.perms.size }.thenByDescending { it.score })
            }.getOrDefault(emptyList())
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("隐私风险扫描", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        val list = rows
        LazyColumn(
            state = rememberPersistentLazyListState("MoreScreens.PrivacyRiskScanScreen.1", ready = list != null),
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        ) {
            item {
                Text(
                    if (advanced) "按已声明敏感权限列出风险等级与说明，并补充近 7 天调用次数和风险分。"
                    else "基础模式：按应用已声明的敏感权限清单给出风险等级与说明（未采集权限调用次数）。",
                    fontSize = 12.sp, color = TextFaint,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp), lineHeight = 17.sp,
                )
            }
            if (list == null) {
                item { LoadingState("正在扫描已声明权限…") }
            } else if (list.isEmpty()) {
                item { EmptyState("未发现声明敏感权限的应用：可切换分类或稍后重新扫描。") }
            } else {
                items(list, key = { it.pkg }) { r ->
                    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                            AppIcon(r.pkg, r.label, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("风险${r.level}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = when (r.level) { "高" -> riskColor(RiskLevel.HIGH); "中" -> riskColor(RiskLevel.CAUTION); else -> TextSub })
                                }
                                Spacer(Modifier.height(3.dp))
                                Text("敏感权限 ${r.perms.size} 项：${r.perms.take(4).joinToString("、")}${if (r.perms.size > 4) " 等" else ""}", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                                if (advanced) {
                                    Spacer(Modifier.height(3.dp))
                                    Text("近 7 天后台调用 ${r.bgCalls} 次 · 风险分 ${r.score}", fontSize = 11.sp, color = TextFaint)
                                } else {
                                    Spacer(Modifier.height(3.dp))
                                    Text("调用次数与风险分需开启高级采集后显示", fontSize = 11.sp, color = TextFaint)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
