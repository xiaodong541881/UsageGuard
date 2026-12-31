package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToLog
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.ui.theme.UsageGuardTheme
import com.usageguard.util.Range
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent(onOpenApp: (String) -> Unit = {}) {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppsScreen(
                    range = Range.TODAY,
                    repo = MockUsageRepository(),
                    onOpenApp = onOpenApp,
                )
            }
        }
    }

    @Test
    fun titleAndPackageCountRender() {
        setContent()
        compose.onNodeWithText("应用").assertIsDisplayed()
        compose.onNodeWithText("共 13 个包").assertIsDisplayed() // 去重后的全部包：当前用户 12 + 已卸载残留 1
        compose.onNodeWithText("当前用户已安装 12 · 其他用户 0 · 已卸载残留 1").assertIsDisplayed()
    }

    @Test
    fun sourceFilterShowsSystemOnly() {
        setContent()
        compose.onAllNodesWithText("系统预装").onFirst().performClick() // 来源统计条联动
        compose.onNodeWithText("共 12 个应用").assertIsDisplayed() // 顶部总数恒为五桶之和，不随筛选变化
        compose.onNodeWithText("系统预装 · 3").assertExists() // 组头（列表内，随滚动可见）
    }

    @Test
    fun disabledFilterShowsNotesOnly() {
        setContent()
        compose.onNodeWithText("已停用").performClick()
        compose.onNodeWithText("共 1 个应用").assertIsDisplayed()
        compose.onNodeWithText("备忘录").assertIsDisplayed()
    }

    @Test
    fun disabledFilterReflectsDisableFromDetail() {
        // 模拟在应用详情页点「停用」成功：manageApp 写入后应用页列表重查即反映新状态
        val repo = MockUsageRepository()
        runBlocking { repo.manageApp("com.tencent.mm", "disable") }
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppsScreen(range = Range.TODAY, repo = repo, onOpenApp = {})
            }
        }
        compose.onNodeWithText("已停用").performClick()
        compose.onNodeWithText("共 2 个应用").assertIsDisplayed() // 备忘录（静态）+ 微信（刚停用）
        compose.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
    }

    @Test
    fun uninstalledFilterShowsEventOnlyPackage() {
        setContent()
        compose.onNodeWithText("已卸载").performClick()
        compose.onNodeWithText("共 1 个应用").assertIsDisplayed()
        compose.onAllNodesWithText("com.removed.app").onFirst().assertIsDisplayed()
    }

    @Test
    fun searchFiltersListAndClickNavigates() {
        var opened: String? = null
        setContent(onOpenApp = { opened = it })
        compose.onNodeWithText("搜索应用名称 / 包名").performClick()
        compose.onNodeWithText("搜索应用名称 / 包名").performTextInput("微信")
        compose.onNodeWithText("共 1 个应用").assertIsDisplayed()
        compose.onAllNodesWithText("微信").onLast().performClick() // 搜索框文本在前，列表行在后
        assertEquals("com.tencent.mm", opened)
    }

    @Test
    fun emptyStateShowsWhenSearchHasNoMatch() {
        setContent()
        compose.onNodeWithText("搜索应用名称 / 包名").performClick()
        compose.onNodeWithText("搜索应用名称 / 包名").performTextInput("不存在的应用名xyz")
        compose.onNodeWithText("暂无匹配应用：换个关键词或清空筛选。").assertIsDisplayed()
    }

    @Test
    fun sortDropdownChangesOrderWithCheckmark() {
        setContent()
        // 排序下拉入口：默认「使用时长 ⇅」→ 打开菜单选择「风险分」→ 入口更新为「风险分 ⇅」
        compose.onNodeWithText("使用时长 ⇅").performClick()
        compose.onNodeWithText("风险分").performClick()
        compose.onNodeWithText("风险分 ⇅").assertIsDisplayed()
    }

    @Test
    fun rowShowsReadableNameAndPkg() {
        setContent()
        // 行内仅图标 + 名称 + 包名（无来源胶囊、无「总时长 · 启动 · 后台」摘要行）
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("微信"))
        compose.onAllNodesWithText("微信").onLast().assertExists()
        compose.onNodeWithText("com.tencent.mm").assertExists()
    }
}
