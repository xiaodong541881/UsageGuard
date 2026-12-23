package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** 阶段二：跨零点/跨小时时长拆分——splitDurationIntoHours 返回各小时槽毫秒（LongArray(24)）。 */
class HourSplitTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun withinSameHour_singleBucket() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T02:15:00Z"), // 10:15 +08
            ms("2024-05-10T02:45:00Z"), // 10:45 +08
            zone
        )
        assertEquals(1_800_000, r[10])
        assertEquals(1_800_000, r.sum())
    }

    @Test
    fun crossHourSplitsAtBoundary() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T02:50:00Z"), // 10:50 +08
            ms("2024-05-10T03:10:00Z"), // 11:10 +08
            zone
        )
        assertEquals(600_000, r[10])
        assertEquals(600_000, r[11])
        assertEquals(1_200_000, r.sum())
    }

    @Test
    fun crossMidnightSplitsAcrossDays() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T15:50:00Z"), // 23:50 +08
            ms("2024-05-10T16:10:00Z"), // 次日 00:10 +08
            zone
        )
        assertEquals(600_000, r[23])
        assertEquals(600_000, r[0])
        assertEquals(1_200_000, r.sum())
    }

    @Test
    fun crossMidnightPartial_splitsEveryHourOfSession() {
        // 22:45 (+08) → 次日 00:15 (+08)：22 点 15 分 + 23 点满 60 分 + 次日 0 点 15 分
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T14:45:00Z"), // 22:45 +08
            ms("2024-05-10T16:15:00Z"), // 次日 00:15 +08
            zone
        )
        assertEquals(900_000, r[22])
        assertEquals(3_600_000, r[23])
        assertEquals(900_000, r[0])
        assertEquals(5_400_000, r.sum())
    }

    @Test
    fun multiHourSplitsEveryHour() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T02:30:00Z"), // 10:30 +08
            ms("2024-05-10T04:30:00Z"), // 12:30 +08
            zone
        )
        assertEquals(1_800_000, r[10])
        assertEquals(3_600_000, r[11])
        assertEquals(1_800_000, r[12])
        assertEquals(7_200_000, r.sum())
    }

    @Test
    fun fromGreaterThanTo_returnsAllZero() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T04:30:00Z"),
            ms("2024-05-10T02:30:00Z"),
            zone
        )
        assertEquals(0, r.sum())
    }

    @Test
    fun equalTimestamps_returnsAllZero() {
        val t = ms("2024-05-10T02:30:00Z")
        val r = RealUsageRepository.splitDurationIntoHours(t, t, zone)
        assertEquals(0, r.sum())
    }

    @Test
    fun longSession_accumulatesWholeHours() {
        val r = RealUsageRepository.splitDurationIntoHours(
            ms("2024-05-10T02:30:00Z"), // 10:30 +08
            ms("2024-05-10T05:30:00Z"), // 13:30 +08
            zone
        )
        assertEquals(1_800_000, r[10])
        assertEquals(3_600_000, r[11])
        assertEquals(3_600_000, r[12])
        assertEquals(1_800_000, r[13])
        assertEquals(10_800_000, r.sum())
    }

    @Test
    fun segments_carryRealStartTime_acrossMidnight() {
        // 段必须携带真实起始时间：跨午夜拆出的首段在 05-10（22 点），末段在 05-11（0 点）
        val segs = RealUsageRepository.splitIntoHourSegments(
            ms("2024-05-10T14:45:00Z"), // 22:45 +08
            ms("2024-05-10T16:15:00Z"), // 次日 00:15 +08
            zone
        )
        assertEquals(3, segs.size)
        assertEquals(
            "2024-05-10",
            java.time.Instant.ofEpochMilli(segs.first().first).atZone(zone).toLocalDate().toString()
        )
        assertEquals(
            "2024-05-11",
            java.time.Instant.ofEpochMilli(segs.last().first).atZone(zone).toLocalDate().toString()
        )
    }

    private fun IntArray.sum(): Int = this.sumOf { it }
}
