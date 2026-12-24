package com.usageguard.core.adb

import android.util.Log
import java.io.File

/** Size-bounded, on-device diagnostics for the wireless ADB flow. */
class PairingLog(private val file: File) {
    private val recentEvents = ArrayDeque<String>()

    /** Log only shareable diagnostic fields such as stages and exception types. */
    @Synchronized
    internal fun pairingEvent(message: String) {
        if (recentEvents.size == RECENT_LIMIT) recentEvents.removeFirst()
        recentEvents.addLast(message)
        event(message)
    }

    @Synchronized
    internal fun pairingDiagnostics(): String = recentEvents.joinToString("\n")

    @Synchronized
    fun event(message: String) {
        Log.i(LOG_TAG, message)
        runCatching {
            file.parentFile?.mkdirs()
            if (file.length() > MAX_FILE_BYTES) file.renameTo(File(file.path + ".1"))
            file.appendText("${System.currentTimeMillis()} $message\n")
        }
    }

    private companion object {
        const val LOG_TAG = "UsageGuardAdb"
        const val RECENT_LIMIT = 40
        const val MAX_FILE_BYTES = 256 * 1024L
    }
}