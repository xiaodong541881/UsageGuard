package com.usageguard.monitor

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.5.0：异常提醒每日上限（每应用跨天重置）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitorManagerAlertTest {

    private fun manager(): MonitorManager {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return MonitorManager(ctx.applicationContext)
    }

    @Test
    fun `daily limit counts per app and resets next day`() {
        val m = manager()
        m.notifyDailyLimit = 2
        val day1 = java.time.Instant.parse("2023-11-15T02:00:00Z").toEpochMilli() // 本地 10:00（非免打扰）
        val day2 = day1 + 86_400_000L
        assertTrue(m.shouldAlert("com.a", 80, day1)) // 第 1 条
        assertTrue(m.shouldAlert("com.a", 80, day1)) // 第 2 条
        assertFalse(m.shouldAlert("com.a", 80, day1)) // 超限
        // 其他应用不受影响
        assertTrue(m.shouldAlert("com.b", 80, day1))
        // 跨天重置
        assertTrue(m.shouldAlert("com.a", 80, day2))
    }

    @Test
    fun `limit zero means unlimited`() {
        val m = manager()
        m.notifyDailyLimit = 0
        val now = java.time.Instant.parse("2023-11-15T02:00:00Z").toEpochMilli()
        repeat(50) {
            assertTrue(m.shouldAlert("com.a", 80, now))
        }
    }

    @Test
    fun `below threshold suppresses alert without counting`() {
        val m = manager()
        m.notifyDailyLimit = 1
        m.notifyThreshold = 70
        val now = java.time.Instant.parse("2023-11-15T02:00:00Z").toEpochMilli()
        // 低于阈值：不应提醒，也不消耗每日配额
        assertFalse(m.shouldAlert("com.a", 50, now))
        assertTrue(m.shouldAlert("com.a", 80, now)) // 配额仍为 0 → 通过
    }
}
