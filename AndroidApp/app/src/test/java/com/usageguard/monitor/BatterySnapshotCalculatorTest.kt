package com.usageguard.monitor

import com.usageguard.data.db.BatterySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阶段二：电池放电段算法——只按电量下降累计、充电段/上升重置起点、禁止 max-min、computed_mah 恒为毫安时口径。 */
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
        // 充电前的放电仍计入今日耗电：90→85=5；
        // 进入充电段（charging=true）→ 放电段起点重置，充电段内不计下降；
        // 充电后按相邻下降段继续累计：90→87=3、87→80=7；
        // 合计 5+3+7=15（充电段只重置起点，不清除已累计的放电量；禁止 max-min=90-80=10 之类）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 90), snap(2, 85),
                snap(3, 90, charging = true, plugType = 1),
                snap(4, 87), snap(5, 80),
            )
        )
        assertEquals(15, r.percentDrain)
        assertTrue(r.estimated)
    }

    @Test
    fun levelRise_resetsAccumulator() {
        // 70→65 放电 5；65→72 上升重置；72→60 放电 12；合计 17（不是 70-60=10 或 65-60=5）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(snap(1, 70), snap(2, 65), snap(3, 72), snap(4, 60))
        )
        assertEquals(17, r.percentDrain)
        assertFalse(r.estimated)
    }

    @Test
    fun maxMin_forbidden() {
        // 充电段跨越高低点：充电前 50→40=10 仍计入；充电后 90→89=1、89→88=1 继续累计；
        // 合计 10+1+1=12；禁止 max-min（90-40=50 之类的整段猜测）
        val r = BatterySnapshotCalculator.computeDayDrain(
            listOf(
                snap(1, 50), snap(2, 40),
                snap(3, 90, charging = true, plugType = 1),
                snap(4, 89), snap(5, 88),
            )
        )
        assertEquals(12, r.percentDrain)
        assertTrue(r.estimated)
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
