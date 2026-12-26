package com.usageguard.data.repo

import com.usageguard.util.Range
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** v2.5.1：流量趋势固定分格与横轴刻度单测。 */
class TrafficTrendAlignerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 27, 15, 30, 0, 0, zone).toInstant()

    @Test
    fun today_fills24Hours_andAggregatesRealBucketsOnly() {
        val hour9 = ZonedDateTime.of(2026, 12, 27, 9, 15, 0, 0, zone).toInstant().toEpochMilli()
        val hour9b = ZonedDateTime.of(2026, 12, 27, 9, 45, 0, 0, zone).toInstant().toEpochMilli()
        val rx = mapOf(hour9 to 100L, hour9b to 50L)
        val tx = mapOf(hour9 to 20L)
        val pts = buildAlignedTrafficTrend(Range.TODAY, now, zone, rx, tx)
        assertEquals(24, pts.size)
        assertEquals("00时", pts.first().label)
        assertEquals("23时", pts.last().label)
        assertEquals(150L, pts[9].rxBytes)
        assertEquals(20L, pts[9].txBytes)
        assertTrue(pts.filterIndexed { i, _ -> i != 9 }.all { it.rxBytes == 0L && it.txBytes == 0L })
    }

    @Test
    fun today_withoutData_stillReturns24ZeroSlots() {
        val pts = buildAlignedTrafficTrend(Range.TODAY, now, zone, emptyMap(), emptyMap())
        assertEquals(24, pts.size)
        assertTrue(pts.all { it.rxBytes == 0L && it.txBytes == 0L })
    }

    @Test
    fun week_alwaysMondayToSunday_andAggregatesByDay() {
        val mon = ZonedDateTime.of(2026, 12, 21, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sun = ZonedDateTime.of(2026, 12, 27, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        val pts = buildAlignedTrafficTrend(Range.WEEK, now, zone, mapOf(mon to 10L, sun to 30L), mapOf(sun to 5L))
        assertEquals(7, pts.size)
        val monDate = now.atZone(zone).toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        assertEquals("${monDate.monthValue}/${monDate.dayOfMonth}", pts.first().label)
        assertEquals(10L, pts.first().rxBytes)
        assertEquals(30L, pts.last().rxBytes)
        assertEquals(5L, pts.last().txBytes)
        assertTrue(pts.subList(1, 6).all { it.rxBytes == 0L && it.txBytes == 0L })
    }

    @Test
    fun month_fillsEveryDayOfCurrentMonth() {
        val pts = buildAlignedTrafficTrend(Range.MONTH, now, zone, emptyMap(), emptyMap())
        assertEquals(31, pts.size)
        assertEquals("12/1", pts.first().label)
        assertEquals("12/31", pts.last().label)
    }

    @Test
    fun all_fillsRecent12NaturalWeeksIncludingThisWeek() {
        val thisMonday = ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, zone)
        val oldTs = thisMonday.minusWeeks(11).plusDays(2).plusHours(10).toInstant().toEpochMilli()
        val curTs = thisMonday.plusDays(1).plusHours(9).toInstant().toEpochMilli()
        val pts = buildAlignedTrafficTrend(Range.ALL, now, zone, mapOf(oldTs to 7L, curTs to 9L), emptyMap())
        assertEquals(12, pts.size)
        assertEquals(7L, pts.first().rxBytes)
        assertEquals(9L, pts.last().rxBytes)
        assertEquals(12, pts.map { it.label }.distinct().size)
    }

    @Test
    fun axisTicks_areFewUniqueAndIncludeFirstAndLast() {
        listOf(1, 2, 7, 12, 24, 31).forEach { n ->
            val ticks = trafficAxisTickIndices(n)
            assertTrue(ticks.isNotEmpty())
            assertEquals(0, ticks.first())
            assertEquals(n - 1, ticks.last())
            assertEquals(ticks.size, ticks.distinct().size)
            assertTrue(ticks.zipWithNext().all { (a, b) -> a < b })
            assertTrue("n=$n ticks=$ticks 应保持少量刻度", ticks.size <= 5)
        }
        assertEquals(emptyList<Int>(), trafficAxisTickIndices(0))
    }
}