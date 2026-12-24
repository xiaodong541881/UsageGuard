package com.usageguard.monitor.access

import android.content.Context
import android.util.Log
import com.usageguard.data.CorePrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 用量管家 Root 通道：通过本应用自带的原生启动器，把 Root 管理器的授权临时降权为 Android shell
 * 身份后执行命令。监控探针只需要 shell 身份；只有应用管理里的提权操作才会直接以 root 执行。
 */
class RootShell(context: Context) {
    enum class State { UNCHECKED, CHECKING, UNAVAILABLE, SHELL_FAILED, READY }

    private val prefs = CorePrefs.open(context.applicationContext)
    private val launcher = File(context.applicationInfo.nativeLibraryDir, LAUNCHER_NAME)
    private val probeDirName = context.packageName
    private val readers = Executors.newCachedThreadPool { task ->
        Thread(task, "usageguard-root-io").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(State.UNCHECKED)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    var lastDiagnostic: String? = null
        private set

    val ready: Boolean get() = state.value == State.READY

    /** 之前是否成功完成过一次 Root 检查；只用于展示历史，不代表当前一定可用。 */
    val wasReady: Boolean get() = prefs.getBoolean(KEY_GRANTED, false)

    /**
     * 请求 Root 授权并验证完整链路：能拿到 su、能切换到 shell 身份、能交接探针目录。
     * 任何一步失败都不算就绪。
     */
    @Synchronized
    fun authorize() {
        _state.value = State.CHECKING
        runShell(":", AUTH_TIMEOUT_MS, probeDirName)
    }

    /** 通过启动器以降权后的 shell 身份执行命令；可选先准备探针目录。 */
    @Synchronized
    fun shell(command: String, timeoutMs: Long, prepareDir: String? = null): Boolean =
        runShell(command, timeoutMs, prepareDir)

    /**
     * 以 root（uid 0）执行命令并返回退出码和输出。只给明确需要 root 的系统操作使用，
     * 不改变 [state]（它只描述“探针启动链路是否就绪”）。
     */
    @Synchronized
    internal fun asRoot(command: String, timeoutMs: Long): RootCommandResult? {
        val script = buildString {
            append("if [ \"$(/system/bin/id -u 2>/dev/null)\" != 0 ]; then exit 97; fi\n")
            append("printf '%s\\n' ").append(ROOT_MARKER).append('\n')
            append(command)
        }
        val process = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (error: IOException) {
            Log.w(TAG, "无法启动 su 进程", error)
            return null
        }
        val capture = readers.submit<String> { process.inputStream.bufferedReader().use { it.readText() } }
        return try {
            process.outputStream.close()
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "root 命令执行超时：${timeoutMs}ms")
                return null
            }
            val output = capture.get(2, TimeUnit.SECONDS)
            if (!output.contains(ROOT_MARKER)) return null
            RootCommandResult(process.exitValue(), output.substringAfter(ROOT_MARKER).trim())
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            Log.w(TAG, "root 命令执行失败", error)
            null
        } finally {
            process.destroyForcibly()
            capture.cancel(true)
        }
    }

    private fun runShell(command: String, timeoutMs: Long, prepareDir: String?): Boolean {
        val shellBody = "printf '%s\\n' $SHELL_MARKER\n$command"
        val preparePart = prepareDir?.let { " --prepare ${shellQuote(it)}" }.orEmpty()
        val script = buildString {
            // Root 管理器可能直接给 shell（uid 2000）或给 root（uid 0）；其他身份一律拒绝。
            append("shell_uid=$(/system/bin/id -u 2>/dev/null); ")
            append("case \"\$shell_uid\" in 0|2000) printf '%s\\n' $ROOT_MARKER ;; *) exit 1 ;; esac\n")
            append("exec ${shellQuote(launcher.absolutePath)}$preparePart ${shellQuote(shellBody)}")
        }
        val process = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (error: IOException) {
            Log.w(TAG, "无法启动 su 进程", error)
            report(State.UNAVAILABLE, "state=UNAVAILABLE exit=-1 error=${error.javaClass.simpleName}")
            return false
        }

        val reached = AtomicReference(State.UNAVAILABLE)
        val outputLines = ArrayDeque<String>()
        val collector = readers.submit {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { raw ->
                    when (val line = raw.trim()) {
                        ROOT_MARKER -> reached.compareAndSet(State.UNAVAILABLE, State.SHELL_FAILED)
                        SHELL_MARKER -> reached.compareAndSet(State.SHELL_FAILED, State.READY)
                        "" -> Unit
                        else -> synchronized(outputLines) {
                            if (outputLines.size >= MAX_DIAGNOSTIC_LINES) outputLines.removeFirst()
                            outputLines.addLast(line.take(MAX_DIAGNOSTIC_LINE_CHARS))
                        }
                    }
                }
            }
        }

        return try {
            process.outputStream.close()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            val ok = if (!finished) {
                val state = reached.get()
                report(state, buildDiagnostic("timeout at $state", outputLines))
                false
            } else {
                collector.get(2, TimeUnit.SECONDS)
                val exit = process.exitValue()
                val state = reached.get()
                if (state == State.READY && exit == 0) {
                    report(State.READY, null)
                    true
                } else {
                    report(state, buildDiagnostic("state=$state exit=$exit", outputLines))
                    false
                }
            }
            ok
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            val state = reached.get()
            report(state, buildDiagnostic("error at $state ${error.javaClass.simpleName}", outputLines))
            false
        } finally {
            process.destroyForcibly()
            collector.cancel(true)
            // 超时/异常路径可能还没发布状态，这里保证状态与诊断一致。
            if (reached.get() != State.READY && _state.value == State.CHECKING) {
                publish(reached.get())
            }
        }
    }

    private fun buildDiagnostic(head: String, lines: ArrayDeque<String>): String {
        val tail = synchronized(lines) { lines.joinToString(" | ") }.take(MAX_DIAGNOSTIC_CHARS)
        return head + if (tail.isEmpty()) "" else " output=$tail"
    }

    private fun report(state: State, diagnostic: String?) {
        lastDiagnostic = diagnostic
        if (diagnostic != null) Log.w(TAG, "Root 通道检查失败：$diagnostic")
        publish(state)
    }

    private fun publish(state: State) {
        val granted = state == State.READY
        if (wasReady != granted) prefs.edit().putBoolean(KEY_GRANTED, granted).apply()
        _state.value = state
    }

    private fun shellQuote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    private companion object {
        const val TAG = "UsageGuardRoot"
        const val LAUNCHER_NAME = "libusageguard_shell.so"
        const val KEY_GRANTED = "root_granted"
        const val ROOT_MARKER = "__USAGEGUARD_ROOT_GRANTED__"
        const val SHELL_MARKER = "__USAGEGUARD_SHELL_READY__"
        const val AUTH_TIMEOUT_MS = 30_000L
        const val MAX_DIAGNOSTIC_LINES = 10
        const val MAX_DIAGNOSTIC_LINE_CHARS = 200
        const val MAX_DIAGNOSTIC_CHARS = 600
    }
}