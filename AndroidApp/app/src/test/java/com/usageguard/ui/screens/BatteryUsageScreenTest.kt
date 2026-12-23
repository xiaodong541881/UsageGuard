package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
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
class BatteryUsageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent() {
        compose.setContent {
            UsageGuardTheme {
                BatteryUsageScreen(
                    repo = MockUsageRepository(),
                    onBack = {},
                    onOpenBatteryApps = {},
                    refreshKey = 0,
                )
            }
        }
    }

    @Test
    fun rendersDailyDrainAndHourChart() {
        setContent()
        compose.onNodeWithText("近 7 天每日耗电", substring = true).assertIsDisplayed()
        compose.onNodeWithText("按小时耗电", substring = true).assertIsDisplayed()
        compose.onNodeWithText("充电时段（不计入耗电）", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rendersScreenActiveIdleCard() {
        setContent()
        compose.onAllNodesWithText("屏幕活跃", substring = true).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("估算", substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("App 电池用量", substring = true).assertExists()
    }
}
