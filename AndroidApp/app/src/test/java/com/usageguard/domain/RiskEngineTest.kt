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

    /** 陌生 App 新规则：后台计分封顶 + 深夜后台 + 高频后台按组 + 非常用权限轻量提示。 */
    @Test
    fun `unknown app scores 60 with capped bill`() {
        val events = listOf(
            evt("com.unknown.app", "FINE_LOCATION", ts(2024, 5, 6, 10, 0), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 30), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 33), fg = false),
            evt("com.unknown.app", "READ_CONTACTS", ts(2024, 5, 6, 10, 36), fg = false),
            evt("com.unknown.app", "RECORD_AUDIO", ts(2024, 5, 6, 3, 0), fg = false),
        )
        val r = RiskEngine.compute(events, null, setOf("短信"), isSystemApp = false, zone = zone)

        // 后台敏感调用整日合计封顶 45 + 深夜后台 10 + 高频后台（5 分钟内 3 次）4 + 非常用权限 1
        assertEquals(60, r.score)
        assertEquals(RiskLevel.HIGH, r.level)
        val byName = r.bill.associate { it.name to it.points }
        assertEquals(15, byName["后台调用定位"])
        assertEquals(20, byName["后台调用通讯录"]) // 同一权限每天封顶 20
        assertEquals(10, byName["后台调用麦克风"]) // 后台整日合计封顶 45，剩余 10 分
        assertEquals(10, byName["深夜后台调用麦克风"])
        assertEquals(4, byName["高频后台调用通讯录"])
        assertEquals(1, byName["申请非常用权限(短信)"])
        // 异常：5 后台 + 1 深夜 + 1 高频（通讯录 3 次成组）
        assertEquals(5, r.abnormal.count { it.type == AbnormalType.BACKGROUND })
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.NIGHT })
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.HIGH_FREQUENCY })
    }

    /** 正常应用：前台用户主动调用一律 0 分，只有非常用权限的轻量提示。 */
    @Test
    fun `wechat style normal app scores only rare permission hint`() {
        val events = listOf(
            evt("com.tencent.mm", "FINE_LOCATION", ts(2024, 5, 6, 12, 0), fg = true),
            evt("com.tencent.mm", "RECORD_AUDIO", ts(2024, 5, 6, 3, 0), fg = true),
            evt("com.tencent.mm", "READ_CONTACTS", ts(2024, 5, 6, 12, 1), fg = true),
        )
        val r = RiskEngine.compute(events, null, setOf("短信"), isSystemApp = false, zone = zone)
        assertEquals(1, r.score)
        assertEquals(RiskLevel.NORMAL, r.level)
        assertTrue(r.abnormal.isEmpty())
    }

    /** 各加分项拉满后的最高分 = 91（后台 45 + 深夜 20 + 高频 12 + 长期后台 10 + 非常用权限 4），总分恒 ≤100，不再叠加溢出。 */
    @Test
    fun `score never exceeds one hundred even at maximum`() {
        val day1 = ts(2024, 5, 6, 0, 0)
        val day = 86_400_000L
        val events = buildList {
            // 后台敏感：三天里定位/通讯录/麦克风各打满 → 后台整段封顶 45
            for (i in 0 until 4) add(evt("com.noisy", "FINE_LOCATION", day1 + 10 * 3_600_000L + i * 60_000L, fg = false))
            for (d in 1..2) for (i in 0 until 5) {
                add(evt("com.noisy", "READ_CONTACTS", day1 + d * day + 10 * 3_600_000L + i * 60_000L, fg = false))
                add(evt("com.noisy", "CAMERA", day1 + d * day + 11 * 3_600_000L + i * 60_000L, fg = false))
            }
            // 深夜后台：两天各 3 次麦克风 → 每天封顶 10、合计封顶 20
            for (d in 0..1) for (i in 0 until 3) {
                add(evt("com.noisy", "RECORD_AUDIO", day1 + d * day + 3 * 3_600_000L + i * 60_000L, fg = false))
            }
            // 高频后台：定位 + 通讯录 + 相机各 4 次成组 → 12
            for (i in 0 until 4) add(evt("com.noisy", "RECORD_AUDIO", day1 + 2 * day + 12 * 3_600_000L + i * 60_000L, fg = false))
        }
        val daily = RiskEngine.DailyUsage(
            foregroundMs = 10 * 60_000L, totalDeviceMs = 100 * 60_000L, backgroundMs = 90 * 60_000L,
        )
        val r = RiskEngine.compute(
            events, daily, setOf("短信", "通话记录", "身体传感器", "管理所有文件"),
            isSystemApp = false, zone = zone,
        )
        assertEquals(91, r.score)
        assertTrue(r.score <= RiskRules.MAX_SCORE)
        assertEquals(RiskLevel.DANGEROUS, r.level)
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

    /** 高频：5 分钟内 4 次后台定位 → 后台按权限日封顶 20 + 高频按组 +4（不再按次数无限叠加）。 */
    @Test
    fun `high frequency run adds points beyond third`() {
        val events = listOf(
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 0), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 1), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 2), fg = false),
            evt("com.a", "FINE_LOCATION", ts(2024, 5, 6, 9, 3), fg = false),
        )
        val r = RiskEngine.compute(events, null, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(20 + 4, r.score)
        assertEquals(4, r.bill.first { it.name == "高频后台调用定位" }.points)
        assertEquals(1, r.abnormal.count { it.type == AbnormalType.HIGH_FREQUENCY })
    }

    /** 长期后台：只认真实后台时长；本应用前台 10 分钟 + 后台 90 分钟 → 占比 90% 且 ≥30 分钟 → +10。 */
    @Test
    fun `long background adds ten points`() {
        val daily = RiskEngine.DailyUsage(
            foregroundMs = 10 * 60_000L, totalDeviceMs = 100 * 60_000L,
            backgroundMs = 90 * 60_000L,
        )
        val r = RiskEngine.compute(emptyList(), daily, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(10, r.score)
        assertEquals(10, r.bill.first { it.name == "长期后台运行" }.points)
    }

    /** 没有真实后台时长（backgroundMs=null）时不再用整机活跃推算后台，长期后台不计分。 */
    @Test
    fun `long background requires real background duration`() {
        val daily = RiskEngine.DailyUsage(foregroundMs = 10 * 60_000L, totalDeviceMs = 100 * 60_000L)
        val r = RiskEngine.compute(emptyList(), daily, emptySet(), isSystemApp = false, zone = zone)
        assertEquals(0, r.score)
    }

    /** 后台占比不足 70% 不加分。 */
    @Test
    fun `low background ratio adds nothing`() {
        val daily = RiskEngine.DailyUsage(
            foregroundMs = 60 * 60_000L, totalDeviceMs = 100 * 60_000L,
            backgroundMs = 40 * 60_000L,
        )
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
