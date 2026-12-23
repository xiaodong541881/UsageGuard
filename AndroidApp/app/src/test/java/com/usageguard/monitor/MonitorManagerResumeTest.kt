package com.usageguard.monitor

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 复测问题二-2：回前台自愈判定——未运行且自启开启且通道可用时才自愈；用户主动停止后不自愈复活。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitorManagerResumeTest {

    private fun manager(): MonitorManager {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return MonitorManager(ctx.applicationContext)
    }

    @Test
    fun `default state allows resume self-heal`() {
        val m = manager()
        assertTrue(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `running monitor is not restarted on resume`() {
        val m = manager()
        m.autostartEnabled = true
        m.mutateStateForTest { it.copy(running = true) }
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `starting monitor is not restarted on resume`() {
        val m = manager()
        m.mutateStateForTest { it.copy(starting = true) }
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `autostart disabled blocks resume self-heal`() {
        val m = manager()
        m.autostartEnabled = false
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `network method is not self-healed`() {
        val m = manager()
        m.setMethod(MonitorManager.Method.NETWORK)
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `stop disables autostart so resume does not resurrect`() {
        val m = manager()
        m.autostartEnabled = true
        assertTrue(m.shouldAutoRestartOnResume())
        m.stop()
        assertFalse(m.autostartEnabled)
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `start enables autostart for resume self-heal`() {
        val m = manager()
        m.autostartEnabled = false
        assertFalse(m.shouldAutoRestartOnResume())
        m.start()
        assertTrue(m.autostartEnabled)
    }
}
