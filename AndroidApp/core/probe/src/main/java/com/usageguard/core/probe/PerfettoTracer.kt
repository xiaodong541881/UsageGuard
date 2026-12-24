package com.usageguard.core.probe

import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Drives back-to-back, mildly overlapping Perfetto captures for two records: calls into selected
 * system-service methods, and packet metadata (Android 14+) supplying per-connection byte totals.
 * Each completed trace is parsed once and removed. Matching calls are folded per minute into the
 * spool; packet totals are handed to [connections]. Perfetto only reads existing trace points and
 * does not alter any process.
 */
internal class PerfettoTracer(
    private val packageName: String,
    private val spool: EventSpool,
    private val states: UidStates,
    private val connections: ConnectionWatcher,
    private val register: (Process) -> Unit,
    private val unregister: (Process) -> Unit
) : Thread("perfetto-tracer") {
    init { isDaemon = true }

    private val guard = Object()
    @Volatile private var callsEnabled = false
    @Volatile private var packetsEnabled = false
    private val packetSourceAvailable: Boolean by lazy {
        runCatching {
            Shell.run(listOf("perfetto", "--query")).output.contains(NETWORK_PACKET_SOURCE)
        }.getOrDefault(false)
    }
    private val tracingNeeded get() = callsEnabled || packetsEnabled
    @Volatile private var selectedMethods: Set<String> = emptySet()
    @Volatile private var selectedInterfaces: Set<String> = emptySet()
    @Volatile private var allowedProviderHosts: Set<String> = emptySet()
    @Volatile private var providerOperations: Map<Int, String> = emptyMap()
    private var sessionSerial = 0
    private var callWatermarkNs = 0L
    private var packetWatermarkNs = 0L
    private val callers = HashMap<Int, Caller?>()
    private val callBuckets = LinkedHashMap<CallKey, ObservationBucket>()
    @Volatile private var stopping = false
    private var lostData = false
    private val liveSessions = ArrayList<Capture>()

    /** [threadName] is the traced thread's own name, which often identifies an SDK caller. */
    private data class Caller(val pid: Int, val uid: Int, val process: String, val threadName: String?)
    private data class CallKey(
        val uid: Int,
        val pid: Int?,
        val process: String?,
        val threadName: String?,
        val iface: String,
        val method: String
    )

    private class Capture(val process: Process, val file: File, val startedAt: Long, val drainer: Thread)

    /**
     * [selected] contains "IInterface.method" or "IInterface.*"; an empty collection turns call
     * tracing off. [packets] requires the platform packet data source available from Android 14.
     */
    fun configure(
        calls: Boolean,
        selected: Collection<String>,
        providerOperations: Map<Int, String>,
        packets: Boolean
    ) {
        // Query outside the lock so shutdown and the capture loop are never blocked by it.
        val wantPackets = packets && Build.VERSION.SDK_INT >= 34 && packetSourceAvailable
        synchronized(guard) {
            this.selectedMethods = selected.toSet()
            allowedProviderHosts = selected
                .filter { it.startsWith(PROVIDER_PREFIX) }
                .map { it.removePrefix(PROVIDER_PREFIX).substringBeforeLast('.') }
                .toSet()
            this.providerOperations = providerOperations
            selectedInterfaces = selected
                .filter { it.endsWith(".*") }
                .map { it.removeSuffix(".*") }
                .toSet()
            callsEnabled = calls && selected.isNotEmpty()
            // Missing data source on some ROMs means byte totals are unavailable, not zero.
            packetsEnabled = wantPackets
            connections.countingBytes = packetsEnabled
            guard.notifyAll()
        }
        ProbeMain.log(
            "call tracing ${if (callsEnabled) "on, ${selected.size} methods" else "off"}, " +
                "packet trace ${if (packetsEnabled) "on" else "off"}"
        )
    }

    override fun run() {
        removeLeftoverTraces()
        var current: Capture? = null
        while (!stopping) {
            if (!tracingNeeded) {
                current?.let { complete(it) }
                current = null
                callBuckets.values.forEach(::flushCall)
                callBuckets.clear()
                synchronized(guard) {
                    while (!tracingNeeded && !stopping) guard.wait()
                }
                continue
            }
            val session = current ?: startCapture() ?: run {
                holdUntilDone(RETRY_DELAY_MS)
                null
            } ?: continue
            // Launch the successor before the current capture ends so no call is lost in between.
            holdUntilDone(SESSION_LENGTH_MS - OVERLAP_MS)
            val successor = if (tracingNeeded && !stopping) startCapture() else null
            complete(session)
            if (stopping && successor != null) {
                drop(successor)
                current = null
            } else {
                current = successor
            }
        }
        current?.let(::complete)
        callBuckets.values.forEach(::flushCall)
        callBuckets.clear()
    }

    private fun holdUntilDone(durationMs: Long) {
        val deadline = SystemClock.elapsedRealtime() + durationMs
        synchronized(guard) {
            var left = deadline - SystemClock.elapsedRealtime()
            while (!stopping && left > 0) {
                guard.wait(left)
                left = deadline - SystemClock.elapsedRealtime()
            }
        }
    }

    fun finishRecording(): Boolean {
        synchronized(guard) {
            stopping = true
            // SIGTERM asks perfetto to flush its buffer and exit cleanly instead of waiting out the session.
            liveSessions.forEach { capture -> runCatching { capture.process.destroy() } }
            guard.notifyAll()
        }
        join(DRAIN_TIMEOUT_MS)
        check(!isAlive) { "Perfetto trace could not be drained" }
        return lostData
    }

    private fun startCapture(): Capture? = runCatching {
        val file = File(TRACE_DIRECTORY, "$packageName-calls-${sessionSerial++ % 4}.pftrace")
        file.delete()
        val startedAt = System.currentTimeMillis()
        val process = ProcessBuilder("perfetto", "--txt", "-c", "-", "-o", file.path)
            .redirectErrorStream(true)
            .start()
        register(process)
        try {
            process.outputStream.use { output -> output.write(buildConfig().toByteArray()) }
            // Keep the pipe drained for the whole session so diagnostics cannot block the trace process.
            val drainer = Thread({
                runCatching {
                    process.inputStream.use { input ->
                        val buffer = ByteArray(4096)
                        while (input.read(buffer) >= 0) {
                            // discard
                        }
                    }
                }
            }, "perfetto-drain").apply {
                isDaemon = true
                start()
            }
            Capture(process, file, startedAt, drainer).also { capture ->
                synchronized(guard) {
                    if (stopping) runCatching { capture.process.destroy() }
                    liveSessions += capture
                }
            }
        } catch (error: Exception) {
            process.destroy()
            runCatching { process.inputStream.close() }
            unregister(process)
            file.delete()
            throw error
        }
    }.onFailure { noteFailure("trace start", it) }.getOrNull()

    private fun drop(capture: Capture) {
        try {
            runCatching { capture.process.destroy() }
            if (!capture.process.waitFor(1_500L, TimeUnit.MILLISECONDS)) {
                capture.process.destroyForcibly()
            }
            runCatching { capture.process.inputStream.close() }
            capture.drainer.join(500L)
        } finally {
            synchronized(guard) { liveSessions.remove(capture) }
            unregister(capture.process)
            capture.file.delete()
        }
    }

    private fun complete(capture: Capture) {
        try {
            if (stopping) runCatching { capture.process.destroy() }
            if (!capture.process.waitFor(FINISH_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                capture.process.destroyForcibly()
                throw IllegalStateException("Perfetto did not finish within ${FINISH_TIMEOUT_MS}ms")
            }
            capture.drainer.join(1_000L)
            check(capture.process.exitValue() == 0) { "Perfetto did not finish successfully" }
            check(capture.file.isFile && capture.file.length() > 0L) { "Perfetto did not produce a trace" }
            consume(capture.file.readBytes(), capture.startedAt)
        } catch (error: Exception) {
            noteFailure("trace read", error)
        } finally {
            runCatching { capture.process.inputStream.close() }
            synchronized(guard) { liveSessions.remove(capture) }
            unregister(capture.process)
            capture.file.delete()
        }
    }

    private fun consume(trace: ByteArray, startedAt: Long) {
        if (packetsEnabled) {
            val packets = NetworkPackets.parse(trace, packetWatermarkNs)
            packetWatermarkNs = packets.watermarkNs
            val wallOffset = System.currentTimeMillis() - SystemClock.elapsedRealtimeNanos() / 1_000_000
            connections.addTraffic(packets.flows, startedAt) { ns -> wallOffset + ns / 1_000_000 }
        }
        if (!callsEnabled) return
        val hostLookup = HashMap<Int, String?>()
        val calls = BinderCalls.parse(
            trace,
            callWatermarkNs,
            selected = { iface, method ->
                iface in selectedInterfaces || "$iface.$method" in selectedMethods
            },
            providerOperation = { pid, code ->
                val host = hostLookup.getOrPut(pid) {
                    commandLine(pid)?.takeIf { it in allowedProviderHosts }
                }
                val operation = providerOperations[code]
                if (host != null && operation != null) "$PROVIDER_PREFIX$host" to operation else null
            }
        )
        callWatermarkNs = calls.watermarkNs
        val wallOffsetMs = System.currentTimeMillis() - SystemClock.elapsedRealtimeNanos() / 1_000_000
        // Thread ids get reused, so resolve callers from scratch for each trace.
        callers.clear()
        val tree = ProcessTreeScan.parse(trace)
        for (call in calls.calls) {
            val caller = callers.getOrPut(call.clientTid) {
                fromTree(tree, call.clientTid) ?: resolveCaller(call.clientTid)
            }
            // The monitor's own lookups are excluded from the record.
            if (caller?.pid == android.os.Process.myPid()) continue
            val uid = caller?.uid ?: -1
            val at = wallOffsetMs + call.timestampNs / 1_000_000
            if (spool.exclusions.blocksProcess(uid, caller?.process, at)) continue
            val key = CallKey(uid, caller?.pid, caller?.process, caller?.threadName, call.iface, call.method)
            val observed = ObservationState(
                if (uid < 0) "unknown" else states.stateAt(uid, at),
                states.screenAt(at)
            )
            val bucket = callBuckets[key]
            if (bucket?.add(at, observed, AGGREGATE_WINDOW_MS) == true) continue
            bucket?.let(::flushCall)
            val event = JSONObject()
                .put("kind", "call")
                .put("uid", uid)
                .put("pid", caller?.pid ?: -1)
                .put("process", caller?.process)
                .put("thread", caller?.threadName)
                .put("iface", call.iface)
                .put("method", call.method)
            callBuckets[key] = ObservationBucket(event, at, observed)
        }
        val now = System.currentTimeMillis()
        callBuckets.values.removeAll { bucket ->
            val expired = now - bucket.first >= AGGREGATE_WINDOW_MS
            if (expired) flushCall(bucket)
            expired
        }
    }

    private fun flushCall(bucket: ObservationBucket) {
        runCatching { spool.append(bucket.event()) }
            .onFailure { noteFailure("trace write", it) }
    }

    private fun noteFailure(step: String, error: Throwable) {
        lostData = true
        ProbeMain.log("$step failed: ${error.javaClass.simpleName}")
    }

    /** Resolves a caller from the trace's own process tree; null if absent. */
    private fun fromTree(tree: ProcessTreeScan.Tree, tid: Int): Caller? {
        val tracedThread = tree.threads[tid]
        val pid = tracedThread?.pid ?: tid
        val process = tree.processes[pid] ?: return null
        return Caller(
            pid,
            process.uid,
            process.name,
            tracedThread?.name?.takeIf { tid != pid }
        )
    }

    /** Falls back to /proc for a caller; a thread that already exited remains unknown. */
    private fun resolveCaller(tid: Int): Caller? = runCatching {
        val status = File("/proc/$tid/status").readLines()
        fun field(label: String): String =
            status.first { it.startsWith("$label:") }.substringAfter(':').trim().split(WHITESPACE)[0]
        val pid = field("Tgid").toInt()
        val uid = field("Uid").toInt()
        val process = commandLine(pid) ?: field("Name")
        val threadName = if (tid == pid) {
            null
        } else {
            runCatching { File("/proc/$tid/comm").readText().trim() }.getOrNull()
        }
        Caller(pid, uid, process, threadName)
    }.getOrNull()

    private fun commandLine(pid: Int): String? =
        runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }
            .getOrNull()
            ?.ifEmpty { null }

    /**
     * Packet records get a dedicated buffer: frequent binder events would otherwise evict packet
     * bundles from a shared ring buffer.
     */
    private fun buildConfig(): String = buildString {
        var packetTargetBuffer = 0
        if (callsEnabled) {
            appendLine("buffers { size_kb: $CALL_BUFFER_KB fill_policy: RING_BUFFER }")
            packetTargetBuffer = 1
        }
        if (packetsEnabled) appendLine("buffers { size_kb: $PACKET_BUFFER_KB fill_policy: RING_BUFFER }")
        if (callsEnabled) {
            appendLine(
                """data_sources { config { name: "linux.ftrace" target_buffer: 0 ftrace_config {
          ftrace_events: "binder/binder_transaction"
          ftrace_events: "binder/binder_transaction_received"
          atrace_categories: "aidl"
        } } }"""
            )
            // process_stats snapshots processes and threads once so short-lived callers keep names and uids.
            appendLine(
                """data_sources { config { name: "linux.process_stats" target_buffer: 0
          process_stats_config { scan_all_processes_on_start: false record_thread_names: true }
        } }"""
            )
        }
        // Interning off keeps each packet context inline; busy flows are merged into bundles.
        if (packetsEnabled) {
            appendLine(
                """data_sources { config { name: "android.network_packets" target_buffer: $packetTargetBuffer
          network_packet_trace_config { poll_ms: $PACKET_POLL_MS aggregation_threshold: $PACKET_AGGREGATION intern_limit: 0 }
        } }"""
            )
        }
        appendLine("duration_ms: $SESSION_LENGTH_MS")
    }

    private fun removeLeftoverTraces() {
        File(TRACE_DIRECTORY)
            .listFiles { file -> file.name.startsWith("$packageName-calls-") }
            .orEmpty()
            .forEach { it.delete() }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        const val NETWORK_PACKET_SOURCE = "android.network_packets"
        /** Prefix for ContentProvider rules: ContentProvider@<host process>.<operation>. */
        const val PROVIDER_PREFIX = "ContentProvider@"
        const val TRACE_DIRECTORY = "/data/misc/perfetto-traces"
        const val SESSION_LENGTH_MS = 30_000L
        const val OVERLAP_MS = 2_000L
        /** Bounded wait for a finishing perfetto process to flush its output file. */
        const val FINISH_TIMEOUT_MS = 10_000L
        /** Strictly below MonitorController's STOP_TIMEOUT_MS (30 s) so stop never races drain. */
        const val DRAIN_TIMEOUT_MS = 15_000L
        const val RETRY_DELAY_MS = 300_000L
        const val CALL_BUFFER_KB = 6_144
        const val AGGREGATE_WINDOW_MS = 60_000L
        const val PACKET_POLL_MS = 2_000
        const val PACKET_BUFFER_KB = 1_024
        const val PACKET_AGGREGATION = 8
    }
}