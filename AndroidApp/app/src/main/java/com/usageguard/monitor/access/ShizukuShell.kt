package com.usageguard.monitor.access

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.util.Log
import com.guard.ipc.access.IShizukuShellBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/** Shizuku 当前能提供的权限状态：是否安装/运行/已授权，以及它运行在 shell 还是 root 身份。 */
data class ShizukuState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val supportedVersion: Boolean = true,
    val usableIdentity: Boolean = false,
    val root: Boolean = false,
    val authorized: Boolean = false,
    val permissionBlocked: Boolean = false
) {
    val ready: Boolean get() = unavailable == null
    val canRequestPermission: Boolean get() =
        running && supportedVersion && usableIdentity && !authorized && !permissionBlocked
}

internal enum class ShizukuFailure { CONNECTION, AUTHORIZATION, UNSUPPORTED, SERVICE, COMMAND }

internal val ShizukuState.unavailable: ShizukuFailure?
    get() = when {
        !running -> ShizukuFailure.CONNECTION
        !supportedVersion || !usableIdentity -> ShizukuFailure.UNSUPPORTED
        !authorized -> ShizukuFailure.AUTHORIZATION
        else -> null
    }

/**
 * 用量管家 Shizuku 通道：通过 Shizuku 授权的辅助服务，以 shell 身份启动探针；
 * 如果 Shizuku 本身以 root 启动，还可在应用管理里以 root 身份执行命令。
 */
class ShizukuShell(private val context: Context) {
    internal sealed interface Result {
        data class Completed(val exitCode: Int, val output: String) : Result
        data class Failed(val reason: ShizukuFailure) : Result
    }

    private val launcher = File(context.applicationInfo.nativeLibraryDir, "libusageguard_shell.so")
    private val _state = MutableStateFlow(ShizukuState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    @Volatile
    var lastDiagnostic: String? = null
        private set

    private val bindLock = Any()
    private val execLock = Any()
    private val generation = AtomicLong()
    @Volatile
    private var bridge: IShizukuShellBridge? = null
    @Volatile
    private var connection: ServiceConnection? = null

    private val serviceArgs: Shizuku.UserServiceArgs by lazy {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.hashCode()
        Shizuku.UserServiceArgs(ComponentName(context, ShizukuShellService::class.java))
            .tag("usageguard-shell")
            .processNameSuffix("shizuku_shell")
            .version(version)
            .daemon(false)
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener {
                generation.incrementAndGet()
                bridge = null
                connection = null
                refresh()
            }
        }
    }

    /** 重新读取 Shizuku 的安装、运行、版本与授权状态。 */
    fun refresh(): ShizukuState {
        val installed = runCatching {
            context.packageManager.getPackageInfo(PACKAGE, 0)
        }.isSuccess
        val next = runCatching { queryState(installed) }.getOrElse { error ->
            lastDiagnostic = "refresh failed: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}"
            Log.w(TAG, "Shizuku 状态刷新失败：${error.javaClass.simpleName}")
            ShizukuState(installed = installed)
        }
        _state.value = next
        return next
    }

    private fun queryState(installed: Boolean): ShizukuState {
        if (!Shizuku.pingBinder()) return ShizukuState(installed = installed)
        val supported = !Shizuku.isPreV11() && Shizuku.getVersion() >= MIN_VERSION
        val uid = Shizuku.getUid()
        val identityOk = uid == SHELL_UID || uid == ROOT_UID
        val granted = supported && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        return ShizukuState(
            installed = installed,
            running = true,
            supportedVersion = supported,
            usableIdentity = identityOk,
            root = uid == ROOT_UID,
            authorized = granted,
            permissionBlocked = supported && Shizuku.shouldShowRequestPermissionRationale()
        )
    }

