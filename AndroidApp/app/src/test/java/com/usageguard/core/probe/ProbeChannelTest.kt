package com.usageguard.core.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeChannelTest {
    @Test
    fun `start command detaches supervisor and protects probe directory`() {
        val command = ProbeLaunch.startCommand(
            apkPath = "/data/app/~~abc/com.usageguard-1/base.apk",
            packageName = "com.usageguard",
            config = """{"probeToken":"t","ops":[]}""",
            stopWhenDeveloperOff = true
        )
        assertTrue(command.contains("export CLASSPATH='/data/app/~~abc/com.usageguard-1/base.apk'"))
        assertTrue(command.contains("mkdir -p /data/local/tmp/com.usageguard && chmod 700"))
        assertTrue(command.contains("config.json"))
        assertTrue(command.contains("setsid sh -c"))
        assertTrue(command.contains("--nice-name=usageguard_probe"))
        assertTrue(command.contains(ProbeProtocol.MAIN_CLASS))
        assertTrue(command.contains("development_settings_enabled"))
        assertTrue(command.contains("pidof usageguard_probe"))
    }

    @Test
    fun `start command can omit developer-options guard`() {
        val command = ProbeLaunch.startCommand(
            apkPath = "/data/app/base.apk",
            packageName = "com.usageguard",
            config = "{}",
            stopWhenDeveloperOff = false
        )
        assertFalse(command.contains("development_settings_enabled"))
    }

    @Test
    fun `shell quote escapes embedded single quotes`() {
        assertEquals("'a'\\''b'", ProbeLaunch.quote("a'b"))
    }

    @Test
    fun `command output maps permission denial and policy block`() {
        assertEquals(
            PackageChangeFailure.PERMISSION_DENIED,
            PackageChangeFailure.fromCommandOutput("java.lang.SecurityException: Permission denied")
        )
        assertEquals(
            PackageChangeFailure.PERMISSION_DENIED,
            PackageChangeFailure.fromCommandOutput("Failure [only root can delete system app for a particular user]")
        )
        assertEquals(
            PackageChangeFailure.POLICY_BLOCKED,
            PackageChangeFailure.fromCommandOutput("Failure [DELETE_FAILED_DEVICE_POLICY_MANAGER]")
        )
        assertNull(PackageChangeFailure.fromCommandOutput("Success"))
    }

    @Test
    fun `uninstall must confirm package is gone before treating as success`() {
        assertNull(PackageChangeFailure.uninstall(true, "Success", installed = false))
        assertEquals(PackageChangeFailure.NOT_APPLIED, PackageChangeFailure.uninstall(true, "Success", installed = true))
        assertEquals(PackageChangeFailure.UNVERIFIED, PackageChangeFailure.uninstall(true, "pm timed out", installed = false))
        assertEquals(PackageChangeFailure.NOT_APPLIED, PackageChangeFailure.uninstall(true, "Failure", installed = true))
    }

    @Test
    fun `probe data directory lives under local tmp by package name`() {
        assertEquals("/data/local/tmp/com.usageguard", ProbeProtocol.dataDirectory("com.usageguard"))
    }
}