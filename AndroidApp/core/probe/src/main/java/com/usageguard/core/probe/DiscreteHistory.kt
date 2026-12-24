package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Reads per-access history from `dumpsys appops --include-discrete 0` (the record behind the
 * system Privacy Dashboard), or from the newer SQLite history table when present.
 */
internal object DiscreteHistory {
    const val SECTION = "Discrete accesses:"
    const val APP_OPS_STATE = "Current AppOps Service state:"
    private val accessLine = Regex("^Access \\[([a-z]+)-([a-z]+)\\] at (\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d(?:\\.\\d{1,3})?)(?: for (\\d+) milliseconds)?")
    private val latestLine = Regex("^Access: \\[([a-z]+)-([a-z]+)\\] (\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}) \\([^)]*\\)(?: duration=(\\+\\S+))?")

    /** Android 11 exposes the latest access per attribution, state and flag in its regular dump. */
    fun parseLatest(
        dump: String,
        ops: Set<String>,
        fromTime: Long,
        now: Long,
        exclusions: MonitoringExclusions = MonitoringExclusions()
    ): List<JSONObject> {
        val rows = ArrayList<JSONObject>()
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { isLenient = false }
        var uid = -1
        var pkg: String? = null
        var op: String? = null
        var attribution: String? = null
        var insideAttribution = false

        for (raw in dump.lineSequence()) {
            val line = DumpText.normalize(raw)
            when {
                line.startsWith("Uid ") -> {
                    uid = DumpText.uid(line.removePrefix("Uid "))
                    pkg = null
                    op = null
                    insideAttribution = false
                }
                line.startsWith("Package ") -> {
                    pkg = line.removePrefix("Package ").removeSuffix(":")
                    op = null
                    insideAttribution = false
                }
                line.endsWith("):") -> {
                    op = DumpText.operation(line)?.takeIf { it in ops }
                    insideAttribution = false
                }
                line.endsWith("=[") -> {
                    attribution = line.removeSuffix("=[").takeUnless { it == "null" }
                    insideAttribution = true
                }
                line == "]" -> insideAttribution = false
                insideAttribution && line.startsWith("Access: ") -> {
                    val owner = pkg ?: continue
                    val operation = op ?: continue
                    if (uid < 0 || exclusions.hides(uid, owner)) continue
                    val match = latestLine.find(line) ?: continue
                    val time = runCatching { format.parse(match.groupValues[3])?.time }.getOrNull() ?: continue
                    if (time !in fromTime..now || time <= 0L) continue
                    val duration = AppOpsHistory.millis(match.groupValues[4]).coerceIn(0L, now - time)
                    val end = time + duration
                    if (exclusions.blocks(uid, owner, time, end)) continue
                    rows += JSONObject()
                        .put("kind", "history")
                        .put("t", time)
                        .put("end", end)
                        .put("op", operation)
                        .put("uid", uid)
                        .put("pkg", owner)
                        .put("attr", attribution)
                        .put("state", DumpText.state(match.groupValues[1]))
                        .put("via", match.groupValues[2])
                }
            }
        }
        return uniqueByAccess(rows)
    }

