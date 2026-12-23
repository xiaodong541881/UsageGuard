package com.usageguard.monitor

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDatabase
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

/** 阶段二：亮屏/息屏/解锁按日计数——(date,type,pkg) 主键、系统级占位包名、当日首次时间保持。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenStateRecorderTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: AppDatabase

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

    private fun recorder() = ScreenStateRecorder(db.usageDao(), zone)

    private fun ts(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun sameDay_bumpsCountAndKeepsFirstTs() = runBlocking {
        val t1 = ts("2024-05-10T01:00:00Z") // 09:00 +08
        val t2 = t1 + 60_000L
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_ON, t1)
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_ON, t2)
        val rows = db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-10")
        assertEquals(1, rows.size)
        assertEquals("screen_on", rows[0].type)
        assertEquals(ScreenStateRecorder.SYSTEM_PKG, rows[0].pkg)
        assertEquals(2, rows[0].count)
        assertEquals("首次时间应保持首次插入值", t1, rows[0].firstTs)
    }

    @Test
    fun nextDay_createsNewRow() = runBlocking {
        // 2024-05-10T15:50:00Z = 05-10 23:50 +08；2024-05-10T16:10:00Z = 05-11 00:10 +08
        val t1 = ts("2024-05-10T15:50:00Z")
        val t2 = ts("2024-05-10T16:10:00Z")
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_OFF, t1)
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_OFF, t2)
        val rows = db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-11")
        assertEquals(2, rows.size)
        assertEquals(setOf("2024-05-10", "2024-05-11"), rows.map { it.date }.toSet())
        assertEquals(1, rows.first { it.date == "2024-05-10" }.count)
        assertEquals(1, rows.first { it.date == "2024-05-11" }.count)
    }

    @Test
    fun types_areSeparateRows() = runBlocking {
        val t = ts("2024-05-10T01:00:00Z")
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_ON, t)
        recorder().record(ScreenStateRecorder.TYPE_UNLOCK, t)
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_OFF, t)
        val rows = db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-10")
        assertEquals(3, rows.size)
        assertEquals(
            setOf("screen_on", "unlock", "screen_off"),
            rows.map { it.type }.toSet()
        )
    }

    @Test
    fun invalidType_ignored() = runBlocking {
        recorder().record("bogus", ts("2024-05-10T01:00:00Z"))
        assertTrue(db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-10").isEmpty())
    }

    @Test
    fun systemPkgPlaceholder_isNonNullAndShared() = runBlocking {
        val t = ts("2024-05-10T01:00:00Z")
        recorder().record(ScreenStateRecorder.TYPE_SCREEN_ON, t)
        recorder().record(ScreenStateRecorder.TYPE_UNLOCK, t)
        val rows = db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-10")
        assertTrue(rows.all { it.pkg == ScreenStateRecorder.SYSTEM_PKG })
    }
}
