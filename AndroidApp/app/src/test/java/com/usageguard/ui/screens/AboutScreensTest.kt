package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.Composable
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 第二阶段（七）：关于页四屏渲染冒烟。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private fun theme(body: @Composable () -> Unit) {
        compose.setContent { UsageGuardTheme { body() } }
    }

    @Test
    fun aboutScreenRendersTitlePrivacyAndDeveloper() {
        theme {
            AboutScreen(
                onBack = {},
                onOpenFeatures = {},
                onOpenChangelog = {},
            )
        }
        compose.onNodeWithText("用量管家").assertIsDisplayed()
        compose.onNodeWithText(
            "本应用仅在检查更新和下载新版本时联网，联网仅用于软件更新；不会上传您的个人隐私，也不会上传手机中任何应用的信息（包括应用列表、使用记录、权限记录等）。所有监控数据只保存在本机。"
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("功能介绍").assertIsDisplayed()
        compose.onNodeWithText("更新日志").assertIsDisplayed()
        compose.onNodeWithText("检查更新").assertIsDisplayed()
        compose.onNodeWithText("自动检查更新").assertIsDisplayed()
        compose.onNodeWithText("项目地址").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("许可协议").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("第三方许可").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("开发者：董胖不胖").assertIsDisplayed()
        // 返工 2：关于页「核心功能/适用人群/支持监控方式」整块已删除
        compose.onAllNodesWithText("核心功能").assertCountEquals(0)
        compose.onAllNodesWithText("适用人群").assertCountEquals(0)
        compose.onAllNodesWithText("支持监控方式").assertCountEquals(0)
    }

    @Test
    fun featuresScreenRendersCoreSections() {
        theme {
            FeaturesScreen(onBack = {})
        }
        compose.onNodeWithText("核心功能").assertIsDisplayed()
        compose.onNodeWithText("支持监控方式").assertIsDisplayed()
    }

    @Test
    fun changelogListRendersVersionsNewestFirstAndOpensDetail() {
        var opened: String? = null
        theme {
            ChangelogListScreen(onBack = {}, onOpenVersion = { opened = it })
        }
        compose.onNodeWithText("更新日志").assertIsDisplayed()
        compose.onAllNodesWithText("用量管家 v1.11.0 主要更新").onFirst().performClick()
        compose.runOnIdle { assertEquals("v1.11.0", opened) }
    }

    @Test
    fun changelogDetailRendersVersionBody() {
        theme {
            ChangelogDetailScreen(version = "v1.6.0", onBack = {})
        }
        compose.onNodeWithText("用量管家 v1.6.0 主要更新").assertIsDisplayed()
        compose.onNodeWithText("新增功能", substring = true).assertExists()
    }
}