    fun parse(
        dump: String,
        ops: Set<String>,
        fromTime: Long,
        exclusions: MonitoringExclusions = MonitoringExclusions()
    ): List<JSONObject> {
        if (AppOpsHistoryTable.contains(dump, AppOpsHistoryTable.DISCRETE)) {
            return readTable(dump, ops, fromTime, exclusions)
        }
        val section = dump.substringAfter(SECTION, missingDelimiterValue = "")
        val rows = ArrayList<JSONObject>()
        var uid = -1
        var pkg: String? = null
        var op: String? = null
        var attribution: String? = null
        val withMillis = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val withoutMillis = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        for (raw in section.lineSequence()) {
            val line = DumpText.normalize(raw)
            when {
                line.isEmpty() || line.startsWith("Largest chain id") || line.startsWith("Device:") -> Unit
                line.startsWith("Uid: ") -> {
                    uid = DumpText.uid(line.removePrefix("Uid: "))
                    pkg = null
                    op = null
                }
                line.startsWith("Package: ") -> {
                    pkg = line.removePrefix("Package: ")
                    op = null
                }
                line.startsWith("Attribution: ") -> {
                    attribution = line.removePrefix("Attribution: ").takeUnless { it == "null" }
                }
                line.startsWith("Access ") || line.startsWith("Reject ") -> {
                    if (exclusions.hides(uid, pkg)) continue
                    val match = accessLine.find(line) ?: continue
                    val name = op ?: continue
                    if (name !in ops || uid < 0) continue
                    val stamp = AppOpsHistory.padMillis(match.groupValues[3])
                    val time = (if ('.' in stamp) withMillis else withoutMillis).parse(stamp)?.time ?: continue
                    if (time < fromTime) continue
                    val duration = match.groupValues[4].toLongOrNull() ?: 0L
                    if (exclusions.blocks(uid, pkg, time, time + duration)) continue
                    rows += JSONObject()
                        .put("kind", "history")
                        .put("t", time)
                        .put("end", time + duration)
                        .put("op", name)
                        .put("uid", uid)
                        .put("pkg", pkg)
                        .put("attr", attribution)
                        .put("state", DumpText.state(match.groupValues[1]))
                        .put("via", match.groupValues[2])
                }
                // Any unclassified line starts a new operation block. Even an unknown operation
                // clears the previous one so its access lines are not attributed incorrectly.
                else -> {
                    op = DumpText.operation(line)
                    attribution = null
                }
            }
        }
        return uniqueByAccess(rows)
    }

    private data class AccessKey(val uid: Int, val pkg: String, val op: String, val attr: String?, val time: Long)

    /** Keeps the longest duration when the same access appears twice, then orders by start time. */
    private fun uniqueByAccess(rows: List<JSONObject>): List<JSONObject> = rows.groupBy {
        AccessKey(
            uid = it.getInt("uid"),
            pkg = it.optString("pkg"),
            op = it.getString("op"),
            attr = it.optString("attr").takeIf(String::isNotEmpty),
            time = it.getLong("t")
        )
    }.values.map { duplicates -> duplicates.maxBy { it.getLong("end") } }.sortedBy { it.getLong("t") }

    private fun readTable(
        dump: String,
        ops: Set<String>,
        fromTime: Long,
        exclusions: MonitoringExclusions
    ): List<JSONObject> = AppOpsHistoryTable.read(dump, AppOpsHistoryTable.DISCRETE)
        .filter { it.op in ops && it.time >= fromTime && (it.accesses > 0 || it.duration > 0) }
        .filterNot { exclusions.hides(it.uid, it.pkg) }
        // The system may emit separate rows for the start and the end of one access.
        .groupBy { AccessKey(it.uid, it.pkg, it.op, it.attr, it.time) }
        .values.mapNotNull { group ->
            val longest = group.maxBy { it.duration }
            val count = group.maxOf { it.accesses }
            val durationEnd = longest.time + longest.duration
            if (exclusions.blocks(longest.uid, longest.pkg, longest.time, durationEnd)) return@mapNotNull null
            // A summed duration across multiple accesses does not prove one continuous interval.
            val end = if (count == 1) durationEnd else longest.time
            JSONObject()
                .put("kind", "history")
                .put("t", longest.time)
                .put("end", end)
                .put("op", longest.op)
                .put("uid", longest.uid)
                .put("pkg", longest.pkg)
                .put("attr", longest.attr)
                .put("state", longest.state)
                .put("via", longest.via)
                .put("count", count.coerceAtLeast(1))
        }.sortedBy { it.getLong("t") }

    /** Pages through an immutable parsed list; page boundaries do not split a timestamp group. */
    fun page(rows: List<JSONObject>, offset: Int, max: Int): JSONObject {
        require(offset in 0..rows.size && max > 0)
        var next = offset
        var chars = 0
        val events = JSONArray()
        while (next < rows.size && events.length() < max) {
            val row = rows[next]
            chars += row.toString().length + 1
            if (chars > MAX_PAGE_CHARS) {
                check(next > offset) { "A discrete access exceeds the page size" }
                break
            }
            events.put(row)
            next++
        }
        return JSONObject().put("events", events).put("next", next).put("more", next < rows.size)
    }

    private const val MAX_PAGE_CHARS = 200_000
}