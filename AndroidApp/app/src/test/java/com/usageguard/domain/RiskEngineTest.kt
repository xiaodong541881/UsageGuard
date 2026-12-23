package com.usageguard.domain

import com.usageguard.data.source.AppOpsAccessEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RiskEngineTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun ts(y: Int, m: Int, d: Int, hh: Int, mm: Int, ss: Int = 0): Long =
        LocalDateTime.of(y, m, d, hh, mm, ss).atZone(zone).toInstant().toEpochMilli()

    private fun evt(pkg: String, op: String, ts: Long, fg: Boolean) =
        AppOpsAccessEvent(pkg, op, ts, fg)

    /** 某陌生App 81 分场景（PRD 口径）：1×后台定位(15) + 3×后台通讯录(36) + 深夜后台麦克风(15+10) + 非常用短信(5)。 */
    @Test
    fun `unknown app scores 81 with aggregated bill`() {
        val events = listOf(
            evt("com.unknown.app", "FINE_LOCATION", ts(2024, 5, 6, 10, 0), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 30), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 35, 10), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 40, 20), fg = false),
            evt("com.unknown.app", "RECORD_AUDIO", ts(2024, 5, 6, 3, 0), fg = false),
        )
        val r = RiskEngine.compute(events, null, setOf("短信"), isSystemApp = false, zone = zone)

        assertEquals(81, r.score)
        assertEquals(RiskLevel.DANGEROUS, r.level)
        // 账单按名称聚合
        val byName = r.bill.associate { it.name to it.points }
        assertEquals(15, byName["后台调用定位"])
        assertEquals(36, byName["后台调用通讯录"])
        assertEquals(15, byName["后台调用麦克风"])
        assertEquals(10, byName["深夜调用麦克风"])
        assertEquals(5, byName["申请非常用权限(短信)"])
        assertEquals(3, r.bill.first { it.name == "后台调用通讯录" }.count)
        // 异常：5 后台 + 1 深夜
        assertEquals(5, r.abnormal.count { it.type == AbnormalType.BACKGROUND })
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.NIGHT })
    }

    /** 微信 ≈5 分：仅前台使用敏感权限 + 申请短信权限。 */
    @Test
    fun `wechat style normal app scores 5`() {
        val events = listOf(
            evt("com.tencent.mm", "FINE_LOCATION", ts(2024, 5, 6, 12, 0), fg = true),
        )
        val r = RiskEngine.compute(events, null, setOf("短信"), isSystemApp = false, zone = zone)
        assertEquals(5, r.score)
        assertEquals(RiskLevel.NORMAL, r.level)
        assertTrue(r.abnormal.isEmpty())
    }

    /** 系统应用不计分。 */
    @Test
    fun `system app always zero`() {
        val events = listOf(
            evt("com.android.systemui", "FINE_LOCATION", ts(2024, 5, 6, 3, 0), fg = false),
        )
        val r = RiskEngine.compute(events, null, setOf("短信"), isSystemApp = true, zone = zone)
        assertEquals(0, r.score)
        assertTrue(r.bill.isEmpty())
        assertTrue(r.abnormal.isEmpty())
    }

    /** 高频：5 分钟内 4 次后台定位 → 60 + 额外 2×8。 */
    @Test
    fun `high frequency run adds points beyond third`() {
        val events = listOf(
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 0), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 1), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 2), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 3), fg = false),
        )
        val r = RiskEngine.compute(events, null, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(60 + 16, r.score)
        assertEquals(16, r.bill.first { it.name == "高频调用定位" }.points)
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.HIGH_FREQUENCY })
    }

    /** 长期后台：本应用前台 10 分钟，整机活跃 100 分钟 → 后台占比 90% 且 ≥30 分钟 → +10。 */
    @Test
    fun `long background adds ten points`() {
        val daily = RiskEngine.DailyUsage(foregroundMs = 10 * 60_000L, totalDeviceMs = 100 * 60_000L)
        val r = RiskEngine.compute(emptyList(), daily, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(10, r.score)
        assertEquals(10, r.bill.first { it.name == "长期后台运行" }.points)
    }

    /** 后台占比不足 70% 不加分。 */
    @Test
    fun `low background ratio adds nothing`() {
        val daily = RiskEngine.DailyUsage(foregroundMs = 60 * 60_000L, totalDeviceMs = 100 * 60_000L)
        val r = RiskEngine.compute(emptyList(), daily, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(0, r.score)
        assertTrue(r.bill.isEmpty())
    }

    @Test
    fun `level boundaries follow PRD`() {
        assertEquals(RiskLevel.NORMAL, RiskLevel.of(19))
        assertEquals(RiskLevel.ATTENTION, RiskLevel.of(20))
        assertEquals(RiskLevel.ATTENTION, RiskLevel.of(39))
        assertEquals(RiskLevel.CAUTION, RiskLevel.of(40))
        assertEquals(RiskLevel.CAUTION, RiskLevel.of(59))
        assertEquals(RiskLevel.HIGH, RiskLevel.of(60))
        assertEquals(RiskLevel.HIGH, RiskLevel.of(79))
        assertEquals(RiskLevel.DANGEROUS, RiskLevel.of(80))
        assertEquals(RiskLevel.DANGEROUS, RiskLevel.of(100))
    }

    @Test
    fun `device identifier ops are sensitive plus eight background`() {
        val t = ts(2026, 5, 6, 12, 0)
        val r = RiskEngine.compute(
            listOf(evt("com.usageguard.test", "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", t, false)),
            null, emptySet(), false, ZoneId.of("Asia/Shanghai"),
        )
        assertEquals(8, r.score)
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.BACKGROUND })
        assertEquals(8, r.bill.first { it.name == "后台调用设备信息(电话)" }.points)
    }
}