    /** 只在用户明确操作时调起 Shizuku 授权弹窗。 */
    suspend fun requestAuthorization(): Boolean {
        val current = refresh()
        if (current.ready) return true
        if (!current.canRequestPermission) return false

        val granted: Boolean? = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                lateinit var callback: Shizuku.OnRequestPermissionResultListener
                callback = Shizuku.OnRequestPermissionResultListener { code, result ->
                    if (code == REQUEST_CODE) {
                        Shizuku.removeRequestPermissionResultListener(callback)
                        refresh()
                        if (continuation.isActive) continuation.resume(result == PackageManager.PERMISSION_GRANTED)
                    }
                }
                Shizuku.addRequestPermissionResultListener(callback)
                continuation.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(callback) }
                try {
                    Shizuku.requestPermission(REQUEST_CODE)
                } catch (error: Exception) {
                    Shizuku.removeRequestPermissionResultListener(callback)
                    lastDiagnostic =
                        "requestPermission failed: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}"
                    Log.w(TAG, "Shizuku 授权请求失败：${error.javaClass.simpleName}")
                    if (continuation.isActive) continuation.resume(false)
                }
            }
        }
        if (granted == null) {
            lastDiagnostic = "requestPermission timed out after ${AUTH_TIMEOUT_MS}ms"
            Log.w(TAG, "Shizuku 授权弹窗在 ${AUTH_TIMEOUT_MS}ms 内未响应")
            return refresh().authorized
        }
        if (granted) lastDiagnostic = null
        return granted
    }

    /** 以 shell 身份执行命令；若 Shizuku 以 root 运行，则先经启动器降到 shell。 */
    internal fun shell(command: String, timeoutMs: Long): Result = synchronized(execLock) {
        val current = refresh()
        current.unavailable?.let { return Result.Failed(it) }
        val wrapped = if (current.root) {
            "exec ${shellQuote(launcher.absolutePath)} ${shellQuote(command)}"
        } else {
            command
        }
        runCommand(wrapped, timeoutMs)
    }

    /** 以 root 身份执行命令，并在命令结束后立即释放辅助进程。 */
    internal fun asRoot(command: String, timeoutMs: Long): RootCommandResult? = synchronized(execLock) {
        val current = refresh()
        if (!current.ready || !current.root) return null
        try {
            (runCommand(command, timeoutMs) as? Result.Completed)?.let {
                RootCommandResult(it.exitCode, it.output)
            }
        } finally {
            release()
        }
    }

    private fun runCommand(command: String, timeoutMs: Long): Result {
        return try {
            val remote = ensureBridge() ?: return Result.Failed(refresh().unavailable ?: ShizukuFailure.SERVICE)
            val reply = remote.exec(command, timeoutMs)
            when (reply.error) {
                ERROR_NONE -> {
                    lastDiagnostic = null
                    Result.Completed(reply.exitCode, reply.output)
                }
                IShizukuShellBridge.ERR_IDENTITY -> {
                    lastDiagnostic = "helper refused current identity"
                    Log.w(TAG, "Shizuku 辅助进程当前身份不受支持")
                    Result.Failed(ShizukuFailure.SERVICE)
                }
                IShizukuShellBridge.ERR_TIMEOUT -> {
                    lastDiagnostic = "command timed out after ${timeoutMs}ms"
                    Log.w(TAG, "Shizuku 命令在 ${timeoutMs}ms 后超时")
                    Result.Failed(ShizukuFailure.COMMAND)
                }
                else -> {
                    lastDiagnostic = "command execute failed status=${reply.error}"
                    Log.w(TAG, "Shizuku 辅助进程执行命令失败（status=${reply.error}）")
                    Result.Failed(ShizukuFailure.COMMAND)
                }
            }
        } catch (error: Exception) {
            release()
            if (error is InterruptedException) Thread.currentThread().interrupt()
            lastDiagnostic = "helper connection error: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}"
            Log.w(TAG, "Shizuku 辅助进程连接异常：${error.javaClass.simpleName}")
            Result.Failed(refresh().unavailable ?: ShizukuFailure.SERVICE)
        }
    }

    private fun ensureBridge(): IShizukuShellBridge? = synchronized(bindLock) {
        bridge?.takeIf { it.asBinder().isBinderAlive }?.let { return@synchronized it }
        val attempt = generation.incrementAndGet()
        val connected = CountDownLatch(1)
        val callback = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (generation.get() == attempt && binder != null) {
                    bridge = IShizukuShellBridge.Stub.asInterface(binder)
                }
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (generation.get() == attempt) bridge = null
                connected.countDown()
            }
        }
        connection = callback
        Shizuku.bindUserService(serviceArgs, callback)
        if (!connected.await(BIND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            lastDiagnostic = "bindUserService timed out after ${BIND_TIMEOUT_SECONDS}s"
            Log.w(TAG, "Shizuku 辅助进程在 ${BIND_TIMEOUT_SECONDS}s 内未连接")
            release()
            return@synchronized null
        }
        val current = bridge?.takeIf { it.asBinder().isBinderAlive }
        if (current != null) {
            val uid = current.uid()
            if (uid == SHELL_UID || uid == ROOT_UID) return@synchronized current
            lastDiagnostic = "helper returned unsupported uid=$uid"
            Log.w(TAG, "Shizuku 辅助进程返回了不支持的身份")
        } else {
            lastDiagnostic = "helper disconnected before binder was ready"
        }
        release()
        null
    }

    /** 结束辅助进程；由它启动的探针会继续独立运行。 */
    fun release() = synchronized(bindLock) {
        generation.incrementAndGet()
        bridge = null
        val callback = connection
        connection = null
        if (callback != null) {
            runCatching { Shizuku.unbindUserService(serviceArgs, callback, false) }
            runCatching { Shizuku.unbindUserService(serviceArgs, null, true) }
        }
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun openManager(): Boolean = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    fun openDownload(): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    companion object {
        private const val TAG = "UsageGuardShizuku"
        const val PACKAGE = "moe.shizuku.privileged.api"
        const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
        private const val MIN_VERSION = 12
        private const val REQUEST_CODE = 4096
        private const val AUTH_TIMEOUT_MS = 30_000L
        private const val BIND_TIMEOUT_SECONDS = 10L
        private const val ERROR_NONE = 0
    }
}