package com.usageguard.core.probe

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale

class HistorySpoolTest {

    @Test
    fun eventSpoolAppendsReadsAcknowledgesAndHonorsExclusions() {
        val dir = Files.createTempDirectory("event-spool").toFile()
        try {
            val spool = EventSpool(dir, segmentBytes = 1L)
            assertEquals(0L, spool.lastSequence())
            spool.exclusions = MonitoringExclusions().set("com.muted", 10_234, true, 0L)
            spool.append(JSONObject().put("kind", "generic").put("t", 10L).put("uid", 10_234).put("pkg", "com.muted"))
            assertEquals(0L, spool.lastSequence())

            repeat(4) { index ->
                spool.append(
                    JSONObject().put("kind", "generic").put("t", 20L + index).put("uid", 10_234).put("pkg", "com.demo")
                )
            }
            assertEquals(4L, spool.lastSequence())

            val initial = spool.read(0L, 0L, 10)
            val epoch = initial.getLong("epoch")
            assertTrue(epoch > 0L)
            assertEquals(4, initial.getJSONArray("events").length())
            assertEquals(4L, initial.getLong("last"))
            assertEquals(1L, initial.getLong("first"))
            assertFalse(initial.getBoolean("more"))

            val paged = spool.read(epoch, 0L, 2)
            assertEquals(2, paged.getJSONArray("events").length())
            assertEquals(1, paged.getJSONArray("events").getJSONObject(0).getInt("seq"))
            assertEquals(2, paged.getJSONArray("events").getJSONObject(1).getInt("seq"))
            assertTrue(paged.getBoolean("more"))

            val rest = spool.read(epoch, 2L, 10)
            assertEquals(2, rest.getJSONArray("events").length())
            assertEquals(3, rest.getJSONArray("events").getJSONObject(0).getInt("seq"))
            assertEquals(4, rest.getJSONArray("events").getJSONObject(1).getInt("seq"))
            assertFalse(rest.getBoolean("more"))
            assertEquals(2L, rest.getLong("first"))

            val names = dir.list()!!.toSet()
            assertFalse("events-1.jsonl" in names)
            assertTrue("events-2.jsonl" in names)

            val done = spool.read(epoch, 4L, 10)
            assertEquals(0, done.getJSONArray("events").length())
            assertEquals(4L, done.getLong("first"))
            assertFalse("events-2.jsonl" in dir.list()!!.toSet())
            assertFalse("events-3.jsonl" in dir.list()!!.toSet())
            assertTrue("events-4.jsonl" in dir.list()!!.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun procNetParsesActiveSocketsAndAddresses() {
        val header = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
        val tcpRow = "  12: 0100007F:01BB 04030201:1F90 01 00000000:00000000 00:00000000 00000000 10234        0 123456 1 00000000\n"
        val udpRow = "   7: 0100007F:14E9 08080808:0035 01 00000000:00000000 00:00000000 00000000 1000 0 222 1 00000000\n"
        val skippedRows = buildString {
            append("   8: 0100007F:0050 04030201:1F90 0A 00000000:00000000 00:00000000 00000000 1000 0 333 1 00000000\n")
            append("   9: 0100007F:0050 04030201:1F90 07 00000000:00000000 00:00000000 00000000 1000 0 444 1 00000000\n")
            append("  10: 0100007F:0050 0100007F:1F90 01 00000000:00000000 00:00000000 00000000 1000 0 555 1 00000000\n")
            append("  11: 0100007F:0050 04030201:0000 01 00000000:00000000 00:00000000 00000000 1000 0 666 1 00000000\n")
            append("  12: 0100007F:0050 04030201:1F90 01 00000000:00000000 00:00000000 00000000 abc 0 777 1 00000000\n")
            append("  13: 0100007F:0050 04030201:1F90 01 00000000:00000000 00:00000000 00000000 1000 0 0 1 00000000\n")
            append("garbage\n")
        }
        val tcp = ProcNet.parse(header + tcpRow + skippedRows, "tcp")
        assertEquals(listOf(ProcNet.Socket("tcp", 123456L, 10_234, "1.2.3.4", 8080, 443)), tcp)
        val udp = ProcNet.parse(header + udpRow + skippedRows, "udp")
        assertEquals(listOf(ProcNet.Socket("udp", 222L, 1000, "8.8.8.8", 53, 5353)), udp)
        assertTrue(ProcNet.parse("no newline", "tcp").isEmpty())

        assertEquals("127.0.0.1", ProcNet.address("0100007F"))
        assertEquals("1.2.3.4", ProcNet.address("04030201"))
        assertEquals("::1", ProcNet.address("00000000000000000000000001000000"))
        assertEquals("1.2.3.4", ProcNet.address("0000000000000000FFFF000004030201"))
        assertEquals("2001:db8::1", ProcNet.address("B80D0120000000000000000001000000"))
        assertNull(ProcNet.address("0100"))
        assertNull(ProcNet.address("ZZZZZZZZ"))
    }

    @Test
    fun binderCallsCombineServerSlicesWithClientTransactions() {
        val transaction = concat(
            varintField(1, 1000L),
            varintField(2, 10L),
            bytesField(50, concat(varintField(1, 77L), varintField(3, 555L), varintField(5, 0L), varintField(6, 1L)))
        )
        val received = concat(
            varintField(1, 1100L),
            varintField(2, 20L),
            bytesField(51, varintField(1, 77L))
        )
        val sliceText = "B|1|AIDL::java::com.demo.IService::readData::server"
        val slice = concat(
            varintField(1, 1200L),
            varintField(2, 20L),
            bytesField(3, bytesField(2, sliceText.toByteArray()))
        )
        val trace = concat(
            bytesField(1, bytesField(1, bytesField(2, transaction))),
            bytesField(1, bytesField(1, bytesField(2, received))),
            bytesField(1, bytesField(1, bytesField(2, slice)))
        )

        val result = BinderCalls.parse(trace, 0L, selected = { iface, method -> iface == "IService" && method == "readData" })
        assertEquals(1200L, result.watermarkNs)
        assertEquals(listOf(BinderCalls.Call(1200L, 10, "IService", "readData")), result.calls)
        assertTrue(BinderCalls.parse(trace, 1200L) { _, _ -> true }.calls.isEmpty())
        assertTrue(BinderCalls.parse(trace, 0L) { _, _ -> false }.calls.isEmpty())

        val providerTx = concat(
            varintField(1, 1500L),
            varintField(2, 11L),
            bytesField(50, concat(varintField(1, 88L), varintField(3, 555L), varintField(5, 0L), varintField(6, 9L)))
        )
        val providerTrace = bytesField(1, bytesField(1, bytesField(2, providerTx)))
        val provider = BinderCalls.parse(
            providerTrace,
            watermarkNs = 0L,
            providerOperation = { pid, code -> if (pid == 555 && code == 9) "Provider" to "query" else null },
            selected = { iface, method -> iface == "Provider" && method == "query" }
        )
        assertEquals(listOf(BinderCalls.Call(1500L, 11, "Provider", "query")), provider.calls)
    }

    @Test
    fun appOpsTableAndDiscreteHistoryParseStructuredRows() {
        val dump = """
            LONG_INTERVAL(Aggregation Bucket)=5 Minutes
            ------------Discrete App Ops-------------
            UID|PACKAGE_NAME|DEVICE_ID|OP_NAME|ATTRIBUTION_TAG|ACCESS_TIME|ACCESS_COUNTS|REJECT_COUNTS|DURATION|UID_STATE|OP_FLAGS|ATTRIBUTION_CHAIN_ID|ATTRIBUTION_FLAGS
            10234|com.demo|0|CAMERA|tag1|2026-11-08 15:49:29.506|1|0|60000|top|s|0|0
            10234|com.demo|0|CAMERA|tag1|2026-11-08 15:49:29.506|2|0|30000|top|tpd|0|0
            10234|com.demo|0|RECORD_AUDIO|null|2026-11-08 15:50:00.000|1|0|5000|fg|s|0|0
            10235|com.other|0|CAMERA|null|2026-11-08 15:51:00.000|1|0|-5|top|s|0|0
            10236|com.zero|0|CAMERA|null|2026-11-08 15:52:00.000|0|0|0|top|s|0|0
        """.trimIndent()
        assertTrue(AppOpsHistoryTable.contains(dump, AppOpsHistoryTable.DISCRETE))
        assertEquals(300_000L, AppOpsHistoryTable.interval(dump))
        val rows = AppOpsHistoryTable.read(dump, AppOpsHistoryTable.DISCRETE).toList()
        assertEquals(5, rows.size)
        assertEquals("tag1", rows[0].attr)
        assertEquals("s", rows[0].via)
        assertEquals("tpd", rows[1].via)
        assertEquals(0L, rows[3].duration)

        val fromZero = DiscreteHistory.parse(dump, setOf("android:camera", "android:record_audio"), 0L)
        assertEquals(3, fromZero.size)
        val grouped = fromZero.first { it.getString("op") == "android:camera" && it.getString("pkg") == "com.demo" }
        assertEquals(2, grouped.getInt("count"))
        assertEquals(grouped.getLong("t"), grouped.getLong("end"))
        assertEquals("android:camera", grouped.getString("op"))
        val single = fromZero.first { it.getString("op") == "android:record_audio" }
        assertEquals(1, single.getInt("count"))
        assertEquals(5000L, single.getLong("end") - single.getLong("t"))

        val filtered = DiscreteHistory.parse(
            dump,
            setOf("android:camera"),
            0L,
            MonitoringExclusions().set("com.other", 10_235, true, 0L)
        )
        assertEquals(listOf("com.demo"), filtered.map { it.getString("pkg") })

        val page = DiscreteHistory.page(fromZero, 0, 2)
        assertEquals(2, page.getJSONArray("events").length())
        assertEquals(2, page.getInt("next"))
        assertTrue(page.getBoolean("more"))
        val lastPage = DiscreteHistory.page(fromZero, 2, 10)
        assertEquals(1, lastPage.getJSONArray("events").length())
        assertFalse(lastPage.getBoolean("more"))
    }

    @Test
    fun discreteHistoryReadsTextDumpAndLatestFormat() {
        val textDump = """
            Discrete accesses:
              Uid: 10234
                Package: com.demo
                  CAMERA (allow):
                  Attribution: tagA
                    Access [top-s] at 2026-11-08 15:49:29.506 for 60000 milliseconds
                    Access [top-s] at 2026-11-08 15:49:29.506 for 90000 milliseconds
                    Reject [top-s] at 2026-11-08 15:49:30 for 1000 milliseconds
                  UNKNOWN_OP (allow):
                    Access [top-s] at 2026-11-08 15:49:31 for 1000 milliseconds
        """.trimIndent()
        val parsed = DiscreteHistory.parse(textDump, setOf("android:camera"), fromTime = 0L)
        assertEquals(1, parsed.size)
        val row = parsed[0]
        assertEquals("android:camera", row.getString("op"))
        assertEquals("tagA", row.getString("attr"))
        assertEquals("top", row.getString("state"))
        assertEquals("s", row.getString("via"))
        assertEquals(90_000L, row.getLong("end") - row.getLong("t"))

        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val start = format.parse("2026-11-08 15:49:29.506")!!.time
        assertEquals(start, row.getLong("t"))
        assertTrue(DiscreteHistory.parse(textDump, setOf("android:camera"), start + 1).isEmpty())

        val latestDump = """
            Uid 10234:
              Package com.demo:
                CAMERA (allow):
                  null=[
                    Access: [top-s] 2026-11-08 15:49:29.506 (total) duration=+60000ms
                  ]
        """.trimIndent()
        val now = format.parse("2026-11-08 15:51:00.000")!!.time
        val latest = DiscreteHistory.parseLatest(latestDump, setOf("android:camera"), 0L, now)
        assertEquals(1, latest.size)
        assertEquals(start, latest[0].getLong("t"))
        assertEquals(60_000L, latest[0].getLong("end") - start)
        assertEquals("android:camera", latest[0].getString("op"))
        assertEquals("top", latest[0].getString("state"))
    }

    @Test
    fun stateHistoryHandlesDelayedReportsEvictionAndScreen() {
        val history = StateHistory(keepMs = 1000L)
        history.begin(0L, mapOf(1 to "bg"), screenOn = true)
        assertEquals(0L, history.since)
        history.record(1, 100L, "top")
        history.record(1, 100L, "top")
        history.record(1, 200L, "bg")
        assertEquals("top", history.stateAt(1, 50L))
        assertEquals("top", history.stateAt(1, 100L))
        assertEquals("bg", history.stateAt(1, 210L))
        assertNull(history.stateAt(1, -1L))
        assertEquals("top", history.stateAt(1, 0L))

        history.recordScreen(1200L, true)
        history.recordScreen(1300L, false)
        assertEquals(true, history.screenAt(1250L))
        assertEquals(false, history.screenAt(1300L))
        assertNull(history.screenAt(-1L))

        val delayed = StateHistory(keepMs = 1000L)
        delayed.begin(1000L, mapOf(2 to "bg"), screenOn = true)
        delayed.record(2, 1500L, "top")
        assertEquals("top", delayed.stateAt(2, 1400L))

        val pruned = StateHistory(keepMs = 1000L)
        pruned.begin(0L, mapOf(3 to "bg"), screenOn = true)
        pruned.record(3, 500L, "top")
        pruned.record(3, 2000L, "bg")
        assertNull(pruned.stateAt(3, 499L))
        assertEquals("top", pruned.stateAt(3, 500L))
        assertEquals("top", pruned.stateAt(3, 1500L))
        assertEquals("bg", pruned.stateAt(3, 2000L))

        val reordered = StateHistory(keepMs = 100_000L)
        reordered.begin(0L, mapOf(4 to "top"), screenOn = true)
        reordered.record(4, 300L, "bg")
        reordered.record(4, 200L, "fg")
        assertEquals("fg", reordered.stateAt(4, 250L))
        assertEquals("bg", reordered.stateAt(4, 300L))
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var remaining = value
        while (true) {
            if (remaining and 0x7FL.inv() == 0L) {
                out.write(remaining.toInt())
                return out.toByteArray()
            }
            out.write(((remaining and 0x7F) or 0x80).toInt())
            remaining = remaining ushr 7
        }
    }

    private fun tag(field: Int, wireType: Int): ByteArray = varint(((field shl 3) or wireType).toLong())
    private fun varintField(field: Int, value: Long): ByteArray = concat(tag(field, 0), varint(value))
    private fun bytesField(field: Int, payload: ByteArray): ByteArray =
        concat(tag(field, 2), varint(payload.size.toLong()), payload)
}