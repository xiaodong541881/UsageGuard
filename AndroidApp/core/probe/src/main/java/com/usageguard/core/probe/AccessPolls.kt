package com.usageguard.core.probe

/**
 * Reconstructs access events by comparing successive AppOps snapshots when no watcher can observe
 * other apps directly. Each snapshot keeps the latest access, rejection and duration per app,
 * operation and attribution tag. A newer timestamp means at least one access happened then; several
 * accesses between snapshots collapse to the latest one, never fabricated.
 *
 * Self and proxied accesses are separated by their flag groups. Running operations (camera,
 * microphone, continuous location) become Active sessions, closed when AppOps stops marking them
 * running or ended from their recorded duration when start and end fell between two snapshots.
 */
internal class AccessPolls(
    private val since: Long,
    private val includeNoted: Boolean = true,
    private val includeActive: Boolean = true
) {
    /** One snapshot entry; timestamps are wall-clock milliseconds, <= 0 when absent. */
    data class Entry(
        val op: String,
        val uid: Int,
        val pkg: String?,
        val attr: String?,
        val self: Times,
        val proxied: Times,
        val running: Boolean
    )

    /** Latest access, refusal and duration (-1 when unknown) for one flag group. */
    data class Times(val access: Long, val reject: Long, val duration: Long)

    sealed class Event {
        abstract val t: Long

        data class Noted(
            val op: String,
            val uid: Int,
            val pkg: String?,
            val attr: String?,
            val flags: Int,
            val result: Int,
            override val t: Long
        ) : Event()

        data class Active(
            val op: String,
            val uid: Int,
            val pkg: String?,
            val attr: String?,
            val active: Boolean,
            override val t: Long
        ) : Event()
    }

    private data class Key(val op: String, val uid: Int, val pkg: String?, val attr: String?)
    private data class Running(val start: Long, val reported: Boolean)

    private val seen = HashMap<Pair<Key, Int>, Long>()

    /** Operations currently marked running, with their start time and whether that start was emitted. */
    private val running = HashMap<Key, Running>()

    /** Changes since the preceding snapshot, ordered by event time. */
    fun diff(entries: List<Entry>, now: Long): List<Event> {
        val events = ArrayList<Event>()
        val observedRunning = HashSet<Key>()

        for (entry in entries) {
            val key = Key(entry.op, entry.uid, entry.pkg, entry.attr)
            val start = entry.self.access
            val previous = running[key]

            if (entry.running) {
                observedRunning += key
                if (previous == null) {
                    // A session already active when monitoring starts is not reported.
                    val reported = start > since
                    running[key] = Running(start, reported)
                    if (reported) events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, true, start)
                } else if (start > previous.start) {
                    // The previous running session ended and another one began between snapshots.
                    if (previous.reported) {
                        events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, false, minOf(start, now))
                    }
                    val reported = start > since
                    running[key] = Running(start, reported)
                    if (reported) events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, true, start)
                }
            } else if (previous != null) {
                running.remove(key)
                if (previous.reported) {
                    val end = when {
                        start > previous.start -> minOf(start, now)
                        entry.self.duration >= 0 && start > 0 -> minOf(start + entry.self.duration, now)
                        else -> now
                    }
                    events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, false, end)
                }
            }

            if (newer(key, SELF_FLAGS, ACCESS, start) && !entry.running) {
                if (entry.self.duration > 0) {
                    events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, true, start)
                    events += Event.Active(entry.op, entry.uid, entry.pkg, entry.attr, false, start + entry.self.duration)
                } else {
                    events += Event.Noted(entry.op, entry.uid, entry.pkg, entry.attr, SELF_FLAGS, ALLOWED, start)
                }
            }
            if (newer(key, SELF_FLAGS, REJECT, entry.self.reject)) {
                events += Event.Noted(entry.op, entry.uid, entry.pkg, entry.attr, SELF_FLAGS, IGNORED, entry.self.reject)
            }
            if (newer(key, PROXIED_FLAGS, ACCESS, entry.proxied.access)) {
                events += Event.Noted(entry.op, entry.uid, entry.pkg, entry.attr, PROXIED_FLAGS, ALLOWED, entry.proxied.access)
            }
            if (newer(key, PROXIED_FLAGS, REJECT, entry.proxied.reject)) {
                events += Event.Noted(entry.op, entry.uid, entry.pkg, entry.attr, PROXIED_FLAGS, IGNORED, entry.proxied.reject)
            }
        }

        // A running app that vanished ended its session no later than now.
        val disappeared = running.keys - observedRunning
        for (key in disappeared) {
            if (running.remove(key)?.reported == true) {
                events += Event.Active(key.op, key.uid, key.pkg, key.attr, false, now)
            }
        }

        if (!includeNoted) events.removeAll { it is Event.Noted }
        if (!includeActive) events.removeAll { it is Event.Active }
        events.sortBy { it.t }
        return events
    }

    /** True when [t] is after both the monitoring start and the previous time seen for this series. */
    private fun newer(key: Key, flags: Int, kind: Int, t: Long): Boolean {
        if (t <= 0) return false
        val slot = key to (flags * 2 + kind)
        if (t <= (seen[slot] ?: since)) return false
        seen[slot] = t
        return true
    }

    companion object {
        /** AppOpsManager.OP_FLAG_SELF, OP_FLAG_TRUSTED_PROXY and OP_FLAG_UNTRUSTED_PROXY. */
        const val SELF_FLAGS = 0x1 or 0x2 or 0x4
        /** AppOpsManager.OP_FLAG_TRUSTED_PROXIED and OP_FLAG_UNTRUSTED_PROXIED. */
        const val PROXIED_FLAGS = 0x8 or 0x10
        private const val ACCESS = 0
        private const val REJECT = 1
        /** AppOpsManager.MODE_ALLOWED and MODE_IGNORED. */
        private const val ALLOWED = 0
        private const val IGNORED = 1
    }
}