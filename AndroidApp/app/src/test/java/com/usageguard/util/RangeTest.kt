package com.usageguard.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RangeTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `TODAY starts at local midnight`() {
        val now = Instant.parse("2024-05-15T02:00:00Z") // 周三 10:00 +08
        assertEquals(
            Instant.parse("2024-05-14T16:00:00Z"), // 2024-05-15T00:00+08
            Range.TODAY.start(now, zone)
        )
    }

    @Test
    fun `WEEK starts at Monday midnight`() {
        val now = Instant.parse("2024-05-15T02:00:00Z") // 周三
        assertEquals(
            Instant.parse("2024-05-12T16:00:00Z"), // 周一 2024-05-13T00:00+08
            Range.WEEK.start(now, zone)
        )
    }

    @Test
    fun `WEEK on Monday starts that Monday`() {
        val now = Instant.parse("2024-05-12T16:00:00Z") // 2024-05-13 周一 00:00+08
        assertEquals(now, Range.WEEK.start(now, zone))
    }

    @Test
    fun `MONTH starts at first day midnight`() {
        val now = Instant.parse("2024-05-20T02:00:00Z")
        assertEquals(
            Instant.parse("2024-04-30T16:00:00Z"), // 2024-05-01T00:00+08
            Range.MONTH.start(now, zone)
        )
    }

    @Test
    fun `ALL starts at epoch`() {
        assertEquals(Instant.EPOCH, Range.ALL.start(Instant.parse("2024-05-15T02:00:00Z"), zone))
    }

    @Test
    fun `labels match PRD`() {
        assertEquals(listOf("今天", "本周", "本月", "总共"), Range.entries.map { it.label })
    }

    @Test
    fun `all starts are not after now`() {
        val now = Instant.parse("2024-05-15T02:00:00Z")
        assertTrue(Range.entries.all { !it.start(now, zone).isAfter(now) })
    }
}
