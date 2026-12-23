package com.usageguard.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDailyUsage
import com.usageguard.data.db.AppDatabase
import com.usageguard.data.db.PermissionEvent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** 第二批：屏幕/后台口径聚合方法（真实 DAO 数据 → 汇总行）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageAggregationTest {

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
                // 05-06 后台 ×2（02:00Z=10:00+08 / 02:30Z=10:30+08）
                PermissionEvent(pkg = "com.a", op = "FINE_LOCATION", timestamp = ts("2024-05-06T02:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "READ_CONTACTS", timestamp = ts("2024-05-06T02:30:00Z"), foreground = false),
                // 05-06 前台（不计后台）
                PermissionEvent(pkg = "com.b", op = "CAMERA", timestamp = ts("2024-05-06T04:00:00Z"), foreground = true),
                // 今日后台 ×3（10:00 +08 ×1，16:00 +08 ×2）
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T02:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:00:00Z"), foreground = false),
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = ts("2024-05-10T08:30:00Z"), foreground = false),
            )
        )
        // 计数器：亮屏 3 / 息屏 2 / 解锁 4（首事件时间不同）
        db.usageDao().bumpDailyCounter("2024-05-10", "screen_on", "_system", 3, ts("2024-05-10T00:01:00Z"))
        db.usageDao().bumpDailyCounter("2024-05-10", "screen_off", "_system", 2, ts("2024-05-10T00:02:00Z"))
        db.usageDao().bumpDailyCounter("2024-05-10", "unlock", "_system", 4, ts("2024-05-10T00:03:00Z"))
        // 通知计数：com.a×3（今日），com.b×1（今日），com.a×2（05-06）
        repeat(3) { db.usageDao().bumpNotificationDaily("2024-05-10", "com.a", ts("2024-05-10T01:00:00Z")) }
        db.usageDao().bumpNotificationDaily("2024-05-10", "com.b", ts("2024-05-10T01:05:00Z"))
        repeat(2) { db.usageDao().bumpNotificationDaily("2024-05-06", "com.a", ts("2024-05-06T01:00:00Z")) }
    }

    private fun ts(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun `usage days between sums per day`() = runBlocking {
        val rows = repo.usageDaysBetween("2024-05-06", "2024-05-07", now)
        assertEquals(2, rows.size)
        assertEquals("2024-05-06", rows[0].date)
        assertEquals(9_000_000L, rows[0].foregroundMs) // (120+30)min
        assertEquals(5, rows[0].launches)              // 4+1
        assertEquals("2024-05-07", rows[1].date)
        assertEquals(3_600_000L, rows[1].foregroundMs)
        assertEquals(2, rows[1].launches)
    }

    @Test
    fun `usage apps between groups by pkg desc`() = runBlocking {
        val rows = repo.usageAppsBetween("2024-05-06", "2024-05-07", now)
        assertEquals(2, rows.size)
        assertEquals("com.a", rows[0].pkg)
        assertEquals(10_800_000L, rows[0].usageMs) // (120+60)min
        assertEquals(6, rows[0].launches)
        assertEquals("com.b", rows[1].pkg)
        assertEquals(1_800_000L, rows[1].usageMs)
    }

    @Test
    fun `empty range returns empty lists`() = runBlocking {
        assertTrue(repo.usageDaysBetween("2024-05-01", "2024-05-02", now).isEmpty())
        assertTrue(repo.usageAppsBetween("2024-05-01", "2024-05-02", now).isEmpty())
        assertTrue(repo.bgCallDaysBetween("2024-05-01", "2024-05-02", now).isEmpty())
        assertTrue(repo.bgAppsBetween("2024-05-01", "2024-05-02", now).isEmpty())
    }

    @Test
    fun `bg call days counts only background events`() = runBlocking {
        val rows = repo.bgCallDaysBetween("2024-05-06", "2024-05-10", now)
        assertEquals(2, rows.size)
        assertEquals("2024-05-06", rows[0].date)
        assertEquals(2, rows[0].count) // 前台 com.b 不计入
        assertEquals("2024-05-10", rows[1].date)
        assertEquals(3, rows[1].count)
    }

    @Test
    fun `bg calls by hour buckets target date only`() = runBlocking {
        val today = repo.bgCallsByHourOf("2024-05-10", now)
        assertEquals(24, today.size)
        assertEquals(1, today[10]) // 02:00Z = 10 时 +08
        assertEquals(2, today[16]) // 08:00/08:30Z = 16 时 +08
        assertEquals(3, today.sum())
        val past = repo.bgCallsByHourOf("2024-05-06", now)
        assertEquals(2, past[10])  // 02:00/02:30Z
        assertEquals(2, past.sum())
    }

    @Test
    fun `bg apps between ranks by count`() = runBlocking {
        val rows = repo.bgAppsBetween("2024-05-06", "2024-05-10", now)
        assertEquals(1, rows.size) // com.b 只有前台事件
        assertEquals("com.a", rows[0].pkg)
        assertEquals(5, rows[0].bgCalls)
    }

    @Test
    fun `counter day assembles counts and first timestamps`() = runBlocking {
        val day = repo.counterDay("2024-05-10")
        assertEquals(3, day.screenOn)
        assertEquals(2, day.screenOff)
        assertEquals(4, day.unlock)
        assertEquals(ts("2024-05-10T00:01:00Z"), day.firstScreenOnAt)
        assertEquals(ts("2024-05-10T00:03:00Z"), day.firstUnlockAt)
        val empty = repo.counterDay("2024-05-08")
        assertEquals(0, empty.screenOn)
        assertEquals(0, empty.unlock)
        assertEquals(0L, empty.firstScreenOnAt)
    }

    @Test
    fun `notification counts between aggregates per pkg desc`() = runBlocking {
        val rows = repo.notificationCountsBetween("2024-05-10", "2024-05-10", now)
        assertEquals(2, rows.size)
        assertEquals("com.a", rows[0].pkg)
        assertEquals(3, rows[0].count)
        assertEquals("com.b", rows[1].pkg)
        assertEquals(1, rows[1].count)
        val wide = repo.notificationCountsBetween("2024-05-06", "2024-05-10", now)
        assertEquals(2, wide.size) // com.a=5（05-06×2+05-10×3）、com.b=1（仅 05-10）
        assertEquals("com.a", wide[0].pkg)
        assertEquals(5, wide[0].count)
        assertEquals("com.b", wide[1].pkg)
        assertEquals(1, wide[1].count)
    }

    @Test
    fun `usage by hour of past date returns 24 buckets without usage access`() = runBlocking {
        // Robolectric 无 UsageStatsManager 数据 → 全部 0，不崩溃
        val today = repo.usageByHour(now)
        assertEquals(24, today.size)
        assertTrue(today.all { it == 0 })
        val past = repo.usageByHourOf("2024-05-06", now)
        assertEquals(24, past.size)
        assertTrue(past.all { it == 0 })
        val app = repo.appUsageByHourOf("com.a", "2024-05-06", now)
        assertEquals(24, app.size)
        assertTrue(app.all { it == 0 })
    }

    @Test
    fun `bg calls by hour of category counts only that category`() = runBlocking {
        // com.a 无关键词命中 → OTHER；今日后台事件 02:00Z/08:00Z/08:30Z → 时 10/16/16
        val today = repo.bgCallsByHourOfCategory(FunctionalCategory.OTHER, "2024-05-10", now)
        assertEquals(24, today.size)
        assertEquals(1, today[10])
        assertEquals(2, today[16])
        assertEquals(3, today.sum())
        // 无匹配分类 → 全 0
        val social = repo.bgCallsByHourOfCategory(FunctionalCategory.SOCIAL, "2024-05-10", now)
        assertTrue(social.all { it == 0 })
    }

    @Test
    fun `usage by hour of category returns zeros without usage stats`() = runBlocking {
        // Robolectric 无 UsageStatsManager 数据 → 全部 0，不崩溃
        val rows = repo.usageByHourOfCategory(FunctionalCategory.OTHER, "2024-05-10", now)
        assertEquals(24, rows.size)
        assertTrue(rows.all { it == 0 })
    }

    @Test
    fun `bg calls by hour of app counts only that package`() = runBlocking {
        val today = repo.bgCallsByHourOfApp("com.a", "2024-05-10", now)
        assertEquals(24, today.size)
        assertEquals(1, today[10]) // 02:00Z = 10 时 +08
        assertEquals(2, today[16]) // 08:00/08:30Z = 16 时 +08
        assertEquals(3, today.sum())
        // com.b 只有前台事件 → 全 0
        val b = repo.bgCallsByHourOfApp("com.b", "2024-05-10", now)
        assertTrue(b.all { it == 0 })
    }

    @Test
    fun `app sensitive calls between counts sensitive ops for pkg`() = runBlocking {
        // com.a：FINE_LOCATION(05-06) + READ_CONTACTS(05-06) + CAMERA×3(05-10) = 5（isSensitive 不看前台/后台）
        assertEquals(5, repo.appSensitiveCallsBetween("com.a", "2024-05-06", "2024-05-10", now))
        // com.b：CAMERA 仅前台事件也计入敏感 → 1
        assertEquals(1, repo.appSensitiveCallsBetween("com.b", "2024-05-06", "2024-05-10", now))
        // 空区间
        assertEquals(0, repo.appSensitiveCallsBetween("com.a", "2024-05-01", "2024-05-02", now))
    }

    @Test
    fun `bg hourly sum equals daily bg calls total (same source)`() = runBlocking {
        // 后台总次数（按天）与 24 小时柱图和必须同源一致（都来自 permissionEventsBetween 的 !foreground）
        val today = repo.bgCallsByHourOf("2024-05-10", now)
        val todayDays = repo.bgCallDaysBetween("2024-05-10", "2024-05-10", now)
        assertEquals(3, today.sum())
        assertEquals(today.sum(), todayDays.sumOf { it.count })
        val past = repo.bgCallsByHourOf("2024-05-06", now)
        val pastDays = repo.bgCallDaysBetween("2024-05-06", "2024-05-06", now)
        assertEquals(2, past.sum())
        assertEquals(past.sum(), pastDays.sumOf { it.count })
    }
}
