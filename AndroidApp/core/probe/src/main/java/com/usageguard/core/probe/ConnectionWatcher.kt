package com.usageguard.core.probe

import org.json.JSONObject
import java.io.File

/**
 * Observes which uid connects to which remote endpoint by sampling the kernel socket tables, and
 * attaches per-conversation byte totals reported by the packet trace. Socket tables are read-only;
 * trace data contains packet metadata only, never payload.
 *
 * Connections are grouped by uid and destination. A record keeps the span in which the endpoint was
 * observed and the number of distinct sockets seen during that span. It closes after the endpoint
 * has been absent for [IDLE_MS] or once it has lasted [MAX_SPAN_MS]. Records are emitted on first
 * sight and refreshed every [PROGRESS_MS] while active, always keeping the original start time.
 * Traffic too brief for any socket-table sample is retained under uid and remote port without an
 * address.
 */
internal class ConnectionWatcher(
    private val spool: EventSpool,
    private val states: UidStates
) : Thread("net-watcher") {
    init { isDaemon = true }

    private val guard = Object()
    @Volatile private var active = false
    @Volatile private var pollInterval = INITIAL_INTERVAL_MS
    /** Enabled while packet tracing is running; records include byte counters only then. */
    @Volatile var countingBytes = false

    private class Flow(
        val baseEvent: JSONObject,
        val startedAt: Long,
        var counted: Boolean
    ) {
        var lastSeen = startedAt
        val inodes = HashSet<Long>()
        var lastEmitAt = 0L
        var lastEmitSummary = ""
        var sent = 0L
        var received = 0L
        var sentUnattended = 0L

        fun snapshotSummary(): String = "$lastSeen|${inodes.size}|$sent|$received|$sentUnattended"
    }

    /** Remembers where a local port was last routed, so late byte reports still resolve to a flow. */
    private class Route(val contactKey: String, val baseEvent: JSONObject, var lastSeen: Long)

    private val flows = HashMap<String, Flow>()
    private val routes = HashMap<String, Route>()
    private var incomplete = false

    fun configure(enabled: Boolean, intervalMs: Long) {
        synchronized(guard) {
            active = enabled
            pollInterval = intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
            guard.notifyAll()
        }
        ProbeMain.log("connection watch ${if (enabled) "on, every $pollInterval ms" else "off"}")
    }

    fun finishRecording(): Boolean = synchronized(guard) {
        active = false
        emitAll()
        guard.notifyAll()
        incomplete
    }

    override fun run() {
        while (true) {
            try {
                if (!active) {
                    synchronized(guard) {
                        emitAll()
                        while (!active) guard.wait()
                    }
                    continue
                }
                synchronized(guard) {
                    if (active) {
                        sample(System.currentTimeMillis())
                        // wait() does not hold a wakelock; sampling pauses while the device sleeps.
                        guard.wait(pollInterval)
                    }
                }
            } catch (error: Exception) {
                ProbeMain.log("connection watch failed: ${error.javaClass.simpleName}: ${error.message}")
                sleep(MAX_INTERVAL_MS)
            }
        }
    }

    /**
     * Merges byte counters from one finished trace. [toWallMs] maps trace timestamps to wall time,
     * letting each send be classified by whether the app was in use at that instant.
     */
    fun addTraffic(
        flowsFromTrace: Map<NetworkPackets.Flow, NetworkPackets.Bytes>,
        traceStart: Long,
        toWallMs: (Long) -> Long
    ) {
        if (flowsFromTrace.isEmpty()) return
        synchronized(guard) {
            val now = System.currentTimeMillis()
            for ((flow, bytes) in flowsFromTrace) {
                if (bytes.sent == 0L && bytes.received == 0L) continue
                if (spool.exclusions.blocks(flow.uid, null, traceStart, now)) continue
                val route = routes[routeKey(flow.uid, flow.proto, flow.localPort)]
                val contact = if (route != null) {
                    flows.getOrPut(route.contactKey) {
                        Flow(JSONObject(route.baseEvent.toString()), now, countingBytes)
                    }
                } else {
                    flows.getOrPut("${flow.uid}|${flow.proto}||${flow.remotePort}") {
                        Flow(baseTemplate(flow.uid, flow.proto, "", flow.remotePort), now, countingBytes)
                    }
                }
                contact.counted = true
                contact.sent += bytes.sent
                contact.received += bytes.received
                for ((timestamp, count) in bytes.sentAt) {
                    if (!wasAttended(flow.uid, toWallMs(timestamp))) {
                        contact.sentUnattended += count
                    }
                }
                contact.lastSeen = maxOf(contact.lastSeen, now)
            }
        }
    }

    private fun sample(now: Long) {
        val exclusions = spool.exclusions
        flows.values.removeAll { exclusions.blocks(it.baseEvent.getInt("uid"), null, it.startedAt, now) }
        val stateCache = HashMap<Int, String>()
        for ((path, proto) in SOCKET_TABLES) {
            val text = runCatching { File(path).readText() }.getOrNull() ?: continue
            for (socket in ProcNet.parse(text, proto)) {
                if (exclusions.blocks(socket.uid, null, now)) continue
                stateCache.getOrPut(socket.uid) { states.state(socket.uid) }
                val key = "${socket.uid}|${socket.proto}|${socket.addr}|${socket.port}"
                val contact = flows.getOrPut(key) {
                    Flow(
                        baseTemplate(socket.uid, socket.proto, socket.addr, socket.port, stateCache),
                        now,
                        countingBytes
                    )
                }
                contact.lastSeen = now
                contact.inodes += socket.inode
                val keyForPort = routeKey(socket.uid, socket.proto, socket.localPort)
                val route = routes[keyForPort]
                if (route == null || route.contactKey != key) {
                    routes[keyForPort] = Route(key, contact.baseEvent, now)
                } else {
                    route.lastSeen = now
                }
            }
        }
        routes.values.removeAll { now - it.lastSeen > ROUTE_MEMORY_MS }
        flows.entries.removeAll { (_, contact) ->
            val expired = now - contact.lastSeen >= IDLE_MS || now - contact.startedAt >= MAX_SPAN_MS
            if (expired) emit(contact)
            expired
        }
        for (contact in flows.values) {
            val neverSent = contact.lastEmitAt == 0L
            val changed = now - contact.lastEmitAt >= PROGRESS_MS &&
                contact.snapshotSummary() != contact.lastEmitSummary
            if (neverSent || changed) emit(contact, now)
        }
    }

    private fun baseTemplate(
        uid: Int,
        proto: String,
        addr: String,
        port: Int,
        cache: HashMap<Int, String>? = null
    ) = JSONObject()
        .put("kind", "net")
        .put("uid", uid)
        .put("proto", proto)
        .put("addr", addr)
        .put("port", port)
        .put("state", cache?.getOrPut(uid) { states.state(uid) } ?: states.state(uid))
        .put("screen", states.screenOn)

    /** Whether the app was visible and the screen on at time [at]. */
    private fun wasAttended(uid: Int, at: Long): Boolean =
        states.screenAt(at) && states.stateAt(uid, at) !in UNATTENDED_STATES

    private fun routeKey(uid: Int, proto: String, localPort: Int) = "$uid|$proto|$localPort"

    private fun emitAll() {
        flows.values.forEach { emit(it) }
        flows.clear()
    }

    /** Writes [contact] as it stands; [progressAt] marks a refresh write that leaves the flow open. */
    private fun emit(contact: Flow, progressAt: Long = 0L) {
        if (progressAt == 0L && contact.lastEmitAt != 0L &&
            contact.snapshotSummary() == contact.lastEmitSummary
        ) return
        val event = JSONObject(contact.baseEvent.toString())
            .put("t", contact.startedAt)
            .put("end", contact.lastSeen)
            .put("count", contact.inodes.size)
        if (contact.counted) {
            event.put("sent", contact.sent)
                .put("received", contact.received)
                .put("sentUnattended", contact.sentUnattended)
        }
        runCatching { spool.append(event) }.onSuccess {
            if (progressAt != 0L) {
                contact.lastEmitAt = progressAt
                contact.lastEmitSummary = contact.snapshotSummary()
            }
        }.onFailure {
            incomplete = true
            ProbeMain.log("spool write failed: ${it.javaClass.simpleName}")
        }
    }

    private companion object {
        val SOCKET_TABLES = listOf(
            "/proc/net/tcp" to "tcp",
            "/proc/net/tcp6" to "tcp",
            "/proc/net/udp" to "udp",
            "/proc/net/udp6" to "udp"
        )
        const val INITIAL_INTERVAL_MS = 5_000L
        const val MIN_INTERVAL_MS = 2_000L
        const val MAX_INTERVAL_MS = 60_000L
        const val IDLE_MS = 60_000L
        const val PROGRESS_MS = 15_000L
        const val MAX_SPAN_MS = 10 * 60_000L
        /** Long enough to survive a trace session so late byte reports can still resolve their route. */
        const val ROUTE_MEMORY_MS = 120_000L
        /** States in which the process is not in front of the user. */
        val UNATTENDED_STATES = setOf("fgsvc", "bg", "cch", "gone")
    }
}