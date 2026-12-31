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
class PermManageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun headerAndTitleRender() {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                PermManageScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                    monitor = null,
                )
            }
        }
        compose.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
        compose.onNodeWithText("权限管理").assertIsDisplayed()
        compose.onNodeWithText("请先开启监控后管理权限：回到设置开启监控，再进入本页。").assertIsDisplayed()
        compose.onNodeWithText("试用 15 分钟（临时禁用敏感权限）").assertIsDisplayed()
    }
}
