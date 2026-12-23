package com.usageguard.domain

import com.usageguard.data.db.AppDailyUsage
import com.usageguard.util.Range
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class TrendCalculatorTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun row(date: String, ms: Long) = AppDailyUsage("com.a", date, ms, 1)

    @Test
    fun `dailyBuckets sorted by date with MM-dd labels`() {
        val rows = listOf(
            row("2024-05-08", 30 * 60_000L),
            row("2024-05-06", 10 * 60_000L),
            row("2024-05-07", 20 * 60_000L),
        )
        val pts = TrendCalculator.dailyBuckets(rows, zone)
        assertEquals(listOf("05-06", "05-07", "05-08"), pts.map { it.label })
        assertEquals(listOf(10L, 20L, 30L), pts.map { it.ms / 60_000 })
    }

    @Test
    fun `weeklyBuckets group by ISO monday`() {
        // 2024-05-06 是周一；2024-05-13 是下周一
        val rows = listOf(
            row("2024-05-06", 60 * 60_000L),
            row("2024-05-08", 30 * 60_000L),
            row("2024-05-12", 30 * 60_000L),
            row("2024-05-14", 40 * 60_000L),
        )
        val pts = TrendCalculator.weeklyBuckets(rows, zone)
        assertEquals(listOf("2024-05-06", "2024-05-13"), pts.map { it.label })
        assertEquals(listOf(120L, 40L), pts.map { it.ms / 60_000 })
    }

    @Test
    fun `bucketsForRange uses weeks for ALL and days otherwise`() {
        val rows = listOf(
            row("2024-05-06", 60 * 60_000L),
            row("2024-05-08", 30 * 60_000L),
            row("2024-05-14", 40 * 60_000L),
        )
        assertEquals(2, TrendCalculator.bucketsForRange(rows, Range.ALL, zone).size)
        assertEquals(3, TrendCalculator.bucketsForRange(rows, Range.WEEK, zone).size)
        assertEquals(3, TrendCalculator.bucketsForRange(rows, Range.MONTH, zone).size)
    }
}
