package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToLog
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.theme.UsageGuardTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppDetailScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setContent(
        pkg: String = "com.tencent.mm",
        onOpenBatteryApp: (String) -> Unit = {},
        onOpenEvent: (String, String, String, Long) -> Unit = { _, _, _, _ -> },
    ) {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppDetailScreen(
                    pkg = pkg,
                    repo = MockUsageRepository(),
                    onBack = {},
                    onOpenBatteryApp = onOpenBatteryApp,
                    onOpenEvent = onOpenEvent,
                )
            }
        }
    }

    @Test
    fun headerShowsLabelPkgAndSource() {
        setContent()
        compose.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
        compose.onNodeWithText("com.tencent.mm").assertIsDisplayed()
        compose.onAllNodesWithText("商店安装").onFirst().assertIsDisplayed()
    }

    @Test
    fun badgeRowShowsUnifiedSourceRiskStatus() {
        setContent()
        compose.onAllNodesWithText("商店安装").onFirst().assertIsDisplayed()
        // 徽章行与下方风险卡都可能渲染同一风险文案，取首个即可
        compose.onAllNodesWithText("5 分 · 正常").onFirst().assertIsDisplayed() // Mock 微信风险分 5
        compose.onAllNodesWithText("正常").onFirst().assertIsDisplayed() // 状态徽章
    }

    @Test
    fun manageDisableFlipsButtonToEnableAndBack() {
        val monitor = MonitorManager(ApplicationProvider.getApplicationContext())
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppDetailScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                    onOpenBatteryApp = {},
                    onOpenEvent = { _, _, _, _ -> },
                    monitor = monitor,
                )
            }
        }
        compose.onNodeWithText("应用管理").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("停用").performScrollTo().performClick()
        compose.onNodeWithText("确认停用").assertIsDisplayed()
        compose.onNodeWithText("确定").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("启用").assertIsDisplayed()
        compose.onNodeWithText("停用").assertDoesNotExist()
        compose.onNodeWithText("启用").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("停用").assertIsDisplayed()
        compose.onNodeWithText("启用").assertDoesNotExist()
    }

    @Test
    fun overviewShowsScreenDurationAndBgCount() {
        setContent()
        compose.onNodeWithText("2小时5分").performScrollTo().assertIsDisplayed() // 今日屏幕 125 分钟
        compose.onNodeWithText("后台使用").performClick()
        compose.onNodeWithText("0 次").assertIsDisplayed() // 微信今日无后台权限事件
        compose.onNodeWithText("按小时后台调用次数（次数口径，非时长）").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun profileEntryOpensProfilePage() {
        var opened = ""
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppDetailScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                    onOpenProfile = { opened = it },
                )
            }
        }
        compose.onNodeWithText("应用画像").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("版本 / 签名 / 组件等档案").assertIsDisplayed()
        compose.onNodeWithText("应用画像").performClick()
        compose.waitForIdle()
        assertTrue(opened == "com.tencent.mm")
    }

    @Test
    fun profileScreenShowsProfileLines() {
        compose.setContent {
            UsageGuardTheme(darkTheme = false) {
                AppProfileScreen(
                    pkg = "com.tencent.mm",
                    repo = MockUsageRepository(),
                    onBack = {},
                )
            }
        }
        compose.onNodeWithText("应用档案").assertIsDisplayed() // 顶栏标题
        // 数据在 IO 线程读取（PackageManager 重活），等待异步数据落地后再滚动断言
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("签名证书").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("签名证书").performScrollTo().assertIsDisplayed() // 先滚过顶部卡与基本信息卡
        compose.onNodeWithText("版本").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("目标 SDK").onLast().performScrollTo().assertIsDisplayed() // 顶部统计与基本信息行同名，取最后一个
        compose.onNodeWithText("安装来源").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("应用组件").onLast().performScrollTo().assertIsDisplayed()
    }

    @Test
    fun managementAndLimitSectionsRender() {
        setContent()
        compose.onNodeWithText("应用管理").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("卸载").assertIsDisplayed()
        compose.onNodeWithText("备份 APK").performScrollTo().assertIsDisplayed() // 用户应用功能管理卡有备份跳转行
        compose.onNodeWithText("功能管理").assertIsDisplayed()
        compose.onNodeWithText("隐私仪表盘").assertIsDisplayed()
        compose.onNodeWithText("导出记录").assertIsDisplayed()
        compose.onNodeWithText("应用使用限制").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("未设置").onFirst().performScrollTo().assertIsDisplayed() // 默认无限制：三行均为未设置
    }

    @Test
    fun systemAppHidesBackupButton() {
        // 系统应用安装包随系统分发、探针通道不支持备份 → 不显示「备份 APK」入口
        setContent(pkg = "com.android.settings")
        compose.onNodeWithText("应用管理").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("备份 APK", substring = true).assertDoesNotExist()
    }

    @Test
    fun batterySectionShowsTodayEstimateAndLink() {
        setContent()
        compose.onNodeWithText("电池用量").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("当日估算（系统累计）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("420 mAh").performScrollTo().assertIsDisplayed() // Mock 微信今日 420
        compose.onNodeWithText("查看电池详情").performClick()
    }

    @Test
    fun filterTabsSwitchNetAndCategory() {
        setContent()
        compose.onNodeWithText("时间线").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("联网").performClick()
        // 联网事件在折叠小时桶内：先滚动到桶行并展开（时间线视图按小时折叠，事件卡按需 compose）
        compose.onAllNodesWithText("条记录", substring = true).onFirst().performScrollTo().performClick()
        compose.onNodeWithText("140.82.121.6:443", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("分类").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("3 次 · 后台 0 次").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("3 次 · 后台 0 次").performScrollTo().assertIsDisplayed() // 微信今日 麦克风×3（前台）
    }

    @Test
    fun riskSummaryRenders() {
        setContent()
        compose.onNodeWithText("风险分明细账单").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun riskTrendCardShows12WeekLabels() {
        setContent()
        compose.onNodeWithText("风险分趋势（近 12 周）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("近 12 周风险峰值", substring = true).performScrollTo().assertIsDisplayed()
    }
}
