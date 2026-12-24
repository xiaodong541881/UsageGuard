package com.usageguard.core.probe

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

/** Parser for the table printed by the SQLite AppOps history service. */
internal object AppOpsHistoryTable {
    const val DISCRETE = "------------Discrete App Ops-------------"
    const val AGGREGATED = "------------Aggregated App Ops-------------"
    private const val HEADER = "UID|PACKAGE_NAME|DEVICE_ID|OP_NAME|ATTRIBUTION_TAG|ACCESS_TIME|ACCESS_COUNTS" +
        "|REJECT_COUNTS|DURATION|UID_STATE|OP_FLAGS|ATTRIBUTION_CHAIN_ID|ATTRIBUTION_FLAGS"
    private val aggregationInterval = Regex("LONG_INTERVAL\\(Aggregation Bucket\\)=(\\d+) Minutes?")
    private val validFlags = setOf("s", "tp", "up", "tpd", "upd")
    private val validStates = setOf("pers", "top", "fgsvc", "fg", "bg", "cch", "gone")

    data class Row(
        val uid: Int,
        val pkg: String,
        val op: String,
        val attr: String?,
        val time: Long,
        val accesses: Int,
        val rejects: Int,
        val duration: Long,
        val state: String,
        val via: String
    )

    fun contains(dump: String, section: String): Boolean =
        dump.lineSequence().any { it.trim() == section }

    fun interval(dump: String): Long {
        val minutes = aggregationInterval.find(dump)?.groupValues?.get(1)?.toIntOrNull()
        check(minutes != null && minutes > 0) { "Missing AppOps aggregation interval" }
        return minutes * 60_000L
    }

    fun read(dump: String, section: String): Sequence<Row> {
        val table = dump.lineSequence()
            .map(String::trim)
            .dropWhile { it != section }
            .drop(1)
            .dropWhile(String::isEmpty)
        check(table.firstOrNull() == HEADER) { "Missing AppOps history table header" }
        return sequence {
            val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { isLenient = false }
            for (line in table.drop(1).takeWhile(String::isNotEmpty)) {
                val columns = line.split('|')
                if (columns.size < 13) continue
                // flagsToString may join several flags with pipes as well.
                val flags = columns.subList(10, columns.size - 2)
                if (flags.any { it !in validFlags }) continue
                val uid = columns[0].toIntOrNull()?.takeIf { it >= 0 } ?: continue
                val pkg = columns[1].takeIf { it.isNotBlank() && it != "null" } ?: continue
                val op = DumpText.operation(columns[3]) ?: continue

                val stamp = DumpText.normalize(columns[5])
                val position = ParsePosition(0)
                val parsed = timestampFormat.parse(stamp, position)
                if (parsed == null || position.index != stamp.length) continue

                val accesses = columns[6].toIntOrNull()?.takeIf { it >= 0 } ?: continue
                val rejects = columns[7].toIntOrNull()?.takeIf { it >= 0 } ?: continue
                val duration = columns[8].toLongOrNull()?.coerceAtLeast(0L) ?: continue
                val state = DumpText.state(columns[9]).takeIf { it in validStates } ?: continue
                val via = flags.firstOrNull { it.endsWith('d') } ?: flags.first()
                yield(
                    Row(
                        uid = uid,
                        pkg = pkg,
                        op = op,
                        attr = columns[4].takeUnless { it == "null" },
                        time = parsed.time,
                        accesses = accesses,
                        rejects = rejects,
                        duration = duration,
                        state = state,
                        via = via
                    )
                )
            }
        }
    }
}