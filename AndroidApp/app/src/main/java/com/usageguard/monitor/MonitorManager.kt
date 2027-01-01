// 用量管家采集内核集成层
package com.usageguard.monitor

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.usageguard.data.db.NetEvent
import com.usageguard.data.db.PermissionEvent
import com.usageguard.data.repo.SysHistorySlot
import com.usageguard.data.repo.parseHistoricalOps
import com.usageguard.data.source.SystemQueryCache
import com.usageguard.monitor.access.RootShell
import com.usageguard.monitor.access.ShizukuShell
import com.usageguard.core.adb.AirModeNotificationController
import com.usageguard.core.adb.AirModePairingManager
import com.usageguard.core.adb.PairingLog
import com.guard.ipc.probe.IProbeService
import com.usageguard.core.probe.ProbeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 监控采集管理器：以 shell 身份（uid 2000）启动独立探针（app_process），
 * 接收其 PROBE_READY 广播拿到 binder，把实时权限访问事件同步进本地 Room。
 *
 * 通道优先级：ROOT（本机 SukiSU/KernelSU）→ WIRELESS（无线调试配对）→ SHIZUKU。
 * NETWORK（已有 adb 端口）暂不接入 UI。
 */
class MonitorManager(
    private val appContext: Context,
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    enum class Method { ROOT, WIRELESS, SHIZUKU, NETWORK }

    data class UiState(
        val method: Method = Method.ROOT,
        val running: Boolean = false,
        val starting: Boolean = false,
        val problem: String? = null,
        val eventCount: Long = 0L,
        val lastSyncAt: Long = 0L,
        val rootReady: Boolean = false,
        val shizukuReady: Boolean = false,
        val wirelessReady: Boolean = false,
        /** 是否曾经保存过监控通道（用于高级采集配置页「从未选过则不选中」）。 */
        val hasSavedMethod: Boolean = false,
        /** 是否处于高级采集模式（true=已开启高级采集；false=基础模式，仅统计屏幕使用时长）。 */
        val advanced: Boolean = true
    )

    val root = RootShell(appContext)
    val shizuku = ShizukuShell(appContext)
    private val probe = ProbeClient(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val logFile = File(appContext.noBackupFilesDir, "pairing.log")
    val pairing = AirModePairingManager(
        appContext,
        appScope,
        AirModeNotificationController(appContext, PairingLog(logFile)),
        PairingLog(logFile)
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var serviceCollector: Job? = null
    val pairingState: StateFlow<AirModePairingManager.PairingState> = pairing.state
    val pairingTrust = pairing.pairingTrustState
    val pairingFailure = pairing.failure

    // ---- 无线配对编排（UI 与业务文案采用本应用风格） ----
    fun startPairing(input: AirModePairingManager.PairingInput): Boolean =
        pairing.startRequiredPairing(input)

    fun cancelPairing() = pairing.stopDiscovery()

    fun retryWirelessConnection(): Boolean = pairing.reconnect(restoreWirelessDebugging = false)

    fun preparePairingSettings() = pairing.preparePairingSettings()

    fun unpair() = pairing.resetPairing()

    val isPaired: Boolean
        get() = pairing.pairingTrustState.value == AirModePairingManager.PairingTrustState.PAIRED

    fun pairingDiagnostics(): String = buildString {
        appendLine("用量管家 v0.1 | Android API ${android.os.Build.VERSION.SDK_INT}")
        appendLine("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        appendLine(
            "state=${pairingState.value.name} trust=${pairingTrust.value.name} " +
                "failure=${pairingFailure.value?.name}"
        )
        append(pairing.pairingDiagnostics())
    }.trimEnd()

    /** 事件落库回调：由 AppGraph 接线到 RealUsageRepository 的 DAO。 */
    var eventSink: (suspend (List<PermissionEvent>) -> Unit)? = null

    /** 网络连接事件落库回调：由 AppGraph 接线到 RealUsageRepository（解析 uid→pkg 后入库）。 */
    var netEventSink: (suspend (List<NetEvent>) -> Unit)? = null

    // ---- 采集与通知偏好（设置页子页读写） ----

    /** 采集开关：权限访问事件（探针 ops 订阅）。 */
    var captureAccess: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_ACCESS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CAPTURE_ACCESS, value).apply()
        }

    /** 采集开关：网络连接会话。 */
    var captureNet: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_NET, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CAPTURE_NET, value).apply()
        }

    /** 采集开关：异常检测（异常事件与提醒）。 */
    var captureAbnormal: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_ABNORMAL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CAPTURE_ABNORMAL, value).apply()
        }

    /** 监控自启（应用启动后自动开始监控；开机自启由 BootReceiver 读取同一开关）。 */
    var autostartEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTOSTART, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTOSTART, value).apply()
        }

    /** 常驻通知开关（监控状态通知栏常驻条目；关闭后监控照常运行，仅不再显示常驻通知）。 */
    var notifyPersistent: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_PERSISTENT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY_PERSISTENT, value).apply()
            // 立即生效：打开→马上按当前状态发一条；关闭→马上清掉已显示的常驻通知。
            // 旧实现只写开关，通知要等下一个同步节拍才变，且关掉后反而清不掉。
            if (value) {
                // 打开：先把两个常驻通道确保为可见（MIN），再按运行状态立即补发通知，并让待机服务重新进入前台
                com.usageguard.notify.Notifier.applyStatusChannels(appContext, true)
                if (_state.value.running) {
                    com.usageguard.notify.Notifier.postMonitorStatus(appContext, monitorStatusText())
                } else if (!StandbyMonitorService.isRunning(appContext)) {
                    // 监控与待机都未运行时，仍显示「监控未运行」常驻提示
                    com.usageguard.notify.Notifier.postMonitorIdleStatus(appContext)
                } else {
                    com.usageguard.notify.Notifier.clearMonitorStatus(appContext)
                }
                StandbyMonitorService.ensureRunning(appContext)
            } else {
                // 关闭：直接取消两条常驻通知，并让待机服务退出前台（不再用 IMPORTANCE_NONE 隐藏前台服务通知）
                com.usageguard.notify.Notifier.clearMonitorStatus(appContext)
                StandbyMonitorService.hideNotificationNow(appContext)
            }
        }

    /** 常驻通知正文（事件数 + 最近同步时刻，口径与库内一致）。 */
    fun monitorStatusText(): String {
        val st = _state.value
        val ts = if (st.lastSyncAt > 0L) st.lastSyncAt else System.currentTimeMillis()
        val hhmm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(ts))
        return "本次已采集 ${st.eventCount} 条事件 · 最近同步 $hhmm"
    }

    /** 异常提醒阈值（风险分 0-100；0=全部异常都提醒）。 */
    var notifyThreshold: Int
        get() = prefs.getInt(KEY_NOTIFY_THRESHOLD, 0)
        set(value) {
            prefs.edit().putInt(KEY_NOTIFY_THRESHOLD, value.coerceIn(0, 100)).apply()
        }

    /** 每应用每日异常提醒上限（0=不限；默认 10）。跨天自动清零。 */
    var notifyDailyLimit: Int
        get() = prefs.getInt(KEY_NOTIFY_DAILY_LIMIT, 10)
        set(value) {
            prefs.edit().putInt(KEY_NOTIFY_DAILY_LIMIT, value.coerceIn(0, 100)).apply()
        }

    /** 免打扰时段（"HH:mm"）。 */
    var dndStart: String
        get() = prefs.getString(KEY_DND_START, DEFAULT_DND_START) ?: DEFAULT_DND_START
        set(value) {
            prefs.edit().putString(KEY_DND_START, value).apply()
        }
    var dndEnd: String
        get() = prefs.getString(KEY_DND_END, DEFAULT_DND_END) ?: DEFAULT_DND_END
        set(value) {
            prefs.edit().putString(KEY_DND_END, value).apply()
        }

    /** 监控白名单（包名集合）：这些应用的事件不入库、不提醒。 */
    fun exclusions(): Set<String> = prefs.getStringSet(KEY_EXCLUSIONS, emptySet()) ?: emptySet()

    fun setExclusions(exclusions: Set<String>) {
        prefs.edit().putStringSet(KEY_EXCLUSIONS, exclusions).apply()
    }

    /** 每应用当日已提醒计数：pkg -> (yyyyMMdd, count)。跨天重置。 */
    private val alertCounts = HashMap<String, Pair<String, Int>>()

    /** 是否允许对某应用发起异常提醒（白名单 / 阈值 / 日上限 / 免打扰时段综合判断）。 */
    fun shouldAlert(pkg: String, score: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (pkg in exclusions()) return false
        if (score < notifyThreshold) return false
        if (inDndWindow(now)) return false
        val limit = notifyDailyLimit
        if (limit > 0) {
            val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(java.util.Date(now))
            val prev = alertCounts[pkg]
            val count = if (prev != null && prev.first == day) prev.second else 0
            if (count >= limit) return false
            alertCounts[pkg] = day to count + 1
        }
        return true
    }

    /** 当前时间是否处于免打扰时段（支持跨午夜，如 23:00–07:00）。 */
    fun inDndWindow(now: Long = System.currentTimeMillis()): Boolean {
        val s = dndStart
        val e = dndEnd
        val hmStart = parseHm(s) ?: return false
        val hmEnd = parseHm(e) ?: return false
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val cur = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return if (hmStart <= hmEnd) cur in hmStart..hmEnd
        else cur >= hmStart || cur <= hmEnd
    }

    /** 老用户升级兼容：未写入 advanced_enabled 时，曾保存过采集通道或已完成旧版首次引导的，都沿用高级模式（不打扰老用户）；
     *  新装（无 method 且未完成旧引导）按基础模式处理。之后以 advanced_enabled 为准（用户主动停止即回到基础模式）。 */
    private fun resolveAdvancedMode(): Boolean =
        if (prefs.contains(KEY_ADVANCED)) {
            prefs.getBoolean(KEY_ADVANCED, false)
        } else {
            prefs.getString(KEY_METHOD, null) != null ||
                appContext.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
                    .getBoolean("onboarded", false)
        }

    /** 当前是否高级采集模式。 */
    val isAdvancedMode: Boolean get() = _state.value.advanced

    /** 每次启动探针时同步运行一次的状态检查结果会被刷新。 */
    fun init() {
        val advanced = resolveAdvancedMode()
        if (advanced) {
            probe.register()
            ensureServiceCollector()
        }
        // 恢复上次选择的通道（setMethod 已持久化，进程重启后默认是 ROOT）
        _state.update {
            it.copy(
                method = prefs.getString(KEY_METHOD, null)
                    ?.let { m -> Method.entries.firstOrNull { e -> e.name == m } }
                    ?: Method.ROOT,
                hasSavedMethod = prefs.getString(KEY_METHOD, null) != null,
                advanced = advanced,
            )
        }
        if (advanced) refreshChecks()
    }

    /** 基础模式：不启动探针、不调用 su；保留上次通道配置供下次重新开启。 */
    fun enterBasicMode() {
        prefs.edit().putBoolean(KEY_ADVANCED, false).putBoolean(KEY_AUTOSTART, false).apply()
        _state.update { it.copy(advanced = false, running = false, starting = false) }
    }

    fun setMethod(method: Method) {
        prefs.edit().putString(KEY_METHOD, method.name).apply()
        _state.update { it.copy(method = method, hasSavedMethod = true) }
        // 通道切换使系统快照缓存失效（来源分类等下次查询按新通道重建）。
        SystemQueryCache.invalidate()
        // 选中 Shizuku 时主动发起授权：Shizuku 运行中且尚未授权会弹出授权对话框，
        // 授权结果通过 refresh() 同步进状态；未安装/未运行时本调用为安全的空操作。
        if (method == Method.SHIZUKU) {
            appScope.launch {
                shizuku.requestAuthorization()
                refreshChecks()
            }
        }
    }

    fun refreshChecks() {
        val s = _state.value
        _state.update {
            it.copy(
                // Root「可用」以本次会话真实探测出的 READY 为准；另外，若探针此刻正通过 Root 通道运行
                // （例如重启应用后探针先广播回连、尚未重新执行授权检查），也视为 Root 通道就绪，
                // 避免监控明明在运行却仍显示「授权 Root」的矛盾状态。
                rootReady = root.state.value == RootShell.State.READY ||
                    (_state.value.running && _state.value.method == Method.ROOT && root.wasReady),
                shizukuReady = shizuku.state.value.ready,
                // 状态行展示「是否已配对」（信任持久化）；活动连接是否可用由
                // launchViaWireless 的自动重连与失败文案负责。
                wirelessReady =
                    pairing.pairingTrustState.value == AirModePairingManager.PairingTrustState.PAIRED
            )
        }
        // 重配对 / 重授权 / Root 状态变化都会经过 refreshChecks：使系统快照缓存失效。
        SystemQueryCache.invalidate()
    }

    /**
     * 主动请求一次 Root 授权（引导页「授权 Root」按钮）：触发 su 授权请求，
     * 结果同步进状态；失败时给出可操作的真实提示（复测问题二-1）。
     */
    fun requestRootAuthorization() {
        appScope.launch {
            _state.update { it.copy(problem = "正在请求 Root 授权（留意手机授权弹窗）…") }
            withContext(Dispatchers.IO) { root.authorize() }
            refreshChecks()
            if (root.state.value == RootShell.State.READY) {
                _state.update { it.copy(problem = null) }
            } else {
                _state.update { it.copy(problem = rootAuthProblemText(root.lastDiagnostic)) }
            }
        }
    }

    /** 把 RootShell.lastDiagnostic 映射为可操作的用户文案（区分未授权/拒绝/组件不可用/超时）。 */
    fun rootAuthProblemText(diagnostic: String?): String {
        val d = diagnostic
        if (d.isNullOrBlank()) return "Root 管理器未授权或未响应：请前往 Root 管理器为本应用授权后重试"
        // 顺序：先命中更具体的可操作原因（组件缺失/超时），再回落通用「未授权/已拒绝」，避免误分类。
        return when {
            "inaccessible or not found" in d || "No such file" in d ->
                "探针组件不可用（$d）：请确认已授予完整 Root 权限后重试"
            "timeout" in d -> "Root 授权超时：请打开 Root 管理器检查授权状态后重试"
            "state=UNAVAILABLE" in d ->
                "Root 管理器未授权或已拒绝：请前往 Root 管理器（KernelSU/SukiSU）为本应用授权后重试"
            "state=SHELL_FAILED" in d ->
                "Root 已授权，但启动探测未完成（$d）：若高级采集已在运行可忽略此提示；" +
                    "若未运行，请检查 Root 模板是否保留 SETUID、SETGID、DAC_OVERRIDE 权能后重试"
            "state=READY" in d ->
                "Root 已授权但探针启动失败（$d）：请检查探针进程、SELinux 与系统清理策略后重试"
            else -> "未获得 Root 授权：$d"
        }
    }

    fun start() {
        // 用户主动「开启高级采集」即进入高级模式并打开自启（供 onResume 自愈与开机自启判断）；
        // 同时把当前通道落盘，后续「高级采集设置」据此高亮上次使用的通道。
        val method = _state.value.method
        prefs.edit()
            .putString(KEY_METHOD, method.name)
            .putBoolean(KEY_ADVANCED, true)
            .putBoolean(KEY_AUTOSTART, true)
            .apply()
        _state.update { it.copy(method = method, hasSavedMethod = true, advanced = true) }
        probe.register()
        ensureServiceCollector()
        appScope.launch { startInternal() }
    }
    /** 启动应用后自动开始监控：首次流程选定的方式已持久化（KEY_METHOD），
     *  已就绪且未在运行/启动中时才真正启动（幂等）；基础模式不自动启动。 */
    fun autoStartIfNeeded() {
        appScope.launch {
            if (!_state.value.advanced) return@launch
            if (!prefs.getBoolean(KEY_AUTOSTART, true)) return@launch
            // KEY_METHOD 缺失（首次流程未手动点选方式卡片，沿用默认 Root）时，
            // 以当前状态的方式兜底并持久化，保证自动启动总能按既定通道执行。
            val method = prefs.getString(KEY_METHOD, null) ?: _state.value.method.name
            val s = _state.value
            if (s.running || s.starting) return@launch
            if (Method.entries.none { it.name == method }) return@launch
            prefs.edit().putString(KEY_METHOD, method).apply()
            _state.update { it.copy(method = Method.valueOf(method)) }
            startInternal()
        }
    }

    fun stop() {
        // 「停止监控」后回到基础模式并回到基础模式显示，但保留上次通道配置供下次重新开启；
        // 同步写自启标记，避免 onResume 自愈/开机自启复活。
        val wasAdvanced = _state.value.advanced
        val stopMethod = _state.value.method
        prefs.edit()
            .putBoolean(KEY_ADVANCED, false)
            .putBoolean(KEY_AUTOSTART, false)
            .apply()
        _state.update { it.copy(advanced = false, running = false, starting = false) }
        // 停止监控/切回基础模式：常驻开关打开且待机也未运行时保留「监控未运行」提示，否则清除
        appScope.launch {
            if (notifyPersistent && !StandbyMonitorService.isRunning(appContext)) {
                com.usageguard.notify.Notifier.postMonitorIdleStatus(appContext)
            } else {
                com.usageguard.notify.Notifier.clearMonitorStatus(appContext)
            }
        }
        if (!wasAdvanced) return
        appScope.launch {
            runCatching { probe.service.value?.shutdown() }
            launchShellForMethod(stopMethod, STOP_COMMAND)
            _state.update { it.copy(running = false, starting = false) }
        }
    }

    /**
     * 应用回到前台时自愈（复测问题二-2：MIUI 清理进程/后台广播丢失会导致监控停摆且不再回连）：
     * 若当前未在运行且未在启动中、自启开关仍开启、通道不是未接入的 NETWORK，则自动重新启动监控。
     * 用户在设置页主动「停止监控」时会把自启开关关掉（stop() 写 KEY_AUTOSTART=false），因此不会自愈复活。
     */
    fun onResume() {
        appScope.launch {
            if (!shouldAutoRestartOnResume()) return@launch
            val method = prefs.getString(KEY_METHOD, null) ?: _state.value.method.name
            prefs.edit().putString(KEY_METHOD, method).apply()
            _state.update { it.copy(method = Method.valueOf(method)) }
            startInternal()
        }
    }

    /** onResume 自愈的判定条件（纯逻辑，便于测试）。 */
    internal fun shouldAutoRestartOnResume(): Boolean {
        val s = _state.value
        if (!s.advanced) return false
        if (s.running || s.starting) return false
        if (!prefs.getBoolean(KEY_AUTOSTART, true)) return false
        val method = prefs.getString(KEY_METHOD, null) ?: s.method.name
        if (Method.entries.none { it.name == method }) return false
        if (method == Method.NETWORK.name) return false
        return true
    }

    /** 仅供单测注入状态（running/starting），避免在测试里等待真实协程。 */
    internal fun mutateStateForTest(transform: (UiState) -> UiState) {
        _state.update(transform)
    }

    private suspend fun startInternal() {
        // 幂等护栏：autoStartIfNeeded / onResume / 用户手动启动可能并发触发，避免重复启动探针。
        if (!_state.value.advanced) return
        if (_state.value.starting || _state.value.running) return
        // 已有探针回连（例如上一轮启动命令报错但探针实际存活）：以真实 binder 为准直接接管，
        // 不再重复拉起新探针，也不让旧的「启动失败」提示覆盖正在运行的采集。
        probe.service.value?.let { service ->
            adoptService(service)
            return
        }
        _state.update { it.copy(starting = true, problem = null) }
        val config = buildConfigJson()
        val method = _state.value.method
        val launched = when (method) {
            Method.ROOT -> launchViaRoot(config)
            Method.WIRELESS -> launchViaWireless(config)
            Method.SHIZUKU -> launchViaShizuku(config)
            Method.NETWORK -> {
                _state.update { it.copy(problem = "网络调试暂未接入，请用 Root 或无线调试") }
                false
            }
        }
        if (!launched) {
            val existing = probe.service.value
            if (existing != null && _state.value.advanced && !_state.value.running) {
                // 启动命令失败但探针其实已在运行：按存活状态展示，清掉失败提示。
                adoptService(existing)
            } else {
                _state.update { it.copy(starting = false) }
            }
            return
        }
        // 探针每 30s 周期广播一次回连：固定等 20s 常因与广播周期错位而误报「未回连」，
        // 改为最多等 90s（覆盖 3 个广播周期），期间不阻塞 UI；超时才判定为真·未回连。
        val service = withTimeoutOrNull(90_000L) { probe.service.first { it != null } }
        if (service == null) {
            // 回连检测按真实探针存活判断：探针还活着（广播被拦截/延迟）与探针已死（真失败）分开提示，
            // 避免「Root 可用却未回连」的矛盾误导。若稍后探针广播回连，serviceCollector 会自动接管并清除提示。
            val alive = runCatching { runShell("pidof usageguard_probe >/dev/null 2>&1") }.getOrDefault(false)
            _state.update {
                it.copy(
                    starting = false,
                    problem = if (alive) {
                        "探针已启动并存活，正在等待回连（若超过 2 分钟仍未回连，请重启应用或改用无线调试/Shizuku 通道）"
                    } else {
                        "探针已启动但未回连（守护进程可能未存活）：请确认本应用未被系统清理后重试，或改用无线调试/Shizuku 通道"
                    },
                )
            }
            return
        }
        adoptService(service)
    }

    /**
     * 已经拿到真实存活的探针 binder 时，直接进入运行态并清掉启动阶段的旧错误。
     * 探针回连是比一次启动命令返回值更可靠的状态来源（例如 Root 模板限制导致命令返回非 0，
     * 但旧探针仍在采集，或启动后广播延迟到达）。
     */
    private suspend fun adoptService(service: IProbeService) {
        val config = buildConfigJson()
        runCatching { service.configure(config) }
            .onFailure { Log.w(TAG, "configure failed", it) }
        _state.update { it.copy(starting = false, running = true, problem = null) }
        if (notifyPersistent) {
            com.usageguard.notify.Notifier.applyStatusChannels(appContext, true)
            com.usageguard.notify.Notifier.postMonitorStatus(appContext, monitorStatusText())
        }
        syncLoop(service)
    }

    /** 常驻监听探针回连；只有当前不是运行/启动中时才接管，避免和 startInternal 同时开两个同步循环。 */
    private fun ensureServiceCollector() {
        if (serviceCollector?.isActive == true) return
        serviceCollector = appScope.launch {
            probe.service.filterNotNull().collect { service ->
                if (!_state.value.advanced || _state.value.running || _state.value.starting) return@collect
                adoptService(service)
            }
        }
    }

    private suspend fun launchViaRoot(config: String): Boolean {
        // 只要当前状态不是 READY（含进程重启后 UNCHECKED、授权被回收等），都重新探测/请求一次 su；
        // wasReady 仅用于提示此前曾授权过，不能替代本次探测。
        if (root.state.value != RootShell.State.READY) {
            _state.update { it.copy(problem = "正在请求 Root 授权（留意手机授权弹窗）…") }
            // authorize() 会执行 su（弹窗/等待），在 IO 作用域内阻塞最多 30s
            root.authorize()
            if (root.state.value != RootShell.State.READY) {
                _state.update { it.copy(problem = rootAuthProblemText(root.lastDiagnostic)) }
                return false
            }
        }
        // 启动：先 LAUNCH_CLEANUP 杀残留探针（见常量注释——pidof 按 comm 精确匹配，不伤
        // 启动 shell 自身；上一安装/清数据后遗留的旧 token 探针不清理会永远抢占回连）。
        // 清理后执行 startCommand 启动新探针。
        val ok = root.shell("$LAUNCH_CLEANUP; " + probe.startCommand(config, stopWhenDeveloperOff = false), 60_000L, PREPARE_DIR)
        if (!ok) {
            _state.update { it.copy(problem = "Root 启动探针失败：${rootAuthProblemText(root.lastDiagnostic)}") }
        }
        return ok
    }

    private suspend fun launchViaWireless(config: String): Boolean {
        // 进程重启后信任仍在（已配对持久化）但活动连接可能已断：
        // 先确保 ADB 连接再启动探针，而不是要求用户手动重连。
        if (!pairing.isShellReady) {
            if (!pairing.isPreviouslyPaired) {
                _state.update { it.copy(problem = "无线调试未连接，请先配对") }
                return false
            }
            _state.update { it.copy(problem = "正在连接无线调试…") }
            if (!pairing.reconnect(restoreWirelessDebugging = false)) {
                _state.update { it.copy(problem = "无线调试连接失败，请到「无线配对」页重试") }
                return false
            }
            val connected = withTimeoutOrNull(30_000L) {
                pairing.state.first {
                    it == AirModePairingManager.PairingState.CONNECTED ||
                        it == AirModePairingManager.PairingState.IDLE
                }
                pairing.isShellReady
            } ?: false
            if (!connected) {
                _state.update {
                    it.copy(problem = "无线调试连接失败：${pairing.failure.value?.name ?: "未连接"}")
                }
                return false
            }
        }
        val result = pairing.shell("$LAUNCH_CLEANUP; " + probe.startCommand(config, stopWhenDeveloperOff = false))
        if (result == null || result.exitCode != 0) {
            _state.update { it.copy(problem = "无线通道启动探针失败") }
            return false
        }
        return true
    }

    private suspend fun launchViaShizuku(config: String): Boolean {
        shizuku.refresh()
        if (!shizuku.state.value.ready) {
            _state.update { it.copy(problem = "Shizuku 未就绪") }
            return false
        }
        val result = shizuku.shell("$LAUNCH_CLEANUP; " + probe.startCommand(config, stopWhenDeveloperOff = false), 60_000L)
        val ok = result is ShizukuShell.Result.Completed && result.exitCode == 0
        if (!ok) {
            _state.update { it.copy(problem = "Shizuku 启动探针失败：${result}") }
            return false
        }
        return true
    }

    private suspend fun launchShell(command: String) {
        if (!_state.value.advanced) return
        launchShellForMethod(_state.value.method, command)
    }

    private suspend fun launchShellForMethod(method: Method, command: String) {
        when (method) {
            Method.ROOT -> root.shell(command, 15_000L, PREPARE_DIR)
            Method.WIRELESS -> pairing.shell(command)
            Method.SHIZUKU -> shizuku.shell(command, 15_000L)
            Method.NETWORK -> Unit
        }
    }

    /** 按当前通道执行一条 shell 命令（Root/无线/Shizuku），成功返回 true；基础模式下拒绝执行。 */
    suspend fun runShell(command: String): Boolean = withContext(Dispatchers.IO) {
        if (!_state.value.advanced) return@withContext false
        when (_state.value.method) {
            // Root 通道：优先以 root（uid 0）执行（pm revoke/grant 等系统级操作需要），
            // su 不提供 root 时回退为 libusageguard_shell 的 shell 身份。
            Method.ROOT -> {
                val r = root.asRoot(command, 15_000L)
                if (r != null && r.exitCode == 0) true
                else root.shell(command, 15_000L, PREPARE_DIR)
            }
            Method.WIRELESS -> {
                val r = pairing.shell(command)
                r != null && r.exitCode == 0
            }
            Method.SHIZUKU -> {
                val r = shizuku.shell(command, 15_000L)
                r is ShizukuShell.Result.Completed && r.exitCode == 0
            }
            Method.NETWORK -> false
        }
    }

    private suspend fun syncLoop(service: IProbeService) {
        // 冷启动让路（第 4 批性能治理）：首次大批量落库不与首页首屏查询抢 SQLite 锁——
        // 先让首页首屏（状态条/三小卡/使用统计/最近活动）完成读取，再开始首次同步拉取。
        delay(1_500L)
        Log.w("UsageGuardPerf", "syncLoop first poll ${System.currentTimeMillis()}")
        var epoch = prefs.getLong(KEY_EPOCH, 0L)
        var afterSeq = prefs.getLong(KEY_SEQ, 0L)
        // 连续失败计数：探针断开（Binder 死亡/服务被杀/响应损坏）时如实置为已停止，
        // 避免状态框/通知长期显示“监控运行中·已采集 N 条”的旧缓存（现象四）。
        var deadStreak = 0
        // 监控运行期间持续拉取新事件（探针一直在采集）；stop() 会把 running 置为 false 退出循环
        while (_state.value.running) {
            val batchStart = System.currentTimeMillis()
            var more = false
            do {
                val response = runCatching { service.readEvents(epoch, afterSeq, 500) }.getOrNull()
                val json = response?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (json == null) {
                    deadStreak++
                    break
                }
                deadStreak = 0
                val newEpoch = json.optLong("epoch")
                if (newEpoch != epoch) { // 探针换过 spool（重启/清库）→ 游标归零
                    epoch = newEpoch
                    afterSeq = 0L
                }
                val events = json.optJSONArray("events") ?: JSONArray()
                // 白名单内的应用：access 事件在此过滤；net 事件（uid:<uid> 占位）由
                // RealUsageRepository.insertNetEvents 在解析 uid→pkg 后按同一白名单过滤。
                val ex = exclusions()
                val rows = events.toAccessRows().filter { it.pkg !in ex }
                if (rows.isNotEmpty()) {
                    eventSink?.invoke(rows)
                    _state.update { it.copy(eventCount = it.eventCount + rows.size, lastSyncAt = System.currentTimeMillis()) }
                }
                val netRows = events.toNetRows()
                if (netRows.isNotEmpty()) {
                    netEventSink?.invoke(netRows)
                }
                // 常驻状态通知在每个同步节拍都刷新（含空批次），避免“已采集/最近同步”停留在旧缓存；
                // 通知内容不含时长，事件口径与库内一致，采集停止/进程被杀由 stop() 清除该通知。
                if (notifyPersistent) {
                    com.usageguard.notify.Notifier.postMonitorStatus(appContext, monitorStatusText())
                }
                afterSeq = json.optLong("last", afterSeq)
                prefs.edit().putLong(KEY_EPOCH, epoch).putLong(KEY_SEQ, afterSeq).apply()
                // v1.3.0：权限试用到期自动恢复
                trialRestoreIfExpired()
                more = json.optBoolean("more", false)
            } while (more && _state.value.running)
            Log.w("UsageGuardPerf", "syncLoop batch ${System.currentTimeMillis() - batchStart}ms")
            if (!_state.value.running) break
            if (deadStreak >= 3) {
                _state.update { it.copy(running = false, problem = "探针已断开，采集已停止") }
                if (notifyPersistent && !StandbyMonitorService.isRunning(appContext)) {
                    com.usageguard.notify.Notifier.postMonitorIdleStatus(appContext)
                } else {
                    com.usageguard.notify.Notifier.clearMonitorStatus(appContext)
                }
                break
            }
            // 电池快照兜底：ACTION_BATTERY_CHANGED 动态接收器随进程存活采集；
            // 监控运行期间即使广播被系统抑制，也按节拍补记（60s 去重），保证 battery_snapshot 连续落库
            recordBatterySnapshotIfDue()
            // 应用使用限制：后台监控期间也按节拍用系统真实使用时长判断是否超限并提醒
            runCatching {
                com.usageguard.data.repo.UsageLimitReminder.checkAndNotify(
                    appContext,
                    quietNow = { inDndWindow() },
                )
            }
            delay(2_000L)
        }
    }

    /** 进程内 60s 去重的电池快照兜底（读粘性 ACTION_BATTERY_CHANGED 构造同构 intent 入库）。 */
    private var lastBatterySnapTs = 0L
    private fun recordBatterySnapshotIfDue(now: Long = System.currentTimeMillis()) {
        if (now - lastBatterySnapTs < 60_000L) return
        lastBatterySnapTs = now
        val dao = com.usageguard.data.repo.AppGraph.database?.usageDao() ?: return
        val sticky = appContext.registerReceiver(
            null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        ) ?: return
        val level = sticky.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        if (level < 0) return
        val status = sticky.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        val plugType = sticky.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
        val intent = android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED)
            .putExtra(android.os.BatteryManager.EXTRA_LEVEL, level)
            .putExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
            .putExtra(android.os.BatteryManager.EXTRA_STATUS, status)
            .putExtra(android.os.BatteryManager.EXTRA_PLUGGED, plugType)
        com.usageguard.data.repo.AppGraph.scope.launch { BatteryRecorder(dao).record(intent, now) }
    }

    private fun JSONArray.toAccessRows(): List<PermissionEvent> = buildList {
        for (i in 0 until length()) {
            val e = optJSONObject(i) ?: continue
            if (e.optString("kind") != "access") continue
            val pkg = e.optString("pkg")
            val op = e.optString("op")
            val t = e.optLong("t", 0L)
            if (pkg.isBlank() || op.isBlank() || t <= 0L) continue
            val state = e.optString("state")
            val foreground = state == "top" || state == "fg"
            add(PermissionEvent(pkg = pkg, op = op, timestamp = t, foreground = foreground))
        }
    }

    /**
     * 网络连接事件（探针 ConnectionWatcher，kind:"net"）：只有 uid 无 pkg，
     * 先用 "uid:<uid>" 占位，由 RealUsageRepository 入库前解析成真实应用或 "system:<uid>"。
     */
    private fun JSONArray.toNetRows(): List<NetEvent> = parseNetRows(this)

    /** 系统历史：读取系统自己保留的 AppOps 长期聚合（约一周，覆盖监测开始之前）。探针未连接返回 null。 */
    suspend fun fetchSystemHistory(sinceTime: Long = 0L, max: Int = 30): List<SysHistorySlot>? {
        val svc = probe.service.value ?: return null
        return runCatching { parseHistoricalOps(svc.readHistoricalOps(sinceTime, 0, max)) }.getOrNull()
    }

    /**
     * 权限管理 / 隐私仪表盘通道：直接走探针 Binder（shell 身份，Root/无线/Shizuku 统一）。
     * AppAccess 的 ops/capabilities 接受逗号分隔的 AppOps 短名（大写，无 android: 前缀）。
     */

    /** 批量读某应用各 AppOps 短名的当前模式（allow/ignore/deny/default）。探针未连接返回 null。 */
    suspend fun appOpsQuery(pkg: String, uid: Int, ops: List<String>): Map<String, String>? =
        withContext(Dispatchers.IO) {
            val svc = probe.service.value ?: return@withContext null
            if (ops.isEmpty()) return@withContext emptyMap()
            runCatching {
                val json = JSONObject(svc.appAccess(pkg, uid, "ops", ops.joinToString(","), false))
                val rows = json.optJSONArray("ops") ?: JSONArray()
                buildMap {
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONObject(i) ?: continue
                        val op = row.optString("op")
                        if (op.isNotEmpty()) put(op, row.optString("mode", "default"))
                    }
                }
            }.getOrNull()
        }

    /** 设置/恢复某应用单个 AppOps（deny=true 设为 ignore，false 恢复 allow）。系统限制返回 false。 */
    suspend fun appOpsSet(pkg: String, uid: Int, op: String, deny: Boolean, track: Boolean = true): Boolean =
        withContext(Dispatchers.IO) {
            // 优先 pm revoke/grant：走 PackageManager 运行时权限通道，可覆盖 MIUI 的 UID 级锁定
            //（appops set 对 UID 模式无效）。非运行时权限/无对应权限名时 pm 会失败 → 回退 appops。
            val perm = opRuntimePermission(op)
            val ok = if (perm != null &&
                runShell("pm ${if (deny) "revoke" else "grant"} --user 0 $pkg $perm")
            ) {
                true
            } else {
                runShell("cmd appops set --user 0 $pkg $op ${if (deny) "ignore" else "allow"}")
            }
            // pm revoke 只改 UID 模式，cmd appops query-op 不会列出；记录应用内发起的禁用，
            // 供隐私仪表盘真实统计；外部恢复后会在 appOpsOverview 校验时自动剔除。
            if (ok && track) updateManualDeny(pkg, op, deny)
            ok
        }

    private fun updateManualDeny(pkg: String, op: String, deny: Boolean) {
        val key = "$pkg|$op"
        val cur = prefs.getStringSet(KEY_MANUAL_DENY, emptySet()).orEmpty().toMutableSet()
        val changed = if (deny) cur.add(key) else cur.remove(key)
        if (changed) prefs.edit().putStringSet(KEY_MANUAL_DENY, cur).apply()
    }

    // ---- v1.3.0：权限试用模式（临时禁用，到期自动恢复）----

    /**
     * 临时禁用某应用的若干 AppOps（pm/appops 通道），并把到期时间记入本地。
     * 到期后由 syncLoop 周期检查并自动恢复为 allow。
     * @return 是否全部操作成功（部分成功时也已登记，到期仍会恢复）。
     */
    suspend fun trialDeny(pkg: String, ops: List<String>, minutes: Int): Boolean {
        val endTs = System.currentTimeMillis() + minutes.coerceIn(1, 24 * 60) * 60_000L
        val entries = prefs.getStringSet(KEY_TRIAL, emptySet()).orEmpty().toMutableSet()
        val uid = uidOf(pkg)
        var allOk = true
        for (op in ops) {
            if (!appOpsSet(pkg, uid, op, true, track = false)) allOk = false
            entries.removeAll { it.startsWith("$pkg|$op|") }
            entries.add("$pkg|$op|$endTs")
        }
        prefs.edit().putStringSet(KEY_TRIAL, entries).apply()
        return allOk
    }

    /** 到期检查：把已过期的试用项恢复为 allow 并清除登记（在 syncLoop 每轮调用）。 */
    suspend fun trialRestoreIfExpired() {
        val entries = prefs.getStringSet(KEY_TRIAL, emptySet()).orEmpty()
        if (entries.isEmpty()) return
        val now = System.currentTimeMillis()
        val keep = mutableSetOf<String>()
        var changed = false
        for (e in entries) {
            val parts = e.split("|")
            if (parts.size != 3) continue
            val endTs = parts[2].toLongOrNull() ?: continue
            if (endTs <= now) {
                appOpsSet(parts[0], uidOf(parts[0]), parts[1], false, track = false)
                changed = true
            } else {
                keep.add(e)
            }
        }
        if (changed) prefs.edit().putStringSet(KEY_TRIAL, keep).apply()
    }

    /** 当前试用项（pkg → 到期时间戳），供 UI 显示。 */
    fun activeTrials(): Map<String, Long> = prefs.getStringSet(KEY_TRIAL, emptySet()).orEmpty()
        .mapNotNull { e ->
            val p = e.split("|")
            if (p.size == 3) (p[0] to (p[2].toLongOrNull() ?: 0L)) else null
        }
        .toMap()

    /** 立即恢复某应用的试用禁用（全部登记项恢复为 allow 并清除登记）。 */
    suspend fun trialRestore(pkg: String) {
        val entries = prefs.getStringSet(KEY_TRIAL, emptySet()).orEmpty()
        val keep = mutableSetOf<String>()
        for (e in entries) {
            val p = e.split("|")
            if (p.size != 3) continue
            if (p[0] == pkg) appOpsSet(pkg, uidOf(pkg), p[1], false, track = false) else keep.add(e)
        }
        prefs.edit().putStringSet(KEY_TRIAL, keep).apply()
    }

    private fun uidOf(pkg: String): Int =
        runCatching { appContext.packageManager.getPackageUid(pkg, 0) }.getOrDefault(-1)

    /** 全局 AppOps 概览：各 op 当前被禁用的应用清单（ignore/deny/errored）。探针未连接返回 null。 */
    suspend fun appOpsOverview(): Map<String, List<String>>? =
        withContext(Dispatchers.IO) {
            val svc = probe.service.value ?: return@withContext null
            runCatching {
                val json = JSONObject(svc.capabilities(ALL_OPS_SHORT.joinToString(",")))
                val off = json.optJSONObject("opsOff") ?: JSONObject()
                buildMap {
                    for (op in ALL_OPS_SHORT) {
                        val pkgs = off.optJSONArray(op) ?: continue
                        val list = buildList {
                            for (i in 0 until pkgs.length()) {
                                val p = pkgs.optString(i)
                                if (p.isNotEmpty()) add(p)
                            }
                        }
                        if (list.isNotEmpty()) put(op, list)
                    }
                    // 试用禁用走 pm revoke，仅改 UID 模式，cmd appops query-op 不会列出；
                    // 合入未过期的试用登记，避免隐私仪表盘低估“已禁用”数量。
                    val now = System.currentTimeMillis()
                    for (e in prefs.getStringSet(KEY_TRIAL, emptySet()).orEmpty()) {
                        val parts = e.split("|")
                        if (parts.size != 3) continue
                        val endTs = parts[2].toLongOrNull() ?: continue
                        if (endTs <= now || parts[1] !in ALL_OPS_SHORT) continue
                        put(parts[1], ((get(parts[1]) ?: emptyList()) + parts[0]).distinct())
                    }
                    // 权限卡「禁用」同样走 pm revoke，仅改 UID 模式；合入应用内发起的禁用项，
                    // 并用探针实际状态校验，外部已恢复/已卸载应用的记录自动剔除。
                    val manual = prefs.getStringSet(KEY_MANUAL_DENY, emptySet()).orEmpty()
                    if (manual.isNotEmpty()) {
                        val kept = mutableSetOf<String>()
                        val grouped = manual.mapNotNull { e ->
                            val p = e.split("|")
                            if (p.size == 2 && p[1] in ALL_OPS_SHORT) p[0] to p[1] else null
                        }.groupBy({ it.first }, { it.second })
                        for ((pkg, ops) in grouped) {
                            val uid = uidOf(pkg)
                            if (uid < 0) continue
                            val modes = appOpsQuery(pkg, uid, ops)
                            for (op in ops) {
                                val mode = modes?.get(op)
                                if (modes != null && mode !in setOf("ignore", "deny", "errored")) continue
                                kept.add("$pkg|$op")
                                put(op, ((get(op) ?: emptyList()) + pkg).distinct())
                            }
                        }
                        if (kept != manual) prefs.edit().putStringSet(KEY_MANUAL_DENY, kept).apply()
                    }
                }
            }.getOrNull()
        }

    // ---- v1.4.0：应用管理 / 备份（批次 1，探针 Binder 直连，需监控运行中）----

    /**
     * 应用管理：disable/enable/suspend/unsuspend/uninstall/remove/restore/reinstall。
     * 返回探针结果 JSON（{"ok":bool,"output":text}），未连接返回 null。
     */
    suspend fun managePackage(action: String, pkg: String, keepData: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            val svc = probe.service.value ?: return@withContext null
            runCatching { svc.managePackage(action, pkg, 0, keepData, false) }.getOrNull()
        }

    /** 应用管理真实结果：Root 可用时直接以 root 执行并校验状态；否则走探针通道并按真实失败原因返回。 */
    suspend fun managePackageDetailed(action: String, pkg: String, keepData: Boolean = false): com.usageguard.data.repo.ManageResult =
        withContext(Dispatchers.IO) {
            if (root.ready || root.wasReady) {
                val cmd = when (action) {
                    "disable" -> "pm disable-user --user 0 $pkg"
                    "enable" -> "pm enable --user 0 $pkg"
                    "suspend" -> "pm suspend --user 0 $pkg"
                    "unsuspend" -> "pm unsuspend --user 0 $pkg"
                    "force_stop" -> "am force-stop --user 0 $pkg"
                    "uninstall" -> "pm uninstall --user 0 $pkg"
                    "remove" -> "pm uninstall --user 0 $pkg"
                    "restore" -> "cmd package install-existing --user 0 $pkg"
                    else -> return@withContext com.usageguard.data.repo.ManageResult(false, "不支持的操作：$action")
                }
                val r = root.asRoot(cmd, 30_000L)
                if (r != null) {
                    val out = r.output.trim()
                    val failLine = out.lineSequence().firstOrNull {
                        it.contains("Failure", true) || it.contains("Permission Denial", true) ||
                            it.contains("SecurityException", true) || it.contains("Exception", true) ||
                            it.contains("not found", true) || it.contains("Unknown package", true)
                    }
                    if (r.exitCode == 0 && failLine == null) {
                        if (verifyManagedState(pkg, action)) {
                            return@withContext com.usageguard.data.repo.ManageResult(true)
                        }
                        return@withContext com.usageguard.data.repo.ManageResult(false, "命令已执行但状态未生效（可能被系统策略或厂商保护拦截）")
                    }
                    val detail = failLine ?: out.lineSequence().firstOrNull().orEmpty()
                    val reason = when {
                        out.contains("Permission Denial", true) || out.contains("SecurityException", true) -> "权限不足"
                        out.contains("not found", true) || out.contains("Unknown package", true) -> "系统未找到该应用"
                        detail.isNotBlank() -> "Root 命令失败：${detail.take(120)}"
                        else -> "Root 命令执行失败（退出码 ${r.exitCode}）"
                    }
                    return@withContext com.usageguard.data.repo.ManageResult(false, reason)
                }
            }
            val svc = probe.service.value
                ?: return@withContext com.usageguard.data.repo.ManageResult(false, "未连接监控服务（请确认监控已开启）")
            val raw = runCatching { svc.managePackage(action, pkg, 0, keepData, false) }.getOrNull()
                ?: return@withContext com.usageguard.data.repo.ManageResult(false, "监控服务未响应")
            val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
                ?: return@withContext com.usageguard.data.repo.ManageResult(false, "监控服务返回无法解析")
            val ok = obj.optBoolean("ok", false)
            if (ok) {
                if (action != "force_stop" && !verifyManagedState(pkg, action)) {
                    return@withContext com.usageguard.data.repo.ManageResult(false, "操作未生效（系统未应用变更）")
                }
                return@withContext com.usageguard.data.repo.ManageResult(true)
            }
            val failure = obj.optString("failure", "")
            val output = obj.optString("output", "").trim()
            val reason = when (failure) {
                "PERMISSION_DENIED" -> "权限不足"
                "NOT_APPLIED" -> "操作未生效（系统未应用变更）"
                "UNVERIFIED" -> "无法确认操作是否生效"
                "POLICY_BLOCKED" -> "系统策略禁止该操作"
                "VENDOR_BLOCKED" -> "厂商系统限制拦截了该操作"
                "RESET_ONLY" -> "仅重置了应用，未能完成操作"
                else -> if (output.isNotBlank()) "失败：${output.lineSequence().firstOrNull()?.take(120)}" else "操作失败"
            }
            com.usageguard.data.repo.ManageResult(false, reason)
        }

    /** 操作后重新校验系统真实状态，不只相信命令退出码。 */
    private fun verifyManagedState(pkg: String, action: String): Boolean {
        val pm = appContext.packageManager
        return runCatching {
            when (action) {
                "disable" -> {
                    val setting = pm.getApplicationEnabledSetting(pkg)
                    setting == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                        setting == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        runCatching { !pm.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)
                }
                "enable" -> runCatching { pm.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)
                "uninstall", "remove" -> runCatching { pm.getApplicationInfo(pkg, 0) }.isFailure
                "restore" -> runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
                "suspend" -> Build.VERSION.SDK_INT >= 29 && pm.isPackageSuspended(pkg)
                "unsuspend" -> Build.VERSION.SDK_INT < 29 || !pm.isPackageSuspended(pkg)
                "force_stop" -> true
                else -> true
            }
        }.getOrDefault(false)
    }

    /** APK 备份清单（安装身份 + base/split 大小），供备份管理。探针未连接返回 null。 */
    suspend fun packageApks(pkg: String, uid: Int): String? =
        withContext(Dispatchers.IO) {
            val svc = probe.service.value ?: return@withContext null
            runCatching { svc.packageApks(pkg, uid) }.getOrNull()
        }

    /** 读取指定 APK 的只读流（备份用）。需先 packageApks 获取 index/token。探针未连接返回 null。 */
    suspend fun openPackageApk(pkg: String, uid: Int, index: Int, token: String): ParcelFileDescriptor? =
        withContext(Dispatchers.IO) {
            val svc = probe.service.value ?: return@withContext null
            runCatching { svc.openPackageApk(pkg, uid, index, token) }.getOrNull()
        }

    private fun buildConfigJson(): String {
        // 采集开关：关闭权限访问时不给探针订阅任何 op（探针不采集 access 事件）；
        // 关闭网络采集时 network.enabled=false（探针不启动 ConnectionWatcher）。
        val ops = JSONArray().apply { if (captureAccess) OPS.forEach { put(it) } }
        val spool = JSONObject().put("limitMb", 256)
        // 网络连接采集：开启（仅会话元数据，不请求 Perfetto packets 流量统计——本机不可用）
        val network = JSONObject().put("enabled", captureNet).put("intervalMs", 2000)
        return JSONObject()
            // 探针用该令牌在 PROBE_READY 广播中自证身份（ProbeService 读 config 的 probeToken 字段）
            .put("probeToken", probe.sessionToken)
            .put("ops", ops)
            .put("spool", spool)
            .put("network", network)
            .toString()
    }

    private companion object {
        const val TAG = "UsageGuardMonitor"
        const val PREFS = "usageguard_monitor"
        const val KEY_METHOD = "method"
        const val KEY_ADVANCED = "advanced_enabled"
        const val KEY_EPOCH = "epoch"
        const val KEY_SEQ = "after_seq"
        const val KEY_EXCLUSIONS = "exclusions"
        const val KEY_CAPTURE_ACCESS = "capture_access"
        const val KEY_CAPTURE_NET = "capture_net"
        const val KEY_CAPTURE_ABNORMAL = "capture_abnormal"
        const val KEY_AUTOSTART = "autostart"
        const val KEY_NOTIFY_PERSISTENT = "notify_persistent"
        const val KEY_NOTIFY_THRESHOLD = "notify_threshold"
        const val KEY_NOTIFY_DAILY_LIMIT = "notify_daily_limit"
        const val KEY_DND_START = "dnd_start"
        const val KEY_DND_END = "dnd_end"
        const val KEY_TRIAL = "trials"
        const val KEY_MANUAL_DENY = "manual_denied"
        const val DEFAULT_DND_START = "23:00"
        const val DEFAULT_DND_END = "07:00"
        // 原生启动器只接受 /data/local/tmp 下的纯目录名（is_safe_dirname 拒绝路径分隔符）
        const val PREPARE_DIR = "com.usageguard"
        // 探针进程识别：app_process --nice-name 只改 ps 显示名，kernel comm 恒为 "main"，
        // 所以 pkill -x 匹配不到；探针的完整 cmdline = argv[0]（"usageguard_probe" / 旧版
        // "jiumi_probe"），必须用 pkill -f。
        //
        // 停止：先锚定精确 cmdline 杀探针本体（^…$，避免命中本命令包装进程——其 cmdline 里含
        // 本命令文本；无 startCommand 时不冲突）；再用 [_] 自排除模式杀旧探针的守护 supervisor
        // （sh，cmdline 含旧 startCommand 文本 "usageguard_probe" 子串；不锚定才能命中子串，
        // [_] 保证不命中本命令自身文本 "usageguard[_]probe"）。不杀 supervisor 的话它会在
        // 5s 内把探针重新拉起（probe.log: "monitor exited rc=143" → "monitor started …"）。
        const val STOP_COMMAND =
            "pkill -f '^usageguard_probe$' 2>/dev/null; pkill -f '^jiumi_probe$' 2>/dev/null; " +
            "pkill -f 'usageguard[_]probe' 2>/dev/null; pkill -f 'jiumi[_]probe' 2>/dev/null; true"
        // 说明：jiumi_probe 仅为旧版本遗留进程名，用于升级后清理残留探针，新版本不再使用该名称。

        // 启动前清理残留探针（复测问题：新安装/清数据后，上一会话的探针仍以 shell 进程存活，
        // 持锁并持续 offer 旧 config token，新会话永远无法回连 → 监控未运行）。
        // 用 pidof 按进程名（--nice-name=usageguard_probe 的 comm）精确匹配，不碰 cmdline：
        // `sh -c '<长脚本>'` 的启动 shell cmdline 嵌着 startCommand 全文，pkill -f 会把自己
        // TERM 掉（真机铁证 2026-12-21，TERM-AT-PREP）；pidof 只匹配 comm，启动 shell 名是
        // "sh" 不会被命中。sleep 1 等旧探针退出释放文件锁。旧探针的守护 supervisor 会在 5s
        // 后拉起旧探针，但新探针已持锁，旧探针 acquireLock 失败 → 向新探针 offer → rc=0 →
        // supervisor break，自然收敛。
        const val LAUNCH_CLEANUP =
            "pidof usageguard_probe | xargs -r kill 2>/dev/null; " +
            "pidof jiumi_probe | xargs -r kill 2>/dev/null; sleep 1; true"

        // 启动：前置不做任何 pkill。真机铁证（2026-12-21）：在
        // `sh -c '<长 shellScript>'` 形态下（cmdline 嵌着 startCommand 全文），启动命令里的
        // `pkill -f '^…probe$'` / `pkill -f '…[_]probe'` 会把 shell 自身 TERM 掉
        // （trap 捕获 TERM-AT-PREP，探针永不启动，90s 后误报未回连）；去掉 pkill 后探针正常
        // 存活并持续写事件。重复探针由探针自身的 offer 机制处理（新探针向持有者 offer，
        // 持有者自终止 rc=0，supervisor break 退出）。

        /**
         * 敏感权限访问集合（appops 全名，带 android: 前缀）。
         * 注意：AccessWatcher.watch() 用 strOpToOp 解析名称，短名（如 "FINE_LOCATION"）会解析失败被跳过，
         * 导致一个 op 都监测不到——必须使用完整名称。
         */
        val OPS = listOf(
            "android:fine_location", "android:coarse_location", "android:monitor_location",
            "android:wifi_scan", "android:nearby_wifi_devices", "android:bluetooth_scan",
            "android:bluetooth_connect", "android:access_media_location",
            "android:read_device_identifiers", "android:use_icc_auth_with_device_identifier",
            "android:read_phone_numbers", "android:read_phone_state", "android:read_contacts",
            "android:write_contacts", "android:get_accounts", "android:read_sms",
            "android:read_icc_sms", "android:receive_sms", "android:receive_mms",
            "android:receive_wap_push", "android:send_sms", "android:write_sms",
            "android:read_call_log", "android:write_call_log", "android:call_phone",
            "android:process_outgoing_calls", "android:read_calendar", "android:write_calendar",
            "android:camera", "android:record_audio", "android:phone_call_microphone",
            "android:phone_call_camera", "android:record_audio_output", "android:read_media_images",
            "android:read_media_video", "android:read_media_audio",
            "android:read_media_visual_user_selected", "android:read_external_storage",
            "android:write_external_storage", "android:manage_external_storage",
            "android:read_clipboard", "android:write_clipboard", "android:body_sensors",
            "android:activity_recognition", "android:get_usage_stats",
            "android:access_notifications", "android:access_accessibility", "android:activate_vpn",
            "android:system_alert_window"
        )
    }
}

