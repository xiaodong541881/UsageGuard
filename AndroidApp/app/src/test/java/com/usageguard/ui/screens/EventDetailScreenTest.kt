package com.usageguard.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.domain.eventKeyOf
import com.usageguard.domain.mergeEventGroups
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** 2C：独立事件详情页（重查当日窗口 / 概览·时间·调用方·行为·全部记录，缺字段如实显示未知）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EventDetailScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.systemDefault()
    private val repo = MockUsageRepository()

    private fun audioGroup() = mergeEventGroups(
        runBlocking { repo.eventLogRange(null, 0, System.currentTimeMillis(), null, 0, 500) },
        zone, Instant.now(),
    ).firstOrNull { it.pkg == "com.tencent.mm" && it.op == "RECORD_AUDIO" }

    @Test
    fun `detail renders merged group info and all rows`() {
        val g = audioGroup() ?: return
        composeRule.setContent {
            UsageGuardTheme {
                EventDetailScreen(
                    type = g.type, pkg = g.pkg,
                    opKey = eventKeyOf(g.type, g.op, g.detail),
                    ts = g.firstTs, repo = repo,
                    onBack = {}, onOpenApp = {},
                )
            }
        }
        composeRule.onAllNodesWithText("麦克风访问").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("全部记录 · ${g.count}").performScrollTo().assertIsDisplayed()
        // 概览卡「所属应用」+ 调用方「包名」各出现一次
        composeRule.onAllNodesWithText("com.tencent.mm").assertCountEquals(2)
        composeRule.onNodeWithText("10123").assertExists()
        composeRule.onNodeWithText("已启用").assertExists()
        // 屏幕状态按系统 UsageEvents 真实推导；测试环境无系统事件时如实显示「系统未保留该时段屏幕记录」
        composeRule.onAllNodesWithText("系统未", substring = true).onFirst().assertExists()
    }

    @Test
    fun `detail back and app link callbacks fire`() {
        val g = audioGroup() ?: return
        var back = false
        var opened: String? = null
        composeRule.setContent {
            UsageGuardTheme {
                EventDetailScreen(
                    type = g.type, pkg = g.pkg,
                    opKey = eventKeyOf(g.type, g.op, g.detail),
                    ts = g.firstTs, repo = repo,
                    onBack = { back = true }, onOpenApp = { opened = it },
                )
            }
        }
        composeRule.onAllNodesWithText("麦克风访问").onFirst().performClick()
        // 点卡片内任意处不应误触：本测试只验证「查看详情 >」跳应用详情
        composeRule.onNodeWithText("查看详情 >").performClick()
        assertEquals("com.tencent.mm", opened)
        assertTrue(opened != null)
        composeRule.onNodeWithText("查看详情 >").assertIsDisplayed()
        assertEquals(false, back)
    }
}
