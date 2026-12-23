package com.usageguard.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.ui.common.UsageMode
import com.usageguard.ui.theme.UsageGuardTheme
import com.usageguard.util.Range
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 总览页 Top 5 列表：只显示前 5 个应用，其余走"查看更多应用数据 >"。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageOverviewTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `overview lists top 5 apps only and gates more link`() {
        compose.setContent {
            UsageGuardTheme {
                UsageOverviewScreen(
                    mode = UsageMode.SCREEN,
                    onModeChange = {},
                    range = Range.TODAY,
                    onRangeChange = {},
                    repo = MockUsageRepository(),
                    onBack = {},
                    onOpenApps = {},
                    onOpenApp = {},
                    refreshKey = 0L
                )
            }
        }
        // Mock 8 个应用（时长降序），Top 5 = 微信/抖音/支付宝/哔哩哔哩/云相册；第 6 名清理大师不显示
        compose.onNodeWithText("微信").assertExists()
        compose.onNodeWithText("抖音").assertExists()
        compose.onNodeWithText("清理大师").assertDoesNotExist()
        compose.onNodeWithText("查看更多应用数据 >").assertExists()
    }
}
