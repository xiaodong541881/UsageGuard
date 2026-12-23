package com.usageguard.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppDatabase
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

/** v1.10.0 基础模式：刷新只写 UsageStats、不访问 AppOps/通道；电池高级接口直接返回空/空态。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealRepositoryBasicModeTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: RealUsageRepository
    private val now = Instant.parse("2024-05-10T10:00:00Z")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AppDatabase::class.java
        ).allowMainThreadQueries().build()
        repo = RealUsageRepository(
            ApplicationProvider.getApplicationContext(),
            db,
            advanced = { false },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `refresh in basic mode succeeds without appops channel`() = runBlocking {
        val r = repo.refresh()
        assertTrue(r is SyncResult.Success)
        assertEquals(0, (r as SyncResult.Success).eventsInserted)
    }

    @Test
    fun `battery advanced queries are disabled in basic mode`() = runBlocking {
        assertTrue(repo.batteryAppsBetween("2024-05-10", now).isEmpty())
        assertTrue(repo.appPowerUsageCard(now).rows.isEmpty())
        assertNull(repo.powerRawBase(now))
        assertNull(repo.batteryHealth(now))
    }

    @Test
    fun `prefetch last full charge does not run in basic mode`() = runBlocking {
        // 不应抛异常或触发 su；完成后本地仍无回填结果
        repo.prefetchLastFullChargeIfNeeded()
        val info = repo.powerCaliberInfo(now)
        assertNull(info.lastFullChargeAt)
    }
}