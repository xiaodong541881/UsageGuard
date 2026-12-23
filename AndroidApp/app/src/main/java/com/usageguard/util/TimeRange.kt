package com.usageguard.util

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 全局统计范围（PRD §2）。起点：今天=当日0点 / 本周=周一0点 / 本月=1号0点 / 总共=首条记录。 */
enum class Range(val label: String) {
    TODAY("今天"), WEEK("本周"), MONTH("本月"), ALL("总共");

    fun start(now: Instant, zone: ZoneId): Instant {
        val zdt = now.atZone(zone)
        val start = when (this) {
            TODAY -> zdt.toLocalDate().atStartOfDay(zone).toInstant()
            WEEK -> zdt.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toLocalDate().atStartOfDay(zone).toInstant()
            MONTH -> zdt.toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant()
            ALL -> Instant.EPOCH
        }
        return start
    }
}
