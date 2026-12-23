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

/** 阶段二：通知次数采集——只记总数+按包名+时间戳，绝不保存标题/正文/验证码。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationRecorderTest {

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

    private fun recorder() = NotificationRecorder(db.usageDao(), zone)

    private fun ts(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun samePkgSameDay_countsAddUp_keepsLastTs() = runBlocking {
        val t1 = ts("2024-05-10T01:00:00Z")
        val t2 = t1 + 30_000L
        val t3 = t2 + 60_000L
        recorder().record("com.tencent.mm", t1)
        recorder().record("com.tencent.mm", t2)
        recorder().record("com.tencent.mm", t3)
        val rows = db.usageDao().notificationCountsBetween("2024-05-10", "2024-05-10")
        assertEquals(1, rows.size)
        assertEquals("com.tencent.mm", rows[0].pkg)
        assertEquals(3, rows[0].count)
        assertEquals(t3, rows[0].lastSeenAt)
    }

    @Test
    fun differentPkgs_areSeparateRows() = runBlocking {
        val t = ts("2024-05-10T01:00:00Z")
        recorder().record("com.tencent.mm", t)
        recorder().record("com.example.a", t)
        recorder().record("com.example.b", t)
        val rows = db.usageDao().notificationCountsBetween("2024-05-10", "2024-05-10")
        assertEquals(3, rows.size)
        assertEquals(
            setOf("com.tencent.mm", "com.example.a", "com.example.b"),
            rows.map { it.pkg }.toSet()
        )
    }

    @Test
    fun nextDay_createsNewRow() = runBlocking {
        val t1 = ts("2024-05-10T15:50:00Z") // 05-10 23:50 +08
        val t2 = ts("2024-05-10T16:10:00Z") // 05-11 00:10 +08
        recorder().record("com.tencent.mm", t1)
        recorder().record("com.tencent.mm", t2)
        val rows = db.usageDao().notificationCountsBetween("2024-05-10", "2024-05-11")
        assertEquals(2, rows.size)
        assertEquals(setOf("2024-05-10", "2024-05-11"), rows.map { it.date }.toSet())
    }

    @Test
    fun blankPkg_ignored() = runBlocking {
        recorder().record("", ts("2024-05-10T01:00:00Z"))
        recorder().record("   ", ts("2024-05-10T01:00:00Z"))
        recorder().record("android", ts("2024-05-10T01:00:00Z"))
        val rows = db.usageDao().notificationCountsBetween("2024-05-10", "2024-05-10")
        assertEquals(1, rows.size)
        assertEquals("android", rows[0].pkg)
        assertEquals(1, rows[0].count)
    }

    @Test
    fun dataNeverStored_beyondCountAndTs() = runBlocking {
        recorder().record("com.a", ts("2024-05-10T01:00:00Z"))
        val rows = db.usageDao().dailyCountersBetween("2024-05-10", "2024-05-10")
        assertTrue(rows.all { it.count >= 0 })
        // 只存在 count/时间戳字段，不存在标题/正文/验证码列
        val colNames = mutableListOf<String>()
        db.openHelper.readableDatabase.query(
            "PRAGMA table_info(daily_counter)"
        ).use { c ->
            while (c.moveToNext()) colNames.add(c.getString(1))
        }
        assertTrue(colNames.none { it.contains("title") || it.contains("text") || it.contains("code") })
    }
}
