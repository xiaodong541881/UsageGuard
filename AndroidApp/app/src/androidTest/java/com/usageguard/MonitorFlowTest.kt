package com.usageguard

import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.usageguard.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.regex.Pattern

/**
 * 真机监控流程测试（UiAutomator 驱动，语义级点击，不依赖盲坐标）：
 *   test1 设置页「开始监控」→ 探针启动 → PROBE_READY 回连 → 状态行变为「监控运行中 · 已采集 N 条事件」；
 *   test2 监控在 Activity 重建后仍保持运行（AppGraph 单例持有 MonitorManager）。
 * 运行前提：应用已引导完成（prefs.onboarded=true）、GET_USAGE_STATS 已授权（appops set 已持久化）。
 * 运行：adb shell am instrument -w com.usageguard.test/androidx.test.runner.AndroidJUnitRunner -e class com.usageguard.MonitorFlowTest
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MonitorFlowTest {

    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        // 注意：不能 am force-stop —— 会连 instrumentation 进程一起杀掉。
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
    }

    private fun startMonitorIfNeeded() {
        // 已在监控中（停止按钮）则直接返回
        if (device.hasObject(By.text("停止监控"))) return
        // 若按钮文本是「重新检测/检测 Root」不适用本页；此处只接受「开始监控」
        val startBtn = device.wait(Until.findObject(By.text("开始监控")), 15_000)
        assertNotNull("设置页应有 开始监控 按钮", startBtn)
        startBtn!!.click()
    }

    /** 等待连接成功（监控运行中 · 已采集 N 条事件）或明确失败状态 */
    private fun waitConnected(timeoutMs: Long = 90_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val okPattern = Pattern.compile("监控运行中.*已采集.*条事件")
        val failPatterns = listOf(
            Pattern.compile("未获得 Root 授权.*"),
            Pattern.compile("Root 通道未就绪.*"),
            Pattern.compile("探针已启动但未回连.*"),
            Pattern.compile("正在请求 Root 授权.*")
        )
        while (System.currentTimeMillis() < deadline) {
            if (device.hasObject(By.text(okPattern))) return
            for (p in failPatterns) {
                val node = device.findObject(By.text(p))
                if (node != null) {
                    throw AssertionError("监控启动失败：${node.text}")
                }
            }
            Thread.sleep(500)
        }
        throw AssertionError("等待监控连接超时 ${timeoutMs}ms")
    }

    @Test
    fun test1_startMonitorConnects() {
        openSettings()
        startMonitorIfNeeded()
        waitConnected()
        // 状态行确实显示采集计数（此时通常已有数条 monitor 事件）
        assertTrue("监控运行状态行应可见", device.hasObject(By.text(Pattern.compile("监控运行中.*已采集.*条事件"))))
    }

    @Test
    fun test2_monitoringSurvivesRecreate() {
        openSettings()
        startMonitorIfNeeded()
        waitConnected()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            Thread.sleep(1000)
            scenario.recreate()
            Thread.sleep(1500)
            // 重建后回到首页；MonitorManager 仍在运行（进程级单例）
            // 若导航状态还原到了设置页，先点首页 tab
            if (!device.hasObject(By.text("使用总时长"))) {
                waitText("首页").click()
            }
            assertTrue("重建后应显示首页", device.hasObject(By.text("使用总时长")))
            // 回设置页确认监控未中断
            waitText("设置").click()
            assertTrue("重建后监控应仍为运行中", device.hasObject(By.text(Pattern.compile("监控运行中.*已采集.*条事件"))))
            assertTrue("重建后应显示 停止监控", device.hasObject(By.text("停止监控")))
        }
    }

    @Test
    fun test3_monitoringKeepsSyncingWhileRunning() {
        openSettings()
        startMonitorIfNeeded()
        waitConnected()
        // UiAutomator By.text(Pattern) 需要模式匹配整段文本，须带「监控运行中 ·」前缀
        val countPattern = Pattern.compile("监控运行中.*已采集 (\\d+) 条事件")

        fun currentCount(): Int {
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline) {
                val node = device.findObject(By.text(countPattern))
                if (node != null) {
                    val m = countPattern.matcher(node.text)
                    if (m.find()) return m.group(1).toInt()
                }
                Thread.sleep(300)
            }
            throw AssertionError("未找到 已采集 N 条事件 文本")
        }

        val n1 = currentCount()
        // 确定性触发一条 GET_USAGE_STATS 访问记录：本进程直接查询 UsageStats
        // （与「打开应用自动刷新/应用详情页」同一路径），系统记下 get_usage_stats 访问 →
        // 探针采集 → 同步循环（~30s 周期）拉回 → 计数增长。
        val um = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        um.queryEvents(System.currentTimeMillis() - 600_000L, System.currentTimeMillis())
        var n2 = n1
        repeat(2) {
            Thread.sleep(45_000)
            n2 = currentCount()
            if (n2 > n1) return
        }
        assertTrue("监控运行期间已采集计数应增长（n1=$n1 n2=$n2）", n2 > n1)
    }
}
