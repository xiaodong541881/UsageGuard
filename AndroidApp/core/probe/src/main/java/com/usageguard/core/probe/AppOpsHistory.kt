package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Parses the long-term AppOps record from `dumpsys appops --history`, or the newer aggregated and
 * discrete tables when available. Each entry stores counts and durations per app, operation and
 * process state in time buckets whose size grows with age; individual timestamps are not recorded.
 */
internal object AppOpsHistory {
    const val SECTION = "History:"
    private val snapshotStamp = Regex("^(begin|end) = (\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d(?:\\.\\d{1,3})?)")
    private val countRow = Regex("^\\[([a-z]+)-([a-z]+)\\] = (.*)$")
    private val durationPart = Regex("(\\d+)(d|h|ms|m|s)")

    /** Process states in which the app is not in front of the user. */
    private val UNATTENDED = setOf("fgsvc", "bg", "cch", "gone")

    private class Totals {
        var fg = 0L
        var bg = 0L
        var fgRejected = 0L
        var bgRejected = 0L
        var durationMs = 0L
    }

    private class Slot(val from: Long, val to: Long) {
        val ops = LinkedHashMap<Triple<Int, String, String>, Totals>()
    }

    /**
     * Returns slots that end after [since] and begin before [now], newest first, containing the
     * requested operations ("android:camera" form) plus maker-defined operations ("vendor:...").
     * Proxied accesses (the "d" flag) belong to the requesting app rather than the provider and are
     * skipped here. Each slot is `{"from","to","ops":[...totals...]}`.
     */
    fun parse(
        dump: String,
        ops: Set<String>,
        since: Long,
        now: Long,
        exclusions: MonitoringExclusions = MonitoringExclusions(),
        discreteDump: String? = null,
        isMakerOp: (String) -> Boolean = { false }
    ): JSONArray {
        val makerCache = HashMap<String, String?>()
        fun resolvedName(op: String?): String? = when {
            op == null || op in ops || op.startsWith(DumpText.VENDOR_PREFIX) -> op
            else -> makerCache.getOrPut(op) {
                if (isMakerOp(op)) DumpText.VENDOR_PREFIX + op.removePrefix("android:").uppercase(Locale.US) else null
            }
        }

        val slots = if (AppOpsHistoryTable.contains(dump, AppOpsHistoryTable.AGGREGATED)) {
            readTables(dump, checkNotNull(discreteDump), since, now, exclusions, ::resolvedName)
        } else {
            readSnapshots(dump, since, now, exclusions, ::resolvedName)
        }

        val result = JSONArray()
        for (slot in slots.sortedByDescending { it.from }) {
            val entries = JSONArray()
            for ((key, totals) in slot.ops) {
                if (totals.fg + totals.bg + totals.fgRejected + totals.bgRejected == 0L) continue
                entries.put(
                    JSONObject()
                        .put("uid", key.first)
                        .put("pkg", key.second)
                        .put("op", key.third)
                        .put("fg", totals.fg)
                        .put("bg", totals.bg)
                        .put("fgRejected", totals.fgRejected)
                        .put("bgRejected", totals.bgRejected)
                        .put("durationMs", totals.durationMs)
                )
            }
            result.put(JSONObject().put("from", slot.from).put("to", slot.to).put("ops", entries))
        }
        return result
    }

    private fun readTables(
        dump: String,
        discreteDump: String,
        since: Long,
        now: Long,
        exclusions: MonitoringExclusions,
        nameOf: (String) -> String?
    ): Collection<Slot> {
        val interval = AppOpsHistoryTable.interval(dump)
        val slots = HashMap<Long, Slot>()
        // An access is assigned to either the short-interval or the long-interval table.
        val rows = AppOpsHistoryTable.read(dump, AppOpsHistoryTable.AGGREGATED) +
            AppOpsHistoryTable.read(discreteDump, AppOpsHistoryTable.DISCRETE)
        for (row in rows) {
            if (row.time !in 0..now || row.via.endsWith('d')) continue
            val op = nameOf(row.op) ?: continue
            val from = row.time / interval * interval
            val to = minOf(from + interval, now + 1)
            if (to <= since) continue
            val slot = slots.getOrPut(from) { Slot(from, to) }
            if (exclusions.hides(row.uid, row.pkg) || exclusions.blocks(row.uid, row.pkg, from, to - 1)) continue
            val totals = slot.ops.getOrPut(Triple(row.uid, row.pkg, op)) { Totals() }
            if (row.state in UNATTENDED) {
                totals.bg += row.accesses
                totals.bgRejected += row.rejects
            } else {
                totals.fg += row.accesses
                totals.fgRejected += row.rejects
            }
            totals.durationMs += row.duration
        }
        return slots.values
    }

