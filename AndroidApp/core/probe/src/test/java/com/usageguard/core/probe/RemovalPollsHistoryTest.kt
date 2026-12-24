package com.usageguard.core.probe

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class RemovalPollsHistoryTest {

    @Test
    fun systemRemovalHandlesKeepDataInstallStateAndReset() {
        val calls = ArrayList<Pair<Long, Int>>()
        val removed = removeSystemApp(
            keepData = false,
            resetUpdates = false,
            target = { RemovalTarget(100, 5L, updated = false) },
            installed = { false },
            uninstall = { version, flags ->
                calls += version to flags
                RemovalResult(null, "removed")
            }
        )
        assertNull(removed.failure)
        assertEquals("removed", removed.detail)
        assertEquals(listOf(5L to 4), calls)

        val withDataCalls = ArrayList<Pair<Long, Int>>()
        removeSystemApp(
            keepData = true,
            resetUpdates = false,
            target = { RemovalTarget(100, 6L, updated = false) },
            installed = { false },
            uninstall = { version, flags ->
                withDataCalls += version to flags
                RemovalResult(null, "ok")
            }
        )
        assertEquals(listOf(6L to 5), withDataCalls)

        val stillThere = removeSystemApp(
            keepData = false,
            resetUpdates = false,
            target = { RemovalTarget(100, 5L, updated = false) },
            installed = { true },
            uninstall = { _, _ -> RemovalResult(null, "returned") }
        )
        assertEquals(PackageChangeFailure.NOT_APPLIED, stillThere.failure)

        val unknownInstall = removeSystemApp(
            keepData = false,
            resetUpdates = false,
            target = { RemovalTarget(100, 5L, updated = false) },
            installed = { null },
            uninstall = { _, _ -> RemovalResult(null, "returned") }
        )
        assertEquals(PackageChangeFailure.UNVERIFIED, unknownInstall.failure)
        assertEquals("returned", unknownInstall.detail)

        val missing = removeSystemApp(false, false, { null }, { false }, { _, _ -> error("must not run") })
        assertEquals(PackageChangeFailure.UNVERIFIED, missing.failure)
        assertEquals("Package state unavailable", missing.detail)

        val resetCalls = ArrayList<Pair<Long, Int>>()
        val targets = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(100, 10L, updated = false))
        )
        val resetDone = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { targets.removeFirstOrNull() },
            installed = { false },
            uninstall = { version, flags ->
                resetCalls += version to flags
                RemovalResult(null, "removed-$version-$flags")
            }
        )
        assertNull(resetDone.failure)
        assertEquals("removed-10-4", resetDone.detail)
        assertEquals(listOf(20L to 0, 10L to 4), resetCalls)

        val noUpdate = removeSystemApp(
            false, true, { RemovalTarget(100, 10L, updated = false) }, { false }, { _, _ -> error("must not run") }
        )
        assertEquals(PackageChangeFailure.NOT_APPLIED, noUpdate.failure)
        assertEquals("No system update", noUpdate.detail)
        assertThrows(IllegalArgumentException::class.java) {
            removeSystemApp(true, true, { error("must not run") }, { false }, { _, _ -> error("must not run") })
        }
    }

    @Test
    fun systemRemovalReportsPartialResetAndUnverifiedState() {
        val resetOnlyTargets = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(100, 10L, updated = false))
        )
        var calls = 0
        val resetOnly = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { resetOnlyTargets.removeFirstOrNull() },
            installed = { true },
            uninstall = { _, _ ->
                calls++
                RemovalResult(if (calls == 1) null else PackageChangeFailure.NOT_APPLIED, "second failed")
            }
        )
        assertEquals(PackageChangeFailure.RESET_ONLY, resetOnly.failure)
        assertEquals("second failed", resetOnly.detail)

        val failedResetTargets = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(100, 10L, updated = false))
        )
        var failedCalls = 0
        val failedReset = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { failedResetTargets.removeFirstOrNull() },
            installed = { false },
            uninstall = { _, _ ->
                failedCalls++
                RemovalResult(PackageChangeFailure.NOT_APPLIED, "reset failed")
            }
        )
        assertEquals(PackageChangeFailure.RESET_ONLY, failedReset.failure)
        assertEquals("reset failed", failedReset.detail)
        assertEquals(1, failedCalls)

        val stillUpdatedTargets = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(100, 20L, updated = true))
        )
        val failedResetKeptUpdate = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { stillUpdatedTargets.removeFirstOrNull() },
            installed = { false },
            uninstall = { _, _ -> RemovalResult(PackageChangeFailure.NOT_APPLIED, "reset failed") }
        )
        assertEquals(PackageChangeFailure.NOT_APPLIED, failedResetKeptUpdate.failure)
        assertEquals("reset failed", failedResetKeptUpdate.detail)

        val stillUpdatedSuccess = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(100, 20L, updated = true))
        )
        val unknownAfterReset = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { stillUpdatedSuccess.removeFirstOrNull() },
            installed = { false },
            uninstall = { _, _ -> RemovalResult(null, "ok") }
        )
        assertEquals(PackageChangeFailure.UNVERIFIED, unknownAfterReset.failure)
        assertEquals("Package state unavailable", unknownAfterReset.detail)

        val changedUid = ArrayDeque(
            listOf(RemovalTarget(100, 20L, updated = true), RemovalTarget(101, 10L, updated = false))
        )
        val uidChanged = removeSystemApp(
            keepData = false,
            resetUpdates = true,
            target = { changedUid.removeFirstOrNull() },
            installed = { false },
            uninstall = { _, _ -> RemovalResult(null, "ok") }
        )
        assertEquals(PackageChangeFailure.UNVERIFIED, uidChanged.failure)
        assertEquals("Package state unavailable", uidChanged.detail)
    }

    @Test
    fun appOpsHistoryParsesSnapshotsAndMakerOperations() {
        assertEquals(3_723_456L, AppOpsHistory.millis("+1h2m3s456ms"))
        assertEquals(120_000L, AppOpsHistory.millis("+2m"))
        assertEquals("2026-11-14 20:26:30.666", AppOpsHistory.padMillis("2026-11-14 20:26:30.666"))
        assertEquals("2026-11-14 20:26:30.500", AppOpsHistory.padMillis("2026-11-14 20:26:30.5"))

        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val begin0 = format.parse("2026-11-14 20:26:30.666")!!.time
        val end0 = format.parse("2026-11-14 20:36:30.666")!!.time
        val begin1 = format.parse("2026-11-14 21:00:00.000")!!.time
        val end1 = format.parse("2026-11-14 21:05:00.000")!!.time
        val now = format.parse("2026-11-15 00:00:00.000")!!.time
        val dump = """
            History:
              snapshot:
              begin = 2026-11-14 20:26:30.666 (-28m50s614ms)
              end = 2026-11-14 20:36:30.666
              Uid u0a94:
              Package com.demo:
              Attribution null:
              CAMERA:
              [top-s] = access=2, reject=1, duration=+1s500ms
              [bg-tpd] = access=3, reject=0, duration=+2s
              [bg-s] = access=4, reject=2, duration=+500ms
              [top-d] = access=9, reject=0, duration=+9s
              snapshot:
              begin = 2026-11-14 21:00:00.000
              end = 2026-11-14 21:05:00.000
              Uid u0a94:
              Package com.demo:
              Attribution null:
              CAMERA:
              [top-s] = access=1, reject=0, duration=+250ms
        """.trimIndent()

        val parsed = AppOpsHistory.parse(dump, setOf("android:camera"), since = 0L, now = now)
        assertEquals(2, parsed.length())
        val newest = parsed.getJSONObject(0)
        assertEquals(begin1, newest.getLong("from"))
        assertEquals(end1, newest.getLong("to"))
        val firstOp = newest.getJSONArray("ops").getJSONObject(0)
        assertEquals("android:camera", firstOp.getString("op"))
        assertEquals(1L, firstOp.getLong("fg"))
        assertEquals(250L, firstOp.getLong("durationMs"))

        val older = parsed.getJSONObject(1)
        assertEquals(begin0, older.getLong("from"))
        assertEquals(end0, older.getLong("to"))
        val totals = older.getJSONArray("ops").getJSONObject(0)
        assertEquals(2L, totals.getLong("fg"))
        assertEquals(4L, totals.getLong("bg"))
        assertEquals(1L, totals.getLong("fgRejected"))
        assertEquals(2L, totals.getLong("bgRejected"))
        assertEquals(2000L, totals.getLong("durationMs"))

        val sinceEnd = AppOpsHistory.parse(dump, setOf("android:camera"), since = end0, now = now)
        assertEquals(1, sinceEnd.length())
        assertEquals(begin1, sinceEnd.getJSONObject(0).getLong("from"))

        val maker = """
            History:
              snapshot:
              begin = 2026-11-14 21:00:00.000
              end = 2026-11-14 21:05:00.000
              Uid 10094:
              Package com.demo:
              Attribution null:
              CAMERA:
              [top-s] = access=1, reject=0, duration=+0ms
        """.trimIndent()
        val makerResult = AppOpsHistory.parse(maker, emptySet(), since = 0L, now = now, isMakerOp = { it == "android:camera" })
        assertEquals(
            "vendor:CAMERA",
            makerResult.getJSONObject(0).getJSONArray("ops").getJSONObject(0).getString("op")
        )

        assertThrows(IllegalStateException::class.java) {
            AppOpsHistory.parse("History:\nsnapshot:\nbegin = 2026-11-14 21:00:00.000\n", setOf("android:camera"), 0L, now)
        }
    }

    @Test
    fun appOpsHistoryAggregatesTablesAndAppliesExclusions() {
        val header = "UID|PACKAGE_NAME|DEVICE_ID|OP_NAME|ATTRIBUTION_TAG|ACCESS_TIME|ACCESS_COUNTS" +
            "|REJECT_COUNTS|DURATION|UID_STATE|OP_FLAGS|ATTRIBUTION_CHAIN_ID|ATTRIBUTION_FLAGS"
        val aggregated = """
            LONG_INTERVAL(Aggregation Bucket)=15 Minutes
            ------------Aggregated App Ops-------------
            $header
            10094|com.demo|0|CAMERA|null|2026-11-14 20:30:00.000|2|1|1500|top|s|0|0
            10094|com.demo|0|CAMERA|null|2026-11-14 20:30:00.000|1|0|2500|bg|s|0|0
            10094|com.demo|0|CAMERA|null|2026-11-14 20:30:00.000|5|0|100|top|tpd|0|0
        """.trimIndent()
        val discrete = """
            ------------Discrete App Ops-------------
            $header
            10095|com.other|0|RECORD_AUDIO|null|2026-11-14 20:30:10.000|3|0|300|bg|s|0|0
        """.trimIndent()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .parse("2026-11-14 21:00:00.000")!!.time

        val parsed = AppOpsHistory.parse(
            aggregated,
            setOf("android:camera", "android:record_audio"),
            since = 0L,
            now = now,
            discreteDump = discrete
        )
        assertEquals(1, parsed.length())
        val ops = parsed.getJSONObject(0).getJSONArray("ops")
        assertEquals(2, ops.length())
        val byPkg = (0 until ops.length()).map { ops.getJSONObject(it) }.associateBy { it.getString("pkg") }
        val demo = byPkg.getValue("com.demo")
        assertEquals(2L, demo.getLong("fg"))
        assertEquals(1L, demo.getLong("bg"))
        assertEquals(1L, demo.getLong("fgRejected"))
        assertEquals(0L, demo.getLong("bgRejected"))
        assertEquals(4000L, demo.getLong("durationMs"))
        val other = byPkg.getValue("com.other")
        assertEquals(3L, other.getLong("bg"))
        assertEquals(300L, other.getLong("durationMs"))

        val excluded = AppOpsHistory.parse(
            aggregated,
            setOf("android:camera", "android:record_audio"),
            since = 0L,
            now = now,
            exclusions = MonitoringExclusions().set("com.other", 10095, true, 0L),
            discreteDump = discrete
        )
        assertEquals(1, excluded.getJSONObject(0).getJSONArray("ops").length())
        assertEquals(
            "com.demo",
            excluded.getJSONObject(0).getJSONArray("ops").getJSONObject(0).getString("pkg")
        )

        val outside = AppOpsHistory.parse(
            aggregated,
            setOf("android:camera"),
            since = now,
            now = now,
            discreteDump = discrete
        )
        assertEquals(0, outside.length())
    }

    @Test
    fun accessPollsReconstructsNotedAndActiveEvents() {
        val keyEntry = AccessPolls.Entry(
            op = "android:camera",
            uid = 100,
            pkg = "com.demo",
            attr = "tag",
            self = AccessPolls.Times(2000L, 0L, 0L),
            proxied = AccessPolls.Times(0L, 0L, 0L),
            running = true
        )
        val activeStart = AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", true, 2000L)
        val activeStop = AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", false, 3000L)
        val activeRestart = AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", true, 3000L)

        val polls = AccessPolls(since = 1000L)
        assertEquals(listOf(activeStart), polls.diff(listOf(keyEntry), now = 2500L))
        assertTrue(polls.diff(listOf(keyEntry), now = 2600L).isEmpty())

        val restarted = keyEntry.copy(self = AccessPolls.Times(3000L, 0L, 0L))
        assertEquals(listOf(activeStop, activeRestart), polls.diff(listOf(restarted), now = 3500L))

        val stopped = restarted.copy(
            self = AccessPolls.Times(3000L, 0L, 5000L),
            running = false
        )
        val closed = AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", false, 4000L)
        assertEquals(listOf(closed), polls.diff(listOf(stopped), now = 4000L))
        assertTrue(polls.diff(listOf(stopped), now = 4500L).isEmpty())

        val vanished = AccessPolls(since = 1000L)
        val runningEntry = keyEntry.copy(self = AccessPolls.Times(7000L, 0L, 0L))
        assertEquals(
            listOf(AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", true, 7000L)),
            vanished.diff(listOf(runningEntry), now = 7500L)
        )
        assertEquals(
            listOf(AccessPolls.Event.Active("android:camera", 100, "com.demo", "tag", false, 8000L)),
            vanished.diff(emptyList(), now = 8000L)
        )
    }

    @Test
    fun accessPollsSeparatesFlagsDurationsAndFilters() {
        val notedPolls = AccessPolls(since = 1000L)
        val entry = AccessPolls.Entry(
            op = "android:camera",
            uid = 100,
            pkg = "com.demo",
            attr = null,
            self = AccessPolls.Times(5000L, 5100L, 0L),
            proxied = AccessPolls.Times(5200L, 5300L, 0L),
            running = false
        )
        val events = notedPolls.diff(listOf(entry), now = 6000L)
        assertEquals(
            listOf(
                AccessPolls.Event.Noted("android:camera", 100, "com.demo", null, AccessPolls.SELF_FLAGS, 0, 5000L),
                AccessPolls.Event.Noted("android:camera", 100, "com.demo", null, AccessPolls.SELF_FLAGS, 1, 5100L),
                AccessPolls.Event.Noted("android:camera", 100, "com.demo", null, AccessPolls.PROXIED_FLAGS, 0, 5200L),
                AccessPolls.Event.Noted("android:camera", 100, "com.demo", null, AccessPolls.PROXIED_FLAGS, 1, 5300L)
            ),
            events
        )
        assertTrue(notedPolls.diff(listOf(entry), now = 6100L).isEmpty())

        val withDuration = entry.copy(self = AccessPolls.Times(5400L, 5100L, 700L))
        assertEquals(
            listOf(
                AccessPolls.Event.Active("android:camera", 100, "com.demo", null, true, 5400L),
                AccessPolls.Event.Active("android:camera", 100, "com.demo", null, false, 6100L)
            ),
            notedPolls.diff(listOf(withDuration), now = 6000L)
        )

        val idle = AccessPolls.Times(0L, 0L, 0L)
        val onlyActive = AccessPolls(since = 1000L, includeNoted = false)
        assertTrue(
            onlyActive.diff(
                listOf(entry.copy(self = AccessPolls.Times(2000L, 2100L, 0L), proxied = idle)),
                now = 3000L
            ).isEmpty()
        )
        val onlyNoted = AccessPolls(since = 1000L, includeActive = false)
        assertTrue(
            onlyNoted.diff(
                listOf(entry.copy(self = AccessPolls.Times(2000L, 0L, 0L), proxied = idle, running = true)),
                now = 3000L
            ).isEmpty()
        )

        val preExisting = AccessPolls(since = 5000L)
        assertTrue(
            preExisting.diff(
                listOf(entry.copy(self = AccessPolls.Times(3000L, 0L, 0L), proxied = idle, running = true)),
                now = 6000L
            ).isEmpty()
        )
        assertTrue(
            preExisting.diff(
                listOf(entry.copy(self = AccessPolls.Times(3000L, 0L, -1L), proxied = idle, running = false)),
                now = 7000L
            ).isEmpty()
        )
    }
}