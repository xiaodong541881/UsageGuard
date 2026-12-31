package com.usageguard.monitor

import com.usageguard.data.db.BatterySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 整机每日耗电：只累计当天电量下降的时段（相邻快照下降差值累加，充电上升忽略）；只有充电为 0%；不足 2 条为未知。 */
class BatterySnapshotCalculatorTest {

    private fun snap(ts: Long, level: Int, charging: Boolean = false, plugType: Int = 0) =
        BatterySnapshot(dayId = "2024-05-10", hourId = 10, ts = ts, level = level, charging = charging, plugType = plugType)

    @Test
    fun insufficientSnapshots_returnsUnknown() {
        assertNull(BatterySnapshotCalculator.computeDayDrain(emptyList()).percentDrain)
        assertTrue(
            BatterySnapshotCalculator.computeDayDrain(emptyList()).reason?.isNotEmpty() == true
        )
        assertNull(BatterySnapshotCalculator.computeDayDrain(listOf(snap(1, 100))).percentDrain)
    }

    @Test
    fun steadyDischarge_firstMinusLast() {
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 100), snap(2, 95), snap(3, 90), snap(4, 80))
        )
        assertEquals(20, r.percentDrain)
        assertFalse(r.estimated)
        assertFalse(r.rising)
        assertNull(r.computedMah)
        assertNull(r.reason)
    }

    @Test
    fun chargeMidDay_onlyCountsDischargeSegments() {
        // 90→85 降 5；85→90 充电上升不计；90→87 降 3；87→80 降 7；合计 15
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 90), snap(2, 85),
                snap(3, 90, charging = true, plugType = 1),
                snap(4, 87), snap(5, 80),
            )
        )
        assertEquals(15, r.percentDrain)
        assertFalse(r.estimated)
        assertFalse(r.rising)
        assertNull(r.reason)
    }

    @Test
    fun levelFluctuation_onlyCountsDrops() {
        // 70→65 降 5；65→72 上升不计；72→60 降 12；合计 17
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 70), snap(2, 65), snap(3, 72), snap(4, 60))
        )
        assertEquals(17, r.percentDrain)
        assertFalse(r.estimated)
    }

    @Test
    fun lastHigherThanFirst_stillCountsEarlierDrops() {
        // 70→60 降 10；之后充电升到 71、73 不计；当天耗电 10%（不再显示“未耗电”）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 70), snap(2, 60), snap(3, 71, charging = true, plugType = 1), snap(4, 73))
        )
        assertEquals(10, r.percentDrain)
        assertFalse(r.rising)
        assertNull(r.reason)
        assertFalse(r.estimated)
    }

    @Test
    fun onlyChargingDay_isZeroPercent() {
        // 一整天只有充电、没有掉电 → 0%
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 30), snap(2, 40, charging = true, plugType = 1), snap(3, 55, charging = true, plugType = 1))
        )
        assertEquals(0, r.percentDrain)
        assertFalse(r.rising)
        assertNull(r.reason)
        assertFalse(r.estimated)
    }

    @Test
    fun flatDay_isZeroPercent() {
        val r = BatterySnapshotCalculator.computeDayDrain(listOf(snap(1, 60), snap(2, 60)))
        assertEquals(0, r.percentDrain)
        assertFalse(r.rising)
    }

    @Test
    fun computedMah_neverHoldsPercentDrain() {
        // 任何情况下 computed_mah 都不得被写入百分比数值（毫安时口径）
        val cases = listOf(
            BatterySnapshotCalculator.computeDayDrain(listOf(snap(1, 90), snap(2, 80))),
            BatterySnapshotCalculator.computeDayDrain(listOf(snap(1, 80), snap(2, 90))),
            BatterySnapshotCalculator.computeDayDrain(emptyList()),
        )
        for (r in cases) assertNull("computed_mah 必须保持毫安时口径（null=未知）", r.computedMah)
    }
}
