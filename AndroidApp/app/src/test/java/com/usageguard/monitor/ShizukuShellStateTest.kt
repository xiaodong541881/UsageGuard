package com.usageguard.monitor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.usageguard.monitor.access.ShizukuFailure
import com.usageguard.monitor.access.ShizukuShell
import com.usageguard.monitor.access.ShizukuState
import com.usageguard.monitor.access.unavailable
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Shizuku 通道在未安装 Shizuku 时的状态机与命令降级行为。
 * 覆盖 P4「去 root 化」中 Shizuku 分支的兜底逻辑：
 * 未安装/未授权时不得崩、不得误报就绪，命令调用必须安全失败。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShizukuShellStateTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `refresh without Shizuku installed reports connection failure and not ready`() {
        val shell = ShizukuShell(context())
        val state = shell.refresh()
        assertFalse(state.installed)
        assertFalse(state.running)
        assertFalse(state.usableIdentity)
        assertFalse(state.authorized)
        assertFalse(state.ready)
        assertFalse(state.canRequestPermission)
        assertEquals(ShizukuFailure.CONNECTION, state.unavailable)
    }

    @Test
    fun `shell command without Shizuku fails safely with CONNECTION`() {
        val shell = ShizukuShell(context())
        val result = shell.shell("echo hi", 5_000)
        assertTrue(result is ShizukuShell.Result.Failed)
        assertEquals(
            ShizukuFailure.CONNECTION,
            (result as ShizukuShell.Result.Failed).reason
        )
    }

    @Test
    fun `asRoot without Shizuku returns null`() {
        val shell = ShizukuShell(context())
        assertNull(shell.asRoot("id", 5_000))
    }

    @Test
    fun `requestAuthorization without Shizuku returns false without dialog`() = runTest {
        val shell = ShizukuShell(context())
        assertFalse(shell.requestAuthorization())
    }

    @Test
    fun `openManager without Shizuku returns false`() {
        val shell = ShizukuShell(context())
        assertFalse(shell.openManager())
    }

    @Test
    fun `openDownload starts the download page`() {
        val shell = ShizukuShell(context())
        assertTrue(shell.openDownload())
    }

    @Test
    fun `default state is not ready`() {
        assertEquals(ShizukuFailure.CONNECTION, ShizukuState().unavailable)
    }
}
