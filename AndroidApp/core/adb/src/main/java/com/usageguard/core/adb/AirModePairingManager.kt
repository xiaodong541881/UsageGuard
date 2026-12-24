package com.usageguard.core.adb

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles wireless-debugging pairing and on-demand ADB shell connections.
 *
 * The connection only starts the shell-identity monitor, which continues after the connection ends.
 * A previously verified loopback listener may be reused when explicitly enabled. This class never
 * starts the system's classic TCP listener.
 */
class AirModePairingManager(
    private val context: Context,
    private val appScope: CoroutineScope,
    private val notificationController: AirModeNotificationController,
    private val log: PairingLog
) {
    enum class PairingState { IDLE, DISCOVERING, AWAITING_CODE, PAIRING, CONNECTING, CONNECTED }
    enum class PairingTrustState { UNPAIRED, PAIRED, PAIRING_REQUIRED }
    enum class PairingInput { NOTIFICATION, APP }

    data class ActiveAirEndpoint(val host: String, val port: Int, val source: String)

    private companion object {
        const val HEALTH_MARKER = "usageguard_adb_ready"
        const val HEALTH_COMMAND = "echo $HEALTH_MARKER"
        const val LOOPBACK_HOST = "127.0.0.1"
        const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
        const val CONNECT_SERVICE = "_adb-tls-connect._tcp"
        const val DISCOVERY_REFRESH_DELAY_MS = 8_000L
        const val DISCOVERY_RESTART_GAP_MS = 250L
        const val DISCOVERY_RESTART_COUNT = 2
        const val PAIRING_SERVICE_WAIT_MS = 20_000L
        const val PAIRING_TIMEOUT_MS = 20_000L
        const val KEY_REGISTRATION_DELAY_MS = 1_000L
        const val EARLY_CONNECT_WINDOW_MS = 30_000L
        const val EARLY_CONNECT_TIMEOUT_MS = 2_000
        const val CONNECT_TIMEOUT_MS = 25_000L
        const val CONNECT_WAIT_DEFAULT_MS = 10_000L
        const val CONNECT_WAIT_WHEN_OFF_MS = 3_000L
        const val CONNECT_WAIT_BEFORE_RESTORE_MS = 5_000L
        const val CONNECT_WAIT_AFTER_ENABLE_MS = 12_000L
        const val PREF_PAIRED = "adb_paired"
        const val PREF_PAIRING_REQUIRED = "adb_pairing_required"
        const val PREF_LAST_CONNECT_PORT = "adb_last_connect_port"
        const val PREF_PERSISTENCE = "adb_persistence"
        const val PREF_LOCAL_PORT = "adb_local_port"
        const val PREF_LOCAL_PORT_BOOT = "adb_local_port_boot"
        const val PREF_LOOPBACK_PORT = "adb_loopback_port"
        const val PREF_LOOPBACK_BOOT = "adb_loopback_boot"
        const val SOURCE_LOOPBACK = "loopback"
        const val SETTING_ADB_WIFI_ENABLED = "adb_wifi_enabled"
    }

    private val prefs = AdbPrefs.open(context, "usageguard_adb", "jiumi_adb")

    private val _persistenceEnabled = MutableStateFlow(prefs.getBoolean(PREF_PERSISTENCE, false))
    val persistenceEnabled: StateFlow<Boolean> = _persistenceEnabled.asStateFlow()

    val hasLocalAdbPort: Boolean get() = _persistenceEnabled.value && verifiedLoopbackPort() != null

    /**
     * Whether adbd may be restarted now. Opening or closing the local port restarts adbd and kills
     * every process it launched, including a detached monitor. Return false while a monitor runs so
     * the change can wait for a later start or stop.
     */
    @Volatile var adbdRestartAllowed: () -> Boolean = { true }

    /** An older version may have left a classic listener that still needs closing. */
    val localListenerClosePending: Boolean get() = savedLocalListenerPort() != null
    @Volatile private var autoReconnectPaused = true
    private val _state = MutableStateFlow(PairingState.IDLE)
    val state: StateFlow<PairingState> = _state.asStateFlow()
    private val _pairingTrustState = MutableStateFlow(initialTrustState())
    val pairingTrustState: StateFlow<PairingTrustState> = _pairingTrustState.asStateFlow()
    val isPairingRequired: Boolean
        get() = _pairingTrustState.value == PairingTrustState.PAIRING_REQUIRED
    val isShellReady: Boolean
        get() = _state.value == PairingState.CONNECTED && activeConnection != null
    /** True when the active ADB shell runs as uid 0 (for example `adb root` or a rooted OEM ROM). */
    val isRootShell: Boolean
        get() = activeShellUid == AdbShellResult.ANDROID_ROOT_UID

    // Blocking shell reads use recyclable daemon threads so a timed-out read cannot pin a caller.
    private val shellExecutor = Executors.newCachedThreadPool { task ->
        Thread(task, "adb-shell-timeout").apply { isDaemon = true }
    }

    private val _failure = MutableStateFlow<AirPairingFailure?>(null)
    val failure: StateFlow<AirPairingFailure?> = _failure.asStateFlow()

    val isPreviouslyPaired: Boolean
        get() = _pairingTrustState.value == PairingTrustState.PAIRED && privateKeyFile().exists()

    private var pairingEndpoints = emptyList<InetSocketAddress>()
    private var pairingClient: AirPairingClient? = null
    @Volatile private var activeConnection: AirAdbClient? = null
    @Volatile private var activeEndpoint: ActiveAirEndpoint? = null
    @Volatile private var activeShellUid: Int? = null
    private var pairingTimeoutJob: Job? = null
    private var serviceWaitJob: Job? = null
    private var pendingCode: String? = null
    @Volatile private var inputChannel = PairingInput.NOTIFICATION
    // Before a callback arrives at process start, Wi-Fi availability is unknown.
    @Volatile private var wifiAvailable: Boolean? = null
    private val _wirelessTransportReady = MutableStateFlow(false)
    val wirelessTransportReady: StateFlow<Boolean> = _wirelessTransportReady.asStateFlow()

    // Manager callbacks, attempt completion and cancellation are serialized on this instance.
    private val nsdResolver = AirNsdResolver()
    private var pairingDiscovery: AirMdnsDiscovery? = null
    private var discoveryRefreshJob: Job? = null
    private var discoverySerial = 0L
    private var pairingAttemptSerial = 0L
    private var earlyConnectDiscovery: AirMdnsDiscovery? = null
    private var earlyConnectTimeoutJob: Job? = null
    private var earlyConnectCache: EarlyConnectResult? = null
    @Volatile private var wifiGeneration = 0L
    private var connectDiscovery: AirMdnsDiscovery? = null
    private var connectScanJob: Job? = null
    private var connectingClient: AirAdbClient? = null
    private val connectLock = Mutex()
    private val connectSerial = AtomicLong()

    private data class EarlyConnectResult(val wifiGeneration: Long, val endpoints: List<InetSocketAddress>)

    private class ConnectAttemptState {
        @Volatile var stage = "connection_discovery"
        @Volatile var foundEndpoint = false

        fun failure() = AirAdbConnectionFailurePolicy.endpointFailure(foundEndpoint)
    }

    init {
        if (isPairingRequired) {
            prefs.edit()
                .remove(PREF_PAIRED)
                .remove(PREF_LAST_CONNECT_PORT)
                .putBoolean(PREF_PAIRING_REQUIRED, true)
                .apply()
            _failure.value = AirPairingFailure.PAIRING_REQUIRED
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(SETTING_ADB_WIFI_ENABLED),
                false,
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) = onWirelessDebuggingChanged()
                }
            )
        }.onFailure {
            log.event("could not observe Wireless debugging availability: ${it.javaClass.simpleName}")
        }
    }

    private fun privateKeyFile(): File = File(context.filesDir, "adb_key")
    private fun publicKeyFile(): File = File(context.filesDir, "adb_key.pub")

    private fun initialTrustState(): PairingTrustState = when {
        prefs.getBoolean(PREF_PAIRING_REQUIRED, false) -> PairingTrustState.PAIRING_REQUIRED
        prefs.getBoolean(PREF_PAIRED, false) && privateKeyFile().exists() -> PairingTrustState.PAIRED
        prefs.getBoolean(PREF_PAIRED, false) -> PairingTrustState.PAIRING_REQUIRED
        else -> PairingTrustState.UNPAIRED
    }

    private fun loadOrCreateAdbKey(replaceInvalidKey: Boolean = false): AirAdbKey =
        AirAdbKey.loadOrCreate(privateKeyFile(), publicKeyFile(), replaceInvalidKey) { error ->
            log.event("local ADB key rejected: ${error.diagnostic}")
        }

    /**
     * Starts searching for the system pairing dialog, or switches an active search to [input]. An
     * active search keeps its endpoint; a quiet search is started again.
     */
    @Synchronized
    private fun startDiscovery(input: PairingInput): Boolean {
        if (_state.value in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE)) {
            if (input == PairingInput.APP) {
                if (inputChannel != input) {
                    inputChannel = input
                    notificationController.cancel()
                    _failure.value = null
                }
            } else {
                if (!showCodeNotification(alert = false)) return false
                inputChannel = input
            }
            resumeQuietSearch()
            startEarlyConnectDiscovery()
            return true
        }
        if (_state.value != PairingState.IDLE) return false
        if (input == PairingInput.NOTIFICATION) {
            val availability = notificationController.availability()
            if (availability != AirPairingNotificationAvailability.AVAILABLE) {
                _failure.value = notificationFailure(availability)
                log.event("pairing discovery withheld: notification=${availability.name.lowercase()}")
                return false
            }
        }
        autoReconnectPaused = false
        _failure.value = null
        pendingCode = null
        pairingEndpoints = emptyList()
        stopConnectAttempt()
        inputChannel = input
        _state.value = PairingState.DISCOVERING
        log.pairingEvent(
            "pairing discovery started input=${input.name.lowercase()} wireless=${isWirelessDebuggingEnabled()}"
        )
        if (input == PairingInput.APP) {
            notificationController.cancel()
        } else if (!showCodeNotification(alert = false)) {
            // Prepare silent RemoteInput while foreground so it still works if the app is frozen.
            // Alert only after discovering the service opened by the system pairing-code dialog.
            return false
        }
        startPairingDiscovery()
        startEarlyConnectDiscovery()
        return true
    }

    private fun resumeQuietSearch() {
        if (_state.value == PairingState.DISCOVERING && pendingCode == null &&
            discoveryRefreshJob?.isActive != true
        ) {
            startPairingDiscovery()
        }
    }

    private fun lookingForEndpoint(): Boolean =
        pairingEndpoints.isEmpty() && (_state.value == PairingState.DISCOVERING ||
            (_state.value == PairingState.PAIRING && pendingCode != null))

    private fun startPairingDiscovery() {
        discoveryRefreshJob?.cancel()
        installPairingDiscovery()
        discoveryRefreshJob = appScope.launch {
            repeat(DISCOVERY_RESTART_COUNT) {
                delay(DISCOVERY_REFRESH_DELAY_MS)
                synchronized(this@AirModePairingManager) {
                    if (!isActive || !lookingForEndpoint()) return@launch
                    discoverySerial++
                    pairingDiscovery?.stop()
                    pairingDiscovery = null
                }
                delay(DISCOVERY_RESTART_GAP_MS)
                synchronized(this@AirModePairingManager) {
                    if (!isActive || !lookingForEndpoint()) return@launch
                    installPairingDiscovery()
                }
            }
            delay(DISCOVERY_REFRESH_DELAY_MS)
            synchronized(this@AirModePairingManager) {
                // Release the listener and multicast lock. Keep DISCOVERING because no dialog was found;
                // reopening Wireless debugging or submitting a code starts listening again.
                if (isActive && _state.value == PairingState.DISCOVERING && pendingCode == null) {
                    stopPairingDiscovery()
                    log.event("pairing discovery paused without an endpoint")
                }
            }
        }
    }

    private fun installPairingDiscovery() {
        val serial = ++discoverySerial
        pairingDiscovery?.stop()
        pairingDiscovery = AirMdnsDiscovery(
            context = context,
            appScope = appScope,
            serviceType = PAIRING_SERVICE,
            onResolved = { endpoints ->
                synchronized(this) {
                    if (serial != discoverySerial || !lookingForEndpoint()) return@AirMdnsDiscovery
                    val code = pendingCode
                    if (code != null) {
                        runPairing(endpoints, code, rediscoverOnEndpointFailure = false)
                    } else {
                        pairingEndpoints = endpoints
                        enterAwaitingCode()
                    }
                }
            },
            onDiagnostic = { detail -> log.pairingEvent("stage=pairing_discovery $detail") },
            resolver = nsdResolver
        ).also { it.start() }
    }

    private fun stopPairingDiscovery() {
        discoverySerial++
        discoveryRefreshJob?.cancel()
        discoveryRefreshJob = null
        pairingDiscovery?.stop()
        pairingDiscovery = null
    }

    /** Watches the connection advertisement during pairing; TCP opens only in the later connect phase. */
    private fun startEarlyConnectDiscovery() {
        if (earlyConnectDiscovery != null || wifiAvailable == false) return
        lateinit var listener: AirMdnsDiscovery
        listener = AirMdnsDiscovery(
            context = context,
            appScope = appScope,
            serviceType = CONNECT_SERVICE,
            resolver = nsdResolver,
            onResolved = { endpoints ->
                synchronized(this) {
                    if (earlyConnectDiscovery === listener && isPairingBusy() &&
                        earlyConnectCache?.endpoints != endpoints
                    ) {
                        earlyConnectCache = EarlyConnectResult(wifiGeneration, endpoints)
                        log.pairingEvent(
                            "stage=connection_discovery cached_while_pairing port=${endpoints.first().port}"
                        )
                    }
                }
            },
            onDiagnostic = { detail -> log.pairingEvent("stage=connection_discovery early $detail") },
            onLocalServiceLost = {
                synchronized(this) {
                    if (earlyConnectDiscovery === listener) {
                        stopEarlyDiscovery()
                        log.pairingEvent("stage=connection_discovery early_service_lost")
                    }
                }
            }
        )
        earlyConnectDiscovery = listener
        listener.start()
        earlyConnectTimeoutJob = appScope.launch {
            delay(EARLY_CONNECT_WINDOW_MS)
            synchronized(this@AirModePairingManager) {
                if (earlyConnectDiscovery === listener) stopEarlyDiscovery()
            }
        }
    }

    private fun stopEarlyDiscovery() {
        earlyConnectTimeoutJob?.cancel()
        earlyConnectTimeoutJob = null
        earlyConnectDiscovery?.stop()
        earlyConnectDiscovery = null
        earlyConnectCache = null
    }

    private fun isPairingBusy(): Boolean =
        _state.value in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE, PairingState.PAIRING)

    /**
     * Called when Wireless debugging is opened for pairing. Its code dialog gets a new port each
     * time, so a previously found endpoint is dropped and discovery restarts.
     */
    @Synchronized
    fun preparePairingSettings() {
        if (_state.value !in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE) ||
            pendingCode != null
        ) return
        if (inputChannel == PairingInput.NOTIFICATION && !showCodeNotification(alert = false)) return
        pairingEndpoints = emptyList()
        _state.value = PairingState.DISCOVERING
        startPairingDiscovery()
        startEarlyConnectDiscovery()
    }

    @Synchronized
    fun stopDiscovery() {
        if (!isPairingBusy()) return
        autoReconnectPaused = true
        clearAttempt()
        stopEarlyDiscovery()
        _failure.value = AirPairingFailure.PAIRING_REQUIRED.takeIf { isPairingRequired }
        notificationController.cancel()
        _state.value = PairingState.IDLE
    }

    /** Leaving the in-app keypad ends a search it started, but not an already submitted code. */
    @Synchronized
    fun stopInAppPairing() {
        if (inputChannel == PairingInput.APP && pendingCode == null &&
            _state.value in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE)
        ) stopDiscovery()
    }

    private fun clearAttempt() {
        pairingAttemptSerial++
        pairingTimeoutJob?.cancel()
        pairingTimeoutJob = null
        pairingClient?.runCatching { close() }
        pairingClient = null
        serviceWaitJob?.cancel()
        serviceWaitJob = null
        pendingCode = null
        pairingEndpoints = emptyList()
        stopPairingDiscovery()
    }

    /**
     * Opens an ADB shell with the trusted key. [restoreWirelessDebugging] turns the system switch
     * back on and is only for an explicit user request; background paths never change it.
     */
    @Synchronized
    fun reconnect(restoreWirelessDebugging: Boolean): Boolean {
        if (!isPreviouslyPaired) return false
        if (isShellReady) return true
        if (_state.value != PairingState.IDLE) return _state.value == PairingState.CONNECTING
        autoReconnectPaused = false
        if (wifiAvailable == false && !hasLocalAdbPort) {
            _failure.value = AirPairingFailure.WIFI_UNAVAILABLE
            return false
        }
        _failure.value = null
        _state.value = PairingState.CONNECTING
        startConnectDiscovery(restoreWirelessDebugging)
        return true
    }

    @Synchronized
    fun onWifiNetworkChanged(trigger: String, wifiNowAvailable: Boolean) {
        val changed = wifiAvailable != wifiNowAvailable
        wifiAvailable = wifiNowAvailable
        wifiGeneration++
        if (isPairingBusy()) {
            stopEarlyDiscovery()
            startEarlyConnectDiscovery()
        }
        if (!changed) return
        updateWirelessTransportReady()
        if (!isPreviouslyPaired || autoReconnectPaused || isPairingBusy()) return
        log.event(
            "wifi transport changed trigger=${trigger.take(40)} available=$wifiNowAvailable state=${_state.value}"
        )
        // The local channel does not depend on Wi-Fi; an active or opening local shell continues.
        if (hasLocalAdbPort &&
            (activeEndpoint?.source == SOURCE_LOOPBACK || _state.value == PairingState.CONNECTING)
        ) {
            if (!wifiNowAvailable && _failure.value == AirPairingFailure.WIFI_UNAVAILABLE) {
                _failure.value = null
            }
            return
        }
        stopConnectAttempt()
        markShellDown("Wi-Fi transport changed")
        if (wifiNowAvailable || hasLocalAdbPort) {
            _failure.value = null
            _state.value = PairingState.CONNECTING
            startConnectDiscovery(restoreWirelessDebugging = false)
        } else {
            _failure.value = AirPairingFailure.WIFI_UNAVAILABLE
        }
    }

    fun hasSecureSettingsPermission(): Boolean =
        context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    @Synchronized
    private fun onWirelessDebuggingChanged() {
        updateWirelessTransportReady()
        if (!isPairingBusy()) return
        when (isWirelessDebuggingEnabled()) {
            false -> stopEarlyDiscovery()
            true -> startEarlyConnectDiscovery()
            null -> Unit
        }
    }

    @Synchronized
    private fun updateWirelessTransportReady() {
        _wirelessTransportReady.value = wifiAvailable == true && isWirelessDebuggingEnabled() != false
    }

    fun isWirelessDebuggingEnabled(): Boolean? = readDebuggingFlag(SETTING_ADB_WIFI_ENABLED)

    private fun readDebuggingFlag(setting: String): Boolean? = runCatching {
        val value = Settings.Global.getInt(context.contentResolver, setting)
        when {
            value == 1 -> true
            // Android 17+ may redact debugging flags to 0 for third-party apps; 0 means unknown.
            Build.VERSION.SDK_INT >= 37 && value == 0 -> null
            else -> false
        }
    }.getOrNull()

    private fun restoreWirelessDebugging(): Boolean {
        if (!isPreviouslyPaired || wifiAvailable == false || !hasSecureSettingsPermission()) return false
        if (isWirelessDebuggingEnabled() == true) return true
        log.event("wireless debugging restored on user request")
        return runCatching {
            Settings.Global.putInt(context.contentResolver, SETTING_ADB_WIFI_ENABLED, 1)
        }.getOrDefault(false)
    }

    @Synchronized
    fun requestPairingFromNotification(session: String?, input: String?, hasResults: Boolean) {
        fun record(result: String) = log.pairingEvent(
            "pairing notification input result=$result has_results=$hasResults input_length=${input?.length ?: -1}"
        )
        if (inputChannel != PairingInput.NOTIFICATION || session == null ||
            session != notificationController.currentPairingSession()
        ) {
            record("stale_session")
            return
        }
        if (pendingCode != null ||
            _state.value in setOf(PairingState.PAIRING, PairingState.CONNECTING, PairingState.CONNECTED)
        ) {
            record("already_in_progress")
            return
        }
        val code = input?.trim()
        val failure = when {
            input == null -> AirPairingFailure.NOTIFICATION_INPUT_MISSING
            code == null || !isValidPairingCode(code) -> AirPairingFailure.INVALID_PAIRING_CODE
            else -> null
        }
        if (failure != null) {
            record(if (!hasResults) "missing_results" else if (input == null) "missing_field" else "invalid_input")
            _failure.value = failure
            notificationController.cancel()
            showCodeNotification(alert = true)
            return
        }
        if (_state.value == PairingState.IDLE && !isPreviouslyPaired) {
            autoReconnectPaused = false
            stopConnectAttempt()
            _state.value = PairingState.DISCOVERING
            record("session_restored")
        } else {
            record("received")
        }
        requestPairing(checkNotNull(code))
    }

    @Synchronized
    fun submitInAppPairingCode(code: String): Boolean {
        if (inputChannel != PairingInput.APP ||
            _state.value !in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE)
        ) return false
        if (!isValidPairingCode(code)) {
            _failure.value = AirPairingFailure.INVALID_PAIRING_CODE
            return false
        }
        log.pairingEvent("pairing app input received")
        requestPairing(code)
        return true
    }

    private fun isValidPairingCode(code: String) = code.length == 6 && code.all { it in '0'..'9' }

    private fun requestPairing(code: String) {
        if (_state.value !in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE)) {
            _failure.value = AirPairingFailure.PAIRING_REQUEST_UNAVAILABLE
            runCatching { notificationController.showPairingUnavailable() }
            return
        }
        _failure.value = null
        startEarlyConnectDiscovery()
        val endpoints = pairingEndpoints
        if (endpoints.isNotEmpty()) {
            runPairing(endpoints, code, rediscoverOnEndpointFailure = true)
        } else {
            awaitPairingService(code)
        }
    }

    private fun awaitPairingService(code: String) {
        pendingCode = code
        pairingEndpoints = emptyList()
        log.pairingEvent("pairing code received; waiting for the pairing endpoint")
        val serial = pairingAttemptSerial
        if (inputChannel == PairingInput.NOTIFICATION) {
            runCatching { notificationController.showPairingWaitingForService(PAIRING_SERVICE_WAIT_MS) }
        }
        // Show pairing while the dialog's endpoint is still being located.
        _state.value = PairingState.PAIRING
        if (discoveryRefreshJob?.isActive != true) startPairingDiscovery()
        serviceWaitJob?.cancel()
        serviceWaitJob = appScope.launch {
            delay(PAIRING_SERVICE_WAIT_MS)
            synchronized(this@AirModePairingManager) {
                if (pairingAttemptSerial == serial && pendingCode != null) {
                    awaitNewCode(
                        AirPairingFailure.PAIRING_SERVICE_NOT_FOUND,
                        "pairing endpoint discovery timed out after code submission"
                    )
                }
            }
        }
    }

    private fun enterAwaitingCode() {
        // A new dialog was found, so a failure from an earlier attempt no longer applies.
        _failure.value = null
        if (inputChannel == PairingInput.NOTIFICATION && !showCodeNotification(alert = true)) return
        stopPairingDiscovery()
        _state.value = PairingState.AWAITING_CODE
    }

    private fun showCodeNotification(alert: Boolean): Boolean {
        val result = notificationController.showPairingRequest(_failure.value, alert = alert)
        if (result.posted) return true
        log.event(
            "pairing code notification unavailable: ${result.availability.name.lowercase()} ${result.detail.take(160)}"
        )
        stopDiscovery()
        _failure.value = notificationFailure(result.availability)
        return false
    }

    private fun notificationFailure(availability: AirPairingNotificationAvailability): AirPairingFailure =
        when (availability) {
            AirPairingNotificationAvailability.PERMISSION_REQUIRED ->
                AirPairingFailure.NOTIFICATION_PERMISSION_REQUIRED
            AirPairingNotificationAvailability.APP_NOTIFICATIONS_DISABLED ->
                AirPairingFailure.APP_NOTIFICATIONS_DISABLED
            AirPairingNotificationAvailability.CHANNEL_DISABLED ->
                AirPairingFailure.NOTIFICATION_CHANNEL_DISABLED
            AirPairingNotificationAvailability.POST_FAILED,
            AirPairingNotificationAvailability.AVAILABLE -> AirPairingFailure.NOTIFICATION_POST_FAILED
        }

    /**
     * Ends a failed attempt and waits for a new code. The endpoint is dropped because a new code
     * means a new dialog and port; the state returns to DISCOVERING and listens again on the next
     * code or settings visit.
     */
    private fun awaitNewCode(failure: AirPairingFailure, diagnostic: String) {
        clearAttempt()
        stopEarlyDiscovery()
        _failure.value = failure
        _state.value = PairingState.DISCOVERING
        log.pairingEvent("failure=${failure.name} $diagnostic")
        if (inputChannel == PairingInput.NOTIFICATION) showCodeNotification(alert = true)
    }

    private fun runPairing(
        endpoints: List<InetSocketAddress>,
        code: String,
        rediscoverOnEndpointFailure: Boolean
    ) {
        clearAttempt()
        val serial = pairingAttemptSerial
        _failure.value = null
        if (inputChannel == PairingInput.NOTIFICATION) {
            runCatching { notificationController.showPairingSubmitted(PAIRING_TIMEOUT_MS) }
        }
        _state.value = PairingState.PAIRING
        pairingTimeoutJob = appScope.launch {
            delay(PAIRING_TIMEOUT_MS)
            synchronized(this@AirModePairingManager) {
                if (pairingAttemptSerial == serial) {
                    awaitNewCode(
                        AirPairingFailure.PAIRING_TIMEOUT,
                        "pairing timed out waiting for the system service"
                    )
                }
            }
        }
        appScope.launch(Dispatchers.IO) {
            var stage = "local_key"
            val outcome = runCatching {
                synchronized(this@AirModePairingManager) {
                    if (pairingAttemptSerial != serial) return@launch
                }
                val key = loadOrCreateAdbKey(replaceInvalidKey = true)
                for ((index, endpoint) in endpoints.withIndex()) {
                    val client = synchronized(this@AirModePairingManager) {
                        if (pairingAttemptSerial != serial) return@launch
                        AirPairingClient(endpoint, code, key) { step ->
                            stage = step
                            log.pairingEvent(
                                "pairing stage=$step address=${endpoint.address.localAdbAddressKind()} port=${endpoint.port}"
                            )
                        }.also { pairingClient = it }
                    }
                    try {
                        return@runCatching client.pair()
                    } catch (error: PairingEndpointException) {
                        if (index == endpoints.lastIndex) throw error
                    }
                }
                error("No pairing endpoints")
            }
            synchronized(this@AirModePairingManager) {
                if (pairingAttemptSerial != serial) return@launch
                val error = outcome.exceptionOrNull()
                when {
                    outcome.getOrNull() == true -> {
                        val cached = earlyConnectCache
                        stopEarlyDiscovery()
                        clearAttempt()
                        markTrusted()
                        log.pairingEvent("pairing accepted; connecting to ADB")
                        if (inputChannel == PairingInput.NOTIFICATION) {
                            runCatching { notificationController.showPairingConnecting() }
                        }
                        _state.value = PairingState.CONNECTING
                        startConnectDiscovery(
                            restoreWirelessDebugging = false,
                            afterPairing = true,
                            earlyCandidates = cached
                        )
                    }
                    error is PairingEndpointException && rediscoverOnEndpointFailure -> {
                        clearAttempt()
                        log.pairingEvent("previously discovered pairing endpoint unavailable; rediscovering")
                        awaitPairingService(code)
                    }
                    else -> {
                        val failure = when {
                            error == null -> AirPairingFailure.PAIRING_REJECTED
                            error is SocketTimeoutException || error.cause is SocketTimeoutException ->
                                AirPairingFailure.PAIRING_TIMEOUT
                            stage == "local_key" || error is InvalidAdbPrivateKeyException ->
                                AirPairingFailure.PAIRING_KEY_UNAVAILABLE
                            stage == "tcp" -> AirPairingFailure.PAIRING_CONNECTION_FAILED
                            else -> AirPairingFailure.PAIRING_HANDSHAKE_FAILED
                        }
                        awaitNewCode(
                            failure,
                            "pairing failed stage=$stage error=${error?.javaClass?.simpleName} cause=${error?.cause?.javaClass?.simpleName}"
                        )
                    }
                }
            }
        }
    }

    fun pairingDiagnostics(): String = log.pairingDiagnostics()

    private fun adbWifiPort(): Int? = runCatching {
        Settings.Global.getString(context.contentResolver, "adb_wifi_port")
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }
    }.getOrNull() ?: readAdbPortProperty("service.adb.tls.port")

    private fun connectionBlockedByPairing(): Boolean =
        !isPreviouslyPaired ||
            _state.value in setOf(PairingState.DISCOVERING, PairingState.AWAITING_CODE, PairingState.PAIRING)

    @Synchronized
    private fun failConnection(serial: Long, failure: AirPairingFailure, diagnostic: String) {
        if (!isCurrentConnect(serial)) return
        autoReconnectPaused = true
        stopConnectAttempt()
        _failure.value = failure
        _state.value = PairingState.IDLE
        log.pairingEvent("failure=${failure.name} $diagnostic")
        runCatching { notificationController.showConnectionFailure(failure) }
    }

    @Synchronized
    private fun requirePairing(serial: Long, diagnostic: String) {
        if (!isCurrentConnect(serial)) return
        autoReconnectPaused = true
        stopConnectAttempt()
        prefs.edit()
            .remove(PREF_PAIRED)
            .remove(PREF_LAST_CONNECT_PORT)
            .putBoolean(PREF_PAIRING_REQUIRED, true)
            .apply()
        _pairingTrustState.value = PairingTrustState.PAIRING_REQUIRED
        _failure.value = AirPairingFailure.PAIRING_REQUIRED
        _state.value = PairingState.IDLE
        log.pairingEvent("failure=PAIRING_REQUIRED $diagnostic")
        runCatching { notificationController.showPairingRequired() }
    }

    private fun markTrusted(connectPort: Int? = null) {
        val editor = prefs.edit().putBoolean(PREF_PAIRED, true).remove(PREF_PAIRING_REQUIRED)
        if (connectPort != null) editor.putInt(PREF_LAST_CONNECT_PORT, connectPort)
        editor.apply()
        _pairingTrustState.value = PairingTrustState.PAIRED
    }

    private fun isCurrentConnect(serial: Long): Boolean =
        serial == connectSerial.get() && _state.value == PairingState.CONNECTING

    private fun stopConnectAttempt() {
        connectSerial.incrementAndGet()
        connectScanJob?.cancel()
        connectScanJob = null
        connectingClient?.abort()
        connectingClient = null
        connectDiscovery?.stop()
        connectDiscovery = null
    }

    @Synchronized
    private fun markShellDown(message: String, connection: AirAdbClient? = activeConnection) {
        if (connection !== activeConnection) {
            connection?.close()
            return
        }
        activeConnection?.close()
        activeConnection = null
        activeEndpoint = null
        activeShellUid = null
        if (_state.value == PairingState.CONNECTED || _state.value == PairingState.CONNECTING) {
            _state.value = PairingState.IDLE
        }
        log.event("shell down: ${message.take(200)}")
    }

    private suspend fun connectTo(
        host: String,
        port: Int,
        source: String,
        serial: Long,
        key: AirAdbKey,
        allowLocalAuthorization: Boolean,
        progress: ConnectAttemptState,
        socketTimeoutMs: Int?
    ): Boolean = connectLock.withLock {
        val local = source == SOURCE_LOOPBACK
        val connection = synchronized(this) {
            if (!isCurrentConnect(serial)) return@withLock false
            AirAdbClient(
                host,
                port,
                key,
                allowUserAuthorization = local && allowLocalAuthorization,
                requireTls = !local
            ).also { client ->
                client.onConnectStage = { stage -> progress.stage = stage }
                client.probeSocketTimeoutMs = socketTimeoutMs
                connectingClient = client
            }
        }
        try {
            connection.connect()
            currentCoroutineContext().ensureActive()
            progress.stage = "shell_health"
            val health = runCatching { connection.shell(HEALTH_COMMAND) }.getOrElse { error ->
                if (!local) {
                    failConnection(
                        serial,
                        AirPairingFailure.ADB_HEALTH_CHECK_FAILED,
                        "stage=shell_health error=${error::class.java.simpleName}"
                    )
                }
                return@withLock false
            }
            if (health.exitCode != 0 ||
                health.output.lineSequence().none { it.trim() == HEALTH_MARKER }
            ) {
                if (!local) {
                    failConnection(
                        serial,
                        AirPairingFailure.ADB_HEALTH_RESPONSE_MISSING,
                        "stage=shell_health reason=missing_marker"
                    )
                }
                return@withLock false
            }
            progress.stage = "shell_identity"
            val identity = runCatching { connection.shell("id -u") }.getOrElse { error ->
                if (!local) {
                    failConnection(
                        serial,
                        AirPairingFailure.ADB_IDENTITY_CHECK_FAILED,
                        "stage=shell_identity error=${error::class.java.simpleName}"
                    )
                }
                return@withLock false
            }
            val uid = identity.uid
            if (!identity.isSupportedUid) {
                val failure = if (uid == null) {
                    AirPairingFailure.ADB_IDENTITY_RESPONSE_MISSING
                } else {
                    AirPairingFailure.ADB_WRONG_IDENTITY
                }
                val diagnostic =
                    "stage=shell_identity reason=unexpected_uid source=$source uid=$uid exit=${identity.exitCode}"
                if (local) forgetLoopbackPort()
                if (!local || wifiAvailable == false) failConnection(serial, failure, diagnostic)
                else log.event(diagnostic)
                return@withLock false
            }
            currentCoroutineContext().ensureActive()
            val loopback = if (local || _persistenceEnabled.value) loopbackPort(connection) else null
            synchronized(this) {
                if (!isCurrentConnect(serial)) return@withLock false
                if (local && loopback != port) {
                    forgetLoopbackPort()
                    return@withLock false
                }
                if (!local && _persistenceEnabled.value) {
                    val boot = bootCount()
                    if (loopback == null || boot < 0) {
                        forgetLoopbackPort()
                    } else {
                        prefs.edit()
                            .putInt(PREF_LOOPBACK_PORT, loopback)
                            .putInt(PREF_LOOPBACK_BOOT, boot)
                            .apply()
                    }
                }
                activeConnection = connection
                activeEndpoint = ActiveAirEndpoint(host, port, source)
                activeShellUid = uid
                markTrusted(connectPort = port.takeUnless { local })
                _failure.value = null
                log.pairingEvent("ADB shell connected source=$source uid=$uid")
                runCatching { notificationController.showPairingSucceeded() }
                _state.value = PairingState.CONNECTED
                true
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!local && AirAdbConnectionFailurePolicy.requiresPairing(error)) throw error
            if (isCurrentConnect(serial)) {
                log.pairingEvent(
                    "stage=${progress.stage} source=$source port=$port error=${error.javaClass.simpleName}"
                )
            }
            false
        } finally {
            synchronized(this) {
                if (connectingClient === connection) connectingClient = null
                if (activeConnection !== connection) connection.close()
            }
        }
    }

    private fun startConnectDiscovery(
        restoreWirelessDebugging: Boolean,
        afterPairing: Boolean = false,
        earlyCandidates: EarlyConnectResult? = null
    ) {
        if (connectionBlockedByPairing() || autoReconnectPaused) return
        stopConnectAttempt()
        val serial = connectSerial.get()
        val progress = ConnectAttemptState()
        connectScanJob = appScope.launch(Dispatchers.IO) {
            val timeout = launch {
                delay(CONNECT_TIMEOUT_MS)
                failConnection(serial, progress.failure(), "stage=${progress.stage} reason=timeout")
            }
            try {
                // Android persists the newly authorized key after the pairing exchange completes.
                if (afterPairing) delay(KEY_REGISTRATION_DELAY_MS)
                connectAvailableEndpoint(
                    serial,
                    restoreWirelessDebugging,
                    afterPairing,
                    earlyCandidates,
                    progress
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: InvalidAdbPrivateKeyException) {
                requirePairing(serial, "stage=local_key reason=invalid")
            } catch (error: Exception) {
                failConnection(
                    serial,
                    AirPairingFailure.ADB_CONNECTION_FAILED,
                    "stage=${progress.stage} error=${error.javaClass.simpleName}"
                )
            } finally {
                timeout.cancel()
                synchronized(this@AirModePairingManager) {
                    if (serial == connectSerial.get()) {
                        connectDiscovery?.stop()
                        connectDiscovery = null
                        connectScanJob = null
                    }
                }
            }
        }
    }

    private suspend fun connectAvailableEndpoint(
        serial: Long,
        restoreWirelessDebugging: Boolean,
        afterPairing: Boolean,
        earlyCandidates: EarlyConnectResult?,
        progress: ConnectAttemptState
    ) {
        val key by lazy {
            progress.stage = "local_key"
            loadOrCreateAdbKey()
        }
        var mayRetryAuthorization = afterPairing
        var rejectedSource: String? = null
        suspend fun tryEndpoint(
            host: String,
            port: Int,
            source: String,
            currentEndpoint: Boolean = false,
            early: Boolean = false
        ): Boolean {
            if (currentEndpoint || early) progress.foundEndpoint = true
            while (isCurrentConnect(serial)) {
                currentCoroutineContext().ensureActive()
                try {
                    return connectTo(
                        host,
                        port,
                        source,
                        serial,
                        key,
                        allowLocalAuthorization = restoreWirelessDebugging,
                        progress = progress,
                        socketTimeoutMs = EARLY_CONNECT_TIMEOUT_MS.takeIf { early }
                    )
                } catch (error: Exception) {
                    if (!AirAdbConnectionFailurePolicy.requiresPairing(error)) throw error
                    log.pairingEvent("stage=adb_authorization source=$source port=$port reason=rejected")
                    if (!mayRetryAuthorization || early) {
                        if (currentEndpoint) rejectedSource = source
                        return false
                    }
                    mayRetryAuthorization = false
                    log.pairingEvent("waiting for Android to register the newly paired key")
                    delay(KEY_REGISTRATION_DELAY_MS)
                }
            }
            return false
        }

        val localPort = verifiedLoopbackPort()?.takeIf { _persistenceEnabled.value }
        if (localPort != null && tryEndpoint(LOOPBACK_HOST, localPort, SOURCE_LOOPBACK)) return
        if (wifiAvailable == false) {
            val failure = if (localPort == null) {
                AirPairingFailure.WIFI_UNAVAILABLE
            } else {
                AirPairingFailure.LOCAL_ADB_CONNECTION_FAILED
            }
            failConnection(serial, failure, "stage=wireless_transport reason=wifi_unavailable")
            return
        }
        currentCoroutineContext().ensureActive()
        val wirelessEnabled = isWirelessDebuggingEnabled()
        var turnedOn = restoreWirelessDebugging && wirelessEnabled == false && restoreWirelessDebugging()
        val settingsPort = adbWifiPort()
        val ports = AirAdbPortPolicy.connectPorts(
            lastPort = prefs.getInt(PREF_LAST_CONNECT_PORT, -1).takeIf { it in 1..65535 },
            settingsPort = settingsPort
        )
        // A working saved loopback port needs neither mDNS nor a multicast lock.
        for (port in ports) {
            if (tryEndpoint(
                    LOOPBACK_HOST,
                    port,
                    "known_port_loopback",
                    currentEndpoint = port == settingsPort
                )
            ) return
        }
        val advertised = Channel<List<InetSocketAddress>>(Channel.CONFLATED)
        synchronized(this) {
            if (!isCurrentConnect(serial)) return
            connectDiscovery = AirMdnsDiscovery(
                context = context,
                appScope = appScope,
                serviceType = CONNECT_SERVICE,
                onResolved = { advertised.trySend(it) },
                onLocalPortFound = { progress.foundEndpoint = true },
                onDiagnostic = { detail -> log.pairingEvent("stage=connection_discovery $detail") },
                resolver = nsdResolver
            ).also { it.start() }
        }
        if (ports.isNotEmpty()) {
            for (address in localWifiAddresses(context)) {
                val host = address.hostAddress ?: continue
                for (port in ports) {
                    if (tryEndpoint(host, port, "known_port_wifi", currentEndpoint = port == settingsPort)) {
                        return
                    }
                }
            }
        }
        if (earlyCandidates != null) {
            for (endpoint in earlyCandidates.endpoints) {
                if (earlyCandidates.wifiGeneration != wifiGeneration) break
                val host = endpoint.address.hostAddress ?: continue
                val source = "pairing_mdns_${endpoint.address.localAdbAddressKind()}"
                if (tryEndpoint(host, endpoint.port, source, early = true)) return
            }
        }
        progress.stage = "connection_discovery"
        val canRestoreIfUnknown =
            wirelessEnabled == null && restoreWirelessDebugging && hasSecureSettingsPermission()
        val waitMs = when {
            turnedOn -> CONNECT_WAIT_AFTER_ENABLE_MS
            wirelessEnabled == false -> CONNECT_WAIT_WHEN_OFF_MS
            canRestoreIfUnknown -> CONNECT_WAIT_BEFORE_RESTORE_MS
            else -> CONNECT_WAIT_DEFAULT_MS
        }
        var endpoints = withTimeoutOrNull(waitMs) { advertised.receive() }.orEmpty()
        if (endpoints.isEmpty() && !progress.foundEndpoint && canRestoreIfUnknown &&
            restoreWirelessDebugging()
        ) {
            turnedOn = true
            endpoints = withTimeoutOrNull(CONNECT_WAIT_AFTER_ENABLE_MS) { advertised.receive() }.orEmpty()
        }
        // An advertised listener can become ready after a cached-port attempt.
        for (endpoint in endpoints) {
            // Use the numeric address already validated by discovery.
            val host = endpoint.address.hostAddress ?: continue
            val source = "mdns_${endpoint.address.localAdbAddressKind()}"
            if (tryEndpoint(host, endpoint.port, source, currentEndpoint = true)) return
        }
        val rejected = rejectedSource
        if (rejected != null) {
            requirePairing(
                serial,
                "stage=adb_authorization reason=current_endpoint_rejected source=$rejected"
            )
        } else if (wirelessEnabled == false && !turnedOn && !progress.foundEndpoint) {
            failConnection(
                serial,
                AirPairingFailure.WIRELESS_DEBUGGING_OFF,
                "stage=wireless_transport reason=debugging_off"
            )
        } else {
            val reason = if (progress.foundEndpoint) "endpoints_failed" else "no_endpoint"
            failConnection(serial, progress.failure(), "stage=${progress.stage} reason=$reason")
        }
    }

    private fun bootCount(): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** The local port opened in this boot; a reboot closes it, so older values are ignored. */
    private fun savedLocalListenerPort(): Int? = prefs.getInt(PREF_LOCAL_PORT, -1)
        .takeIf {
            it in 49152..65535 && bootCount() >= 0 &&
                prefs.getInt(PREF_LOCAL_PORT_BOOT, -2) == bootCount()
        }

    fun isUsbDebuggingEnabled(): Boolean? = readDebuggingFlag(Settings.Global.ADB_ENABLED)

    fun setPersistenceEnabled(on: Boolean) {
        prefs.edit().putBoolean(PREF_PERSISTENCE, on).apply()
        _persistenceEnabled.value = on
        if (!on) forgetLoopbackPort()
        log.event("loopback reuse ${if (on) "enabled" else "disabled"}")
    }

    private fun verifiedLoopbackPort(): Int? = prefs.getInt(PREF_LOOPBACK_PORT, -1)
        .takeIf {
            it in 1..65535 && bootCount() >= 0 &&
                prefs.getInt(PREF_LOOPBACK_BOOT, -2) == bootCount()
        }

    private fun forgetLoopbackPort() {
        prefs.edit().remove(PREF_LOOPBACK_PORT).remove(PREF_LOOPBACK_BOOT).apply()
    }

    private fun loopbackPort(connection: AirAdbClient): Int? = runCatching {
        val addresses = connection.shell("getprop service.adb.listen_addrs")
        if (addresses.exitCode != 0) return@runCatching null
        // Stock Android user builds omit /system/bin/ss; prefer /proc/net/tcp* and fall back to ss.
        val tcp4 = connection.shell("cat /proc/net/tcp")
        if (tcp4.exitCode == 0 && tcp4.output.isNotBlank()) {
            val tcp6 = connection.shell("cat /proc/net/tcp6 2>/dev/null || true")
            return@runCatching LoopbackAdbPort.verifiedFromProcNet(
                addresses.output,
                tcp4.output,
                if (tcp6.exitCode == 0) tcp6.output else ""
            )
        }
        val listeners = connection.shell("ss -ltn")
        if (listeners.exitCode == 0) LoopbackAdbPort.verified(addresses.output, listeners.output) else null
    }.getOrNull()

    /**
     * Turns persistence off and closes the local port by asking adbd to return to USB mode. If the
     * closure cannot be confirmed, the port stays recorded so it can be closed later.
     */
    suspend fun disablePersistence(): Boolean {
        setPersistenceEnabled(false)
        if (!adbdRestartAllowed()) {
            log.event("local listener close deferred: adbd restart not allowed now")
            return false
        }
        return closeLocalListener()
    }

    /** Closes a port left open by [disablePersistence] when adbd could not be restarted then. */
    suspend fun closePendingLocalListener(): Boolean =
        if (localListenerClosePending && adbdRestartAllowed()) closeLocalListener() else false

    private suspend fun closeLocalListener(): Boolean = connectLock.withLock {
        val port = savedLocalListenerPort() ?: run {
            prefs.edit().remove(PREF_LOCAL_PORT).remove(PREF_LOCAL_PORT_BOOT).apply()
            return@withLock true
        }
        val connection = activeConnection ?: AirAdbClient(
            LOOPBACK_HOST,
            port,
            loadOrCreateAdbKey(),
            allowUserAuthorization = true
        )
        var restarted = false
        val closed = runCatching {
            if (connection !== activeConnection) connection.connect()
            val legacyPort = connection.shell("getprop service.adb.tcp.port")
            if (legacyPort.exitCode != 0) return@runCatching false
            if (legacyPort.output.trim().toIntOrNull() != port) return@runCatching true
            val addresses = connection.shell("getprop service.adb.listen_addrs")
            if (addresses.exitCode != 0) return@runCatching false
            if (addresses.output.isNotBlank()) return@runCatching true
            restarted = true
            connection.restartUsb()
            repeat(20) {
                val stillOpen = runCatching {
                    java.net.Socket().use { it.connect(InetSocketAddress(LOOPBACK_HOST, port), 250) }
                }.isSuccess
                if (!stillOpen) return@runCatching true
                delay(250)
            }
            false
        }.getOrDefault(false)
        if (connection !== activeConnection) connection.runCatching { close() }
        log.event("local listener close port=$port closed=$closed restarted=$restarted")
        if (closed) {
            prefs.edit().remove(PREF_LOCAL_PORT).remove(PREF_LOCAL_PORT_BOOT).apply()
            if (restarted) {
                stopConnectAttempt()
                markShellDown("local listener closed")
            }
        } else {
            _failure.value = AirPairingFailure.LOCAL_PORT_CLOSE_FAILED
        }
        closed
    }

    /** Runs a command on the live shell. A transport failure closes the connection. */
    fun shell(command: String, timeoutMs: Long = 15_000L): AdbShellResult? {
        val conn = activeConnection ?: return null
        val future = shellExecutor.submit<AdbShellResult> { conn.shell(command) }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            markShellDown("shell timeout after ${timeoutMs}ms", conn)
            null
        } catch (error: Exception) {
            if (error is InterruptedException) {
                future.cancel(true)
                Thread.currentThread().interrupt()
            }
            markShellDown("shell error: ${(error.cause ?: error).javaClass.simpleName}", conn)
            null
        }
    }

    /** Closes the shell and stops all reconnection; the monitor keeps running independently. */
    @Synchronized
    fun disconnect(keepPairingInProgress: Boolean = false) {
        if (keepPairingInProgress && isPairingBusy()) return
        autoReconnectPaused = true
        clearAttempt()
        stopEarlyDiscovery()
        stopConnectAttempt()
        markShellDown("ADB session closed")
        _state.value = PairingState.IDLE
        if (!keepPairingInProgress || !isPairingRequired) notificationController.cancel()
    }

    @Synchronized
    fun resetPairing() {
        disconnect()
        prefs.edit()
            .remove(PREF_PAIRED)
            .remove(PREF_PAIRING_REQUIRED)
            .remove(PREF_LAST_CONNECT_PORT)
            .apply()
        forgetLoopbackPort()
        AirAdbKey.deleteFiles(privateKeyFile(), publicKeyFile())
        _pairingTrustState.value = PairingTrustState.UNPAIRED
        _failure.value = null
    }

    @Synchronized
    fun startRequiredPairing(input: PairingInput): Boolean {
        if (isPairingBusy()) return startDiscovery(input)
        if (isPairingRequired) disconnect()
        return startDiscovery(input)
    }
}