    private fun readSnapshots(
        dump: String,
        since: Long,
        now: Long,
        exclusions: MonitoringExclusions,
        nameOf: (String) -> String?
    ): List<Slot> {
        val section = dump.substringAfter(SECTION, missingDelimiterValue = "")
        val slots = ArrayList<Slot>()
        val withMillis = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val withoutMillis = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        var begin: Long? = null
        var endSeen = true
        var current: Slot? = null
        var uid = -1
        var pkg: String? = null
        var op: String? = null

        for (raw in section.lineSequence()) {
            val line = DumpText.normalize(raw)
            when {
                line.isEmpty() || line.startsWith("mode=") -> Unit
                line == "snapshot:" -> {
                    check(endSeen) { "Incomplete AppOps snapshot" }
                    endSeen = false
                    current = null
                    begin = null
                    uid = -1
                    pkg = null
                    op = null
                }
                else -> {
                    val marker = snapshotStamp.find(line)
                    if (marker != null) {
                        val text = padMillis(marker.groupValues[2])
                        val time = (if ('.' in text) withMillis else withoutMillis).parse(text)?.time ?: continue
                        if (marker.groupValues[1] == "begin") {
                            begin = time
                        } else {
                            val start = checkNotNull(begin) { "Missing AppOps snapshot start" }
                            endSeen = true
                            // Ignore snapshots outside the requested window or affected by clock jumps.
                            if (start in 0..now && time > since && time >= start) {
                                current = Slot(start, time).also { slots += it }
                            }
                        }
                        continue
                    }
                    when {
                        line.startsWith("Uid ") -> {
                            uid = DumpText.uid(line.removePrefix("Uid "))
                            pkg = null
                            op = null
                        }
                        line.startsWith("Package ") -> {
                            pkg = line.removePrefix("Package ").removeSuffix(":")
                            op = null
                        }
                        line.startsWith("Attribution ") -> op = null
                        line.startsWith("[") -> {
                            val slot = current ?: continue
                            val owner = pkg ?: continue
                            if (exclusions.hides(uid, owner) ||
                                exclusions.blocks(uid, owner, slot.from, slot.to - 1)
                            ) continue
                            val match = countRow.find(line) ?: continue
                            val name = nameOf(op ?: continue) ?: continue
                            if (uid < 0 || match.groupValues[2].endsWith("d")) continue
                            val totals = slot.ops.getOrPut(Triple(uid, owner, name)) { Totals() }
                            val background = DumpText.state(match.groupValues[1]) in UNATTENDED
                            for (part in match.groupValues[3].split(", ")) {
                                val key = part.substringBefore('=')
                                val value = part.substringAfter('=')
                                when (key) {
                                    "access" -> value.toLongOrNull()?.let {
                                        if (background) totals.bg += it else totals.fg += it
                                    }
                                    "reject" -> value.toLongOrNull()?.let {
                                        if (background) totals.bgRejected += it else totals.fgRejected += it
                                    }
                                    "duration" -> totals.durationMs += millis(value)
                                }
                            }
                        }
                        // Any other line names an operation, clearing the previous one even if unknown.
                        else -> op = DumpText.operation(line)
                    }
                }
            }
        }
        check(endSeen) { "Incomplete AppOps snapshot" }
        return slots
    }

    /** Pads 1-2 fractional digits to milliseconds so SimpleDateFormat(".SSS") reads them correctly. */
    internal fun padMillis(stamp: String): String {
        val dot = stamp.lastIndexOf('.')
        if (dot < 0) return stamp
        return when (stamp.length - dot - 1) {
            1 -> "${stamp}00"
            2 -> "${stamp}0"
            else -> stamp
        }
    }

    /** Converts "+1h2m3s456ms" into milliseconds. */
    internal fun millis(text: String): Long = durationPart.findAll(text).sumOf { match ->
        val amount = match.groupValues[1].toLong()
        when (match.groupValues[2]) {
            "d" -> amount * 86_400_000
            "h" -> amount * 3_600_000
            "m" -> amount * 60_000
            "s" -> amount * 1_000
            else -> amount
        }
    }
}