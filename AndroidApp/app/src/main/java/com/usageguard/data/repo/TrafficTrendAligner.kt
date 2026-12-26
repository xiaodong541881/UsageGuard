package com.usageguard.data.repo

import com.usageguard.util.Range
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * 流量趋势完整分格（v2.5.1）：
 * - 今天固定 00–23 时 24 格；
 * - 本周固定周一至周日 7 格；
 * - 本月固定当月 1 日至月末；
 * - 总共固定最近 12 个自然周（含本周）。
 * 只把系统真实返回的 bucket 汇总进对应格，无流量时段补 0 留位，不生成任何虚拟流量。
 */
internal fun buildAlignedTrafficTrend(
    range: Range,
    now: Instant,
    zone: ZoneId,
    rxByTimestamp: Map<Long, Long>,
    txByTimestamp: Map<Long, Long>,
): List<TrafficTrendPoint> {
    val zonedNow = now.atZone(zone)
    val today = zonedNow.toLocalDate()
    val rxMap = HashMap<Long, Long>()
    val txMap = HashMap<Long, Long>()
    fun bucketStart(ts: Long): Long {
        val d = Instant.ofEpochMilli(ts).atZone(zone)
        return when (range) {
            Range.TODAY -> d.truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
            Range.WEEK, Range.MONTH -> d.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            Range.ALL -> d.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }
    for ((ts, v) in rxByTimestamp) rxMap.merge(bucketStart(ts), v, Long::plus)
    for ((ts, v) in txByTimestamp) txMap.merge(bucketStart(ts), v, Long::plus)
    val keys: List<Long> = when (range) {
        Range.TODAY -> {
            val dayStart = today.atStartOfDay(zone)
            (0..23).map { h -> dayStart.plusHours(h.toLong()).toInstant().toEpochMilli() }
        }
        Range.WEEK -> {
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            (0..6).map { d -> monday.plusDays(d.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
        }
        Range.MONTH -> {
            val first = today.withDayOfMonth(1)
            (0 until today.lengthOfMonth()).map { d ->
                first.plusDays(d.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            }
        }
        Range.ALL -> {
            val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            (11 downTo 0).map { weeksAgo ->
                thisMonday.minusWeeks(weeksAgo.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            }
        }
    }
    return keys.map { k ->
        val d = Instant.ofEpochMilli(k).atZone(zone)
        val label = when (range) {
            Range.TODAY -> "%02d时".format(d.hour)
            Range.WEEK, Range.MONTH, Range.ALL -> "%d/%d".format(d.monthValue, d.dayOfMonth)
        }
        TrafficTrendPoint(label, rxMap[k] ?: 0L, txMap[k] ?: 0L)
    }
}
/**
 * 流量趋势的分格真实时间窗口（与 [buildAlignedTrafficTrend] 的格子一一对应）。
 * NetworkStatsManager.querySummary() 对整段时间只返回按 UID 汇总的单个 bucket，
 * 因此趋势必须按每个小时/天/周窗口分别查询后再填入对应格，不能按 bucket.startTimeStamp 猜小时。
 */
internal fun trafficTrendWindows(
    range: Range,
    now: Instant,
    zone: ZoneId,
): List<Pair<Long, Long>> {
    val today = now.atZone(zone).toLocalDate()
    return when (range) {
        Range.TODAY -> {
            val dayStart = today.atStartOfDay(zone)
            (0..23).map { h ->
                val s = dayStart.plusHours(h.toLong()).toInstant().toEpochMilli()
                s to dayStart.plusHours(h.toLong() + 1).toInstant().toEpochMilli()
            }
        }
        Range.WEEK -> {
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            (0..6).map { d ->
                val s = monday.plusDays(d.toLong()).atStartOfDay(zone)
                s.toInstant().toEpochMilli() to s.plusDays(1).toInstant().toEpochMilli()
            }
        }
        Range.MONTH -> {
            val first = today.withDayOfMonth(1)
            (0 until today.lengthOfMonth()).map { d ->
                val s = first.plusDays(d.toLong()).atStartOfDay(zone)
                s.toInstant().toEpochMilli() to s.plusDays(1).toInstant().toEpochMilli()
            }
        }
        Range.ALL -> {
            val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            (11 downTo 0).map { weeksAgo ->
                val s = thisMonday.minusWeeks(weeksAgo.toLong()).atStartOfDay(zone)
                s.toInstant().toEpochMilli() to s.plusWeeks(1).toInstant().toEpochMilli()
            }
        }
    }
}
/** 横轴只保留首尾与少量刻度，返回去重后的下标。 */
internal fun trafficAxisTickIndices(size: Int): List<Int> {
    if (size <= 1) return if (size == 1) listOf(0) else emptyList()
    val fractions = when {
        size >= 20 -> listOf(0.0, 0.25, 0.5, 0.75, 1.0)
        size >= 10 -> listOf(0.0, 1.0 / 3, 2.0 / 3, 1.0)
        else -> listOf(0.0, 0.5, 1.0)
    }
    return fractions.map { (it * (size - 1)).roundToInt() }.distinct()
}
