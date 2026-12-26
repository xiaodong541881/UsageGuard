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
    fun trendWindows_matchEveryAlignedSlotAndDoNotOverlap() {
        val today = trafficTrendWindows(Range.TODAY, now, zone)
        assertEquals(24, today.size)
        assertEquals(ZonedDateTime.of(2026, 12, 27, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), today.first().first)
        assertEquals(60 * 60 * 1000L, today.first().second - today.first().first)
        assertTrue(today.zipWithNext().all { (a, b) -> a.second == b.first })
        assertEquals(ZonedDateTime.of(2026, 12, 28, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), today.last().second)

        val week = trafficTrendWindows(Range.WEEK, now, zone)
        assertEquals(7, week.size)
        assertEquals(ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), week.first().first)
        assertEquals(7 * 24 * 60 * 60 * 1000L, week.last().second - week.first().first)

        val month = trafficTrendWindows(Range.MONTH, now, zone)
        assertEquals(31, month.size)
        assertEquals(ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), month.first().first)

        val all = trafficTrendWindows(Range.ALL, now, zone)
        assertEquals(12, all.size)
        assertEquals(week.first().first, all.last().first)
        assertTrue(all.zipWithNext().all { (a, b) -> a.second == b.first })
    }

    @Test
    fun networkFilterSelectsItsOwnTrendInsteadOfAlwaysShowingTotal() {
        val ts = ZonedDateTime.of(2026, 12, 27, 9, 15, 0, 0, zone).toInstant().toEpochMilli()
        val total = buildAlignedTrafficTrend(Range.TODAY, now, zone, mapOf(ts to 500L), mapOf(ts to 50L))
        val wifi = buildAlignedTrafficTrend(Range.TODAY, now, zone, mapOf(ts to 480L), mapOf(ts to 49L))
        val mobile = buildAlignedTrafficTrend(Range.TODAY, now, zone, mapOf(ts to 5L), mapOf(ts to 1L))
        val summary = TrafficSummary(
            rows = emptyList(),
            trend = total,
            wifiTrend = wifi,
            mobileTrend = mobile,
        )
        assertEquals(550L, summary.trendForFilter(0)[9].let { it.rxBytes + it.txBytes })
        assertEquals(529L, summary.trendForFilter(1)[9].let { it.rxBytes + it.txBytes })
        assertEquals(6L, summary.trendForFilter(2)[9].let { it.rxBytes + it.txBytes })
        assertTrue(summary.trendForFilter(1)[9].let { it.rxBytes + it.txBytes } != summary.trendForFilter(2)[9].let { it.rxBytes + it.txBytes })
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