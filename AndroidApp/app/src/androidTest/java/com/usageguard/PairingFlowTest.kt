package com.usageguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * 无线配对 UI 流程测试（不依赖真机配对码，只验证界面导航）：
 *   test1 设置页切「无线调试」通道 → 点「无线配对」→ 配对页展示（标题/说明/输入框标签/返回）。
 * 运行前提：应用已引导完成（prefs.onboarded=true）。
 * 运行：adb shell am instrument -w com.usageguard.test/androidx.test.runner.AndroidJUnitRunner -e class com.usageguard.PairingFlowTest
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PairingFlowTest {

    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        Thread.sleep(500)
    }

    @After
    fun tearDown() {
        device.pressHome()
    }

    private fun waitText(text: String, timeoutMs: Long = 15_000): UiObject2 {
        val node = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("等待文本 '$text' 超时", node)
        return node!!
    }

    private fun openSettings() {
        device.executeShellCommand("am start -W -n com.usageguard/.ui.MainActivity")
        Thread.sleep(1500)
        if (!device.hasObject(By.text("实时监控"))) {
            waitText("设置").click()
            waitText("实时监控")
        }
        // 前序测试可能把设置页滚到底部；先滚回顶部，确保方法 chips 在屏内可点。
        // 注意：input swipe 默认 300ms 会被当成快速甩动（fling），滚动距离不确定，
        // 必须用 500ms 慢拖；再叠加无障碍 ACTION_SCROLL 兜底。
        repeat(4) {
            device.executeShellCommand("input swipe 720 700 720 2300 500")
            Thread.sleep(500)
        }
        waitText("实时监控")
        // 「无线配对」按钮在监控运行中是被禁用的（enabled = !mon.running）。
        // 前序 MonitorFlowTest 会留下运行中的监控，这里先停止，保证按钮可点。
        if (device.hasObject(By.text("停止监控"))) {
            waitText("停止监控").click()
            device.wait(Until.findObject(By.text("开始监控")), 15_000)
            Thread.sleep(500)
        }
    }

    @Test
    fun test1_pairingScreenReachableAndBackWorks() {
        openSettings()
        // 切到 无线调试 通道（方法 chips）
        val wireless = device.wait(Until.findObject(By.text("无线调试")), 10_000)
        assertNotNull("设置页应有 无线调试 通道", wireless)
        wireless!!.click()
        // 「无线配对」按钮（WIRELESS 通道才显示）
        val pairBtn = device.wait(Until.findObject(By.text("无线配对")), 10_000)
        assertNotNull("无线调试 通道下应有 无线配对 按钮", pairBtn)
        pairBtn!!.click()
        // 配对页标题（第一次点击偶发未触发导航时重试一次）
        var title = device.wait(Until.findObject(By.text("无线调试配对")), 8_000)
        if (title == null) {
            val retry = device.wait(Until.findObject(By.text("无线配对")), 8_000)
            if (retry != null) retry.click()
            title = waitText("无线调试配对", 15_000)
        }
        // 说明文案与输入框标签应可见（标签为「配对码（备用）」）
        waitText("配对码（备用）")
        // 配对页是全屏页（无顶栏返回按钮），用系统返回键回设置页
        device.pressBack()
        waitText("实时监控")
    }
}
