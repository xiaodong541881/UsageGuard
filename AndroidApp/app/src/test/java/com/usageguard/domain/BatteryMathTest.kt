package com.usageguard.domain

import com.usageguard.data.db.BatterySnapshot
import com.usageguard.domain.BatteryMath.VsKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 第三批：电池统计纯函数——平均/较昨日/小时放电/充电段/基线差分与重置边界/占比/近7天。 */
class BatteryMathTest {

    private fun snap(
        dayId: String = "2026-12-20",
        hour: Int = 10,
        ts: Long = 1,
        level: Int = 90,
        charging: Boolean = false,
    ) = BatterySnapshot(dayId = dayId, hourId = hour, ts = ts, level = level, charging = charging, plugType = 0)

    // ---- 平均 / 较昨日 / vs 往常 ----

    @Test
    fun averageOfLast_ignoresNullAndRequiresMinDays() {
        assertNull(BatteryMath.averageOfLast(listOf(10, 20), minDays = 3)) // 有效仅 2 天 < 3
        assertEquals(20, BatteryMath.averageOfLast(listOf(10, 20, 30)))
        assertEquals(20, BatteryMath.averageOfLast(listOf(null, 10, 20, 30))) // null 忽略
        assertEquals(25, BatteryMath.averageOfLast(listOf(10, 20, 30, 40))) // 只取最近 7 天
    }

    @Test
    fun vsAverage_moreLessSameInsufficient() {
        assertEquals(VsKind.MORE, BatteryMath.vsAverage(30, 20).kind)
        assertEquals(50, BatteryMath.vsAverage(30, 20).percent)
        assertEquals(VsKind.LESS, BatteryMath.vsAverage(15, 20).kind)
        assertEquals(25, BatteryMath.vsAverage(15, 20).percent)
        assertEquals(VsKind.SAME, BatteryMath.vsAverage(20, 20).kind)
        assertTrue(BatteryMath.vsAverage(null, 20).kind == VsKind.INSUFFICIENT)
        assertTrue(BatteryMath.vsAverage(30, null).kind == VsKind.INSUFFICIENT)
        // 无有效历史基线（平均 0）不能误报“多 100%”
        assertTrue(BatteryMath.vsAverage(30, 0).kind == VsKind.INSUFFICIENT)
        assertTrue(BatteryMath.vsAverage(0, 0).kind == VsKind.INSUFFICIENT)
        assertEquals("比往常多 50%", BatteryMath.vsAverage(30, 20).text)
        assertEquals("暂无足够历史数据", BatteryMath.vsAverage(null, 20).text)
    }

    @Test
    fun deltaPoints_unknownWhenEitherNull() {
        assertEquals(5, BatteryMath.deltaPoints(35, 30))
        assertEquals(-5, BatteryMath.deltaPoints(25, 30))
        assertNull(BatteryMath.deltaPoints(null, 30))
        assertNull(BatteryMath.deltaPoints(35, null))
    }

    // ---- 小时放电 / 充电段 / 充电次数 ----

    @Test
    fun hourDrains_groupsByHourAndMarksCharge() {
        val s = listOf(
            snap(hour = 9, ts = 1, level = 100),
            snap(hour = 9, ts = 2, level = 90),          // 9 时放电 10
            snap(hour = 10, ts = 3, level = 90, charging = true),
            snap(hour = 10, ts = 4, level = 95, charging = true), // 10 时全充电 → 无放电 + 充电标记
            snap(hour = 12, ts = 5, level = 95),
        )
        val out = BatteryMath.hourDrains(s, now = 10_000L)
        assertEquals(24, out.size)
        assertEquals(10, out[9].drainPercent)
        assertFalse(out[9].charging)
        assertTrue(out[9].hasData)
        assertEquals(0, out[10].drainPercent) // 全充电段无掉电 → 0%
        assertTrue(out[10].charging)
        assertTrue(out[10].hasData)
        assertNull(out[12].drainPercent) // 单条快照不足
        assertTrue(out[12].hasData)
        assertFalse(out[11].hasData) // 无快照小时
        assertFalse(out[23].hasData)
        // 未来快照不计入
        assertFalse(out[13].hasData)
    }

    @Test
    fun chargeTransitions_countsChargingStartsOnly() {
        val s = listOf(
            snap(ts = 1, level = 80),
            snap(ts = 2, level = 75, charging = true),
            snap(ts = 3, level = 80, charging = true),
            snap(ts = 4, level = 79),
            snap(ts = 5, level = 78),
            snap(ts = 6, level = 77, charging = true),
        )
        assertEquals(2, BatteryMath.chargeTransitions(s))
        assertEquals(0, BatteryMath.chargeTransitions(emptyList()))
    }

    // ---- 屏幕闲置（估算口径） ----

    @Test
    fun screenIdle_estimationOrUnknown() {
        assertEquals(120L, BatteryMath.screenIdleMinutes(300, 180))
        assertEquals(0L, BatteryMath.screenIdleMinutes(100, 180)) // 活跃超已过时间 → 下限 0
        assertNull(BatteryMath.screenIdleMinutes(300, null))
    }

    // ---- 基线差分与系统重置边界 ----

    @Test
    fun dailyAttribution_deltaVsBaseline() {
        val r = BatteryMath.dailyAttribution(
            baseline = mapOf(10123 to 500L, 10234 to 100L),
            now = mapOf(10123 to 560L, 10234 to 100L, 10345 to 30L),
        )
        assertEquals(60L, r.delta[10123])
        assertEquals(0L, r.delta[10234])
        assertEquals(0L, r.delta[10345]) // 无基线 → 0（首日未知，不误报）
        assertTrue(r.resetUids.isEmpty())
    }

    @Test
    fun dailyAttribution_systemReset_zeroesInsteadOfNegative() {
        // 当前累计 < 基线（系统重启/充满电重置 batterystats）→ 归零并标记，禁止负数
        val r = BatteryMath.dailyAttribution(
            baseline = mapOf(10123 to 500L),
            now = mapOf(10123 to 100L),
        )
        assertEquals(0L, r.delta[10123])
        assertEquals(setOf(10123), r.resetUids)
    }

    // ---- 占比 / 近 7 天 ----

    @Test
    fun percentOfTotal_unknownWhenTotalMissing() {
        assertEquals(10, BatteryMath.percentOfTotal(120, 1200))
        assertEquals(100, BatteryMath.percentOfTotal(1200, 1200))
        assertNull(BatteryMath.percentOfTotal(120, null))
        assertNull(BatteryMath.percentOfTotal(120, 0))
    }

    @Test
    fun lastNDays_padsByNaturalDayAndKeepsNullGaps() {
        val from = LocalDate.of(2026, 12, 20)
        val drains = mapOf("2026-12-18" to 30, "2026-12-20" to 20)
        val out = BatteryMath.lastNDays(drains, from, 7)
        assertEquals(7, out.size)
        assertEquals("2026-12-14" to null, out[0])
        assertEquals("2026-12-18" to 30, out[4])
        assertEquals("2026-12-19" to null, out[5])
        assertEquals("2026-12-20" to 20, out[6])
    }
}
