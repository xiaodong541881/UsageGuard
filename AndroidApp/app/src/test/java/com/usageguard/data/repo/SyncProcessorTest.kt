package com.usageguard.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AbnormalEvent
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
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncProcessorTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: AppDatabase
    private lateinit var processor: SyncProcessor

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
        processor = SyncProcessor(db.usageDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val dump = """
        Uid 10001:
          PKG com.unknown.app:
            OPSTR_FINE_LOCATION:
              access: 2024-05-06 10:00:00 (background)
            OPSTR_CAMERA:
              access: 2024-05-06 12:00:00 (foreground)
              access: 2024-05-06 12:00:00 (foreground)
            OPSTR_RECORD_AUDIO:
              access: 2024-05-06 03:00:00 (background)
    """.trimIndent()

    @Test
    fun `process inserts deduped events and recomputes abnormal and snapshot`() = runBlocking {
        val inserted = processor.processAppOpsDump(dump, zone)
        // 5 条 access 行，CAMERA×2 完全重复 → 去重后 3 条新事件
        assertEquals(3, inserted)
        assertEquals(3, db.usageDao().permissionEventCount())

        val dao = db.usageDao()
        // 异常：后台定位 + 后台麦克风 + 深夜麦克风 = 3
        assertEquals(3, dao.abnormalEventCount())
        val abnormal = dao.allAbnormalEvents()
        assertEquals(2, abnormal.count { it.type == "BACKGROUND" })
        assertEquals(1, abnormal.count { it.type == "NIGHT" })

        // 快照：后台定位(15) + 后台麦克风(15) + 深夜麦克风(10) = 40 → CAUTION
        val snapshotCount = db.openHelper.writableDatabase
            .query("SELECT COUNT(*) FROM risk_snapshot WHERE pkg = 'com.unknown.app'")
            .use { it.moveToFirst(); it.getLong(0) }
        assertEquals(1L, snapshotCount)

        // 游标推进到最大时间戳（2024-05-06 12:00 +08）
        val expectedMax = java.time.LocalDateTime.of(2024, 5, 6, 12, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedMax, dao.syncValue("last_event_ts"))
    }

    @Test
    fun `rerunning same dump inserts nothing`() = runBlocking {
        processor.processAppOpsDump(dump, zone)
        val second = processor.processAppOpsDump(dump, zone)
        assertEquals(0, second)
        assertEquals(3, db.usageDao().permissionEventCount())
        assertEquals(3, db.usageDao().abnormalEventCount())
    }

    @Test
    fun `exclusions and captureAccess block ingestion`() = runBlocking {
        val blocked = """
            Uid 10002:
              PKG com.blocked.app:
                OPSTR_FINE_LOCATION:
                  access: 2024-05-06 10:00:00 (background)
        """.trimIndent()
        val excl = SyncProcessor(db.usageDao(), exclusions = { setOf("com.blocked.app") })
        assertEquals(0, excl.processAppOpsDump(blocked, zone))
        assertEquals(0L, db.usageDao().permissionEventCount())
        assertEquals(0L, db.usageDao().abnormalEventCount())

        val off = SyncProcessor(db.usageDao(), captureAccess = { false })
        assertEquals(0, off.processAppOpsDump(dump, zone))
        assertEquals(0L, db.usageDao().permissionEventCount())
        assertEquals(0L, db.usageDao().abnormalEventCount())
    }

    @Test
    fun `sync on a new day keeps previous day abnormal and snapshot`() = runBlocking {
        assertEquals(3, processor.processAppOpsDump(dump, zone)) // 2024-05-06
        val day2 = """
            Uid 10002:
              PKG com.other.app:
                OPSTR_FINE_LOCATION:
                  access: 2024-05-07 10:00:00 (background)
        """.trimIndent()
        assertEquals(1, processor.processAppOpsDump(day2, zone)) // 2024-05-07
        val dao = db.usageDao()
        // 旧版每 12s 清空整表会导致前一天的异常与快照丢失；现在应保留
        assertEquals(4, dao.abnormalEventCount())
        val snapshotCount = db.openHelper.writableDatabase
            .query("SELECT COUNT(*) FROM risk_snapshot")
            .use { it.moveToFirst(); it.getLong(0) }
        assertEquals(2L, snapshotCount)
    }

    @Test
    fun `empty dump does nothing`() = runBlocking {
        assertEquals(0, processor.processAppOpsDump("  no data here\n", zone))
        assertEquals(0L, db.usageDao().permissionEventCount())
        assertEquals(0L, db.usageDao().abnormalEventCount())
    }
}
