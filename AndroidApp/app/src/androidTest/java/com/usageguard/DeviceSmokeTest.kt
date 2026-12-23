package com.usageguard

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.usageguard.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.regex.Pattern

/**
 * 真机冒烟测试（UiAutomator 驱动，Compose 经无障碍语义暴露节点）：
 * 完整走「首次引导 → 首页 → 应用 → 记录 → 设置」主流程；
 * 引导状态持久化用 ActivityScenario.recreate() 在进程内验证（am force-stop 会连带杀掉
 * instrumentation 进程本身，故不能用进程外重启验证；宿主侧验收脚本再补强杀进程重启检查）。
 *
 * 运行前提：每次先 `adb shell pm clear com.usageguard` 保证全新引导状态；
 * 运行：adb shell am instrument -w com.usageguard.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeviceSmokeTest {

    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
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

    private fun launchApp() {
        device.executeShellCommand("am start -W -n com.usageguard/.ui.MainActivity")
        Thread.sleep(1500)
    }

    private fun completeOnboardingIfShown() {
        // 已直达首页（引导已完成）则直接返回；冷启动瞬间可能还在引导页（prefs 同步读，一闪即过），
        // 所以先等「首页 或 引导页」任一出现，再分流。
        val either = By.text(Pattern.compile("使用总时长|选择监控方式"))
        val appeared = device.wait(Until.hasObject(either), 30_000)
        assertTrue("应出现 首页（使用总时长）或 引导页（选择监控方式）", appeared)
        if (device.hasObject(By.text("使用总时长"))) return

        // 第 1 步 使用情况访问：若未授权则跳系统页后返回（真机已授权时该步骤自动完成）
        if (device.hasObject(By.text("去授权"))) {
            device.findObject(By.text("去授权")).click()
            Thread.sleep(2500)
            device.pressBack()
            Thread.sleep(1000)
        }

        // 选 Root 通道（步骤最短：授权一次即可）
        val rootCard = device.wait(Until.findObject(By.text("Root 通道")), 15_000)
        assertNotNull("引导页应有 Root 通道 卡片", rootCard)
        rootCard!!.click()

        // 底部动作 = 授权 Root；若 SukiSU 授权弹窗出现则点「允许/确定」
        val auth = device.wait(Until.findObject(By.text("授权 Root")), 15_000)
        if (auth != null) {
            auth.click()
            val prompt = device.wait(Until.hasObject(By.text(Pattern.compile("允许|确定|始终允许"))), 8_000)
            if (prompt) {
                device.findObject(By.text(Pattern.compile("允许|确定|始终允许")))!!.click()
            }
        }

        // 全部步骤完成 → 开始使用
        val start = device.wait(Until.findObject(By.text("开始使用")), 60_000)
        assertNotNull("全部步骤完成后应出现 开始使用", start)
        start!!.click()
        waitText("使用总时长")
    }

    @Test
    fun test1_onboardThroughAllTabs() {
        launchApp()
        completeOnboardingIfShown()

        // 首页
        assertTrue(
            "首页应有风险应用数量卡片",
            device.wait(Until.hasObject(By.text("风险应用数量")), 15_000),
        )

        // 应用列表
        waitText("应用").click()
        waitText("只看风险应用")

        // 记录页
        waitText("记录").click()
        waitText("权限调用")

        // 设置页
        waitText("设置").click()
        waitText("实时监控")

        // 回到首页
        waitText("首页").click()
        waitText("使用总时长")
    }

    @Test
    fun test2_onboardedFlagPersistsAcrossRecreation() {
        launchApp()
        completeOnboardingIfShown() // 若前序未引导则先引导，之后 prefs.onboarded = true

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitText("使用总时长")
            scenario.recreate()
            // 重建后应直达首页，不再显示引导页
            waitText("使用总时长")
            assertFalse("重建后不应再显示引导页", device.hasObject(By.text("检测 Root")))
        }
    }

    @Test
    fun test3_allTabsContentAndFilters() {
        launchApp()
        completeOnboardingIfShown()

        // 首页各卡片与分区标题
        waitText("今天")
        waitText("使用总时长")
        waitText("权限调用次数")
        waitText("风险应用数量")
        waitText("最近异常调用")
        // 首页内容较长：时间线/热力图卡片会把 Top 5 顶出首屏，缓慢滚动定位（快滑会越过头）
        var top5 = device.hasObject(By.text("使用时长 Top 5"))
        var swipes = 0
        while (!top5 && swipes < 6) {
            device.swipe(device.displayWidth / 2, 2300, device.displayWidth / 2, 1850, 160)
            top5 = device.hasObject(By.text("使用时长 Top 5"))
            swipes++
        }
        assertTrue("首页应有 使用时长 Top 5", top5)

        // 应用列表：排序分段、风险筛选、搜索占位
        waitText("应用").click()
        waitText("只看风险应用")
        waitText("按使用时长")
        waitText("按风险分")

        // 记录页：两个子页签 + 异常筛选
        waitText("记录").click()
        waitText("权限调用")
        waitText("异常记录").click()
        waitText("后台调用")
        waitText("深夜调用")
        waitText("高频调用")

        // 设置页：全部入口
        waitText("设置").click()
        waitText("实时监控")
        // 设置列表较长，滚动到底部再校验规则/关于/历史数据
        fun scrollUntilFound(t: String, maxSwipes: Int = 6) {
            for (i in 0 until maxSwipes) {
                if (device.hasObject(By.text(t))) break
                device.swipe(device.displayWidth / 2, 2300, device.displayWidth / 2, 1850, 160)
            }
            waitText(t)
        }
        scrollUntilFound("系统历史")
        scrollUntilFound("规则")
        scrollUntilFound("关于")
        scrollUntilFound("关于本应用")
        scrollUntilFound("以后再做")

        // 回首页
        waitText("首页").click()
        // 首页列表可能保留滚动位置（Top 5 检查时滚过），回到顶部再校验
        var homeTop = device.hasObject(By.text("使用总时长"))
        var upSwipes = 0
        while (!homeTop && upSwipes < 6) {
            device.swipe(device.displayWidth / 2, 1850, device.displayWidth / 2, 2300, 160)
            homeTop = device.hasObject(By.text("使用总时长"))
            upSwipes++
        }
        assertTrue("回首页后应有 使用总时长", homeTop)
    }
}
