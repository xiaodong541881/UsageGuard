package com.usageguard.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDailyUsage
import com.usageguard.data.db.AppDatabase
import com.usageguard.data.db.RiskSnapshot
import com.usageguard.data.db.SyncStateRow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 阶段二：切日幂等——refresh 只更新日期+生成实际可得快照；同日重复幂等；时钟/时区回退不伪造缺失日。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DayRollTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: RealUsageRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repo = RealUsageRepository(ApplicationProvider.getApplicationContext(), db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun lastDayId(): Long? = db.usageDao().syncValue(SyncManager.KEY_LAST_DAY_ID)

    private fun todayId(): Long = LocalDate.now(ZoneId.systemDefault())
        .format(DateTimeFormatter.BASIC_ISO_DATE).toLong()

    @Test
    fun firstRefresh_advancesDayId() = runBlocking {
        // 初始无 last_day_id
        assertEquals(null, lastDayId())
        repo.refresh()
        val after = lastDayId()
        assertNotNull("首次 refresh 必须写入 last_day_id", after)
        assertEquals(todayId(), after)
    }

    @Test
    fun refreshTwiceSameDay_isIdempotent() = runBlocking {
        repo.refresh()
        val first = lastDayId()
        repo.refresh()
        assertEquals("同日两次 refresh 幂等", first, lastDayId())
        assertEquals(todayId(), first)
    }

    @Test
    fun clockRollback_doesNotBackfill_orThrow() = runBlocking {
        // 模拟时钟回退/跨时区：last_day_id 是未来值（20990101）
        db.usageDao().upsertSyncState(SyncStateRow(SyncManager.KEY_LAST_DAY_ID, 20990101L))
        repo.refresh()
        assertEquals("回退时只更新日期，不伪造缺失日", todayId(), lastDayId())
    }

    @Test
    fun olderDayId_advancesToToday() = runBlocking {
        db.usageDao().upsertSyncState(SyncStateRow(SyncManager.KEY_LAST_DAY_ID, 20200101L))
        repo.refresh()
        assertEquals(todayId(), lastDayId())
    }

    @Test
    fun crossDay_noNewEvents_todayEmpty_yesterdayUnchanged() = runBlocking {
        // 昨日有 usage + risk 快照，last_day_id=昨日；今日通道无新事件（Robolectric 无 usage/appops）
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val basic = DateTimeFormatter.BASIC_ISO_DATE
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val dao = db.usageDao()
        dao.upsertDailyUsage(
            listOf(AppDailyUsage("com.a", yesterday.format(fmt), 3_600_000L, 4))
        )
        dao.upsertRiskSnapshots(
            listOf(RiskSnapshot("com.a", yesterday.format(fmt), 42, "LOW"))
        )
        dao.upsertSyncState(SyncStateRow(SyncManager.KEY_LAST_DAY_ID, yesterday.format(basic).toLong()))

        repo.refresh()

        // 跨天只更新日期、生成当天实际可得的快照；无新事件 → 今日为空/未知，绝不复制昨日数据
        assertEquals("今日 usage 必须为空（未知）", emptyList<AppDailyUsage>(), dao.usageBetween(today.format(fmt), today.format(fmt)))
        assertEquals("今日不得生成风险快照（未知）", emptyList<RiskSnapshot>(), dao.riskSnapshotsBetween(today.format(fmt), today.format(fmt)))
        // 昨日数据保持不变
        assertEquals(1, dao.usageBetween(yesterday.format(fmt), yesterday.format(fmt)).size)
        assertEquals(42, dao.riskSnapshotsBetween(yesterday.format(fmt), yesterday.format(fmt)).first().score)
        // 日期推进到今天
        assertEquals(todayId(), lastDayId())
    }
}
