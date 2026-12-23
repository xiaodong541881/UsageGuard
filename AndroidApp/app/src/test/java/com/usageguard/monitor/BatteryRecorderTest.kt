package com.usageguard.monitor

import android.content.Intent
import android.os.BatteryManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** 阶段二：电池快照采集——ACTION_BATTERY_CHANGED 去重入库，只存 level/充电态/插头类型，computed_mah 恒为 null（未知）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryRecorderTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: AppDatabase

    /** 真实时间戳起点：2024-05-10T02:00:00Z = 05-10 10:00 +08。 */
    private val t0: Long = Instant.parse("2024-05-10T02:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun recorder() = BatteryRecorder(db.usageDao(), zone)

    private fun batteryIntent(
        level: Int, scale: Int = 100,
        status: Int = BatteryManager.BATTERY_STATUS_DISCHARGING,
        plugged: Int = 0
    ): Intent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
        putExtra(BatteryManager.EXTRA_LEVEL, level)
        putExtra(BatteryManager.EXTRA_SCALE, scale)
        putExtra(BatteryManager.EXTRA_STATUS, status)
        putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
    }

    @Test
    fun dischargeIntent_recordsSnapshot() = runBlocking {
        BatteryRecorder.resetForTest()
        recorder().record(batteryIntent(level = 85), t0)
        val rows = db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-10")
        assertEquals(1, rows.size)
        assertEquals(85, rows[0].level)
        assertFalse(rows[0].charging)
        assertEquals(0, rows[0].plugType)
        assertNull(rows[0].computedMah) // 毫安时口径未知，禁止写百分比差值
    }

    @Test
    fun sameSecondBroadcasts_dedupByTime() = runBlocking {
        BatteryRecorder.resetForTest()
        recorder().record(batteryIntent(level = 85), t0)
        // 同一秒内（<1s）：跳过（时间型去重，不论等级）
        recorder().record(batteryIntent(level = 85), t0 + 500L)
        // 2s 后：已过最小间隔，记入（即使同值）
        recorder().record(batteryIntent(level = 85), t0 + 2_000L)
        // 再 1s 后：等级变化，记入
        recorder().record(batteryIntent(level = 84), t0 + 3_000L)
        val rows = db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-10")
        assertEquals(3, rows.size)
        assertEquals(listOf(85, 85, 84), rows.map { it.level })
        assertEquals(t0, rows[0].ts)
        assertEquals(t0 + 2_000L, rows[1].ts)
        assertEquals(t0 + 3_000L, rows[2].ts)
    }

    @Test
    fun differentLevelAfterMinGap_recorded() = runBlocking {
        BatteryRecorder.resetForTest()
        recorder().record(batteryIntent(level = 85), t0)
        recorder().record(batteryIntent(level = 84), t0 + 1_500L)
        val rows = db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-10")
        assertEquals(2, rows.size)
    }

    @Test
    fun chargingIntent_recordsChargingState() = runBlocking {
        BatteryRecorder.resetForTest()
        recorder().record(
            batteryIntent(
                level = 60,
                status = BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = BatteryManager.BATTERY_PLUGGED_AC
            ),
            t0
        )
        val rows = db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-10")
        assertEquals(1, rows.size)
        assertTrue(rows[0].charging)
        assertEquals(BatteryManager.BATTERY_PLUGGED_AC, rows[0].plugType)
    }

    @Test
    fun nextDay_partitionsByDay() = runBlocking {
        BatteryRecorder.resetForTest()
        // 2024-05-10T15:50:00Z = 05-10 23:50 +08；+20 分钟 = 05-11 00:10 +08
        val t1 = Instant.parse("2024-05-10T15:50:00Z").toEpochMilli()
        val t2 = Instant.parse("2024-05-10T16:10:00Z").toEpochMilli()
        recorder().record(batteryIntent(level = 80), t1)
        recorder().record(batteryIntent(level = 79), t2)
        val rows = db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-11")
        assertEquals(2, rows.size)
        assertEquals(setOf("2024-05-10", "2024-05-11"), rows.map { it.dayId }.toSet())
    }

    @Test
    fun batteryIntentRequired_bogusIntentIgnored() = runBlocking {
        BatteryRecorder.resetForTest()
        recorder().record(Intent("com.example.unknown"), t0)
        assertTrue(db.usageDao().batterySnapshotsBetween("2024-05-10", "2024-05-10").isEmpty())
    }
}
