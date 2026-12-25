package com.usageguard.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDailyUsage
import com.usageguard.data.db.AbnormalEvent
import com.usageguard.data.db.AppDatabase
import com.usageguard.data.db.NetEvent
import com.usageguard.data.db.PermissionEvent
import com.usageguard.data.db.RiskSnapshot
import com.usageguard.data.repo.AppSort
import com.usageguard.util.Range
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealRepositoryTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    // 固定 now：2024-05-10T10:00Z = 2024-05-10 18:00 +08（周五）
    private val now = Instant.parse("2024-05-10T10:00:00Z")

    private lateinit var db: AppDatabase
    private lateinit var repo: RealUsageRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repo = RealUsageRepository(ApplicationProvider.getApplicationContext(), db)
        seed()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun seed() = runBlocking {
        db.usageDao().upsertDailyUsage(
            listOf(
                AppDailyUsage("com.a", "2024-05-06", 120 * 60_000L, 4),
                AppDailyUsage("com.a", "2024-05-07", 60 * 60_000L, 2),
                AppDailyUsage("com.b", "2024-05-06", 30 * 60_000L, 1),
            )
        )
        db.usageDao().insertPermissionEvents(
            listOf(
                PermissionEvent(pkg = "com.a", op = "FINE_LOCATION", timestamp = ts("2024-05-06T02:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "READ_CONTACTS", timestamp = ts("2024-05-06T02:30:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "READ_CONTACTS", timestamp = ts("2024-05-06T02:35:10Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "READ_CONTACTS", timestamp = ts("2024-05-06T02:40:20Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "RECORD_AUDIO", timestamp = ts("2024-05-05T19:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.b", op = "CAMERA", timestamp = ts("2024-05-06T04:00:00Z"), foreground = true),
            )
        )
    }

    private fun ts(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun `home over week aggregates usage and risk`() = runBlocking {
        val home = repo.home(Range.WEEK, now)
        assertEquals(2, home.appCount)
        assertEquals(0, home.riskAppCount) // 新模型：com.a 只有 55 分，未达 60 高风险线
        assertEquals(55, home.maxRiskScore)
        assertEquals(6, home.permissionCalls)
        assertEquals(5, home.backgroundCalls)
        // 微信占位数字不参与 —— 真实库按 DB 数据统计
        assertEquals(2, home.top5.size)
    }

    @Test
    fun `apps sorted by risk puts com a first`() = runBlocking {
        val rows = repo.apps(Range.WEEK, AppSort.RISK, false, "", now)
        assertEquals(2, rows.size)
        assertEquals("com.a", rows[0].pkg)
        assertEquals(55, rows[0].score)
        val b = rows.first { it.pkg == "com.b" }
        assertEquals(0, b.score) // 仅前台相机(白天)不加分；无真实后台时长不再按整机活跃推算长期后台
    }

    @Test
    fun `detail shows risk bill for com a over week`() = runBlocking {
        val detail = repo.detail("com.a", Range.WEEK, now)!!
        assertEquals(55, detail.score)
        // 账单按名称聚合：后台整日封顶 45 + 深夜后台 10；前台事件不计分
        val byName = detail.bill.associate { it.name to it.points }
        assertEquals(15, byName["后台调用定位"])
        assertEquals(20, byName["后台调用通讯录"]) // 同权限单日封顶 20（3 次 36 折为 20）
        assertEquals(10, byName["后台调用麦克风"]) // 后台整日合计封顶 45，剩余 10 分
        assertEquals(10, byName["深夜后台调用麦克风"]) // 05-05T19:00Z = 05-06 03:00 +08
        assertEquals(1, detail.bill.first { it.name == "后台调用通讯录" }.count) // 20 分对应封顶后 1 个计分单位
        assertEquals(5, detail.sensitiveCalls) // com.a 的 5 条敏感权限事件
    }

    @Test
    fun `detail behavior breakdown groups com a events by category`() = runBlocking {
        val detail = repo.detail("com.a", Range.WEEK, now)!!
        // com.a 事件：FINE_LOCATION×1(bg) / READ_CONTACTS×3(bg) / RECORD_AUDIO×1(bg, 深夜)
        val byCat = detail.behaviorBreakdown.associate { it.permLabel to it }
        assertEquals(3, byCat.size)
        assertEquals(PermCount("定位", 0, 1), byCat["定位"])
        assertEquals(PermCount("通讯录", 0, 3), byCat["通讯录"])
        assertEquals(PermCount("麦克风", 0, 1), byCat["麦克风"])
    }

    @Test
    fun `detail over today returns null when no data in range`() = runBlocking {
        assertNull(repo.detail("com.a", Range.TODAY, now))
    }

    @Test
    fun `refresh fails without root and keeps existing data`() = runBlocking {
        val before = repo.home(Range.WEEK, now)
        val result = repo.refresh()
        assertEquals(true, result is SyncResult.Failure)
        val after = repo.home(Range.WEEK, now)
        assertEquals(before.appCount, after.appCount)
    }

    @Test
    fun `syncInfo reports database rows`() = runBlocking {
        val info = repo.syncInfo()
        assertEquals(6L, info.eventCount)
        assertEquals(0L, info.abnormalCount) // 异常记录仅由同步流程写入，本测试未同步
    }

    @Test
    fun `home hourly buckets today only`() = runBlocking {
        db.usageDao().insertPermissionEvents(
            listOf(
                // 2024-05-10T02:00:00Z = 10:00 +08 → hourly[10]
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T02:00:00Z"), foreground = true),
                // 2024-05-10T08:00:00Z = 16:00 +08 → hourly[16]
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:30:00Z"), foreground = false),
            )
        )
        val home = repo.home(Range.TODAY, now)
        assertEquals(1, home.hourly[10])
        assertEquals(2, home.hourly[16])
        // 其余小时无今日事件
        assertEquals(0, home.hourly[0])
        assertEquals(0, home.hourly[23])
        // 历史事件（05-05/05-06）不计入今日桶
        assertEquals(3, home.hourly.sum())
    }

    @Test
    fun `attention heatmap counts only today background calls`() = runBlocking {
        db.usageDao().insertPermissionEvents(
            listOf(
                // 今日后台（10 时 + 16 时两次）
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T02:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:30:00Z"), foreground = false),
                // 今日前台不计入
                PermissionEvent(pkg = "com.b", op = "CAMERA", timestamp = ts("2024-05-10T04:00:00Z"), foreground = true),
                // 历史事件不计入
                PermissionEvent(pkg = "com.b", op = "CAMERA", timestamp = ts("2024-05-06T04:00:00Z"), foreground = false),
            )
        )
        val rows = repo.attentionHeatmap(now)
        assertEquals(1, rows.size) // 只有 com.a 有今日后台调用
        val a = rows.first { it.pkg == "com.a" }
        assertEquals(1, a.counts[10]) // 02:00Z = 10 时 +08
        assertEquals(2, a.counts[16]) // 08:00/08:30Z = 16 时 +08
        assertEquals(0, a.counts[23])
        assertEquals(3, a.counts.sum())
    }

    // ---- v1.4.0 批次 1：应用画像 / 应用管理 / 事件日志 / 备份 ----

    @Test
    fun `event log merges all kinds sorted desc with labels`() = runBlocking {
        db.usageDao().insertPermissionEvents(
            listOf(PermissionEvent(pkg = "com.a", op = "FINE_LOCATION", timestamp = ts("2024-05-10T07:00:00Z"), foreground = false))
        )
        db.usageDao().insertNetEvents(
            listOf(
                NetEvent(pkg = "com.b", remoteAddr = "1.1.1.1", port = 80, proto = "tcp",
                    startTime = ts("2024-05-10T08:00:00Z"), endTime = ts("2024-05-10T08:01:00Z"), foreground = true)
            )
        )
        db.usageDao().insertAbnormalEvents(
            listOf(AbnormalEvent(pkg = "com.c", type = "深夜调用", timestamp = ts("2024-05-10T09:00:00Z"), detail = ""))
        )
        val log = repo.eventLog(null, 0, 100)
        // seed 的 6 条历史事件 + 本测试 3 条
        assertEquals(9, log.size)
        val head = log.take(3)
        assertEquals(listOf("abnormal", "network", "permission"), head.map { it.type })
        // detail 语义：权限=中文标签；网络=PROTO · addr:port（大写）
        assertEquals("TCP · 1.1.1.1:80", head[1].detail)
        assertEquals("精确定位", head[2].detail) // opShortLabel(FINE_LOCATION) = 精确定位
    }

    @Test
    fun `event log filters pkg and paginates`() = runBlocking {
        db.usageDao().insertPermissionEvents(
            listOf(
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T07:00:00Z"), foreground = true),
                PermissionEvent(pkg = "com.b", op = "CAMERA", timestamp = ts("2024-05-10T08:00:00Z"), foreground = true),
                PermissionEvent(pkg = "com.a", op = "RECORD_AUDIO", timestamp = ts("2024-05-10T09:00:00Z"), foreground = true),
            )
        )
        val onlyA = repo.eventLog("com.a", 0, 100)
        assertEquals(7, onlyA.size) // seed com.a 5 条 + 本测试 2 条
        assertTrue(onlyA.all { it.pkg == "com.a" })
        val page = repo.eventLog(null, 1, 2)
        assertEquals(2, page.size)
        assertEquals(ts("2024-05-10T08:00:00Z"), page[0].ts) // 跳过最新的一条（09:00Z 的 com.a）
        assertEquals(ts("2024-05-10T07:00:00Z"), page[1].ts) // 再往下是 08:00Z 的 com.b
    }

    @Test
    fun `backups empty and delete unknown returns false`() = runBlocking {
        assertEquals(0, repo.backups().size)
        assertEquals(false, repo.deleteBackup("com.nope"))
    }

    @Test
    fun `app profile of unknown pkg is null`() = runBlocking {
        assertNull(repo.appProfile("com.definitely.not.installed"))
    }

    // ---- v1.5.0：风险分趋势（周级聚合） ----

    @Test
    fun `risk trend groups weekly taking max score`() = runBlocking {
        db.usageDao().upsertRiskSnapshots(
            listOf(
                // now=2024-05-10(周五) → 周一 2024-05-06；本周 = 12 周窗内最后一周
                RiskSnapshot("com.a", "2024-05-06", 50, "ATTENTION"),
                RiskSnapshot("com.a", "2024-05-07", 70, "CAUTION"), // 同周更高分
                RiskSnapshot("com.a", "2024-04-29", 30, "NORMAL"),   // 上周
                RiskSnapshot("com.a", "2024-04-01", 90, "HIGH"),     // 5 周前（窗内）
                RiskSnapshot("com.b", "2024-05-06", 99, "DANGEROUS"),// 别的应用不影响
            )
        )
        val trend = repo.riskTrend("com.a", now)
        assertEquals(12, trend.size)
        // 窗 = 2024-02-19(周) ~ 2024-05-06(周)；索引 0=02-19 … 11=05-06
        val weekIndex = { d: String -> trend.indexOfFirst { it.label == d } }
        assertEquals(30, trend[weekIndex("04-29")].score) // 上周
        assertEquals(70, trend[weekIndex("05-06")].score) // 本周取同周最大
        assertEquals(90, trend[weekIndex("04-01")].score) // 5 周前
        // 无记录的周为 0；其他应用数据不影响
        assertEquals(0, trend.first().score)
        assertTrue(trend.all { it.score >= 0 })
    }

    @Test
    fun `daily usage week window sums per day`() = runBlocking {
        // seed: com.a 05-06 120min, 05-07 60min；com.b 05-06 30min；now=2024-05-10 周五 → 本周一 05-06
        val rows = repo.dailyUsage(Range.WEEK, now)
        assertEquals(7, rows.size)
        assertEquals("05-06", rows[0].label)
        assertEquals(9_000_000L, rows[0].ms) // (120+30)min
        assertEquals(3_600_000L, rows[1].ms) // 05-07 60min
        assertEquals(0L, rows[2].ms) // 05-08 无数据
        assertEquals(9_000_000L + 3_600_000L, rows.sumOf { it.ms })
    }

    @Test
    fun `daily usage month window covers natural month`() = runBlocking {
        val rows = repo.dailyUsage(Range.MONTH, now)
        assertEquals(31, rows.size) // 2024-05 有 31 天
        assertEquals("01", rows[0].label)
        assertEquals("31", rows[30].label)
        // 05-06/05-07 有数据，其余 0
        assertEquals(9_000_000L, rows[5].ms) // 第 6 天 = 05-06
        assertEquals(3_600_000L, rows[6].ms) // 05-07
    }

    @Test
    fun `daily usage today is empty`() = runBlocking {
        assertEquals(0, repo.dailyUsage(Range.TODAY, now).size)
    }
}
