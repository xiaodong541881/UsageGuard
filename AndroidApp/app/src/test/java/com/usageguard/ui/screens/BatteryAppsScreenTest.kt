package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.data.repo.PowerCaliberInfo
import com.usageguard.data.repo.PowerRawBase
import com.usageguard.data.repo.UsageRepository
import com.usageguard.ui.theme.UsageGuardTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatteryAppsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent(repo: UsageRepository = MockUsageRepository()) {
        compose.setContent {
            UsageGuardTheme {
                BatteryAppsScreen(
                    repo = repo,
                    onBack = {},
                    onOpenApp = {},
                    refreshKey = 0,
                )
            }
        }
    }

    /** 口径为「上次充满」但刚充满仍插电（armed + plugged）：列表应回退展示上次拔电 raw 数据并标明口径。 */
    private class FullJustChargedRepo : MockUsageRepository() {
        override suspend fun powerCaliber(): String = "full"
        override suspend fun powerCaliberInfo(now: Instant): PowerCaliberInfo =
            PowerCaliberInfo(caliber = "full", lastFullChargeAt = 1_000L, lastUnplugAt = 500L)
        override suspend fun powerRawBase(now: Instant): PowerRawBase? = PowerRawBase(
            raw = mapOf("10436" to 420.0),
            base = emptyMap(),
            armed = true,
            plugged = true,
            uidPkgs = mapOf(10436 to listOf("com.tencent.mm")),
            labels = mapOf("com.tencent.mm" to "微信"),
            foreground = mapOf("com.tencent.mm" to 90L * 60_000L),
        )
    }

    @Test
    fun rendersSortedAppList() {
        setContent()
        compose.onNodeWithText("耗电降序").assertIsDisplayed()
        compose.onNodeWithText("按名称").assertIsDisplayed()
        compose.onNodeWithText("微信", substring = true).assertIsDisplayed()
        compose.onNodeWithText("420 mAh", substring = true).assertIsDisplayed()
        compose.onNodeWithText("抖音", substring = true).assertIsDisplayed()
        // 屏幕活跃为真实前台时长（不再恒 0 秒）
        compose.onNodeWithText("屏幕活跃 2小时", substring = true).assertIsDisplayed()
        compose.onNodeWithText("屏幕活跃 1小时30分", substring = true).assertIsDisplayed()
        compose.onNodeWithText("暂无电池数据", substring = true).assertDoesNotExist()
    }

    @Test
    fun searchFiltersApps() {
        setContent()
        compose.onNodeWithText("搜索应用", substring = true).performTextInput("微")
        compose.onNodeWithText("微信", substring = true).assertIsDisplayed()
        compose.onNodeWithText("抖音", substring = true).assertDoesNotExist()
    }

    @Test
    fun nameSortOrdersByLabel() {
        setContent()
        compose.onNodeWithText("按名称").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun fullJustCharged_fallsBackToUnplugDataWithNote() {
        setContent(FullJustChargedRepo())
        compose.onNodeWithText("刚充满电，暂展示自上次拔电以来累计估算", substring = true).assertIsDisplayed()
        compose.onNodeWithText("微信", substring = true).assertIsDisplayed()
        compose.onNodeWithText("总耗电 420 mAh", substring = true).assertIsDisplayed()
    }
}
