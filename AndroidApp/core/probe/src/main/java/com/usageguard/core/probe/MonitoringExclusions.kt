package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject

/** User-defined monitoring exclusions, with closed intervals kept for imported history. */
class MonitoringExclusions(val rules: List<Rule> = emptyList()) {
    data class Rule(val pkg: String, val uid: Int, val from: Long, val until: Long? = null) {
        fun matches(candidateUid: Int, candidatePkg: String?): Boolean =
            if (candidatePkg == null) candidateUid < 0 || uid == candidateUid
            else candidateUid >= 0 && candidateUid / PER_USER_RANGE == uid / PER_USER_RANGE && pkg == candidatePkg
    }

    val active: Map<String, Rule> = rules.filter { it.until == null }.associateBy { it.pkg }
    private val indexedByUid = rules.groupBy { it.uid }
    private val indexedByPackage = rules.groupBy { it.pkg }

    private fun candidates(uid: Int, pkg: String?): List<Rule> = when {
        uid < 0 && pkg == null -> rules
        pkg == null -> indexedByUid[uid].orEmpty()
        else -> indexedByPackage[pkg].orEmpty()
    }

    fun hides(uid: Int, pkg: String? = null): Boolean =
        candidates(uid, pkg).any { it.until == null && it.matches(uid, pkg) }

    /** Record timestamps are inclusive. The exclusion ends at the first millisecond we may record again. */
    fun blocks(uid: Int, pkg: String?, from: Long, to: Long = from): Boolean {
        val last = maxOf(from, to)
        return candidates(uid, pkg).any { rule ->
            rule.matches(uid, pkg) && rule.from <= last && (rule.until == null || rule.until > maxOf(from, rule.from))
        }
    }

    fun resumedAt(uid: Int, pkg: String?, t: Long): Long = candidates(uid, pkg).asSequence()
        .filter { it.matches(uid, pkg) }
        .mapNotNull { it.until }
        .filter { it <= t }
        .maxOrNull() ?: 0

    fun hidesProcess(uid: Int, process: String?): Boolean =
        hides(uid) || (process != null && hides(uid, process.substringBefore(':')))

    internal fun blocksProcess(uid: Int, process: String?, t: Long, end: Long = t): Boolean =
        blocks(uid, null, t, end) || (process != null && blocks(uid, process.substringBefore(':'), t, end))

    fun blocksEvent(event: JSONObject): Boolean {
        if (rules.isEmpty() || !event.has("uid")) return false
        val uid = event.getInt("uid")
        val from = event.getLong("t")
        val end = event.optLong("end", from)
        val process = event.optString("process", "").ifEmpty { null }
        return when (event.optString("kind")) {
            "proc_start" -> {
                val host = hostingPackage(event.optString("component"))
                if (host != null) blocks(uid, host, from, end) else blocksProcess(uid, process, from, end)
            }
            "call" -> blocksProcess(uid, process, from, end)
            else -> blocks(uid, event.optString("pkg", "").ifEmpty { null }, from, end)
        }
    }

    fun set(pkg: String, uid: Int, excluded: Boolean, now: Long): MonitoringExclusions {
        val current = active[pkg]
        if (!excluded && current == null) return this
        if (excluded && current?.uid == uid) return this
        val closed = rules.map { if (it === current) it.copy(until = now) else it }
        // A reinstalled package receives a new UID; never extend its rule back onto the previous owner.
        return MonitoringExclusions(if (excluded) closed + Rule(pkg, uid, now) else closed)
    }

    fun toJson(): JSONArray = JSONArray().apply {
        for (rule in rules) {
            put(JSONObject().put("pkg", rule.pkg).put("uid", rule.uid).put("from", rule.from).put("until", rule.until))
        }
    }

    companion object {
        private const val PER_USER_RANGE = 100_000
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*")

        fun hostingPackage(component: String): String? = component
            .substringBefore('/', missingDelimiterValue = "")
            .trimStart('{')
            .takeIf(PACKAGE_NAME::matches)

        fun parse(array: JSONArray?): MonitoringExclusions {
            val source = array ?: return MonitoringExclusions()
            val parsed = ArrayList<Rule>(source.length())
            for (index in 0 until source.length()) {
                val row = source.getJSONObject(index)
                parsed += Rule(
                    pkg = row.getString("pkg"),
                    uid = row.getInt("uid"),
                    from = row.getLong("from"),
                    until = if (row.isNull("until")) null else row.getLong("until")
                )
            }
            return MonitoringExclusions(parsed)
        }
    }
}