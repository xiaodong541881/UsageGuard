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
class AppActionsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun exportScreenRendersBothButtonsAndHint() {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                ExportScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                )
            }
        }
        compose.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
        compose.onNodeWithText("导出记录").assertIsDisplayed()
        compose.onNodeWithText("导出权限记录").assertIsDisplayed()
        compose.onNodeWithText("导出网络记录").assertIsDisplayed()
    }

    @Test
    fun backupScreenShowsBackupAndActions() {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                BackupAppScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                )
            }
        }
        compose.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
        compose.onNodeWithText("备份 APK").assertIsDisplayed()
        compose.onNodeWithText("选择目录").assertIsDisplayed()
        compose.onNodeWithText("开始备份").assertIsDisplayed()
        compose.onNodeWithText("分享 APK").assertIsDisplayed()
        compose.onNodeWithText("打开所在目录").assertIsDisplayed()
        compose.onNodeWithText("恢复").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
    }
}
