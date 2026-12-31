package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.ui.theme.UsageGuardTheme
import com.usageguard.util.Range
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @org.junit.Before
    fun resetScrollMemory() {
        com.usageguard.ui.common.ScrollMemory.clear()
    }

    private fun setHome() {
        composeRule.setContent {
            UsageGuardTheme {
                HomeScreen(
                    range = Range.TODAY,
                    repo = MockUsageRepository(),
                    onOpenApp = {},
                    onOpenApps = {},
                    onOpenRecords = {},
                )
            }
        }
    }

    @Test
    fun `home shows status bar overview and usage entry`() {
        setHome()
        composeRule.onNodeWithText("今天").assertIsDisplayed()
        // 状态条：monitor 为 null → 默认 UiState.running=false → 未运行态（以真实运行态为准）
        composeRule.onAllNodesWithText("监控未运行 · 点击查看监控详情").onFirst().assertIsDisplayed()
        // 三数据统计
        composeRule.onNodeWithText("应用").assertIsDisplayed()
        composeRule.onNodeWithText("权限调用").assertIsDisplayed()
        composeRule.onNodeWithText("风险应用").assertIsDisplayed()
        // 首页合并大卡（2B 项1 + 复测修正）：使用统计标题 + 大字总时长 + 副标题，
        // 蓝条与小字已删除（卡片只保留三部分）
        //（微信 125 + 抖音 92 + 支付宝 42 + 云相册 35 + 清理大师 20 + 哔哩 36 + 陌生 8 + 备忘录 12 = 370 分钟）
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("使用统计"))
        composeRule.onNodeWithText("使用统计").assertIsDisplayed()
        composeRule.onNodeWithText("6小时10分").assertIsDisplayed()
        composeRule.onNodeWithText("今日 · 涉及 8 个应用 · 后台调用 12 次").assertIsDisplayed()
        // 复测修正：删除大字下方整排蓝色竖条/胶囊柱状图与其小字标题，不留空白占位
        composeRule.onNodeWithText("今天每小时前台使用（分钟）").assertDoesNotExist()
        // 原「使用总时长」标题与横条卡摘要已随合并删除
        composeRule.onNodeWithText("使用总时长").assertDoesNotExist()
        composeRule.onNodeWithText("屏幕使用时长 6小时10分 · 后台调用 12 次").assertDoesNotExist()
        // 应用排行 Top 5 版块已按 2A 要求移除（完整排行在使用统计页）
        composeRule.onNodeWithText("应用排行 Top 5").assertDoesNotExist()
        // 电池统计入口卡（第三批）：Mock 电量 78% 充电中（交流），今日耗电 34% · 较昨日 +2%
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("电池统计"))
        composeRule.onNodeWithText("电池统计").assertIsDisplayed()
        // 复测修正四：充电文案不再带括号（避免"（交流）"被折行），插头类型为行内小标签
        composeRule.onNodeWithText("电量 78% · 充电中", substring = true).assertExists()
        composeRule.onNodeWithText("交流", substring = true).assertExists()
        composeRule.onNodeWithText("今日耗电 34% · 较昨日全天 +2%", substring = true).assertExists()
    }

    @Test
    fun `home renders timeline section with activity`() {
        setHome()
        // 最近活动（时间线二级列表）替代原「最近异常」独立区块
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("最近活动"))
        composeRule.onNodeWithText("最近活动").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("查看全部"))
        composeRule.onAllNodesWithText("查看全部").onFirst().assertIsDisplayed()
        // 重构后的首页事件卡：事件名 + 后台标签（Mock：微信麦克风 3 条、云相册后台事件）
        // 注：首页合并按「同应用同秒同类」（第 2 批 3.4），Mock 三条麦克风相隔 5s/30s/90s 不同秒 → 不合并、各成卡
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("麦克风访问"))
        composeRule.onAllNodesWithText("麦克风访问").onFirst().assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("后台"))
        composeRule.onAllNodesWithText("后台").onFirst().assertIsDisplayed()
    }

    @Test
    fun `home merges same-second events and expands details`() {
        ShadowLog.stream = System.out
        composeRule.setContent {
            UsageGuardTheme {
                HomeScreen(
                    range = Range.TODAY,
                    repo = SameSecondTcpRepo(),
                    onOpenApp = {},
                    onOpenApps = {},
                    onOpenRecords = {},
                    onOpenEvent = { _, _, _, _ -> },
                )
            }
        }
        // 同应用同秒 4 条不同地址 TCP → 合并为 1 张卡「TCP ×4」（副标题不带地址）
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("TCP ×4"))
        composeRule.onNodeWithText("TCP ×4").assertIsDisplayed()
        // 未展开时明细不可见
        composeRule.onNodeWithText("TCP · 1.1.1.1:443").assertDoesNotExist()
        // 点击合并卡 → 展开明细（4 条完整副标题，可点）
        composeRule.onNodeWithText("TCP ×4").performClick()
        composeRule.onNodeWithText("TCP · 1.1.1.1:443").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TCP · 2.2.2.2:443").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TCP · 3.3.3.3:443").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TCP · 4.4.4.4:443").performScrollTo().assertIsDisplayed()
        // 再点 → 收起（明细行滚动后卡片标题仍在视口内，直接点卡片副标题）
        composeRule.onNodeWithText("TCP ×4").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("TCP · 1.1.1.1:443").assertDoesNotExist()
    }

    @Test
    fun `home merged card detail row opens event detail callback`() {
        val events = mutableListOf<String>()
        composeRule.setContent {
            UsageGuardTheme {
                HomeScreen(
                    range = Range.TODAY,
                    repo = SameSecondTcpRepo(),
                    onOpenApp = {},
                    onOpenApps = {},
                    onOpenRecords = {},
                    onOpenEvent = { _, _, _, _ -> events += "event" },
                )
            }
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("TCP ×4"))
        composeRule.onNodeWithText("TCP ×4").performClick()
        composeRule.onNodeWithText("TCP · 3.3.3.3:443").performScrollTo().performClick()
        assertTrue(events.any { it == "event" })
    }

    @Test
    fun `home entries fire navigation callbacks`() {
        val events = mutableListOf<String>()
        composeRule.setContent {
            UsageGuardTheme {
                HomeScreen(
                    range = Range.TODAY,
                    repo = MockUsageRepository(),
                    onOpenApp = { pkg -> events += "app:$pkg" },
                    onOpenApps = { events += "apps" },
                    onOpenRecords = { events += "records" },
                    onOpenUsage = { events += "usage" },
                    onOpenBattery = { events += "battery" },
                    onOpenEvent = { _, _, _, _ -> events += "event" },
                    onOpenSettings = { events += "settings" },
                )
            }
        }
        // 顶部三小卡：应用 / 权限调用 / 风险应用
        composeRule.onNodeWithText("应用").performClick()
        composeRule.onNodeWithText("权限调用").performClick()
        composeRule.onNodeWithText("风险应用").performClick()
        assertTrue("apps fired", events.any { it == "apps" })
        assertTrue("records fired", events.any { it == "records" })
        // 使用统计大卡 → usage；电池统计卡 → battery
        composeRule.onNodeWithText("使用统计").performClick()
        assertTrue("usage fired", events.any { it == "usage" })
        composeRule.onNodeWithText("电池统计").performClick()
        assertTrue("battery fired", events.any { it == "battery" })
        // 最近活动：查看全部 → records；事件卡 → event
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("查看全部"))
        composeRule.onAllNodesWithText("查看全部").onFirst().performClick()
        assertTrue("records via 查看全部", events.count { it == "records" } >= 2)
        // 最近活动默认 50 条：点击带「访问」副标题（麦克风访问/通讯录访问）的可点击事件卡，
        // 避免命中顶部「权限调用」统计卡（其文本也含「权限」）
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("访问", substring = true) and hasClickAction())
        composeRule.onAllNodes(hasText("访问", substring = true) and hasClickAction()).onFirst().performClick()
        assertTrue("event fired", events.any { it == "event" })
    }

    @Test
    fun `home status bar opens monitor detail dialog`() {
        composeRule.setContent {
            UsageGuardTheme {
                HomeScreen(
                    range = Range.TODAY,
                    repo = MockUsageRepository(),
                    onOpenApp = {},
                    onOpenApps = {},
                    onOpenRecords = {},
                )
            }
        }
        composeRule.onNodeWithText("监控未运行 · 点击查看监控详情").performClick()
        composeRule.onNodeWithText("监控详情").assertIsDisplayed()
        // UiState 默认通道为 ROOT、未运行：对话框如实展示（monitor=null → 默认态）
        composeRule.onNodeWithText("通道：Root", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("状态：未运行", substring = true).assertIsDisplayed()
    }

    @Test
    fun `home waits for cold start sync then refreshes silently every 10s`() {
        ColdStartSync.begin()
        val repo = CountingHomeRepo()
        try {
            composeRule.setContent {
                UsageGuardTheme {
                    HomeScreen(
                        range = Range.TODAY,
                        repo = repo,
                        onOpenApp = {},
                        onOpenApps = {},
                        onOpenRecords = {},
                    )
                }
            }
            composeRule.waitForIdle()
            // 冷启动同步未完成前不重复起首页重查询
            org.junit.Assert.assertEquals(0, repo.homeCalls.get())
            ColdStartSync.finish()
            composeRule.waitUntil(3_000L) { repo.homeCalls.get() == 1 }
            composeRule.onNodeWithText("6小时10分").assertExists()
            // v2.7.2：停留时每 10 秒后台静默刷新一次，只更新文字；不出现「刷新中…」/整页加载、不丢内容
            composeRule.mainClock.advanceTimeBy(12_000L)
            composeRule.waitForIdle()
            org.junit.Assert.assertTrue("停留 12 秒后应完成至少一次静默刷新", repo.homeCalls.get() >= 2)
            composeRule.onNodeWithText("刷新中…").assertDoesNotExist()
            composeRule.onNodeWithText("正在读取…").assertDoesNotExist()
            composeRule.onNodeWithText("6小时10分").assertExists()
        } finally {
            ColdStartSync.finish()
        }
    }
}

private class CountingHomeRepo : MockUsageRepository() {
    val homeCalls = java.util.concurrent.atomic.AtomicInteger(0)
    override suspend fun home(range: Range, now: java.time.Instant): com.usageguard.data.repo.HomeOverview {
        homeCalls.incrementAndGet()
        return super.home(range, now)
    }
}

/** 首页合并测试专用：同一应用同一秒、4 条不同地址的 TCP 事件（应合并为 1 张「TCP ×4」卡）。 */
private class SameSecondTcpRepo : MockUsageRepository() {
    private val t0 = System.currentTimeMillis() - 60_000L
    override suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow> =
        listOf(
            EventLogRow("network", t0, "com.doubao", "豆包", "tcp", "1.1.1.1:443", true),
            EventLogRow("network", t0 + 1L, "com.doubao", "豆包", "tcp", "2.2.2.2:443", true),
            EventLogRow("network", t0 + 2L, "com.doubao", "豆包", "tcp", "3.3.3.3:443", true),
            EventLogRow("network", t0 + 3L, "com.doubao", "豆包", "tcp", "4.4.4.4:443", true),
        ).filter { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .drop(offset)
            .take(limit)

    override suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int = 4
}
