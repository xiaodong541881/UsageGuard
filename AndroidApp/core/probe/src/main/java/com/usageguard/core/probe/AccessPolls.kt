// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.probe

/**
 * Accesses read from successive AppOps snapshots when a watcher cannot observe other apps.
 * Each snapshot keeps, per app, operation and attribution tag, the time of the latest
 * access and refusal, so a newer time than the last snapshot's is at least one access at that time.
 * Several accesses between two snapshots show as their latest one: fewer, never invented.
 *
 * Accesses are told apart by whether the app made them itself ([SELF_FLAGS]) or a provider made
 * them for it ([PROXIED_FLAGS]), as the watchers' flags would. A started operation (camera,
 * microphone, continuous location) shows as a session like the watchers' active events: open while
 * AppOps marks it running, or, if it began and ended between two snapshots, from its start for its
 * recorded duration.
 */
internal class AccessPolls(
    private val since: Long,
    private val includeNoted: Boolean = true,
    private val includeActive: Boolean = true
) {
    /** One snapshot entry; times are wall-clock milliseconds, 0 or less when there is none. */
    data class Entry(
        val op: String, val uid: Int, val pkg: String?, val attr: String?,
        val self: Times, val proxied: Times, val running: Boolean
    )

    /** Latest access, refusal and duration (-1 when unknown) for one group of flags. */
    data class Times(val access: Long, val reject: Long, val duration: Long)

    sealed class Event {
        abstract val t: Long
        data class Noted(val op: String, val uid: Int, val pkg: String?, val attr: String?,
                         val flags: Int, val result: Int, override val t: Long) : Event()
        data class Active(val op: String, val uid: Int, val pkg: String?, val attr: String?,
                          val active: Boolean, override val t: Long) : Event()
    }

    private data class Key(val op: String, val uid: Int, val pkg: String?, val attr: String?)

    private data class Running(val start: Long, val reported: Boolean)

    private val seen = HashMap<Pair<Key, Int>, Long>()
    /** Operations AppOps marks running, with their start time and whether their start was reported. */
    private val running = HashMap<Key, Running>()

    /** What changed since the previous snapshot, in time order. */
    fun diff(entries: List<Entry>, now: Long): List<Event> {
        val out = ArrayList<Event>()
        val stillRunning = HashSet<Key>()
        for (e in entries) {
            val key = Key(e.op, e.uid, e.pkg, e.attr)
            val start = e.self.access
            val prev = running[key]
            if (e.running) {
                stillRunning += key
                if (prev == null) {
                    // One already running when monitoring began is not reported, as the watchers would not.
                    val reported = start > since
                    running[key] = Running(start, reported)
                    if (reported) out += Event.Active(e.op, e.uid, e.pkg, e.attr, true, start)
                } else if (start > prev.start) {
                    // The earlier running session ended and a new one began between two snapshots.
                    if (prev.reported) out += Event.Active(e.op, e.uid, e.pkg, e.attr, false, minOf(start, now))
                    val reported = start > since
                    running[key] = Running(start, reported)
                    if (reported) out += Event.Active(e.op, e.uid, e.pkg, e.attr, true, start)
                }
            } else if (prev != null) {
                running.remove(key)
                if (prev.reported) {
                    val end = if (start > prev.start) minOf(start, now)
                    else if (e.self.duration >= 0 && start > 0) minOf(start + e.self.duration, now)
                    else now
                    out += Event.Active(e.op, e.uid, e.pkg, e.attr, false, end)
                }
            }
            if (newer(key, SELF_FLAGS, ACCESS, start) && !e.running) {
                if (e.self.duration > 0) {
                    out += Event.Active(e.op, e.uid, e.pkg, e.attr, true, start)
                    out += Event.Active(e.op, e.uid, e.pkg, e.attr, false, start + e.self.duration)
                } else {
                    out += Event.Noted(e.op, e.uid, e.pkg, e.attr, SELF_FLAGS, ALLOWED, start)
                }
            }
            if (newer(key, SELF_FLAGS, REJECT, e.self.reject)) {
                out += Event.Noted(e.op, e.uid, e.pkg, e.attr, SELF_FLAGS, IGNORED, e.self.reject)
            }
            if (newer(key, PROXIED_FLAGS, ACCESS, e.proxied.access)) {
                out += Event.Noted(e.op, e.uid, e.pkg, e.attr, PROXIED_FLAGS, ALLOWED, e.proxied.access)
            }
            if (newer(key, PROXIED_FLAGS, REJECT, e.proxied.reject)) {
                out += Event.Noted(e.op, e.uid, e.pkg, e.attr, PROXIED_FLAGS, IGNORED, e.proxied.reject)
            }
        }
        // An app removed while its operation ran no longer appears; its session ends now.
        val gone = running.keys - stillRunning
        for (key in gone) {
            if (running.remove(key)?.reported == true) out += Event.Active(key.op, key.uid, key.pkg, key.attr, false, now)
        }
        // Keep the listener that registered successfully as the source for its events.
        if (!includeNoted) out.removeAll { it is Event.Noted }
        if (!includeActive) out.removeAll { it is Event.Active }
        out.sortBy { it.t }
        return out
    }

    /** Whether [t] is later than both the start of monitoring and the last time seen for this entry. */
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
        /** AppOpsManager.MODE_ALLOWED and MODE_IGNORED, the results the watchers report. */
        private const val ALLOWED = 0
        private const val IGNORED = 1
    }
}
