package com.usageguard.monitor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.10.0 基础模式 / 高级模式：首次默认基础、老用户沿用高级、停止回基础并保留通道。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitorManagerBasicModeTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext<Context>().applicationContext
        ctx.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun manager(): MonitorManager = MonitorManager(ctx)

    @Test
    fun `fresh install defaults to basic mode`() {
        val m = manager()
        m.init()
        val s = m.state.value
        assertFalse(s.advanced)
        assertFalse(m.isAdvancedMode)
        assertFalse(s.hasSavedMethod)
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `enter basic mode persists flag and disables autostart`() {
        val m = manager()
        m.init()
        m.enterBasicMode()
        assertFalse(m.isAdvancedMode)
        val p = ctx.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE)
        assertFalse(p.getBoolean("advanced_enabled", true))
        assertFalse(p.getBoolean("autostart", true))
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `legacy user with saved method stays advanced after upgrade`() {
        ctx.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE).edit()
            .putString("method", "WIRELESS")
            .putBoolean("autostart", false)
            .commit()
        val m = manager()
        m.init()
        val s = m.state.value
        assertTrue(s.advanced)
        assertTrue(m.isAdvancedMode)
        assertTrue(s.hasSavedMethod)
        assertEquals(MonitorManager.Method.WIRELESS, s.method)
        // 老用户手动关掉自启仍属于高级模式，只是回前台不自动拉起
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `legacy onboarded user without saved method stays advanced`() {
        ctx.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("onboarded", true)
            .commit()
        val m = manager()
        m.init()
        assertTrue(m.isAdvancedMode)
        assertFalse(m.state.value.hasSavedMethod)
    }

    @Test
    fun `basic mode blocks resume self-heal and shell launch`() {
        val m = manager()
        m.init()
        m.enterBasicMode()
        assertFalse(m.shouldAutoRestartOnResume())
        m.setMethod(MonitorManager.Method.WIRELESS)
        assertFalse(m.shouldAutoRestartOnResume())
    }

    @Test
    fun `start enters advanced mode and persists selected channel`() {
        val m = manager()
        m.init()
        m.setMethod(MonitorManager.Method.NETWORK)
        m.enterBasicMode()
        m.start()
        val p = ctx.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE)
        assertTrue(m.isAdvancedMode)
        assertTrue(m.state.value.hasSavedMethod)
        assertTrue(p.getBoolean("advanced_enabled", false))
        assertTrue(p.getBoolean("autostart", false))
        assertEquals("NETWORK", p.getString("method", null))
    }

    @Test
    fun `stop returns to basic mode but keeps saved channel for next time`() {
        val m = manager()
        m.setMethod(MonitorManager.Method.NETWORK)
        m.mutateStateForTest { it.copy(advanced = true) }
        m.stop()
        assertFalse(m.isAdvancedMode)
        val p = ctx.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE)
        assertFalse(p.getBoolean("advanced_enabled", true))
        assertFalse(p.getBoolean("autostart", true))
        assertEquals("NETWORK", p.getString("method", null))
        // 重新初始化：仍为上次保存的通道，但模式保持基础
        val again = manager()
        again.init()
        assertFalse(again.isAdvancedMode)
        assertEquals(MonitorManager.Method.NETWORK, again.state.value.method)
        assertTrue(again.state.value.hasSavedMethod)
    }
}