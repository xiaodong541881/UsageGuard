// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.probe

/**
 * What state each uid was in, and whether the screen was on, at any moment of the last [keepMs]:
 * events are judged at their own time, not at the time the monitor gets round to them. Each entry
 * holds from its time until the next one; the latest entry of a uid is kept however old it is.
 */
internal class StateHistory(private val keepMs: Long = KEEP_MS) {
    private val byUid = HashMap<Int, ArrayDeque<Pair<Long, String>>>()
    private val evictedBeforeByUid = HashMap<Int, Long>()
    private val screen = ArrayDeque<Pair<Long, Boolean>>()
    private var screenEvictedBefore = Long.MIN_VALUE
    /** Before this time nothing was observed. */
    @Volatile var since = Long.MAX_VALUE
        private set

    @Synchronized
    fun begin(t: Long, states: Map<Int, String>, screenOn: Boolean) {
        since = t
        states.forEach { (uid, state) -> record(uid, t, state) }
        recordScreen(t, screenOn)
    }

    @Synchronized
    fun recordNow(uid: Int, state: String) = record(uid, System.currentTimeMillis(), state)

    @Synchronized
    fun record(uid: Int, t: Long, state: String) {
        val list = byUid.getOrPut(uid) { ArrayDeque() }
        insertSorted(list, t, state, dedupConsecutive = false)
        val evicted = prune(list, list.last().first)
        if (evicted) evictedBeforeByUid[uid] = maxOf(evictedBeforeByUid[uid] ?: Long.MIN_VALUE, list.first().first)
    }

    @Synchronized
    fun recordScreen(t: Long, on: Boolean) {
        insertSorted(screen, t, on, dedupConsecutive = true)
        if (prune(screen, screen.last().first)) {
            screenEvictedBefore = maxOf(screenEvictedBefore, screen.first().first)
        }
    }

    /**
     * The uid's state at [t]: the latest entry at or before it, "gone" when the uid was not seen
     * running by then, null when [t] predates observation or was evicted. The system reports a
     * change a little after it happens, so a change reported within [REPORT_DELAY_MS] after [t]
     * counts if it is the more active state: an app opening the camera as it comes to the front is
     * in the front.
     */
    @Synchronized
    fun stateAt(uid: Int, t: Long): String? {
        if (t < since) return null
        val evictedBefore = evictedBeforeByUid[uid]
        if (evictedBefore != null && t < evictedBefore) return null
        val list = byUid[uid] ?: return GONE
        var low = 0
        var high = list.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (list[mid].first <= t) low = mid + 1 else high = mid
        }
        var best = if (low > 0) list[low - 1].second else GONE
        var bestRank = rank(best)
        val limit = t + REPORT_DELAY_MS
        var i = low
        while (i < list.size && list[i].first <= limit) {
            val candidate = list[i].second
            val r = rank(candidate)
            if (r < bestRank) {
                best = candidate
                bestRank = r
            }
            i++
        }
        return best
    }

    @Synchronized
    fun screenAt(t: Long): Boolean? {
        if (t < since || t < screenEvictedBefore || screen.isEmpty()) return null
        var low = 0
        var high = screen.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (screen[mid].first <= t) low = mid + 1 else high = mid
        }
        return if (low > 0) screen[low - 1].second else null
    }

    private fun <T> insertSorted(list: ArrayDeque<Pair<Long, T>>, t: Long, value: T, dedupConsecutive: Boolean) {
        if (list.isEmpty()) {
            list.addLast(t to value)
            return
        }
        if (t >= list.last().first) {
            val last = list.last()
            if (dedupConsecutive && last.second == value) return
            if (last.first == t && last.second == value) return
            list.addLast(t to value)
            return
        }
        // Maintain chronological order under concurrent binder delivery or wall-clock steps.
        var pos = list.size
        while (pos > 0 && list[pos - 1].first > t) pos--
        if (pos > 0 && list[pos - 1].first == t && list[pos - 1].second == value) return
        if (dedupConsecutive && pos > 0 && list[pos - 1].second == value) return
        list.add(pos, t to value)
        if (dedupConsecutive && pos + 1 < list.size && list[pos + 1].second == value) list.removeAt(pos + 1)
    }

    private fun <T> prune(list: ArrayDeque<Pair<Long, T>>, now: Long): Boolean {
        var removed = false
        while (list.size > 1 && list[1].first < now - keepMs) {
            list.removeFirst()
            removed = true
        }
        return removed
    }

    companion object {
        const val GONE = "gone"
        const val REPORT_DELAY_MS = 2_000L

        /** Lower is more active; attended states ("pers", "top", "fg") always outrank unattended ones. */
        fun rank(state: String): Int = when (state) {
            "pers" -> 0
            "top" -> 1
            "fg" -> 2
            "fgsvc" -> 3
            "bg" -> 4
            "cch" -> 5
            GONE -> 6
            else -> 7
        }
        /** Long enough for the slowest consumer: a trace chunk parsed a few minutes after it was written. */
        const val KEEP_MS = 30 * 60_000L
    }
}
