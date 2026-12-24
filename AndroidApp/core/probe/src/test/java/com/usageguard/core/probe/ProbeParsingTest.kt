package com.usageguard.core.probe

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ProbeParsingTest {

    @Test
    fun dumpTextHandlesVendorHeadersAndUidForms() {
        assertEquals("123", DumpText.normalize(" \u0661\u0662\u0663 "))
        assertEquals("android:coarse_location", DumpText.operation("COARSE_LOCATION (allow):"))
        assertEquals("vendor:MIUIOP(10036)", DumpText.operation("MIUIOP(10036):"))
        assertNull(DumpText.operation("not an operation"))
        assertEquals("fgsvc", DumpText.state("fgsvcl"))
        assertEquals(10084, DumpText.uid("u0a84:"))
        assertEquals(1000, DumpText.uid("1000"))
        assertEquals(-1, DumpText.uid("u0i5"))
    }

    @Test
    fun observationBucketFoldsOnlySameStateInsideWindow() {
        val event = JSONObject().put("op", "android:fine_location")
        val state = ObservationState("top", true)
        val bucket = ObservationBucket(event, 1_000L, state)
        assertTrue(bucket.add(1_500L, state, 1_000L))
        assertFalse(bucket.add(1_600L, ObservationState("bg", false), 1_000L))
        assertFalse(bucket.add(2_000L, state, 1_000L))
        val out = bucket.event()
        assertEquals(1_000L, out.getLong("t"))
        assertEquals(1_500L, out.getLong("end"))
        assertEquals(2, out.getInt("count"))
        assertEquals("top", out.getString("state"))
        assertTrue(out.getBoolean("screen"))
    }

    @Test
    fun processTreeScanReadsProcessAndThreadNames() {
        val process = concat(
            varintField(1, 101),
            bytesField(3, "com.demo\u0000--flag".toByteArray()),
            varintField(5, 10_234)
        )
        val thread = concat(
            varintField(1, 201),
            bytesField(2, "worker".toByteArray()),
            varintField(3, 101)
        )
        val processTree = concat(bytesField(1, process), bytesField(2, thread))
        val trace = bytesField(1, bytesField(2, processTree))

        val tree = ProcessTreeScan.parse(trace)
        assertEquals(ProcessTreeScan.Process(10_234, "com.demo"), tree.processes[101])
        assertEquals(ProcessTreeScan.Thread(101, "worker"), tree.threads[201])
    }

    @Test
    fun networkPacketsAggregatesSinglePacketsAndBundles() {
        val outgoing = concat(
            varintField(1, 2),
            varintField(3, 120),
            varintField(4, 10_234),
            varintField(6, 6),
            varintField(8, 443),
            varintField(9, 51000)
        )
        val firstPacket = concat(varintField(8, 200), bytesField(88, outgoing))

        val incomingContext = concat(
            varintField(1, 1),
            varintField(4, 10_234),
            varintField(6, 17),
            varintField(8, 5353),
            varintField(9, 53)
        )
        val bundle = concat(
            bytesField(2, incomingContext),
            bytesField(4, concat(varint(30), varint(40))),
            varintField(7, 70)
        )
        val secondPacket = concat(varintField(8, 300), bytesField(92, bundle))
        val trace = concat(bytesField(1, firstPacket), bytesField(1, secondPacket))

        val result = NetworkPackets.parse(trace, 100L)
        assertEquals(300L, result.watermarkNs)
        val tcp = result.flows.getValue(NetworkPackets.Flow(10_234, "tcp", 443, 51000))
        assertEquals(120L, tcp.sent)
        assertEquals(listOf(200L to 120L), tcp.sentAt)
        val udp = result.flows.getValue(NetworkPackets.Flow(10_234, "udp", 5353, 53))
        assertEquals(70L, udp.received)

        assertTrue(NetworkPackets.parse(trace, 300L).flows.isEmpty())
    }

    @Test
    fun locationProvidersReadIdentityAndBoundServiceForms() {
        val dump = """
            Location Providers:
              network provider:
                identity=10266/com.oplus.location
              gps provider:
                service={com.google.android.gms/com.google.android.location.NetworkLocationService}@1[u0]
              passive provider:
                identity=1000/android
            Location Manager:
        """.trimIndent()
        val parsed = LocationProviders.parse(dump) { pkg ->
            if (pkg == "com.google.android.gms") 10_123 else null
        }
        assertEquals(3, parsed.length())
        assertEquals("network", parsed.getJSONObject(0).getString("name"))
        assertEquals(10_266, parsed.getJSONObject(0).getInt("uid"))
        assertEquals("com.oplus.location", parsed.getJSONObject(0).getString("pkg"))
        assertEquals("gps", parsed.getJSONObject(1).getString("name"))
        assertEquals(10_123, parsed.getJSONObject(1).getInt("uid"))
        assertEquals("passive", parsed.getJSONObject(2).getString("name"))
    }

    @Test
    fun projectionPollReportsSessionTransitionsOnly() {
        val poll = ProjectionPoll()
        val active = "(com.demo, uid=10234): TYPE_SCREEN_CAPTURE"
        assertTrue(poll.update(projectionDump("null")).isEmpty())
        assertEquals(
            listOf(ProjectionPoll.Change(ProjectionPoll.Owner(10_234, "com.demo"), true)),
            poll.update(projectionDump(active))
        )
        assertTrue(poll.update(projectionDump(active)).isEmpty())
        assertEquals(
            listOf(ProjectionPoll.Change(ProjectionPoll.Owner(10_234, "com.demo"), false)),
            poll.update(projectionDump("(com.demo, uid=10234): TYPE_PRESENTATION"))
        )
    }

    @Test
    fun permissionChangesOrdersWritesAndListsFailures() {
        val bgName = "android.permission.ACCESS_BACKGROUND_LOCATION"
        val coarseName = "android.permission.ACCESS_COARSE_LOCATION"
        val camera = Grant("camera", false, true)
        val mic = Grant("mic", true, true)
        val background = Grant(bgName, false, true)
        val coarse = Grant(coarseName, false, false)
        val rows = listOf(camera, mic, background, coarse)

        val changes = PermissionChanges(rows, "allow", "camera,mic,$bgName,$coarseName", emptySet())
        assertTrue(changes.allow)
        assertEquals(listOf("camera", bgName), changes.writes)
        assertEquals(
            listOf(coarseName, bgName),
            changes.failed(listOf(camera.copy(allowed = true), mic, background))
        )

        assertEquals(
            listOf(bgName, "camera", coarseName),
            orderPermissions(listOf("camera", bgName, coarseName), false)
        )

        assertTrue(PermissionChanges(rows, "restoreAll", "camera", emptySet()).writes.isEmpty())
        assertEquals(
            listOf("camera"),
            PermissionChanges(rows, "restoreAll", "camera", setOf("camera")).writes
        )
    }

    @Test
    fun restrictionsFollowLedgerAndModeRules() {
        assertEquals(RestrictionState.UNKNOWN, standbyReading(null, false).state)
        assertEquals(RestrictionReading(RestrictionState.RESTRICTED, true), standbyReading(45, true))
        assertEquals(RestrictionState.AVAILABLE, standbyReading(10, false).state)
        assertEquals(RestrictionState.LOCKED, standbyReading(50, false).state)

        val saved = JSONObject()
        val receipt = RestrictionReceipt(saved, "10234")
        receipt.record(Restriction.BACKGROUND, "batch-1")
        assertEquals("batch-1", receipt.id)
        assertTrue(receipt.contains(Restriction.BACKGROUND))
        receipt.record(Restriction.WAKE, "batch-2")
        assertFalse(receipt.contains(Restriction.BACKGROUND))
        assertTrue(receipt.contains(Restriction.WAKE))
        receipt.forget(Restriction.WAKE)
        assertEquals("", receipt.id)

        val denied = AppAccess.OpState("ignore", null)
        assertEquals(
            RestrictionReading(RestrictionState.RESTRICTED, true),
            operationReading(Restriction.BACKGROUND, denied, true, "allow")
        )
        assertEquals(
            RestrictionState.UNSUPPORTED,
            operationReading(Restriction.BACKGROUND, AppAccess.OpState("allow", null), false, "allow").state
        )
        assertEquals(
            RestrictionState.UNKNOWN,
            operationReading(Restriction.BACKGROUND, null, true, "allow").state
        )
        assertEquals(
            RestrictionState.LOCKED,
            operationReading(Restriction.OVERLAY, AppAccess.OpState("default", null), true, "default").state
        )
        assertEquals(
            RestrictionState.AVAILABLE,
            operationReading(Restriction.WAKE, AppAccess.OpState("default", null), true, "default").state
        )
    }

    @Test
    fun packageProtectionRequiresExactVendorEvidence() {
        val log = "1735000000.123 1234 5678 W OplusForbidUninstallAppManager: Cannot uninstall customize protect app com.demo"
        assertEquals(
            "OplusForbidUninstallAppManager: Cannot uninstall customize protect app com.demo",
            PackageProtection.evidence(log, 1234, "com.demo", disable = false, 1_735_000_000_000L, 1_735_000_001_000L)
        )
        assertNull(PackageProtection.evidence(log, 9999, "com.demo", false, 1_735_000_000_000L, 1_735_000_001_000L))
        assertNull(PackageProtection.evidence("DELETE_FAILED_INTERNAL_ERROR", 1234, "com.demo", false, 0L, Long.MAX_VALUE))
    }

    @Test
    fun protoCursorWalksFtraceEventsAndPackedFields() {
        val event = varintField(3, 42)
        val bundle = bytesField(2, event)
        val trace = bytesField(1, bytesField(1, bundle))
        val seen = ArrayList<Long>()
        ProtoCursor.forEachFtraceEvent(trace) { cursor ->
            while (cursor.next()) if (cursor.field == 3) seen += cursor.value
        }
        assertEquals(listOf(42L), seen)

        val packedMessage = bytesField(1, concat(varint(5), varint(7), varint(9)))
        val cursor = ProtoCursor(packedMessage, 0, packedMessage.size)
        assertTrue(cursor.next())
        assertEquals(1, cursor.field)
        assertTrue(cursor.isMessage)
        assertEquals(21L, cursor.sumPacked())
    }

    private fun projectionDump(owner: String): String = "Media Projection:\n  $owner\n"

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var current = value
        while (true) {
            if (current and 0x7FL.inv() == 0L) {
                out.write(current.toInt())
                return out.toByteArray()
            }
            out.write(((current and 0x7F) or 0x80).toInt())
            current = current ushr 7
        }
    }

    private fun tag(field: Int, wireType: Int): ByteArray = varint(((field shl 3) or wireType).toLong())
    private fun varintField(field: Int, value: Long): ByteArray = concat(tag(field, 0), varint(value))
    private fun bytesField(field: Int, payload: ByteArray): ByteArray =
        concat(tag(field, 2), varint(payload.size.toLong()), payload)
}