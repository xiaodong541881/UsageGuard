package com.usageguard.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** UsageBars 气泡交互：两行文案、切换、取消、空态。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageBarsTest {

    @get:Rule
    val compose = createComposeRule()

    @Composable
    private fun bars(selected: Int?, onSelect: (Int?) -> Unit) {
        val v = IntArray(24)
        v[3] = 54
        v[16] = 229
        UsageBars(v, "屏幕使用时长", { m -> "${m}分钟" }, selected, onSelect)
    }

    @Test
    fun `all zero values show empty state`() {
        compose.setContent { UsageGuardTheme { UsageBars(IntArray(24), "屏幕使用时长", { "0" }, null, {}) } }
        compose.onNodeWithText("暂无按小时数据").assertExists()
    }

    @Test
    fun `click bar shows bubble with two lines and switches`() {
        var selected by mutableStateOf<Int?>(null)
        compose.setContent { UsageGuardTheme { bars(selected) { selected = it } } }
        compose.onNodeWithText("03:00-04:00屏幕使用时长").assertDoesNotExist()
        compose.onNodeWithTag("usage_bar_3").performClick()
        compose.onNodeWithText("03:00-04:00屏幕使用时长").assertExists()
        compose.onNodeWithText("54分钟").assertExists()
        // 点其他柱切换
        compose.onNodeWithTag("usage_bar_16").performClick()
        compose.onNodeWithText("16:00-17:00屏幕使用时长").assertExists()
        compose.onNodeWithText("229分钟").assertExists()
        compose.onNodeWithText("03:00-04:00屏幕使用时长").assertDoesNotExist()
    }

    @Test
    fun `tap bubble or same bar cancels selection`() {
        var selected by mutableStateOf<Int?>(null)
        compose.setContent { UsageGuardTheme { bars(selected) { selected = it } } }
        compose.onNodeWithTag("usage_bar_16").performClick()
        compose.onNodeWithText("16:00-17:00屏幕使用时长").assertExists()
        // 点气泡取消
        compose.onNodeWithTag("usage_bubble").performClick()
        compose.onNodeWithText("16:00-17:00屏幕使用时长").assertDoesNotExist()
        // 点同柱再取消
        compose.onNodeWithTag("usage_bar_16").performClick()
        compose.onNodeWithText("16:00-17:00屏幕使用时长").assertExists()
        compose.onNodeWithTag("usage_bar_16").performClick()
        compose.onNodeWithText("16:00-17:00屏幕使用时长").assertDoesNotExist()
    }

    @Test
    fun `screen hourly axis caps at 60 minutes`() {
        var selected by mutableStateOf<Int?>(null)
        compose.setContent {
            UsageGuardTheme {
                UsageBars(
                    intArrayOf(0, 0, 0, 56, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                    "屏幕使用时长", { m -> "${m}分钟" }, selected, { selected = it },
                    maxCap = 60
                )
            }
        }
        // 最大 56 分钟 → 刻度 60 / 30 / 0（上限不超 60，柱子不被压扁）
        compose.onNodeWithText("60").assertExists()
        compose.onNodeWithText("30").assertExists()
        compose.onNodeWithText("0").assertExists()
    }

    @Test
    fun `counts hourly axis keeps integer ticks without cap`() {
        var selected by mutableStateOf<Int?>(null)
        compose.setContent {
            UsageGuardTheme {
                UsageBars(
                    intArrayOf(0, 0, 0, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 229, 0, 0, 0, 0, 0, 0, 0),
                    "后台调用次数", { c -> "$c 次" }, selected, { selected = it }
                )
            }
        }
        // 最大 229 次 → 刻度 250 / 125 / 0（整数取整，不套 60 上限）
        compose.onNodeWithText("250").assertExists()
        compose.onNodeWithText("125").assertExists()
        compose.onNodeWithText("0").assertExists()
    }
}
