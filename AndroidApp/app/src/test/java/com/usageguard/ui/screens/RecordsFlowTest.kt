package com.usageguard.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.usageguard.data.repo.EventLogRow
import com.usageguard.data.repo.MockUsageRepository
import com.usageguard.domain.hourBucketLabel
import com.usageguard.domain.mergeEventGroups
import com.usageguard.ui.theme.UsageGuardTheme
import com.usageguard.util.Range
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** 2C：记录页统一卡片流（合并组展示 / 小时折叠 / 全部·后台筛选 / 卡片点击跳详情）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecordsFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.systemDefault()
    private val repo = MockUsageRepository()

    private fun windowCount(): Int {
        val now = Instant.now()
        val fromMs = Range.TODAY.start(now, zone).toEpochMilli()
        return runBlocking { repo.eventLogCount(null, fromMs, now.toEpochMilli(), null) }
    }

    @Test
    fun `records shows header count and merged cards`() {
        val now = Instant.now()
        val rows = runBlocking { repo.eventLogRange(null, 0, now.toEpochMilli(), null, 0, 500) }
        val groups = mergeEventGroups(rows, zone, now)
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.TODAY, repo = repo, onOpenApp = {})
            }
        }
        composeRule.onNodeWithText("记录").assertIsDisplayed()
        composeRule.onNodeWithText("共 ${windowCount()} 条记录").assertIsDisplayed()
        // 第 2 批第 1 项：时间线顶部不再单列最新卡片——第一条就是小时折叠行；先展开再断言卡内容
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
        // 微信 RECORD_AUDIO 3 条应合并为 1 张卡（组时间含 ×3），其余事件各成卡
        if (groups.any { it.op == "RECORD_AUDIO" && it.count >= 2 }) {
            // 按「今天」窗口内实际合并出的最大次数断言，避免整点后 90 秒内事件跨小时被拆组
            val todayStart = Range.TODAY.start(Instant.now(), zone).toEpochMilli()
            val todayRows = runBlocking { repo.eventLogRange(null, todayStart, Instant.now().toEpochMilli(), null, 0, 500) }
            val expected = mergeEventGroups(todayRows, zone, Instant.now())
                .filter { it.op == "RECORD_AUDIO" && it.count >= 2 }
                .maxOf { it.count }
            composeRule.onNodeWithText("×$expected", substring = true).performScrollTo().assertIsDisplayed()
        }
        composeRule.onAllNodesWithText("麦克风访问").onFirst().assertIsDisplayed()
    }

    @Test
    fun `records bg filter only keeps background rows`() {
        val now = Instant.now()
        val bg = runBlocking { repo.eventLogCount(null, 0, now.toEpochMilli(), false) }
        composeRule.setContent {
            UsageGuardTheme {
                // Range.ALL：期望值与 Mock 全量事件一致，不受当前时刻影响（凌晨 2h 前事件跨日）
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {})
            }
        }
        composeRule.onNodeWithText("后台").performClick()
        composeRule.onNodeWithText("共 $bg 条记录").assertIsDisplayed()
        if (bg > 0) {
            composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
            // 后台标签统一为紧凑胶囊「后台」（筛选条也有一个「后台」，故页面内应至少出现 2 个）
            assertTrue(composeRule.onAllNodesWithText("后台").fetchSemanticsNodes().size >= 2)
            assertTrue(composeRule.onAllNodesWithText("在后台进行").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `card click opens event detail callback`() {
        var opened: Pair<String, String>? = null
        var key: String? = null
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(
                    range = Range.TODAY, repo = repo, onOpenApp = {},
                    onOpenEvent = { type, pkg, opKey, _ -> opened = type to pkg; key = opKey }
                )
            }
        }
        // 时间线卡片默认收在小时折叠行内：先展开再点击事件卡
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
        composeRule.onAllNodesWithText("麦克风访问").onFirst().performClick()
        assertEquals("permission" to "com.tencent.mm", opened)
        assertEquals("RECORD_AUDIO", key)
        assertTrue(opened != null)
    }

    @Test
    fun `records older events folded by hour and expandable`() {
        val now = Instant.now()
        val rows = runBlocking { repo.eventLogRange(null, 0, now.toEpochMilli(), null, 0, 500) }
        val groups = mergeEventGroups(rows, zone, now)
        if (groups.isEmpty()) return // 无事件时折叠区不存在，跳过
        composeRule.setContent {
            UsageGuardTheme {
                // Range.ALL：与上方全量事件口径一致（TODAY 在凌晨可能不足 5 组，折叠区不存在）
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {})
            }
        }
        // 每组折叠条各有一个「展开 ▾」（按小时时段分组），取第一个
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performClick()
        composeRule.onAllNodesWithText("收起 ▴").onFirst().assertExists()
    }

    // ---- 4B：三视图（时间线/应用/分类）+ 单应用/单分类记录页 ----

    @Test
    fun `records apps view aggregates permission events by package`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {}, onOpenCategory = {})
            }
        }
        composeRule.onNodeWithText("应用").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("微信").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("微信").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("5 次").assertIsDisplayed() // 微信 RECORD_AUDIO×3 + READ_CONTACTS×2
        composeRule.onNodeWithText("支付宝").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 次").assertIsDisplayed() // 支付宝 RECORD_AUDIO×1
    }

    @Test
    fun `records categories view aggregates by behavior category`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {}, onOpenCategory = {})
            }
        }
        composeRule.onNodeWithText("分类").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("麦克风").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("权限行为大类").assertIsDisplayed()
        composeRule.onNodeWithText("麦克风").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("覆盖 2 个应用 · 总 4 次").assertIsDisplayed() // 微信3+支付宝1
        composeRule.onNodeWithText("通讯录").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("覆盖 1 个应用 · 总 2 次").assertIsDisplayed() // 微信 READ_CONTACTS×2
    }

    @Test
    fun `records apps view row click opens app records callback`() {
        var opened: String? = null
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = { opened = it }, onOpenCategory = {})
            }
        }
        composeRule.onNodeWithText("应用").performClick()
        composeRule.onAllNodesWithText("微信").onFirst().performClick()
        assertEquals("com.tencent.mm", opened)
    }

    @Test
    fun `records categories view row click opens category callback`() {
        var opened: String? = null
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {}, onOpenCategory = { opened = it })
            }
        }
        composeRule.onNodeWithText("分类").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("麦克风").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("麦克风").onFirst().performScrollTo().performClick()
        assertEquals("麦克风", opened)
    }

    @Test
    fun `records app page shows timeline filtered to that package`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsAppScreen(
                    pkg = "com.tencent.mm", range = Range.ALL, repo = repo,
                    onBack = {}, onOpenEvent = { _, _, _, _ -> },
                )
            }
        }
        composeRule.onNodeWithText("微信 记录").assertIsDisplayed()
        // 时间线默认收在小时折叠行内（与记录页一致），先展开再断言
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
        composeRule.onAllNodesWithText("麦克风访问").onFirst().assertIsDisplayed()
        // 通讯录访问（now-26h 的 READ_CONTACTS×2）在「昨天」桶内；按该桶的实际标签展开，
        // 避免整点前几分钟因其它事件跨小时多出一个折叠桶导致点错行
        val contactsLabel = hourBucketLabel(
            Instant.now().toEpochMilli() - 26 * 3_600_000L,
            Instant.now(),
            zone
        )
        composeRule.onNodeWithText(contactsLabel).performScrollTo().performClick()
        composeRule.onAllNodesWithText("通讯录访问").onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `records category page shows ranking and timeline`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsCategoryScreen(
                    cat = "麦克风", range = Range.ALL, repo = repo,
                    onBack = {}, onOpenApp = {}, onOpenEvent = { _, _, _, _ -> },
                )
            }
        }
        composeRule.onNodeWithText("应用排行").assertIsDisplayed()
        composeRule.onAllNodesWithText("微信").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("3 次").assertIsDisplayed() // 微信 RECORD_AUDIO×3
        composeRule.onNodeWithText("事件时间线").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
        composeRule.onAllNodesWithText("麦克风访问").onFirst().assertIsDisplayed()
    }

    @Test
    fun `records category empty state shows honest messages`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsCategoryScreen(
                    cat = "摄像头", range = Range.ALL, repo = repo,
                    onBack = {}, onOpenApp = {}, onOpenEvent = { _, _, _, _ -> },
                )
            }
        }
        composeRule.onNodeWithText("该分类下暂无应用记录").assertIsDisplayed()
        composeRule.onNodeWithText("这段时间没有这类记录。").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `records category search filters ranking and timeline`() {
        composeRule.setContent {
            UsageGuardTheme {
                RecordsCategoryScreen(
                    cat = "麦克风", range = Range.ALL, repo = repo,
                    onBack = {}, onOpenApp = {}, onOpenEvent = { _, _, _, _ -> },
                )
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("支付宝").fetchSemanticsNodes().isNotEmpty()
        }
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInput("支付宝")
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("微信").fetchSemanticsNodes().isEmpty())
        composeRule.onAllNodesWithText("支付宝").onFirst().assertIsDisplayed()

        field.performTextClearance()
        field.performTextInput("不存在的应用")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("没有找到匹配的内容").assertIsDisplayed()
    }

    // ---- 稳定性修复回归：同毫秒不同 op 两组 → 列表 key 含 op，防真机重复 key 崩溃 ----

    @Test
    fun `records renders same-ms different-op groups without key collision`() {
        val now = Instant.now()
        val sameMs = now.toEpochMilli() - 60_000L
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = SameMsRepo(sameMs), onOpenApp = {}, onOpenEvent = { _, _, _, _ -> })
            }
        }
        // 同一毫秒、同一包、不同 op 的事件拆成两组：旧实现 key 只含 firstTs → IllegalArgumentException 崩溃
        composeRule.onAllNodesWithText("展开 ▾").onFirst().performScrollTo().performClick()
        composeRule.onNodeWithText("麦克风访问").assertIsDisplayed()
        composeRule.onNodeWithText("通讯录访问").assertIsDisplayed()
    }

    // ---- 第 3 批第 3 项：记录页「加载更多」点一次立即加载下一批 ----

    @Test
    fun `records load more appends next batch on single click`() {
        val repo = PagedRepo()
        composeRule.setContent {
            UsageGuardTheme {
                RecordsScreen(range = Range.ALL, repo = repo, onOpenApp = {}, onOpenEvent = { _, _, _, _ -> })
            }
        }
        // 初始一批（limit=500，共 1200 条）后仍有更多 → 按钮可见
        composeRule.onNodeWithText("加载更多").performScrollTo().assertIsDisplayed()
        // 点一次：立即加载下一批（按钮仍在，未到底）
        composeRule.onNodeWithText("加载更多").performClick()
        composeRule.onNodeWithText("加载更多").assertIsDisplayed()
        // 再点一次：已到全部 1200 条 → 没有更多 → 按钮消失
        composeRule.onNodeWithText("加载更多").performClick()
        composeRule.onNodeWithText("加载更多").assertDoesNotExist()
    }
}

/** 复现真机崩溃数据：同一毫秒、同一包、不同 op 的权限事件（mergeEventGroups 拆成两组，firstTs 相同）。 */
private class SameMsRepo(private val sameMs: Long) : MockUsageRepository() {
    override suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow> =
        listOf(
            EventLogRow("permission", sameMs, "com.tencent.mm", "微信", "RECORD_AUDIO", "麦克风访问", true),
            EventLogRow("permission", sameMs, "com.tencent.mm", "微信", "READ_CONTACTS", "通讯录访问", true),
        ).filter { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .drop(offset)
            .take(limit)

    override suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int = 2
}

/** 第 3 批第 3 项：>500 条事件的分页仓库（1200 条，间隔 1s，全部在 ALL 范围内）。 */
private class PagedRepo : MockUsageRepository() {
    private val base = java.time.Instant.now().toEpochMilli()
    private val all: List<EventLogRow> = (1..1200).map {
        EventLogRow("permission", base - it * 1_000L, "com.paged.app", "分页应用", "ACCESS_FINE_LOCATION", "定位访问", true)
    }

    override suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow> =
        all.filter { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .sortedByDescending { it.ts }
            .drop(offset)
            .take(limit)

    override suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int =
        all.count { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
}
