package com.usageguard.ui.screens

import androidx.compose.material3.Text

import com.usageguard.ui.common.appTextFieldColors
import android.Manifest
import com.usageguard.ui.common.rememberPersistentScrollState
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.usageguard.data.repo.UsageRepository
import com.usageguard.data.source.UsageStatsCollector
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.theme.Card as CardColor
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.PrimaryDark
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.monitor.access.RootShell
import com.usageguard.core.adb.AirModePairingManager
import kotlinx.coroutines.launch

/** 高级采集配置页底部按钮状态（由 AdvancedSetupBody 回传）。 */
data class AdvancedSetupState(
    val ready: Boolean = false,
    val nextAction: String? = null,
    val busy: Boolean = false,
    val runNext: () -> Unit = {},
)
/** 首次引导：基础模式（默认）/ 高级模式二选一。 */
@Composable
fun OnboardScreen(repo: UsageRepository, monitor: MonitorManager, onDone: () -> Unit) {
    val context = LocalContext.current
    var basicMode by rememberSaveable { mutableStateOf(true) }
    var usageOk by remember { mutableStateOf(UsageStatsCollector(context).hasUsageAccess()) }
    var setupState by remember { mutableStateOf(AdvancedSetupState()) }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                usageOk = UsageStatsCollector(context).hasUsageAccess()
                if (!basicMode) monitor.refreshChecks()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("AdvancedSetup.OnboardScreen.1"))
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(42.dp))
            Text("用量管家", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Text("联网仅用于软件更新与按需分类查询 · 不上传个人隐私", fontSize = 13.sp, color = TextSub)
            Spacer(Modifier.height(22.dp))
            Text("选择使用模式", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Text("默认基础模式，只统计屏幕使用时长；需要高级记录时再开启", fontSize = 12.sp, color = TextSub)
            Spacer(Modifier.height(10.dp))
            OnboardModeCard(
                title = "基础模式",
                badge = "推荐",
                desc = "只记录屏幕使用时长、应用列表和电量统计，无需 Root 或无线调试",
                selected = basicMode,
                icon = { Icon(Icons.Filled.Check, null, tint = if (basicMode) Primary else TextSub, modifier = Modifier.size(18.dp)) },
                onClick = { basicMode = true },
            )
            Spacer(Modifier.height(8.dp))
            OnboardModeCard(
                title = "高级模式",
                badge = null,
                desc = "通过 Root / 无线调试 / Shizuku 记录权限调用、网络活动与风险分析",
                selected = !basicMode,
                icon = { Icon(Icons.Filled.Lock, null, tint = if (!basicMode) Primary else TextSub, modifier = Modifier.size(18.dp)) },
                onClick = { basicMode = false },
            )
            Spacer(Modifier.height(16.dp))
            if (basicMode) {
                Text(
                    if (usageOk) "使用情况访问已授权，可以直接进入应用"
                    else "只需授权「使用情况访问」，即可开始记录屏幕使用时长",
                    fontSize = 12.sp, color = TextSub
                )
                Spacer(Modifier.height(8.dp))
                BasicAccessCard(usageOk = usageOk) {
                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
            } else {
                Text("选择采集通道", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text("各方式都能读取权限调用记录；推荐无线调试，无需 Root", fontSize = 12.sp, color = TextSub)
                Spacer(Modifier.height(10.dp))
                AdvancedSetupBody(
                    monitor = monitor,
                    highlightSavedOnly = false,
                    onStateChanged = { setupState = it },
                    onUseBasic = {
                        monitor.enterBasicMode()
                        onDone()
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(com.usageguard.ui.theme.Bg)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            if (basicMode) {
                Button(
                    onClick = {
                        if (usageOk) {
                            monitor.enterBasicMode()
                            onDone()
                        } else {
                            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text(if (usageOk) "进入应用" else "去开启使用情况访问", fontSize = 16.sp) }
                if (!usageOk) {
                    TextButton(
                        onClick = {
                            monitor.enterBasicMode()
                            onDone()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("先进入应用", fontSize = 14.sp, color = TextSub) }
                }
            } else {
                if (setupState.ready) {
                    Button(
                        onClick = {
                            monitor.start()
                            onDone()
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        enabled = !setupState.busy
                    ) { Text("开始使用", fontSize = 16.sp) }
                } else {
                    Button(
                        onClick = { setupState.runNext() },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        enabled = !setupState.busy && setupState.nextAction != null
                    ) { Text(setupState.nextAction ?: "去完成", fontSize = 16.sp) }
                }
            }
        }
    }
}
@Composable
private fun OnboardModeCard(
    title: String,
    badge: String?,
    desc: String,
    selected: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Primary.copy(alpha = 0.06f) else CardColor)
            .border(1.dp, if (selected) Primary else Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (selected) Primary.copy(alpha = 0.12f) else Line.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) { icon() }
            Spacer(Modifier.width(10.dp))
            Text(
                title, fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) TextMain else TextSub,
                modifier = Modifier.weight(1f)
            )
            if (badge != null) {
                Text(
                    badge, fontSize = 11.sp, color = Primary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Primary.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (selected) Primary else Line),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(Color.White))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(desc, fontSize = 12.sp, color = TextFaint)
    }
}
@Composable
private fun BasicAccessCard(usageOk: Boolean, onOpenUsageAccess: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !usageOk, onClick = onOpenUsageAccess)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (usageOk) Primary else Primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (usageOk) {
                        Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    } else {
                        Text("1", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Primary)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("使用情况访问", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                Text(
                    if (usageOk) "已授权" else "待授权",
                    fontSize = 12.sp,
                    color = if (usageOk) Primary else PrimaryDark
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "用于统计屏幕使用时长与应用使用列表；不需要 Root、无线调试或 Shizuku。",
                fontSize = 12.sp, color = TextSub
            )
        }
    }
}
/** 高级采集内容：三通道选择 + 对应步骤 + 可选「先用基础模式进入」；由引导页与高级采集设置页共用。 */
@Composable
fun AdvancedSetupBody(
    monitor: MonitorManager,
    highlightSavedOnly: Boolean = false,
    onStateChanged: (AdvancedSetupState) -> Unit,
    onUseBasic: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mon by monitor.state.collectAsState()
    val trust by monitor.pairingTrust.collectAsState()
    val pairingState by monitor.pairingState.collectAsState()
    val failure by monitor.pairingFailure.collectAsState()
    val rootState by monitor.root.state.collectAsState()
    val rootChecking = rootState == RootShell.State.CHECKING
    var usageOk by remember { mutableStateOf(UsageStatsCollector(context).hasUsageAccess()) }
    var developerEnabled by remember { mutableStateOf(isDeveloperOptionsEnabled(context)) }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var developerConfirmed by rememberSaveable { mutableStateOf(false) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var manualCode by rememberSaveable { mutableStateOf("") }
    var showManual by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(-1) }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                usageOk = UsageStatsCollector(context).hasUsageAccess()
                developerEnabled = isDeveloperOptionsEnabled(context)
                notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                monitor.refreshChecks()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        askedNotifications = true
        notificationsGranted = granted
    }
    val trusted = trust == AirModePairingManager.PairingTrustState.PAIRED
    val connecting = pairingState == AirModePairingManager.PairingState.CONNECTING
    val connectionFailed = trusted && failure != null
    val inFlow = pairingState in setOf(
        AirModePairingManager.PairingState.DISCOVERING,
        AirModePairingManager.PairingState.AWAITING_CODE,
        AirModePairingManager.PairingState.PAIRING,
        AirModePairingManager.PairingState.CONNECTING,
    )
    data class Step(
        val title: String,
        val desc: String,
        val action: String,
        val done: Boolean,
        val run: () -> Unit,
    )
    // 统一高级采集设置页：从未保存过通道时不默认选中，也不展示任何通道步骤，先让用户明确选择。
    val hasChannel = !highlightSavedOnly || mon.hasSavedMethod
    val steps = buildList {
        if (!hasChannel) return@buildList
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
                    "配对", if (trusted) "已配对：可以直接开启高级采集了" else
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
    val current = if (!hasChannel) -1 else steps.indexOfFirst { !it.done }
    val busy = mon.starting || connecting
    LaunchedEffect(hasChannel, current, busy, steps.map { it.done }, mon.method) {
        onStateChanged(
            AdvancedSetupState(
                ready = hasChannel && current < 0,
                nextAction = if (!hasChannel) null else steps.getOrNull(current)?.action,
                busy = busy,
                runNext = { if (hasChannel && current in steps.indices) steps[current].run() },
            )
        )
    }
    val active = mon.advanced && (mon.running || mon.starting)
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
        val selected = mon.method == m && (!highlightSavedOnly || mon.hasSavedMethod)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (selected) Primary.copy(alpha = 0.08f) else CardColor)
                .border(1.dp, if (selected) Primary else Line, RoundedCornerShape(16.dp))
                .alpha(if (active) 0.55f else 1f)
                .clickable(enabled = !active) { monitor.setMethod(m) }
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
    if (active) {
        Text(
            "高级采集正在运行，如需切换通道请先在设置页「停止监控」",
            fontSize = 12.sp, color = PrimaryDark
        )
        Spacer(Modifier.height(6.dp))
    }
    Spacer(Modifier.height(8.dp))
    if (!hasChannel) {
        Text(
            "请先在上方选择一种采集通道，选择后会显示对应的准备步骤",
            fontSize = 12.sp, color = TextSub
        )
        Spacer(Modifier.height(8.dp))
    } else {
        Text(
            if (current < 0) "全部完成，点击下方按钮${if (onUseBasic != null) "开始使用" else "开启高级采集"}"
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
                        OutlinedTextField(colors = appTextFieldColors(),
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
    }
    if (onUseBasic != null) {
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = onUseBasic,
            modifier = Modifier.fillMaxWidth()
        ) { Text("先用基础模式进入", fontSize = 14.sp, color = TextSub) }
    }
}
/** 统一高级采集设置页：通道切换、配对/授权步骤与开启入口。 */
@Composable
fun AdvancedSetupScreen(monitor: MonitorManager, onBack: () -> Unit) {
    var setupState by remember { mutableStateOf(AdvancedSetupState()) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain)
            }
            Column {
                Text("高级采集设置", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("选择通道并完成步骤后，再开启高级采集", fontSize = 12.sp, color = TextSub)
            }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberPersistentScrollState("AdvancedSetup.AdvancedSetupScreen.1"))
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            AdvancedSetupBody(
                monitor = monitor,
                highlightSavedOnly = true,
                onStateChanged = { setupState = it },
            )
            Spacer(Modifier.height(16.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(com.usageguard.ui.theme.Bg)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (setupState.ready) {
                Button(
                    onClick = {
                        monitor.start()
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    enabled = !setupState.busy
                ) { Text("开启高级采集", fontSize = 16.sp) }
            } else {
                Button(
                    onClick = { setupState.runNext() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    enabled = !setupState.busy && setupState.nextAction != null
                ) { Text(setupState.nextAction ?: "请先选择采集通道", fontSize = 16.sp) }
            }
        }
    }
}