/** 解析 "HH:mm" 为自零点起的分钟数；非法返回 null。 */
private fun parseHm(hhmm: String): Int? {
    val p = hhmm.split(':')
    if (p.size != 2) return null
    val h = p[0].toIntOrNull() ?: return null
    val m = p[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

/**
 * 解析探针 kind:"net" 事件（ConnectionWatcher schema：uid/proto/addr/port/state/t/end）。
 * 只保留会话元数据，pkg 以 "uid:<uid>" 占位，由 RealUsageRepository 入库前解析成应用包名。
 * 独立顶层函数便于单测直接覆盖。
 */
internal fun parseNetRows(json: JSONArray): List<NetEvent> = buildList {
    for (i in 0 until json.length()) {
        val e = json.optJSONObject(i) ?: continue
        if (e.optString("kind") != "net") continue
        val uid = e.optInt("uid", -1)
        val addr = e.optString("addr")
        val port = e.optInt("port", 0)
        val t = e.optLong("t", 0L)
        if (uid < 0 || addr.isBlank() || port <= 0 || t <= 0L) continue
        val proto = e.optString("proto").ifBlank { "tcp" }
        val state = e.optString("state")
        val foreground = state == "top" || state == "fg"
        add(
            NetEvent(
                pkg = "uid:$uid", remoteAddr = addr, port = port, proto = proto,
                startTime = t, endTime = maxOf(e.optLong("end", t), t), foreground = foreground,
            )
        )
    }
}
