package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 第二阶段（四）：监控白名单页——真实应用列表 + 搜索 + 开关联动。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExclusionsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>().applicationContext
        compose.setContent {
            UsageGuardTheme {
                ExclusionsScreen(
                    repo = MockUsageRepository(),
                    monitor = MonitorManager(ctx),
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun rendersTitleHintAndAppList() {
        setContent()
        compose.onNodeWithText("监控白名单").assertIsDisplayed()
        compose.onNodeWithText("白名单中的应用不再采集权限访问 / 网络记录，也不会触发异常提醒。").assertIsDisplayed()
        compose.onNodeWithText("共 12 个应用 · 已加入白名单 0 个").assertIsDisplayed()
        compose.onAllNodesWithText("微信").onLast().assertExists()
    }

    @Test
    fun togglingSwitchAddsToExclusions() {
        setContent()
        compose.onAllNodes(isToggleable()).onFirst().performClick()
        compose.onNodeWithText("共 12 个应用 · 已加入白名单 1 个").assertIsDisplayed()
    }

    @Test
    fun searchFiltersListAndShowsEmptyState() {
        setContent()
        compose.onNodeWithText("搜索应用名称 / 包名").performClick()
        compose.onNodeWithText("搜索应用名称 / 包名").performTextInput("不存在的应用名xyz")
        compose.onNodeWithText("暂无匹配应用：换个关键词，或清空搜索看全部。").assertIsDisplayed()
    }
}
