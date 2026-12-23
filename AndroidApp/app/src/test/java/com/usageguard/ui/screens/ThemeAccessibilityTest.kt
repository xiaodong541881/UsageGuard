package com.usageguard.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 深色模式 + 大字体（fontScale 1.5）冒烟：关键页可正常渲染、分段控件点击高度仍 ≥44dp。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeAccessibilityTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun darkSettings_largeFont_titleAndSegmentedTapHeight() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.5f)) {
                UsageGuardTheme(darkTheme = true) {
                    SettingsScreen(
                        repo = MockUsageRepository(),
                        onRules = {},
                        monitor = null,
                        onPairing = {},
                    )
                }
            }
        }
        compose.onNodeWithText("设置").assertIsDisplayed()
        val node = compose.onNodeWithText("跟随系统").fetchSemanticsNode()
        val heightDp = node.size.height / compose.density.density
        assertTrue("分段选项点击高度应 >=44dp，实际 $heightDp", heightDp >= 44f)
    }

    @Test
    fun darkBatteryHome_largeFont_renders() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.5f)) {
                UsageGuardTheme(darkTheme = true) {
                    BatteryHomeScreen(
                        repo = MockUsageRepository(),
                        onOpenBatteryUsage = {},
                        onOpenApp = {},
                        refreshKey = 0,
                    )
                }
            }
        }
        compose.onNodeWithText("当前电量").assertIsDisplayed()
        compose.onNodeWithText("每日耗电").assertIsDisplayed()
    }
}