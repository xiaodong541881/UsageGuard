package com.usageguard.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: UsageDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.usageDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `usageBetween aggregates by pkg`() = runBlocking {
        dao.upsertDailyUsage(
            listOf(
                AppDailyUsage("com.a", "2024-05-06", 60 * 60_000L, 5),
                AppDailyUsage("com.a", "2024-05-07", 30 * 60_000L, 3),
                AppDailyUsage("com.b", "2024-05-06", 10 * 60_000L, 1),
            )
        )
        val agg = dao.usageBetween("2024-05-06", "2024-05-07")
        assertEquals(2, agg.size)
        val a = agg.first { it.pkg == "com.a" }
        assertEquals(90 * 60_000L, a.foregroundMs)
        assertEquals(8L, a.launches)
    }

    @Test
    fun `permission events dedupe via unique index`() = runBlocking {
        val e = PermissionEvent(pkg = "com.a", op = "FINE_LOCATION", timestamp = 1000L, foreground = false)
        val first = dao.insertPermissionEvents(listOf(e))
        val second = dao.insertPermissionEvents(listOf(e, e.copy(timestamp = 2000L)))
        assertEquals(1, first.size)
        assertEquals(2, second.size)
        assertEquals(-1L, second[0]) // 冲突被忽略
        assertEquals(2, dao.permissionEventCount())
    }

    @Test
    fun `latest permission event timestamp is null when empty and max when present`() = runBlocking {
        assertNull(dao.latestPermissionEventTs())
        dao.insertPermissionEvents(
            listOf(
                PermissionEvent(pkg = "com.a", op = "CAMERA", timestamp = 1000L, foreground = true),
                PermissionEvent(pkg = "com.b", op = "MIC", timestamp = 3000L, foreground = true),
            )
        )
        assertEquals(3000L, dao.latestPermissionEventTs())
    }

    @Test
    fun `abnormal events ordered desc and replaced on conflict`() = runBlocking {
        dao.insertAbnormalEvents(
            listOf(
                AbnormalEvent(pkg = "com.a", type = "BACKGROUND", timestamp = 1000L, detail = "d1"),
                AbnormalEvent(pkg = "com.a", type = "NIGHT", timestamp = 2000L, detail = "d2"),
            )
        )
        val all = dao.allAbnormalEvents()
        assertEquals(2, all.size)
        assertEquals(2000L, all[0].timestamp)
        assertEquals(listOf(2000L, 1000L), dao.abnormalEventsBetween(0L, Long.MAX_VALUE).map { it.timestamp })
    }

    @Test
    fun `sync state upsert keeps single row per key`() = runBlocking {
        assertNull(dao.syncValue("last_event_ts"))
        dao.upsertSyncState(SyncStateRow("last_event_ts", 100L))
        dao.upsertSyncState(SyncStateRow("last_event_ts", 200L))
        assertEquals(200L, dao.syncValue("last_event_ts"))
    }

    @Test
    fun `snapshots upsert by pkg date keeps one row per key`() = runBlocking {
        dao.upsertRiskSnapshots(listOf(RiskSnapshot("com.a", "2024-05-06", 81, "HIGH")))
        dao.upsertRiskSnapshots(listOf(RiskSnapshot("com.a", "2024-05-06", 5, "NORMAL")))
        dao.upsertRiskSnapshots(listOf(RiskSnapshot("com.b", "2024-05-06", 10, "ATTENTION")))
        val count = db.openHelper.writableDatabase
            .query("SELECT COUNT(*) FROM risk_snapshot")
            .use { it.moveToFirst(); it.getLong(0) }
        assertEquals(2L, count)
        val scoreA = db.openHelper.writableDatabase
            .query("SELECT score FROM risk_snapshot WHERE pkg = 'com.a'")
            .use { it.moveToFirst(); it.getInt(0) }
        assertEquals(5, scoreA) // 后写入覆盖
    }

    @Test
    fun `net events replace on same session key keeps latest end`() = runBlocking {
        val e = NetEvent(pkg = "com.a", remoteAddr = "1.2.3.4", port = 443, proto = "tcp",
            startTime = 1000L, endTime = 2000L, foreground = true)
        dao.insertNetEvents(listOf(e))
        // 探针同一会话（同 start）多次补写：REPLACE 保留最新 end，且不产生重复行
        dao.insertNetEvents(listOf(e.copy(endTime = 5000L)))
        val all = dao.netEventsBetween(0L, Long.MAX_VALUE)
        assertEquals(1, all.size)
        assertEquals(5000L, all[0].endTime)
        assertEquals(1L, dao.netEventCount())
    }

    @Test
    fun `net events query by start range ordered desc`() = runBlocking {
        dao.insertNetEvents(
            listOf(
                NetEvent(pkg = "com.a", remoteAddr = "1.1.1.1", port = 80, proto = "tcp",
                    startTime = 1000L, endTime = 2000L, foreground = true),
                NetEvent(pkg = "com.b", remoteAddr = "2.2.2.2", port = 443, proto = "tcp",
                    startTime = 3000L, endTime = 4000L, foreground = false),
                NetEvent(pkg = "com.c", remoteAddr = "3.3.3.3", port = 53, proto = "udp",
                    startTime = 5000L, endTime = 6000L, foreground = true),
            )
        )
        val inRange = dao.netEventsBetween(2000L, 4500L)
        assertEquals(1, inRange.size)
        assertEquals("com.b", inRange[0].pkg)
        assertEquals(listOf("com.c", "com.b", "com.a"),
            dao.netEventsBetween(0L, Long.MAX_VALUE).map { it.pkg }) // ORDER BY startTime DESC
        assertEquals(3L, dao.netEventCount())
    }
}
