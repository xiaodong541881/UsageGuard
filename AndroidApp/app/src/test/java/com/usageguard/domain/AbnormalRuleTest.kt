package com.usageguard.domain

import com.usageguard.data.source.AppOpsAccessEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AbnormalRuleTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun ts(y: Int, m: Int, d: Int, hh: Int, mm: Int, ss: Int = 0): Long =
        LocalDateTime.of(y, m, d, hh, mm, ss).atZone(zone).toInstant().toEpochMilli()

    private fun evt(pkg: String, op: String, ts: Long, fg: Boolean) =
        AppOpsAccessEvent(pkg, op, ts, fg)

    @Test
    fun `background sensitive call is abnormal`() {
        val events = listOf(evt("com.a", "CAMERA", ts(2024, 5, 6, 10, 0), fg = false))
        val r = AbnormalRule.detect(events, zone)
        assertEquals(1, r.size)
        assertEquals(AbnormalType.BACKGROUND, r[0].type)
    }

    @Test
    fun `night sensitive call is abnormal only when background`() {
        val events = listOf(
            evt("com.a", "RECORD_AUDIO", ts(2024, 5, 6, 3, 0), fg = false),
            evt("com.b", "FINE_LOCATION", ts(2024, 5, 6, 2, 59), fg = true),
        )
        val r = AbnormalRule.detect(events, zone)
        // com.a 麦克风(后台+深夜) → BACKGROUND + NIGHT；com.b 定位(前台+深夜，用户主动使用) → 不再异常
        assertEquals(2, r.size)
        assertEquals(1, r.count { it.type == AbnormalType.NIGHT })
        assertEquals(1, r.count { it.type == AbnormalType.BACKGROUND })
    }

    @Test
    fun `foreground sensitive call at day is not abnormal`() {
        val events = listOf(evt("com.a", "CAMERA", ts(2024, 5, 6, 12, 0), fg = true))
        assertTrue(AbnormalRule.detect(events, zone).isEmpty())
    }

    @Test
    fun `non sensitive op never abnormal`() {
        val events = listOf(
            evt("com.a", "VIBRATE", ts(2024, 5, 6, 3, 0), fg = false),
            evt("com.a", "VIBRATE", ts(2024, 5, 6, 3, 1), fg = false),
            evt("com.a", "VIBRATE", ts(2024, 5, 6, 3, 2), fg = false),
        )
        assertTrue(AbnormalRule.detect(events, zone).isEmpty())
    }

    @Test
    fun `three events within five minutes are high frequency`() {
        val events = listOf(
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 0), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 1), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 2), fg = false),
        )
        val r = AbnormalRule.detect(events, zone)
        assertEquals(1, r.count { it.type == AbnormalType.HIGH_FREQUENCY })
        assertEquals("5分钟内后台调用定位 3次", r.first { it.type == AbnormalType.HIGH_FREQUENCY }.detail)
    }

    @Test
    fun `gaps beyond window break the run`() {
        val events = listOf(
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 0), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 6), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 12), fg = false),
        )
        val r = AbnormalRule.detect(events, zone)
        assertEquals(3, r.count { it.type == AbnormalType.BACKGROUND })
        assertEquals(0, r.count { it.type == AbnormalType.HIGH_FREQUENCY })
    }

    @Test
    fun `splitRuns merges adjacent within window`() {
        val events = listOf(
            evt("com.a", "OP", 1000, false),
            evt("com.a", "OP", 1000 + 60_000, false),
            evt("com.a", "OP", 1000 + 60_000 + 400_000, false), // 间隔超过窗口
        ).sortedBy { it.timestamp }
        val runs = AbnormalRule.splitRuns(events)
        assertEquals(2, runs.size)
        assertEquals(2, runs[0].size)
        assertEquals(1, runs[1].size)
    }
}
