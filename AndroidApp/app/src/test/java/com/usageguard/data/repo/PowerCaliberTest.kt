package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerCaliberTest {

    private fun m(vararg pairs: Pair<String, Double>): Map<String, Double> = mapOf(*pairs)

    @Test
    fun mergeMap_addsSameUidValues() {
        val a = m("10436" to 20.0, "1000" to 5.0)
        val b = m("10436" to 3.5, "10437" to 8.0)
        val out = mergeMap(a, b)
        assertEquals(23.5, out["10436"]!!, 0.001)
        assertEquals(5.0, out["1000"]!!, 0.001)
        assertEquals(8.0, out["10437"]!!, 0.001)
        assertEquals(3, out.size)
    }

    @Test
    fun toFullMap_addsBaseAndRaw() {
        val base = m("10436" to 45.0)
        val raw = m("10436" to 10.0, "10437" to 2.0)
        val out = toFullMap(base, raw)
        assertEquals(55.0, out["10436"]!!, 0.001)
        assertEquals(2.0, out["10437"]!!, 0.001)
    }

    @Test
    fun onPlug_capturesPendingAndLastSeen_keepsBase() {
        val st = PowerState(base = m("10436" to 45.0), pending = null, armed = false)
        val raw = m("10436" to 5.0)
        val out = onPlug(st, raw)
        assertEquals(m("10436" to 5.0), out.pending)
        assertEquals(m("10436" to 5.0), out.lastSeen)
        assertEquals(m("10436" to 45.0), out.base)
        assertFalse(out.armed)
    }

    @Test
    fun onUnplug_normal_mergesPendingIntoBase() {
        val st = PowerState(base = m("10436" to 45.0), pending = m("10436" to 20.0), lastSeen = m("10436" to 20.0))
        val out = onUnplug(st, raw = m("10436" to 0.5), level = 80)
        assertEquals(m("10436" to 65.0), out.base)
        assertNull(out.pending)
        assertEquals(m("10436" to 0.5), out.lastSeen) // rawAfterReset 兜底快照
        assertFalse(out.armed)
    }

    @Test
    fun onUnplug_fullLevel_clearsBaseAndPending() {
        val st = PowerState(base = m("10436" to 45.0), pending = m("10436" to 20.0), lastSeen = m("10436" to 20.0), armed = true)
        val out = onUnplug(st, raw = m("10436" to 0.2), level = 100)
        assertEquals(emptyMap<String, Double>(), out.base)
        assertNull(out.pending)
        assertFalse(out.armed)
    }

    @Test
    fun onUnplug_noPending_noLastSeen_keepsBase() {
        val st = PowerState(base = m("10436" to 45.0), pending = null, lastSeen = null)
        val out = onUnplug(st, raw = m("10436" to 0.1), level = 80)
        assertEquals(m("10436" to 45.0), out.base)
        assertNull(out.pending)
    }

    @Test
    fun onFull_clearsBaseAndPending_setsArmed() {
        val st = PowerState(base = m("10436" to 65.0), pending = m("10436" to 3.0), lastSeen = m("10436" to 3.0), armed = false)
        val out = onFull(st)
        assertEquals(emptyMap<String, Double>(), out.base)
        assertNull(out.pending)
        assertTrue(out.armed)
        assertEquals(m("10436" to 3.0), out.lastSeen)
    }

    @Test
    fun reconcileOnRead_plugged_doesNothing() {
        val st = PowerState(base = m("10436" to 65.0), pending = m("10436" to 3.0), armed = true)
        assertEquals(st, reconcileOnRead(st, pluggedNow = true, level = 100))
    }

    @Test
    fun reconcileOnRead_unplugged_armedCleared_pendingMerged() {
        val st = PowerState(base = m("10436" to 65.0), pending = m("10436" to 3.0), lastSeen = m("10436" to 3.0), armed = true)
        val out = reconcileOnRead(st, pluggedNow = false, level = 80)
        assertFalse(out.armed)
        assertNull(out.pending)
        assertEquals(m("10436" to 68.0), out.base)
    }

    @Test
    fun reconcileOnRead_unplugged_fullLevel_clearsBase() {
        val st = PowerState(base = m("10436" to 65.0), pending = m("10436" to 3.0), lastSeen = m("10436" to 3.0), armed = true)
        val out = reconcileOnRead(st, pluggedNow = false, level = 100)
        assertEquals(emptyMap<String, Double>(), out.base)
        assertNull(out.pending)
        assertFalse(out.armed)
    }

    @Test
    fun reconcileOnRead_unplugged_noPending_onlyClearsArmed() {
        val st = PowerState(base = m("10436" to 65.0), pending = null, lastSeen = m("10436" to 3.0), armed = true)
        val out = reconcileOnRead(st, pluggedNow = false, level = 80)
        assertFalse(out.armed)
        assertEquals(m("10436" to 65.0), out.base)
        assertNull(out.pending)
    }

    // ---- 口径 → 显示 Map（displayMapFor） ----

    @Test
    fun displayMapFor_unplug_returnsRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        assertEquals(raw, displayMapFor("unplug", raw, base))
    }

    @Test
    fun displayMapFor_full_returnsBasePlusRaw() {
        val raw = m("10436" to 10.0, "10437" to 2.0)
        val base = m("10436" to 45.0)
        val out = displayMapFor("full", raw, base)
        assertEquals(55.0, out["10436"]!!, 0.001)
        assertEquals(2.0, out["10437"]!!, 0.001)
    }

    @Test
    fun displayMapFor_full_armedAndPlugged_returnsEmpty() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        assertEquals(emptyMap<String, Double>(), displayMapFor("full", raw, base, armed = true, plugged = true))
    }

    @Test
    fun displayMapFor_full_armedButUnplugged_returnsBasePlusRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        val out = displayMapFor("full", raw, base, armed = true, plugged = false)
        assertEquals(55.0, out["10436"]!!, 0.001)
    }

    // ---- 首页应用活动展示口径（resolveAppActivityDisplay） ----

    @Test
    fun resolveAppActivityDisplay_unplug_usesRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        val out = resolveAppActivityDisplay("unplug", raw, base)
        assertEquals("unplug", out.caliber)
        assertEquals(raw, out.map)
        assertFalse(out.fallbackFromFull)
    }

    @Test
    fun resolveAppActivityDisplay_fullNormal_usesBasePlusRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        val out = resolveAppActivityDisplay("full", raw, base)
        assertEquals("full", out.caliber)
        assertEquals(55.0, out.map["10436"]!!, 0.001)
        assertFalse(out.fallbackFromFull)
    }

    @Test
    fun resolveAppActivityDisplay_fullArmedAndPlugged_fallsBackToUnplugRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        val out = resolveAppActivityDisplay("full", raw, base, armed = true, plugged = true)
        assertEquals("unplug", out.caliber)
        assertEquals(raw, out.map)
        assertTrue(out.fallbackFromFull)
    }

    @Test
    fun resolveAppActivityDisplay_fullArmedButUnplugged_usesBasePlusRaw() {
        val raw = m("10436" to 10.0)
        val base = m("10436" to 45.0)
        val out = resolveAppActivityDisplay("full", raw, base, armed = true, plugged = false)
        assertEquals("full", out.caliber)
        assertEquals(55.0, out.map["10436"]!!, 0.001)
        assertFalse(out.fallbackFromFull)
    }

    // ---- displayMap → 应用行（buildPowerRows） ----

    private val uidPkgs = mapOf(
        10436 to listOf("com.tencent.mm"),
        10437 to listOf("com.ss.android.ugc.aweme"),
        10150 to listOf("com.eg.android.AlipayGphone"),
        1000 to listOf("system:1000"),
    )
    private val labels = mapOf(
        "com.tencent.mm" to "微信",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.eg.android.AlipayGphone" to "支付宝",
        "system:1000" to "系统进程",
    )

    @Test
    fun buildPowerRows_sortsDescAndRecalculatesPercentByCaliberTotal() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0, "10437" to 310.0, "10150" to 150.0),
            uidPkgs = uidPkgs,
            labels = labels,
        )
        assertEquals(listOf("微信", "抖音", "支付宝"), rows.map { it.label })
        assertEquals(420L, rows[0].totalMah)
        assertEquals(48, rows[0].totalPercent) // 420/880
        assertEquals(17, rows[2].totalPercent) // 150/880
    }

    @Test
    fun buildPowerRows_unknownAndSystemUidSkipped() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0, "99999" to 999.0, "1000" to 50.0),
            uidPkgs = uidPkgs,
            labels = labels,
        )
        // 99999 无对应包跳过；1000 为系统 UID（<10000）不进列表
        assertEquals(listOf("微信"), rows.map { it.label })
    }

    @Test
    fun buildPowerRows_sharedUidCollapsesToOneOwnershipRow() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = mapOf(10436 to listOf("com.a", "com.b")),
            labels = mapOf("com.a" to "A", "com.b" to "B"),
        )
        assertEquals(1, rows.size)
        assertEquals("com.a", rows[0].pkg)
        assertEquals("A / B", rows[0].label)
        assertEquals(420L, rows[0].totalMah)
    }

    @Test
    fun buildPowerRows_usesSystemTotalForWholeDevicePercent() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0, "10437" to 80.0),
            uidPkgs = uidPkgs,
            labels = labels,
            systemTotalMah = 1000L,
        )
        assertEquals(42, rows[0].totalPercent) // 420 / 1000（不是 / 500）
        assertEquals(true, rows[0].percentWholeDevice)
    }

    @Test
    fun buildPowerRows_marksSinceStatedOnlyWhenSystemTotalMissing() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = uidPkgs,
            labels = labels,
        )
        assertEquals(100, rows[0].totalPercent)
        assertFalse(rows[0].percentWholeDevice)
    }

    @Test
    fun buildPowerRows_fallbackPercentExcludesSkippedSystemUid() {
        val rows = buildPowerRows(
            display = m("1000" to 500.0, "10436" to 420.0),
            uidPkgs = uidPkgs + (1000 to listOf("android")),
            labels = labels,
        )
        assertEquals(1, rows.size)
        assertEquals(100, rows[0].totalPercent) // 回退分母只算展示出来的应用，不把系统 UID 算进去
    }

    @Test
    fun buildPowerRows_keepsUnmeasuredAppsWithRealUsageWithoutFakingZero() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = uidPkgs,
            labels = labels + ("com.used.only" to "仅使用未计量"),
            foreground = mapOf("com.used.only" to 90L * 60_000L),
            extraPkgs = setOf("com.used.only"),
        )
        assertEquals(listOf("微信", "仅使用未计量"), rows.map { it.label })
        val used = rows.first { it.pkg == "com.used.only" }
        assertNull(used.totalMah)
        assertNull(used.totalPercent)
        assertEquals(90L * 60_000L, used.fgMs)
    }

    @Test
    fun buildPowerRows_skipsExtraPkgAlreadyCoveredBySharedUidRow() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = uidPkgs,
            labels = labels,
            foreground = mapOf("com.tencent.mm" to 60_000L),
            extraPkgs = setOf("com.tencent.mm"),
            pkgToUid = mapOf("com.tencent.mm" to 10436),
        )
        assertEquals(1, rows.size)
        assertEquals("微信", rows[0].label)
    }

    // ---- 屏幕活跃：口径窗口起点 + 会话裁剪累加 ----

    @Test
    fun caliberWindowStart_fullUsesLastFullCharge() {
        assertEquals(1000L, caliberWindowStart("full", 1000L, 5000L))
        assertEquals(1000L, caliberWindowStart("full", 1000L, null))
    }

    @Test
    fun caliberWindowStart_unplugUsesLastUnplug() {
        assertEquals(5000L, caliberWindowStart("unplug", 1000L, 5000L))
        assertEquals(5000L, caliberWindowStart("unplug", null, 5000L))
    }

    @Test
    fun caliberWindowStart_unknownStartReturnsNull() {
        assertNull(caliberWindowStart("full", null, 5000L))
        assertNull(caliberWindowStart("unplug", 1000L, null))
    }

    @Test
    fun accumulateForeground_insideWindowAddsFullSession() {
        val out = mutableMapOf<String, Long>()
        accumulateForeground(out, "com.a", resumeMs = 2000, pauseMs = 5000, fromMs = 0, toMs = 10_000)
        assertEquals(3000L, out["com.a"])
    }

    @Test
    fun accumulateForeground_crossingWindowEdgesClips() {
        val out = mutableMapOf<String, Long>()
        // 会话起点在窗口前：从窗口起点开始算
        accumulateForeground(out, "com.a", resumeMs = 500, pauseMs = 3000, fromMs = 1000, toMs = 10_000)
        // 会话终点超出窗口：裁到窗口终点
        accumulateForeground(out, "com.a", resumeMs = 8000, pauseMs = 20_000, fromMs = 1000, toMs = 10_000)
        // 完全在窗口外（终点 < 起点）：不计
        accumulateForeground(out, "com.b", resumeMs = 20_000, pauseMs = 30_000, fromMs = 1000, toMs = 10_000)
        assertEquals(2000L + 2000L, out["com.a"])
        assertNull(out["com.b"])
    }

    @Test
    fun accumulateForeground_zeroWindowNoOp() {
        val out = mutableMapOf<String, Long>()
        accumulateForeground(out, "com.a", resumeMs = 1000, pauseMs = 1000, fromMs = 0, toMs = 10_000)
        assertNull(out["com.a"])
    }

    @Test
    fun accumulateForeground_multipleSessionsAccumulatePerPkg() {
        val out = mutableMapOf<String, Long>()
        accumulateForeground(out, "com.a", resumeMs = 1000, pauseMs = 2000, fromMs = 0, toMs = 10_000)
        accumulateForeground(out, "com.a", resumeMs = 3000, pauseMs = 4000, fromMs = 0, toMs = 10_000)
        accumulateForeground(out, "com.b", resumeMs = 5000, pauseMs = 6000, fromMs = 0, toMs = 10_000)
        assertEquals(2000L, out["com.a"])
        assertEquals(1000L, out["com.b"])
    }

    @Test
    fun buildPowerRows_fillsFgMsFromForegroundMap() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = mapOf(10436 to listOf("com.a")),
            labels = mapOf("com.a" to "A"),
            foreground = mapOf("com.a" to 7_200_000L),
        )
        assertEquals(7_200_000L, rows[0].fgMs)
    }

    @Test
    fun buildPowerRows_missingFgDataLeavesNull() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = mapOf(10436 to listOf("com.a")),
            labels = mapOf("com.a" to "A"),
            foreground = emptyMap(),
        )
        assertNull(rows[0].fgMs)
    }

    @Test
    fun buildPowerRows_fillsBgAndWakeLockFromStatsByUid() {
        val rows = buildPowerRows(
            display = m("10436" to 420.0),
            uidPkgs = mapOf(10436 to listOf("com.a")),
            labels = mapOf("com.a" to "A"),
            foreground = emptyMap(),
            statsByUid = mapOf(
                10436 to com.usageguard.domain.UidBatteryStats(
                    uid = 10436,
                    totalMah = 420L,
                    bgMs = 3_600_000L,
                    wakeLockCount = 4,
                    wakeLockMs = 120_000L,
                )
            ),
        )
        assertEquals(3_600_000L, rows[0].bgMs)
        assertEquals(4, rows[0].wakeLockCount)
        assertEquals(120_000L, rows[0].wakeLockMs)
    }
}
