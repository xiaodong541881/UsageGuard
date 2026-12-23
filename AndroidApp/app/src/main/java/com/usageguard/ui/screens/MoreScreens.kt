package com.usageguard.ui.screens

import android.Manifest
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.ybblab.jiumi.adb.AirModePairingManager
import kotlinx.coroutines.launch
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
            Text("风险分怎么算", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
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
                    Text("加分项", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    RuleLine("后台调用敏感权限", "定位/相机/麦克风 每次 +15 分", "通讯录/短信 每次 +12 分", "其他敏感权限 每次 +8 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("深夜调用（0:00 - 5:00）", "敏感权限 每次 +10 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("高频调用", "同一权限 5 分钟内连续 3 次以上", "超出部分每次 +8 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("长期后台运行", "总后台占比 > 70% 且超过 30 分钟", "+10 分")
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    RuleLine("申请非常用权限", "短信 / 通话记录 / 身体传感器 / 管理所有文件", "每类 +5 分")
                }
            }
            Spacer(Modifier.height(14.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("说明", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextSub)
                    Spacer(Modifier.height(8.dp))
                    Text("· 系统应用不计入风险分", fontSize = 14.sp, color = TextMain)
                    Text("· 前台常规使用与常见权限（定位/相机/存储等前台使用）不加分", fontSize = 14.sp, color = TextMain)
                    Text("· 分数越高代表该应用的敏感行为越可疑，≥ 60 分计入\"风险应用\"", fontSize = 14.sp, color = TextMain)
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

// ---------- 首次引导（揪咪式流程：先选监控方式，再按该方式逐步完成；UI 保持我方风格） ----------

@Composable
fun OnboardScreen(repo: UsageRepository, monitor: MonitorManager, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mon by monitor.state.collectAsState()
    val trust by monitor.pairingTrust.collectAsState()
    val pairingState by monitor.pairingState.collectAsState()
    val failure by monitor.pairingFailure.collectAsState()
    val rootState by monitor.root.state.collectAsState()
    val rootChecking = rootState == com.ybblab.jiumi.access.RootShell.State.CHECKING

    var usageOk by remember { mutableStateOf(UsageStatsCollector(context).hasUsageAccess()) }
    var developerEnabled by remember { mutableStateOf(isDeveloperOptionsEnabled(context)) }
    var developerConfirmed by rememberSaveable { mutableStateOf(false) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var manualCode by rememberSaveable { mutableStateOf("") }
    var showManual by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(-1) }

    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                // 从系统页面（使用情况访问/开发者选项/Shizuku 授权）返回后重新读取状态
                usageOk = UsageStatsCollector(context).hasUsageAccess()
                developerEnabled = isDeveloperOptionsEnabled(context)
                monitor.refreshChecks()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { askedNotifications = true }
    val notificationsGranted =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    val trusted = trust == AirModePairingManager.PairingTrustState.PAIRED
    val connecting = pairingState == AirModePairingManager.PairingState.CONNECTING
    val connectionFailed = trusted && failure != null
    val inFlow = pairingState in setOf(
        AirModePairingManager.PairingState.DISCOVERING,
        AirModePairingManager.PairingState.AWAITING_CODE,
        AirModePairingManager.PairingState.PAIRING,
        AirModePairingManager.PairingState.CONNECTING,
    )

    // 步骤定义：所有方式都先要「使用情况访问」（应用时长统计依赖），再按方式补各自步骤
    data class Step(
        val title: String,
        val desc: String,
        val action: String,
        val done: Boolean,
        val run: () -> Unit,
    )

    val steps = buildList {
        add(Step(
            "使用情况访问", "授权本应用读取使用时长统计（与监控方式无关）",
            if (usageOk) "已授权" else "去授权", usageOk
        ) {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        })
        when (mon.method) {
            MonitorManager.Method.ROOT -> add(Step(
                "Root 授权", "手机已 Root（SukiSU/KernelSU）时使用：弹窗授权后以 shell 身份读取权限调用",
                if (rootChecking) "正在请求授权…" else if (mon.rootReady) "已就绪" else "授权 Root", mon.rootReady
            ) {
                monitor.requestRootAuthorization()
            })
            MonitorManager.Method.WIRELESS -> {
                add(Step(
                    "通知权限", "配对时系统「无线调试」弹窗会盖住应用，靠通知直接输入 6 位配对码",
                    when {
                        notificationsGranted -> "已开启"
                        askedNotifications -> "去应用设置开启"
                        else -> "开启通知"
                    }, notificationsGranted || trusted
                ) {
                    if (!askedNotifications) {
                        askedNotifications = true
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openAppSettings(context)
                    }
                })
                add(Step(
                    "开发者选项", "无线调试开关在系统「开发者选项」里，需要先开启开发者选项",
                    "打开设置", developerEnabled || developerConfirmed || trusted
                ) {
                    if (!developerEnabled && !developerConfirmed) openAboutPhone(context)
                    else openWirelessDebugging(context)
                })
                add(Step(
                    "配对", if (trusted) "已配对：可以直接开始监控了" else
                        "在系统「无线调试」配对弹窗出现后，在通知里输入 6 位配对码",
                    when {
                        connecting -> "正在连接…"
                        connectionFailed -> "重试连接"
                        inFlow -> "打开无线调试"
                        else -> "开始配对"
                    }, trusted && !connecting && !connectionFailed
                ) {
                    when {
                        connectionFailed -> monitor.retryWirelessConnection()
                        inFlow -> openWirelessDebugging(context)
                        else -> {
                            monitor.startPairing(AirModePairingManager.PairingInput.NOTIFICATION)
                            monitor.preparePairingSettings()
                            openWirelessDebugging(context)
                        }
                    }
                })
            }
            MonitorManager.Method.SHIZUKU -> {
                add(Step(
                    "打开 Shizuku", "Shizuku 让应用以 shell 身份运行，免 Root；需要先安装并启动 Shizuku",
                    if (!mon.shizukuReady) "打开 Shizuku" else "已就绪", mon.shizukuReady
                ) {
                    scope.launch {
                        monitor.shizuku.refresh()
                        val s = monitor.shizuku.state.value
                        if (!s.installed && !s.running) monitor.shizuku.openDownload() else monitor.shizuku.openManager()
                    }
                })
                add(Step(
                    "授权 Shizuku", "允许用量管家使用 Shizuku（弹窗里点允许）",
                    if (!mon.shizukuReady) "授权 Shizuku" else "已授权", mon.shizukuReady
                ) {
                    scope.launch {
                        monitor.shizuku.refresh()
                        monitor.shizuku.requestAuthorization()
                        monitor.refreshChecks()
                    }
                })
            }
            MonitorManager.Method.NETWORK -> Unit
        }
    }
    val current = steps.indexOfFirst { !it.done }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(42.dp))
            Text("用量管家", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Text("数据只存本地 · 不上传（网络权限仅用于无线调试配对）", fontSize = 13.sp, color = TextSub)
            Spacer(Modifier.height(22.dp))
            Text("选择监控方式", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Text("各方式都能读取权限调用记录；推荐无线调试，无需 Root", fontSize = 12.sp, color = TextSub)
            Spacer(Modifier.height(10.dp))

            MonitorManager.Method.entries.filter { it != MonitorManager.Method.NETWORK }.forEach { m ->
                val label = when (m) {
                    MonitorManager.Method.ROOT -> "Root 通道"
                    MonitorManager.Method.WIRELESS -> "无线调试"
                    else -> "Shizuku"
                }
                val hint = when (m) {
                    MonitorManager.Method.ROOT -> "需要已 Root 的手机（SukiSU / KernelSU）"
                    MonitorManager.Method.WIRELESS -> "系统「无线调试」配对一次，之后免 Root"
                    else -> "安装并授权 Shizuku，免 Root"
                }
                val selected = mon.method == m
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) Primary.copy(alpha = 0.08f) else CardColor)
                        .border(1.dp, if (selected) Primary else Line, RoundedCornerShape(16.dp))
                        .clickable { monitor.setMethod(m) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (selected) Primary else Line),
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(Color.White))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            label, fontSize = 15.sp,
                            color = if (selected) TextMain else TextSub,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                        Text(hint, fontSize = 12.sp, color = TextFaint)
                    }
                    if (m == MonitorManager.Method.WIRELESS) {
                        Text(
                            "推荐", fontSize = 11.sp, color = Primary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Primary.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(8.dp))
            Text(
                if (current < 0) "全部完成，点击下方「开始使用」"
                else "已完成 ${steps.count { it.done }}/${steps.size} 步 · 下一步：${steps[current].action}",
                fontSize = 12.sp, color = TextSub
            )
            Spacer(Modifier.height(8.dp))

            steps.forEachIndexed { i, s ->
                val status = when {
                    s.done -> 2
                    i == current -> 1
                    else -> 0
                }
                val isDevStep = mon.method == MonitorManager.Method.WIRELESS && i == 2
                val isPairStep = mon.method == MonitorManager.Method.WIRELESS && i == 3
                val isRootStep = mon.method == MonitorManager.Method.ROOT && i == 1
                FirstRunStep(
                    index = i, title = s.title, desc = s.desc, status = status,
                    expanded = expanded == i,
                    onToggle = { expanded = if (expanded == i) -1 else i }
                ) {
                    if (isRootStep) {
                        // 复测问题二-1：点「授权 Root」必须看到反馈——请求中提示 + 失败后真实原因与重试/跳转
                        if (rootChecking) {
                            Text("正在请求授权…请留意系统弹出的 Root 授权窗口", fontSize = 12.sp, color = TextSub)
                        } else if (!mon.rootReady) {
                            mon.problem?.let { p ->
                                Text(p, fontSize = 12.sp, color = PrimaryDark)
                                Spacer(Modifier.height(2.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = { openRootManager(context) }) {
                                        Text("打开 Root 管理器", fontSize = 13.sp, color = Primary)
                                    }
                                    TextButton(onClick = { monitor.requestRootAuthorization() }) {
                                        Text("重试", fontSize = 13.sp, color = Primary)
                                    }
                                }
                            }
                        }
                    }
                    if (isDevStep && !developerEnabled && !developerConfirmed && !trusted) {
                        TextButton(onClick = { developerConfirmed = true }) {
                            Text("我已打开开发者选项", fontSize = 13.sp, color = Primary)
                        }
                    }
                    if (isPairStep) {
                        if (inFlow) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("配对进行中：请留意系统弹窗，在通知里输入配对码", fontSize = 12.sp, color = TextSub, modifier = Modifier.weight(1f))
                                TextButton(onClick = { monitor.cancelPairing() }) {
                                    Text("取消", fontSize = 13.sp, color = PrimaryDark)
                                }
                            }
                        }
                        failure?.let { f ->
                            Text("配对失败：${f.name}", fontSize = 12.sp, color = PrimaryDark)
                            Row {
                                TextButton(onClick = { copyPairingDiagnostics(context, monitor) }) {
                                    Text("复制诊断信息", fontSize = 13.sp, color = Primary)
                                }
                                if (connectionFailed) {
                                    TextButton(onClick = { openWirelessDebugging(context) }) {
                                        Text("打开无线调试", fontSize = 13.sp, color = Primary)
                                    }
                                }
                            }
                        }
                        if (!trusted) {
                            TextButton(onClick = { showManual = !showManual }) {
                                Text("手动输入配对码", fontSize = 13.sp, color = TextSub)
                            }
                            if (showManual) {
                                OutlinedTextField(
                                    value = manualCode,
                                    onValueChange = { if (it.length <= 6) manualCode = it },
                                    singleLine = true,
                                    placeholder = { Text("6 位配对码", fontSize = 14.sp) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = {
                                            val ok = monitor.pairing.startRequiredPairing(
                                                AirModePairingManager.PairingInput.APP
                                            )
                                            if (ok && manualCode.length == 6) {
                                                monitor.pairing.submitInAppPairingCode(manualCode)
                                            }
                                        },
                                        enabled = manualCode.length == 6
                                    ) { Text("配对", fontSize = 14.sp) }
                                    TextButton(onClick = { monitor.cancelPairing() }) {
                                        Text("取消配对", fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(14.dp))
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(Bg)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            if (current < 0) {
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("开始使用", fontSize = 16.sp) }
            } else {
                Button(
                    onClick = { steps[current].run() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    enabled = !mon.starting && !connecting
                ) { Text(steps[current].action, fontSize = 16.sp) }
            }
        }
    }
}

/** 第一步到第 N 步：圆点 + 标题 + 描述；完成打勾，当前步高亮，点击展开详情。 */
@Composable
private fun FirstRunStep(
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

private fun isDeveloperOptionsEnabled(context: Context): Boolean = try {
    Settings.Global.getInt(context.contentResolver, "development_settings_enabled", 0) == 1
} catch (_: Exception) {
    false
}

/** 打开开发者选项，并尝试把「无线调试」开关高亮（MIUI 可能忽略高亮参数，至少能到达该页）。 */
private fun openWirelessDebugging(context: Context) {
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

private fun openAboutPhone(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }
}

private fun openAppSettings(context: Context) {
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
        context.startActivity(
            pm.getLaunchIntentForPackage(target)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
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

private fun copyPairingDiagnostics(context: Context, monitor: MonitorManager) {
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
                Text("${state.size} 个应用授予了敏感权限", style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)))
            }
        }
        if (state.isEmpty()) {
            LoadingState(text = "正在读取应用权限…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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

    val now = remember { java.time.Instant.now() }
    val records by produceState<List<PermissionRecordRow>>(emptyList(), repo) {
        value = withContext(Dispatchers.IO) { repo.permissionRecords(Range.TODAY, now) }
    }
    val grants by produceState<List<PermGrantRow>>(emptyList(), repo) {
        value = withContext(Dispatchers.IO) { repo.permissionGrants() }
    }
    var overview by remember(monitor) { mutableStateOf<Map<String, List<String>>?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var expandedAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }

    suspend fun reload() {
        overview = withContext(Dispatchers.IO) { monitor?.appOpsOverview() }
    }

    LaunchedEffect(monitor) { reload() }

    val catStats = remember(records) {
        categoryOpsShort.keys.associateWith { cat ->
            val rows = records.filter { behaviorCategory(it.op) == cat }
            rows.size to rows.map { it.pkg }.distinct()
        }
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (overview != null) Primary else TextFaint)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (overview != null) "监控运行中 · 权限状态可管理"
                        else "监控未运行 · 请先开启监控",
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
                                EmptyState(text = "该类暂无应用")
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
    val all by produceState<List<AppRow>>(emptyList()) {
        value = repo.allApps(Range.TODAY, Instant.now())
    }
    val filtered = remember(all, query) {
        val sorted = all.sortedBy { AppLabel.readable(it.label, it.pkg) }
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
            "共 ${filtered.size} 个应用 · 已加入白名单 ${exclusions.size} 个",
            fontSize = 12.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(10.dp))
        if (filtered.isEmpty()) {
            EmptyState(text = "暂无匹配应用")
        } else {
            Card(Modifier.fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(filtered, key = { it.pkg }) { app ->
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
                            Switch(
                                checked = app.pkg in exclusions,
                                onCheckedChange = { on ->
                                    val next = if (on) exclusions + app.pkg else exclusions - app.pkg
                                    monitor.setExclusions(next)
                                    exclusions = next
                                }
                            )
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp), thickness = 0.5.dp, color = Line)
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- 设置子页：采集开关 ----------

@Composable
fun CaptureScreen(monitor: MonitorManager, onBack: () -> Unit) {
    var captureAccess by remember { mutableStateOf(monitor.captureAccess) }
    var captureNet by remember { mutableStateOf(monitor.captureNet) }
    var captureAbnormal by remember { mutableStateOf(monitor.captureAbnormal) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("采集开关", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "按需开关各采集通道。关闭后不再记录新数据，历史数据保留。",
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
                    secondLine = "应用发起的网络连接（每 5 秒采样）",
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
        val lifecycle = LocalLifecycleOwner.current
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME) {
                    notifiedAuthorized = NotificationAccess.isAuthorized(context)
                }
            }
            lifecycle.lifecycle.addObserver(observer)
            onDispose { lifecycle.lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(Unit) {
            val db = AppGraph.database
            if (db != null) {
                val today = java.time.LocalDate.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                notifiedCount = db.usageDao().notificationTotalBetween(today, today)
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
                        if (notifiedAuthorized) "已授权 · 今日 $notifiedCount 条"
                        else "未授权 · 点击授权",
                        style = tnum(TextStyle(fontSize = 12.sp, color = TextFaint)),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text("授权设置 ＞", fontSize = 12.sp, color = TextFaint)
            }
        }
        GroupFooter("修改后需重启监控（停止再开始）才生效。")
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("提醒设置", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Card(Modifier.fillMaxWidth()) {
            Column {
                SwitchRow(
                    label = "常驻监控通知",
                    secondLine = "通知栏常驻显示监控状态",
                    checked = persistent,
                    onCheckedChange = {
                        persistent = it
                        monitor.notifyPersistent = it
                    }
                )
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
                    OutlinedTextField(
                        value = dndStart, onValueChange = {
                            dndStart = it
                            if (it.matches(Regex("\\d{1,2}:\\d{2}"))) monitor.dndStart = it
                        },
                        label = { Text("开始", fontSize = 14.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        placeholder = { Text("23:00", style = tnum(TextStyle(fontSize = 14.sp))) }
                    )
                    OutlinedTextField(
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
        GroupFooter("阈值与免打扰对异常提醒生效；监控常驻通知与采集不受影响。")
        Spacer(Modifier.height(16.dp))
    }
}

// ---------- 设置子页：数据管理 ----------

@Composable
fun DataScreen(repo: UsageRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE) }
    var busy by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var keepDays by remember {
        mutableStateOf(prefs.getInt("data_retention", 0))
    }
    var backupsTick by remember { mutableStateOf(0) }
    val backups by produceState<List<BackupRow>>(emptyList(), backupsTick) { value = repo.backups() }
    var confirmRestore by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
            Text("数据管理", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "所有记录只存在本机，可随时导出或清理。",
            fontSize = 13.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )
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
                                TextButton(onClick = { confirmRestore = b.pkg }) { Text("恢复", fontSize = 13.sp) }
                                TextButton(onClick = { confirmDelete = b.pkg }) { Text("删除", fontSize = 13.sp, color = TextSub) }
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
    confirmRestore?.let { pkg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("恢复应用？") },
            text = { Text("将重新安装「$pkg」的备份 APK（需监控运行中，会替换当前版本）。") },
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
    confirmDelete?.let { pkg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除备份？") },
            text = { Text("将删除「$pkg」的本地备份文件，此操作不可恢复。") },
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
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
