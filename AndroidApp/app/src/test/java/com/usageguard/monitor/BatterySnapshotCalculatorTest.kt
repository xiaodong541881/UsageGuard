package com.usageguard.monitor

import com.usageguard.data.db.BatterySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 电池每日放电算法——按非充电放电段的起止电量差取最大一次真实掉电，充电段不计入，禁止把多段或 max-min 累加成全天耗电；computed_mah 恒为毫安时口径。 */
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
    fun steadyDischarge_accumulatesDropsOnly() {
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 100), snap(2, 95), snap(3, 90), snap(4, 80))
        )
        assertEquals(20, r.percentDrain)
        assertFalse(r.estimated)
        assertNull(r.computedMah)
        assertNull(r.reason)
    }

    @Test
    fun chargingSegment_resetsAccumulator() {
        // 充电前为一段真实放电：90→85=5；充电段（charging=true）不计入；
        // 充电后为另一段放电：87→80=7；全天取最大一次放电 7（不累加多段，也不跨充电段取 max-min）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 90), snap(2, 85),
                snap(3, 90, charging = true, plugType = 1),
                snap(4, 87), snap(5, 80),
            )
        )
        assertEquals(7, r.percentDrain)
        assertFalse(r.estimated)
    }

    @Test
    fun levelRise_staysInSameSegment() {
        // 未充电的同一段内电量有波动：直接按该段起止电量差 70→60=10（真实显示，不做多段累加）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 70), snap(2, 65), snap(3, 72), snap(4, 60))
        )
        assertEquals(10, r.percentDrain)
        assertFalse(r.estimated)
    }

    @Test
    fun maxMin_forbidden() {
        // 充电段跨越高低点：充电前 50→40=10，充电后 89→88=1；取最大放电段 10，禁止跨段 max-min（90-40=50）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 50), snap(2, 40),
                snap(3, 90, charging = true, plugType = 1),
                snap(4, 89), snap(5, 88),
            )
        )
        assertEquals(10, r.percentDrain)
        assertFalse(r.estimated)
    }

    @Test
    fun noDischarge_returnsUnknown() {
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 60, charging = true, plugType = 1),
                snap(2, 62, charging = true, plugType = 1),
                snap(3, 80, charging = true, plugType = 1),
            )
        )
        assertNull(r.percentDrain)
        assertTrue(r.reason?.contains("充电") == true)
    }

    @Test
    fun computedMah_neverHoldsPercentDrain() {
        // 任何情况下 computed_mah 都不得被写入百分比数值（毫安时口径）
        val cases = listOf(
            BatterySnapshotCalculator.computeDayDrain(listOf(snap(1, 90), snap(2, 80))),
            BatterySnapshotCalculator.computeDayDrain(emptyList()),
        )
        for (r in cases) assertNull("computed_mah 必须保持毫安时口径（null=未知）", r.computedMah)
    }
}
