package com.usageguard.core.probe

/**
 * Tracks each UID's foreground/background state and the screen state over the retained window.
 * The latest state of a UID is always kept, even when it is older than [keepMs]. State changes
 * reported slightly after the fact may be applied retroactively only when they are more active.
 */
internal class StateHistory(private val keepMs: Long = KEEP_MS) {
    private val uidHistory = HashMap<Int, ArrayDeque<Pair<Long, String>>>()
    private val evictedBefore = HashMap<Int, Long>()
    private val screenHistory = ArrayDeque<Pair<Long, Boolean>>()
    private var screenEvictedBefore = Long.MIN_VALUE

    /** Nothing was observed before this timestamp. */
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
        val entries = uidHistory.getOrPut(uid) { ArrayDeque() }
        insertSorted(entries, t, state, dedupConsecutive = false)
        val dropped = prune(entries, entries.last().first)
        if (dropped) {
            evictedBefore[uid] = maxOf(evictedBefore[uid] ?: Long.MIN_VALUE, entries.first().first)
        }
    }

    @Synchronized
    fun recordScreen(t: Long, on: Boolean) {
        insertSorted(screenHistory, t, on, dedupConsecutive = true)
        if (prune(screenHistory, screenHistory.last().first)) {
            screenEvictedBefore = maxOf(screenEvictedBefore, screenHistory.first().first)
        }
    }

    /**
     * Returns the UID's state at [t]. An entry up to [REPORT_DELAY_MS] after [t] can still win
     * when it is more active, because the system may report a transition a little late.
     * Returns "gone" when the UID was not running, and null before observation or after eviction.
     */
    @Synchronized
    fun stateAt(uid: Int, t: Long): String? {
        if (t < since) return null
        val cutoff = evictedBefore[uid]
        if (cutoff != null && t < cutoff) return null
        val entries = uidHistory[uid] ?: return GONE

        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].first <= t) low = mid + 1 else high = mid
        }
        var best = if (low > 0) entries[low - 1].second else GONE
        var bestRank = rank(best)
        val limit = t + REPORT_DELAY_MS
        var index = low
        while (index < entries.size && entries[index].first <= limit) {
            val candidate = entries[index].second
            val candidateRank = rank(candidate)
            if (candidateRank < bestRank) {
                best = candidate
                bestRank = candidateRank
            }
            index++
        }
        return best
    }

    @Synchronized
    fun screenAt(t: Long): Boolean? {
        if (t < since || t < screenEvictedBefore || screenHistory.isEmpty()) return null
        var low = 0
        var high = screenHistory.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (screenHistory[mid].first <= t) low = mid + 1 else high = mid
        }
        return if (low > 0) screenHistory[low - 1].second else null
    }

    private fun <T> insertSorted(
        list: ArrayDeque<Pair<Long, T>>,
        t: Long,
        value: T,
        dedupConsecutive: Boolean
    ) {
        if (list.isEmpty()) {
            list.addLast(t to value)
            return
        }
        val last = list.last()
        if (t >= last.first) {
            if (dedupConsecutive && last.second == value) return
            if (last.first == t && last.second == value) return
            list.addLast(t to value)
            return
        }
        // Keep chronological order if concurrent binder delivery or a clock change arrives out of order.
        var insertAt = list.size
        while (insertAt > 0 && list[insertAt - 1].first > t) insertAt--
        val previous = list.getOrNull(insertAt - 1)
        if (previous != null && previous.first == t && previous.second == value) return
        if (dedupConsecutive && previous != null && previous.second == value) return
        list.add(insertAt, t to value)
        if (dedupConsecutive && insertAt + 1 < list.size && list[insertAt + 1].second == value) {
            list.removeAt(insertAt + 1)
        }
    }

    /** Drops entries that are superseded before the retention cutoff, always keeping the newest. */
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

        /** Smaller values are more active; attended states ("pers", "top", "fg") outrank the rest. */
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

        /** Covers the slowest consumer, such as a trace chunk parsed minutes after capture. */
        const val KEEP_MS = 30 * 60_000L
    }
}