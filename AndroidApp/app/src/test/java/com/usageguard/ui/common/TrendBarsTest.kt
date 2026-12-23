package com.usageguard.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.usageguard.domain.TrendPoint
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 第 2 步：TrendBars 交互柱状图——空态、气泡两行文案、切换/取消、周/月平均线。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrendBarsTest {

    @get:Rule
    val compose = createComposeRule()

    /** 7 根柱（周视图）：60/120/180/240/300/360/420 分钟，平均 240 分钟。 */
    private fun weekPoints() = listOf(60L, 120L, 180L, 240L, 300L, 360L, 420L)
        .mapIndexed { i, m -> TrendPoint("12-${i + 1}", m * 60_000L) }

    @Composable
    private fun bars(points: List<TrendPoint>, selected: Int?, onSelect: (Int?) -> Unit) {
        TrendBars(points, "屏幕使用时长", { fmtDuration(it) }, showAverage = true)
    }

    @Test
    fun `empty points show empty state`() {
        compose.setContent { UsageGuardTheme { TrendBars(emptyList()) } }
        compose.onNodeWithText("该时间范围暂无数据").assertExists()
    }

    @Test
    fun `click bar shows two-line bubble and switches`() {
        compose.setContent { UsageGuardTheme { bars(weekPoints(), null) {} } }
        compose.onNodeWithText("12-1 屏幕使用时长").assertDoesNotExist()
        compose.onNodeWithTag("trend_bar_0").performClick()
        compose.onNodeWithText("12-1 屏幕使用时长").assertExists()
        compose.onNodeWithText("1小时0分").assertExists()
        // 点其他柱切换
        compose.onNodeWithTag("trend_bar_6").performClick()
        compose.onNodeWithText("12-7 屏幕使用时长").assertExists()
        compose.onNodeWithText("7小时0分").assertExists()
        compose.onNodeWithText("12-1 屏幕使用时长").assertDoesNotExist()
    }

    @Test
    fun `tap bubble or same bar cancels selection`() {
        compose.setContent { UsageGuardTheme { bars(weekPoints(), null) {} } }
        compose.onNodeWithTag("trend_bar_0").performClick()
        compose.onNodeWithText("12-1 屏幕使用时长").assertExists()
        compose.onNodeWithTag("trend_bubble").performClick()
        compose.onNodeWithText("12-1 屏幕使用时长").assertDoesNotExist()
        compose.onNodeWithTag("trend_bar_0").performClick()
        compose.onNodeWithText("12-1 屏幕使用时长").assertExists()
        compose.onNodeWithTag("trend_bar_0").performClick()
        compose.onNodeWithText("12-1 屏幕使用时长").assertDoesNotExist()
    }

    @Test
    fun `week view keeps average line label`() {
        compose.setContent { UsageGuardTheme { bars(weekPoints(), null) {} } }
        val avg = weekPoints().map { it.ms }.average().toLong()
        compose.onNodeWithText("平均 ${fmtDuration(avg)}").assertExists()
    }

    @Test
    fun `duration axis uses tidy hour-minute ticks`() {
        compose.setContent { UsageGuardTheme { bars(weekPoints(), null) {} } }
        // 最大值 420 分钟 → 刻度 10 小时 / 5 小时 / 0（不再显示原始分钟数）
        compose.onNodeWithText("10小时").assertExists()
        compose.onNodeWithText("5小时").assertExists()
        compose.onNodeWithText("0").assertExists()
    }

    @Test
    fun `counts axis uses integer ticks when tickBaseMs null`() {
        val counts = listOf(12L, 88L, 240L, 36L, 5L, 0L, 64L)
            .mapIndexed { i, c -> TrendPoint("12-${i + 1}", c) }
        compose.setContent {
            UsageGuardTheme {
                TrendBars(
                    counts, valueLabel = "后台调用次数",
                    valueOf = { c -> "$c 次" },
                    tickBaseMs = null,
                    axisValueOf = { v -> "$v" },
                    showAverage = true
                )
            }
        }
        // 最大值 240 → 刻度 500 / 250 / 0（整数取整，不套 60 上限）
        compose.onNodeWithText("500").assertExists()
        compose.onNodeWithText("250").assertExists()
        compose.onNodeWithText("0").assertExists()
    }
}
