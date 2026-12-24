package com.usageguard.monitor

import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.CorePrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 复测问题二-1：Root 授权失败文案映射（区分 未授权/拒绝、组件不可用、超时），保证提示可操作。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitorManagerRootAuthTest {

    private fun manager(): MonitorManager {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return MonitorManager(ctx.applicationContext)
    }

    @Test
    fun `null diagnostic maps to actionable manager hint`() {
        val m = manager()
        val text = m.rootAuthProblemText(null)
        assertTrue(text.contains("Root 管理器未授权"))
        assertTrue(text.contains("前往 Root 管理器"))
    }

    @Test
    fun `denied su maps to not-authorized hint not raw diagnostic`() {
        val m = manager()
        val text = m.rootAuthProblemText("state=UNAVAILABLE exit=1 output=denied")
        assertTrue(text.contains("未授权或已拒绝"))
        assertTrue(!text.contains("UNAVAILABLE"))
    }

    @Test
    fun `unreachable probe component maps to component hint`() {
        val m = manager()
        val text = m.rootAuthProblemText("state=SHELL_FAILED exit=127 output=libusageguard_shell.so: inaccessible or not found")
        assertTrue(text.contains("探针组件不可用"))
    }

    @Test
    fun `shell failed after authorization maps to launch hint not denial`() {
        val m = manager()
        val text = m.rootAuthProblemText(
            "state=SHELL_FAILED exit=1 output=usageguard_shell: cannot hand over root-owned probe directory"
        )
        assertTrue(text.contains("Root 已授权，但启动探测未完成"))
        assertTrue(text.contains("高级采集已在运行可忽略"))
        assertTrue(!text.contains("未授权或已拒绝"))
    }

    @Test
    fun `existing root probe counts as ready while monitor is running`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        CorePrefs.open(ctx).edit().putBoolean("root_granted", true).commit()
        val m = MonitorManager(ctx.applicationContext)
        m.mutateStateForTest { it.copy(method = MonitorManager.Method.ROOT, running = true) }
        m.refreshChecks()
        assertTrue(m.state.value.rootReady)
    }

    @Test
    fun `prior root grant alone does not mark a stopped monitor ready`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        CorePrefs.open(ctx).edit().putBoolean("root_granted", true).commit()
        val m = MonitorManager(ctx.applicationContext)
        m.mutateStateForTest { it.copy(method = MonitorManager.Method.ROOT, running = false) }
        m.refreshChecks()
        assertFalse(m.state.value.rootReady)
    }

    @Test
    fun `su timeout maps to timeout hint`() {
        val m = manager()
        val text = m.rootAuthProblemText("timeout at UNAVAILABLE")
        assertTrue(text.contains("授权超时"))
        assertTrue(text.contains("检查授权状态"))
    }

    @Test
    fun `unexpected diagnostic keeps raw detail`() {
        val m = manager()
        // state=READY 表示授权已成功但命令本身失败（如探针启动被杀），不能再归为「未获得授权」。
        val text = m.rootAuthProblemText("state=READY exit=1 output=sh: not found")
        assertTrue(text.contains("Root 已授权但探针启动失败"))
        assertTrue(text.contains("state=READY exit=1"))
        // 非 READY 的未知诊断仍保留原始细节。
        val other = m.rootAuthProblemText("state=EXOTIC exit=9 output=odd")
        assertTrue(other.contains("未获得 Root 授权：state=EXOTIC exit=9"))
    }
}
