package com.usageguard.core.probe

import org.json.JSONObject

/**
 * Tails the system event log for process starts, including the reason and launching component.
 * Reading blocks inside logcat, so the thread stays idle until an event arrives.
 */
internal class EventLogWatcher(
    private val spool: EventSpool,
    private val ownPackage: String,
    private val register: (Process) -> Unit,
    private val unregister: (Process) -> Unit,
    private val onOwnStart: () -> Unit
) : Thread("event-log-watch") {
    init { isDaemon = true }

    @Volatile private var stopping = false
    @Volatile private var activeProcess: Process? = null

    // "1794279187.669  639  677 I am_proc_start: [0,3599,10150,com.example,service,{com.example/.Sync}]"
    private val procStartLine = Regex("^\\s*(\\d+)\\.(\\d{3})\\s.*am_proc_start: \\[(\\d+),(\\d+),(\\d+),([^,]+),([^,]*),(.*)]\\s*$")

    override fun run() {
        while (!stopping) {
            try {
                val logcat = ProcessBuilder(COMMAND).redirectErrorStream(true).start()
                activeProcess = logcat
                register(logcat)
                try {
                    if (!stopping) {
                        logcat.inputStream.bufferedReader().useLines { lines -> lines.forEach(::consume) }
                    }
                } finally {
                    activeProcess = null
                    unregister(logcat)
                    logcat.destroy()
                }
            } catch (error: Throwable) {
                if (!stopping) ProbeMain.log("event log watch failed: ${error.javaClass.simpleName}")
            }
            if (!stopping) {
                try {
                    sleep(30_000)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    fun finishRecording() {
        stopping = true
        activeProcess?.destroy()
        interrupt()
        join(5_000L)
        check(!isAlive) { "Event log could not be drained" }
    }

    private fun consume(line: String) {
        val groups = procStartLine.find(line)?.groupValues ?: return
        val processName = groups[6]
        if (processName == ownPackage) onOwnStart()
        try {
            val event = JSONObject()
                .put("kind", "proc_start")
                .put("t", groups[1].toLong() * 1000 + groups[2].toLong())
                .put("pid", groups[4].toInt())
                .put("uid", groups[5].toInt())
                .put("process", processName)
                .put("reason", groups[7])
                .put("component", groups[8].trim('{', '}'))
            spool.append(event)
        } catch (_: Throwable) {
            // A malformed or unwritable event must not stop the log tail.
        }
    }

    companion object {
        /** Starts from new entries only; history before the monitor started is not replayed. */
        val COMMAND = listOf("logcat", "-b", "events", "-v", "epoch", "-T", "1", "am_proc_start:I", "*:S")
    }
}