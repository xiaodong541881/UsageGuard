package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PackageLogicTest {

    @Test
    fun packageDumpParsesEntryStateAndUserScopedInstallTime() {
        val dump = """
            Packages:
              Package [com.demo] (aaa):
                appId=10234
                pkgFlags=[ HAS_CODE ALLOW_BACKUP UPDATED_SYSTEM_APP ]
                sharedUser=SharedUserSetting{123 abc/10234}
                codePath=/data/app/com.demo
                firstInstallTime=2026-01-01 00:00:00
                User 0: ceDataInode=1 installed=true enabled=0 suspended=true
                  suspendingPackage=<0>com.android.shell
              Package [com.other] (bbb):
                appId=10235
                pkgFlags=[ SYSTEM ]
                firstInstallTime=2026-01-02 00:00:00
                User 0: installed=false enabled=3
              Package [com.work] (ccc):
                appId=10236
                User 10: installed=true enabled=4 suspended=true
                  suspendingPackage=com.android.shell
        """.trimIndent()

        val forZero = PackageDump.parse(dump, 0)
        val demo = forZero.packages.getValue("com.demo")
        assertEquals(10_234, demo.appId)
        assertEquals(setOf("HAS_CODE", "ALLOW_BACKUP", "UPDATED_SYSTEM_APP"), demo.flags)
        assertEquals("abc", demo.sharedUser)
        assertEquals("/data/app/com.demo", demo.codePath)
        assertEquals(true, demo.system)
        assertEquals(true, demo.hasCode)
        assertEquals(false, demo.persistent)
        assertEquals(PackageDump.UserState(true, 0, true, suspendedByShell = true), forZero.userStates["com.demo"])
        assertEquals(PackageDump.UserState(false, 3, null), forZero.userStates["com.other"])
        assertFalse("com.work" in forZero.userStates)
        assertTrue(forZero.firstInstall.containsKey("com.other"))
        assertNull(forZero.userStates.getValue("com.demo").takeIf { it.disabledByUser })

        val forTen = PackageDump.parse(dump, 10)
        assertFalse("com.demo" in forTen.userStates)
        assertEquals(PackageDump.UserState(true, 4, true, suspendedByShell = true), forTen.userStates["com.work"])
    }

    @Test
    fun packageDumpReadsPermissionsSharedGrantsAndLockedGrants() {
        val dump = """
            Packages:
              Package [com.demo] (aaa):
                requested permissions:
                  android.permission.CAMERA
                  android.permission.INTERNET
                install permissions:
                  android.permission.INTERNET: granted=true, flags=[SYSTEM_FIXED]
                User 0: installed=true
                  runtime permissions:
                    android.permission.CAMERA: granted=true, flags=[SYSTEM_FIXED|USER_SENSITIVE]
                    android.permission.RECORD_AUDIO: granted=true, flags=[GRANTED_BY_ROLE]
                    android.permission.ACCESS_FINE_LOCATION: granted=false, flags=[SYSTEM_FIXED]
            Shared users:
              SharedUser [android.uid.shared] (bbb):
                appId=1000
                User 0:
                  runtime permissions:
                    android.permission.RECORD_AUDIO: granted=true, flags=[GRANTED_BY_ROLE]
        """.trimIndent()

        val permissions = PackageDump.permissions(dump, "com.demo", 1000, 0)
        assertNotNull(permissions)
        assertEquals(listOf("android.permission.CAMERA", "android.permission.INTERNET"), permissions!!.requested)
        assertEquals(PackageDump.PermissionGrant(true, setOf("SYSTEM_FIXED")), permissions.installed["android.permission.INTERNET"])
        assertEquals(setOf("android.permission.RECORD_AUDIO"), permissions.runtime.keys)
        assertEquals(PackageDump.PermissionGrant(true, setOf("GRANTED_BY_ROLE")), permissions.runtime["android.permission.RECORD_AUDIO"])

        val (fixed, role) = PackageDump.lockedGrants(dump, 0)
        assertEquals(setOf("android.permission.CAMERA"), fixed["com.demo"])
        assertEquals(setOf("android.permission.RECORD_AUDIO"), role["com.demo"])
    }

    @Test
    fun packageDumpDetectsRunningProcessForUser() {
        val dump = """
            Some header
            ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)
              *APP* UID 10234 ProcessRecord{abc 1234:com.demo/u0a234}
        """.trimIndent()
        assertEquals(true, PackageDump.processRunning(dump, 0))
        assertEquals(false, PackageDump.processRunning(dump, 10))
        assertNull(PackageDump.processRunning("no header", 0))
        val broken = """
            ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)
              *APP* UID unknown ProcessRecord{bad}
        """.trimIndent()
        assertNull(PackageDump.processRunning(broken, 0))
    }

    @Test
    fun packageInventoryValidatesListsAndBuildsRows() {
        assertEquals(true, PackageInventory.installed("package:android\npackage:com.demo\n", "com.demo"))
        assertEquals(false, PackageInventory.installed("package:android\n", "com.demo"))
        assertNull(PackageInventory.installed("package:com.demo\n", "com.demo"))
        assertNull(PackageInventory.installed("package:android\ngarbage\n", "com.demo"))

        val dump = PackageDump.parse(
            """
            Packages:
              Package [android] (system):
                appId=1000
                pkgFlags=[ SYSTEM ]
                firstInstallTime=2025-12-31 23:58:00
                User 0: installed=true
              Package [com.demo] (aaa):
                appId=10234
                pkgFlags=[ HAS_CODE UPDATED_SYSTEM_APP ]
                codePath=/data/app/com.demo
                firstInstallTime=2026-01-01 00:00:00
                User 0: installed=true enabled=0 suspended=false
              Package [com.missing] (bbb):
                appId=10239
                User 0: installed=false enabled=3
            """.trimIndent(), 0
        )
        val rows = PackageInventory.packages(
            user = 0,
            dump = dump,
            all = mapOf("com.demo" to 10_234),
            installed = null,
            system = null,
            installers = mapOf("com.demo" to "com.android.vending"),
            launcher = setOf("com.demo")
        )
        val demo = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.getString("pkg") == "com.demo" }
        assertEquals(10_234, demo.getInt("uid"))
        assertEquals(true, demo.getBoolean("installed"))
        assertEquals(true, demo.getBoolean("updatedSystemApp"))
        assertEquals(true, demo.getBoolean("system"))
        assertEquals("com.android.vending", demo.getString("installer"))
        assertEquals(true, demo.getBoolean("launcher"))
        assertTrue(demo.has("factory"))
        assertFalse((0 until rows.length()).map { rows.getJSONObject(it).getString("pkg") }.contains("com.missing"))

        val modules = PackageInventory.modules("package:/data/app/base.apk=com.demo versionCode:42\n\npackage:/data/app/x.apk=com.demo versionCode:41")
        assertEquals(1, modules!!.length())
        assertEquals(42L, modules.getJSONObject(0).getLong("version"))
        assertNull(PackageInventory.modules("package:/data/app/base.apk=com.demo\nbroken"))
    }

    @Test
    fun enabledChangeRetriesThroughBinderOnlyWhenSafe() {
        val okReads = ArrayDeque(listOf(0, 1))
        val ok = changeEnabledSetting(
            target = 1,
            read = { okReads.removeFirstOrNull() },
            command = { PackageCommand(PackageCommandOutcome.FINISHED, "ok") },
            binder = { error("should not retry") }
        )
        assertNull(ok.failure)
        assertEquals("pm", ok.path)
        assertEquals("pm=FINISHED/VERIFIED", ok.attempts)

        val reads = ArrayDeque(listOf(0, 0, 1))
        val retried = changeEnabledSetting(
            target = 1,
            read = { reads.removeFirstOrNull() },
            command = { PackageCommand(PackageCommandOutcome.UNAVAILABLE, "missing") },
            binder = { PackageCommand(PackageCommandOutcome.FINISHED, "binder ok") }
        )
        assertNull(retried.failure)
        assertEquals("pm,binder", retried.path)
        assertTrue(retried.output.contains("pm: missing"))
        assertEquals("pm=UNAVAILABLE/NOT_APPLIED binder=FINISHED/VERIFIED", retried.attempts)

        val denied = changeEnabledSetting(
            target = 1,
            read = { 0 },
            command = { PackageCommand(PackageCommandOutcome.DENIED, "denied") },
            binder = { error("must not retry") }
        )
        assertEquals(PackageChangeFailure.PERMISSION_DENIED, denied.failure)
        assertEquals("pm", denied.path)

        val confirmed = EnabledChange(null, "pm", "", "pm=FINISHED/VERIFIED")
            .confirmDisabled("com.demo") { "package:com.demo.extra\n" }
        assertEquals(PackageChangeFailure.UNVERIFIED, confirmed.failure)
        assertTrue(confirmed.attempts.endsWith("disabledList=UNVERIFIED"))
        assertNull(EnabledChange(null, "pm", "", "pm=FINISHED/VERIFIED")
            .confirmDisabled("com.demo") { "package:com.demo\n" }.failure)
    }

    @Test
    fun exclusionsTrackClosedIntervalsAndProcessEvents() {
        var exclusions = MonitoringExclusions()
        exclusions = exclusions.set("com.demo", 10_234, true, 100L)
        assertTrue(exclusions.hides(10_234))
        assertTrue(exclusions.hidesProcess(10_234, "com.demo:worker"))
        assertTrue(exclusions.blocks(10_234, "com.demo", 100L, 150L))
        assertTrue(exclusions.blocks(10_234, "com.demo", 250L, 150L))

        exclusions = exclusions.set("com.demo", 10_234, false, 200L)
        assertFalse(exclusions.hides(10_234, "com.demo"))
        assertFalse(exclusions.blocks(10_234, "com.demo", 200L))
        assertFalse(exclusions.blocks(10_234, "com.demo", 250L, 150L))
        assertEquals(200L, exclusions.resumedAt(10_234, "com.demo", 300L))
        assertEquals(0L, exclusions.resumedAt(10_234, "com.demo", 199L))

        val event = JSONObject()
            .put("kind", "proc_start")
            .put("uid", 10_234)
            .put("t", 120L)
            .put("end", 130L)
            .put("process", "com.demo:sync")
            .put("component", "{com.demo/.SyncService}")
        assertTrue(exclusions.blocksEvent(event))

        val restored = MonitoringExclusions.parse(exclusions.toJson())
        assertEquals(exclusions.rules, restored.rules)
        assertEquals("com.demo", MonitoringExclusions.hostingPackage("{com.demo/.Main}"))
        assertNull(MonitoringExclusions.hostingPackage("not a component"))
    }

    @Test
    fun apkSetDescribesAndSelectsOnlyMatchingToken() {
        val dir = Files.createTempDirectory("apk-set").toFile()
        try {
            val apk = File(dir, "base.apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val set = ApkSet("com.demo", 10_234, 1_000L, 2_000L, 7L, listOf(apk))
            val json = JSONObject(set.describe())
            assertEquals("com.demo", json.getString("pkg"))
            assertEquals(7L, json.getLong("versionCode"))
            assertEquals(1, json.getJSONArray("sizes").length())
            assertEquals(4, json.getJSONArray("sizes").getInt(0))
            val token = json.getString("token")
            assertEquals(apk, set.select(0, token))
            assertThrows(IllegalArgumentException::class.java) { set.select(0, "wrong") }
            assertThrows(IllegalArgumentException::class.java) { set.select(1, token) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun eventWatcherUsesEpochEventsTail() {
        assertEquals(
            listOf("logcat", "-b", "events", "-v", "epoch", "-T", "1", "am_proc_start:I", "*:S"),
            EventLogWatcher.COMMAND
        )
    }
}