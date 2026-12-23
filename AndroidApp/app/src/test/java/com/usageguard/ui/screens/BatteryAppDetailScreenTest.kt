package com.usageguard.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.usageguard.data.repo.AppPowerUsageDisplay
import com.usageguard.data.repo.BatteryAppRow
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.data.repo.PowerCaliberInfo
import com.usageguard.data.repo.UsageAppRow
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
class BatteryAppDetailScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent(repo: UsageRepository = MockUsageRepository()) {
        compose.setContent {
            UsageGuardTheme {
                BatteryAppDetailScreen(
                    pkg = "com.tencent.mm",
                    repo = repo,
                    onBack = {},
                    refreshKey = 0,
                )
            }
        }
    }

    /** 首页/列表已回退「上次拔电」时，单应用详情必须同步回退，避免出现「首页有数、详情未知」。 */
    private class FullJustChargedRepo : MockUsageRepository() {
        override suspend fun powerCaliber(): String = "full"
        override suspend fun powerCaliberInfo(now: Instant): PowerCaliberInfo =
            PowerCaliberInfo(caliber = "full", lastFullChargeAt = 1_000L, lastUnplugAt = 500L)
        override suspend fun appPowerUsageCard(now: Instant): AppPowerUsageDisplay =
            AppPowerUsageDisplay(
                rows = appPowerUsage(now),
                effectiveCaliber = "unplug",
                fallbackFromFull = true,
                justFullPlugged = true,
            )
    }

    @Test
    fun rendersOverviewAndTrend() {
        setContent()
        compose.onNodeWithText("微信", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("420 mAh", substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("占整机 12%", substring = true).assertIsDisplayed()
        compose.onNodeWithText("近 7 天该应用耗电", substring = true).assertExists()
    }

    @Test
    fun rendersActivityAndDetails() {
        setContent()
        compose.onAllNodesWithText("屏幕活跃", substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("WakeLock 次数").assertExists()
        compose.onNodeWithText("3").assertExists()
    }

    @Test
    fun fullJustCharged_usesFallbackRowAndNote() {
        setContent(FullJustChargedRepo())
        compose.onNodeWithText("刚充满电，暂展示自上次拔电以来累计", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("420 mAh", substring = true).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("总耗电 未知", substring = true).assertCountEquals(0)
        // 对比文案按当前口径（自上次拔电以来），不再写死“今天”
        compose.onNodeWithText("自上次拔电以来耗电比过去 7 天平均多", substring = true).assertExists()
    }

    /** 无近 7 天历史（全 0/空）时，不能误报“多 100%”。 */
    private class NoHistoryRepo : MockUsageRepository() {
        override suspend fun batteryAppDaysBetween(pkg: String, from: String, to: String, now: Instant): List<com.usageguard.data.repo.BatteryAppDayRow> = emptyList()
    }

    @Test
    fun noHistory_showsInsufficientInsteadOfMore100() {
        setContent(NoHistoryRepo())
        compose.onNodeWithText("暂无足够历史数据", substring = true).assertExists()
        compose.onAllNodesWithText("多 100%", substring = true).assertCountEquals(0)
    }

    /** 单应用详情「屏幕活跃」必须跟电池口径窗口（fgMs）走，不能拿「今日使用时长」冒充。 */
    private class WindowVsTodayRepo : MockUsageRepository() {
        override suspend fun appPowerUsageCard(now: Instant): AppPowerUsageDisplay =
            AppPowerUsageDisplay(
                rows = listOf(
                    BatteryAppRow(
                        pkg = "com.tencent.mm",
                        label = "微信",
                        totalMah = 420L,
                        totalPercent = 12,
                        fgMs = 2 * 60_000L,
                        bgMs = 5 * 3_600_000L,
                        wakeLockCount = 3,
                        wakeLockMs = 12 * 60_000L,
                        sysTotalMah = 890L,
                        sysTotalPercent = 26,
                    )
                ),
                effectiveCaliber = "full",
            )

        override suspend fun usageAppsBetween(from: String, to: String, now: Instant): List<UsageAppRow> =
            listOf(UsageAppRow("com.tencent.mm", "微信", 51 * 60_000L, 10))
    }

    @Test
    fun screenActiveUsesBatteryCaliberWindowNotTodayUsage() {
        setContent(WindowVsTodayRepo())
        compose.onNodeWithText("屏幕活跃时长 2分钟", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("51分钟", substring = true).assertCountEquals(0)
    }
}
