package com.usageguard.data.source

import com.usageguard.data.source.channel.ChannelFallback
import com.usageguard.data.source.channel.PmInventorySource
import com.usageguard.data.source.channel.ReadChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 通道回退执行器测试：顺序尝试、跳过不可用、全部不可用时走 PM API 回退（纯 JVM）。 */
class SystemQueryFallbackTest {

    private class FakeChannel(
        override val name: String,
        override val available: Boolean,
        private val output: String?,
    ) : ReadChannel {
        val calls = mutableListOf<String>()
        override suspend fun run(command: String, timeoutMs: Long): String? {
            calls.add(command)
            return output
        }
    }

    private class FakePm(var snapshots: List<AppSnapshot> = emptyList()) : PmInventorySource {
        var called = false
        override fun installedSnapshots(includeDisabled: Boolean): List<AppSnapshot> {
            called = true
            return snapshots
        }
    }

    @Test
    fun `skips unavailable channels and returns first successful output`() = runTest {
        val ch1 = FakeChannel("root", available = false, output = "root-out")
        val ch2 = FakeChannel("wireless", available = true, output = "wireless-out")
        val fallback = ChannelFallback({ listOf(ch1, ch2) })

        val out = fallback.run("dumpsys appops")

        assertEquals("wireless-out", out)
        assertEquals(emptyList<String>(), ch1.calls)
        assertEquals(listOf("dumpsys appops"), ch2.calls)
    }

    @Test
    fun `blank or failed output from available channel falls through to next`() = runTest {
        val ch1 = FakeChannel("root", available = true, output = null)   // 执行失败
        val ch2 = FakeChannel("wireless", available = true, output = "  ") // 输出为空白
        val ch3 = FakeChannel("shizuku", available = true, output = "ok")
        val fallback = ChannelFallback({ listOf(ch1, ch2, ch3) })

        assertEquals("ok", fallback.run("cmd overlay list"))
        assertEquals(listOf("cmd overlay list"), ch1.calls)
        assertEquals(listOf("cmd overlay list"), ch2.calls)
        assertEquals(listOf("cmd overlay list"), ch3.calls)
    }

    @Test
    fun `no available channel returns null for command`() = runTest {
        val fallback = ChannelFallback({ listOf(FakeChannel("root", false, "x")) })
        assertNull(fallback.run("dumpsys appops"))
    }

    @Test
    fun `snapshots use shell inventory when channels available`() = runTest {
        val root = FakeChannel("root", available = true, output = null) // 命令失败也应回退下一通道
        val wireless = object : ReadChannel {
            override val name = "wireless"
            override val available = true
            private val outputs = mapOf(
                "pm list packages -U -i --user 0" to "package:com.android.settings uid=1000",
                "dumpsys package packages" to
                    "Packages:\n  Package [com.android.settings] (a):\n    userId=1000\n    pkgFlags=[ FLAG_SYSTEM ]\n    codePath=/system/app/Settings\n    User 0: installed=true enabled=0",
                "cmd package query-activities --components --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER" to
                    "package:com.android.settings/.Settings",
                "cmd overlay list --user 0" to "",
            )
            override suspend fun run(command: String, timeoutMs: Long): String? = outputs[command]
        }
        val pm = FakePm(snapshots = listOf(AppSnapshot(pkg = "com.pm.fallback", sourceDir = "/data/app/x/base.apk")))
        val fallback = ChannelFallback({ listOf(root, wireless) }, pm)

        val snaps = fallback.snapshots(includeDisabled = true)

        assertTrue(snaps.isNotEmpty())
        assertEquals("com.android.settings", snaps.single().pkg)
        assertTrue(snaps.single().system)
        assertEquals(AppSource.SYSTEM_PREINSTALLED, snaps.single().source)
        assertTrue("PM 回退不应被调用", !pm.called)
    }

    @Test
    fun `snapshots fall back to pm api when no channel`() = runTest {
        val pm = FakePm(
            snapshots = listOf(
                AppSnapshot(pkg = "com.a", sourceDir = "/data/app/com.a-1/base.apk"),
                AppSnapshot(pkg = "com.android.settings", sourceDir = "/system/app/Settings", system = true, hasLauncher = true),
            ),
        )
        val fallback = ChannelFallback({ emptyList() }, pm)

        val snaps = fallback.snapshots(includeDisabled = true)

        assertTrue(pm.called)
        assertEquals(2, snaps.size)
        assertEquals(AppSource.OTHER, snaps.first().source) // 缺安装者元数据 → 来源未知
        assertEquals(AppSource.SYSTEM_PREINSTALLED, snaps[1].source)
    }

    @Test
    fun `snapshots fall back to pm api when shell output unparsable`() = runTest {
        val ch = FakeChannel("root", available = true, output = "garbage")
        val pm = FakePm(snapshots = listOf(AppSnapshot(pkg = "com.a")))
        val fallback = ChannelFallback({ listOf(ch) }, pm)

        val snaps = fallback.snapshots(includeDisabled = true)

        assertTrue(pm.called)
        assertEquals(listOf("com.a"), snaps.map { it.pkg })
    }
}
