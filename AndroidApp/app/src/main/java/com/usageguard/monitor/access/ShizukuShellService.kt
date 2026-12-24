package com.usageguard.monitor.access

import android.content.Context
import android.os.Binder
import android.os.Process
import androidx.annotation.Keep
import com.guard.ipc.access.IShizukuShellBridge
import com.guard.ipc.access.ShizukuShellReply
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * 由 Shizuku 在独立进程中启动的短生命周期辅助服务：该进程以 shell 或 root 身份运行，
 * 只负责执行启动探针、应用管理所需的少量命令，命令结束后由调用方主动结束。
 */
@Keep
class ShizukuShellService private constructor(private val ownerUid: Int?) : IShizukuShellBridge.Stub() {
    @Keep
    constructor() : this(null)

    @Keep
    constructor(context: Context) : this(resolveAppUid(context))

    private fun requireOwner() {
        val expected = ownerUid ?: return
        if (Binder.getCallingUid() != expected) {
            throw SecurityException("仅允许用量管家调用 Shizuku 辅助服务")
        }
    }

    override fun uid(): Int {
        requireOwner()
        return Process.myUid()
    }

    override fun exec(command: String, timeoutMs: Long): ShizukuShellReply {
        requireOwner()
        val currentUid = Process.myUid()
        if (currentUid != UID_SHELL && currentUid != UID_ROOT) return errorReply(IShizukuShellBridge.ERR_IDENTITY)

        val process = try {
            ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        } catch (_: IOException) {
            return errorReply(IShizukuShellBridge.ERR_EXECUTE)
        } catch (_: SecurityException) {
            return errorReply(IShizukuShellBridge.ERR_EXECUTE)
        }

        val collected = StringBuilder()
        val reader = Thread({
            runCatching {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(4_096)
                    var count = input.read(buffer)
                    while (count >= 0) {
                        val room = MAX_OUTPUT_CHARS - collected.length
                        if (room > 0) collected.append(buffer, 0, minOf(count, room))
                        count = input.read(buffer)
                    }
                }
            }
        }, "usageguard-shizuku-io").apply { isDaemon = true }

        return try {
            process.outputStream.close()
            reader.start()
            val finished = process.waitFor(timeoutMs.coerceIn(1L, MAX_TIMEOUT_MS), TimeUnit.MILLISECONDS)
            if (!finished) {
                errorReply(IShizukuShellBridge.ERR_TIMEOUT)
            } else {
                reader.join(2_000L)
                ShizukuShellReply().apply {
                    error = 0
                    exitCode = process.exitValue()
                    output = collected.toString().trimEnd()
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            errorReply(IShizukuShellBridge.ERR_EXECUTE)
        } catch (_: IOException) {
            errorReply(IShizukuShellBridge.ERR_EXECUTE)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun errorReply(code: Int) = ShizukuShellReply().apply { error = code }

    private companion object {
        const val UID_ROOT = 0
        const val UID_SHELL = 2000
        const val MAX_OUTPUT_CHARS = 128_000
        const val MAX_TIMEOUT_MS = 120_000L

        fun resolveAppUid(context: Context): Int? =
            runCatching { context.packageManager.getPackageUid(context.packageName, 0) }.getOrNull()
    }
}