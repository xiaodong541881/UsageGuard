package com.usageguard.domain

import com.usageguard.data.db.AppDailyUsage
import com.usageguard.util.Range
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields

data class TrendPoint(val label: String, val ms: Long)

/**
 * 趋势图聚合（PRD §5 应用详情：本周/本月按天、总共按周；今天按小时由 UsageStats 直接查）。
 * 纯函数，可单测。
 */
object TrendCalculator {

    fun dailyBuckets(rows: List<AppDailyUsage>, zone: ZoneId = ZoneId.systemDefault()): List<TrendPoint> {
        val fmt = DateTimeFormatter.ofPattern("MM-dd")
        return rows
            .sortedBy { it.date }
            .map { r ->
                val date = Instant.parse(r.date + "T00:00:00Z") // 忽略时区，仅排序
                TrendPoint(date.atZone(zone).format(fmt), r.foregroundMs)
            }
    }

    /** 按 ISO 周（周一为一周起点）聚合成周。 */
    fun weeklyBuckets(rows: List<AppDailyUsage>, zone: ZoneId = ZoneId.systemDefault()): List<TrendPoint> {
        val wf = WeekFields.ISO
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        return rows
            .groupBy { r ->
                val date = java.time.LocalDate.parse(r.date)
                val monday = date.with(wf.dayOfWeek(), 1L)
                monday.format(fmt)
            }
            .map { (weekStart, group) -> TrendPoint(weekStart, group.sumOf { it.foregroundMs }) }
            .sortedBy { it.label }
    }

    /** 按范围取正确的桶聚合（WEEK/MONTH→按天，ALL→按周）。 */
    fun bucketsForRange(rows: List<AppDailyUsage>, range: Range, zone: ZoneId = ZoneId.systemDefault()): List<TrendPoint> =
        when (range) {
            Range.ALL -> weeklyBuckets(rows, zone)
            else -> dailyBuckets(rows, zone)
        }
}
