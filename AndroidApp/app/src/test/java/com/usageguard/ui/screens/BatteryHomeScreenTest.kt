package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatteryHomeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent() {
        compose.setContent {
            UsageGuardTheme {
                BatteryHomeScreen(
                    repo = MockUsageRepository(),
                    onOpenBatteryUsage = {},
                    onOpenApp = {},
                    refreshKey = 0,
                )
            }
        }
    }

    @Test
    fun rendersBatteryHeaderCard() {
        setContent()
        compose.onNodeWithText("78%").assertIsDisplayed()
        compose.onAllNodesWithText("充电中（交流）", substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("每日耗电").assertIsDisplayed()
        compose.onNodeWithText("上次充满时间 系统未记录完整充电时刻", substring = true).assertIsDisplayed()
    }

    @Test
    fun rendersDailyDrainEntriesAndTopApps() {
        setContent()
        compose.onNodeWithText("较昨日", substring = true).assertExists()
        // 较昨日必须严格对昨天（Mock：今天 34%、昨天 32% → +2 个百分点），不能取最早一天 26%
        compose.onNodeWithText("较昨日全天 +2 个百分点", substring = true).assertExists()
        compose.onNodeWithText("查看所有电池用量").assertExists()
        compose.onNodeWithText("电池健康", substring = true).assertExists()
        compose.onNodeWithText("应用活动", substring = true).assertExists()
        compose.onNodeWithText("微信", substring = true).assertExists()
    }

    @Test
    fun rendersBatteryHealthCardFromMock() {
        setContent()
        compose.onNodeWithText("91%").assertIsDisplayed()
        compose.onNodeWithText("循环次数 42 次").assertIsDisplayed()
        compose.onNodeWithText("状态良好").assertIsDisplayed()
        compose.onNodeWithText("温度 31.5℃ · 电压 4.12 V").assertIsDisplayed()
        compose.onNodeWithText("设计容量 4500 mAh · 当前满充 4120 mAh").assertIsDisplayed()
    }
}
