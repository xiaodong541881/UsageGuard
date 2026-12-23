package com.usageguard.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 第三批：dumpsys batterystats 文本解析——uid 累计 mAh / 整机 / fg-bg 时长 / Wakelock，缺段容错不抛错。 */
class BatteryStatsParserTest {

    @Test
    fun parsesPowerSection_withFgBgSplit() {
        val dump = """
            DUMP OF SERVICE batterystats:
            Estimated power use (mAh):
                Uid u0a10123: 56.2 ( 3.1 foreground, 53.1 background )
                Uid u0a10234: 12.0 ( 4.0 foreground, 8.0 background )
                Uid u0a10345: 0.6
                Total: 68.8 ( 7.1 foreground, 61.7 background )
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        assertEquals(3, r.uids.size)
        val wechat = r.uids.first { it.uid == 20123 }
        assertEquals(56L, wechat.totalMah)
        assertEquals(3L, wechat.fgMah)
        assertEquals(53L, wechat.bgMah)
        assertEquals(69L, r.totalMah)
        val small = r.uids.first { it.uid == 20345 }
        assertEquals(1L, small.totalMah)
        assertNull(small.fgMah)
    }

    @Test
    fun numericUid_convertsUserAppLabel() {
        // u{user}a{app} = user*100000 + 10000 + app；大小写不固定（Uid/UID/U0A436 都兼容）
        assertEquals(10436, BatteryStatsParser.numericUidOf("u0a436"))
        assertEquals(10436, BatteryStatsParser.numericUidOf("U0A436"))
        assertEquals(110123, BatteryStatsParser.numericUidOf("u1a123"))
        assertEquals(1000, BatteryStatsParser.numericUidOf("1000"))
        assertEquals(0, BatteryStatsParser.numericUidOf("0"))
        assertNull(BatteryStatsParser.numericUidOf("u0a"))
        assertNull(BatteryStatsParser.numericUidOf("abc"))
    }

    @Test
    fun parse_powerLine_u0a436_mapsToNumericUid() {
        val dump = """
            Estimated power use (mAh):
                Uid u0a436: 47.8
                UID U1A123: 12.3
                Uid 1000: 32.0
                Total: 92.1
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        assertEquals(3, r.uids.size)
        val doubao = r.uids.first { it.uid == 10436 }
        assertEquals(48L, doubao.totalMah)
        val upper = r.uids.first { it.uid == 110123 }
        assertEquals(12L, upper.totalMah)
        // 系统 UID 1000 解析为数字 1000（不进列表的过滤在仓库层 resolveAppPkg 完成）
        val sys = r.uids.first { it.uid == 1000 }
        assertEquals(32L, sys.totalMah)
        assertEquals(92L, r.totalMah)
    }

    @Test
    fun resolveAppPkg_filtersSystemUid_andFirstPackageOnly() {
        // 系统 UID（<10000）直接不进列表
        assertNull(BatteryStatsParser.resolveAppPkg(1000) { listOf("com.android.settings", "com.android.systemui") })
        assertNull(BatteryStatsParser.resolveAppPkg(0) { listOf("root") })
        // 用户 UID：共享 UID 只取第一个包，不展开成多个系统包
        assertEquals(
            "com.doubao",
            BatteryStatsParser.resolveAppPkg(10436) { listOf("com.doubao", "com.doubao.deprecated") },
        )
        // 查询失败 / 无包名 → null（不产出行）
        assertNull(BatteryStatsParser.resolveAppPkg(10436) { null })
        assertNull(BatteryStatsParser.resolveAppPkg(10436) { emptyList() })
        // 查询抛异常也不崩
        assertNull(BatteryStatsParser.resolveAppPkg(10436) { throw IllegalStateException("pm broken") })
    }

    @Test
    fun parse_uidBlockHeader_u1a123_mapsToNumericUid() {
        val dump = """
            Uid u1a123:
              Background: 45s
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        assertNotNull(r.uids.firstOrNull { it.uid == 110123 })
    }

    @Test
    fun parsesUidBlock_timesAndWakelocks() {
        val dump = """
            Per-PID Stats:
              PID 1234: ...
            Uid u0a10123:
              Foreground: 2h 30m
              Background: 1h 5m 30s
              Wakelock *alarm*: 5m 30s
              Wakelock com.example: 1h 2m 3s
            Uid u0a10234:
              Background: 45s
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        val wechat = r.uids.first { it.uid == 20123 }
        assertEquals(2L * 3600_000L + 30L * 60_000L, wechat.fgMs)
        assertEquals(1L * 3600_000L + 5L * 60_000L + 30L * 1000L, wechat.bgMs)
        assertEquals(2, wechat.wakeLockCount)
        assertEquals(5L * 60_000L + 30L * 1000L + 1L * 3600_000L + 2L * 60_000L + 3L * 1000L, wechat.wakeLockMs)
        val other = r.uids.first { it.uid == 20234 }
        assertEquals(45_000L, other.bgMs)
        assertNull(other.fgMs)
        assertNull(other.wakeLockCount)
    }

    @Test
    fun noPowerSection_returnsEmptyWithoutCrash() {
        val r = BatteryStatsParser.parse("Some other dump\nwith no power section\n")
        assertTrue(r.uids.isEmpty())
        assertNull(r.totalMah)
    }

    @Test
    fun garbageLines_tolerated() {
        val dump = """
            Estimated power use (mAh):
                Uid u0a10123: abc   (malformed)
                Total: xyz
            Uid u0a10123:
              Foreground: whatever
              Wakelock *x*: 3h 2m 1s
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        assertEquals(1, r.uids.size)
        assertNull(r.uids[0].totalMah)
        assertNull(r.totalMah)
        assertNull(r.uids[0].fgMs)
        assertEquals(1, r.uids[0].wakeLockCount)
        assertEquals(3L * 3600_000L + 2L * 60_000L + 1L * 1000L, r.uids[0].wakeLockMs)
    }

    // ---- 上次充满时间（Battery History 段）----

    private fun histEpoch(dateTime: String, millis: Long = 0): Long =
        LocalDateTime.parse(dateTime, DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss"))
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + millis

    @Test
    fun parseLastFullChargeTime_statusFull_parses() {
        val dump = """
            DUMP OF SERVICE batterystats:
            Battery History (100% to 15%, 5h) 2022-01-01-08-00-00
             RESET:TIME: 2022-01-01-08-00-00
             +1h30m (78) 78 status=discharging plug=none health=good temp=280
             +30m (50) 50 status=discharging plug=none health=good temp=280
             +15m (35) 35 status=discharging plug=none health=good temp=280
             +1m (100) 100 status=full plug=ac health=good temp=280
             +5m (100) 100 status=full plug=ac health=good temp=280
            Estimated power use (mAh):
                Uid u0a10123: 56.2
        """.trimIndent()
        // 累计：1h30m+30m+15m+1m+5m = 2h21m；最近一次充满 = 08:00:00 + 2h21m = 10:21:00（后出现覆盖先出现）
        assertEquals(histEpoch("2022-01-01-10-21-00"), BatteryStatsParser.parseLastFullChargeTime(dump))
    }

    @Test
    fun parseLastFullChargeTime_level100PluggedAc_parses() {
        val dump = """
            Battery History (100% to 20%, 3h) 2022-01-01-08-00-00
             RESET:TIME: 2022-01-01-08-00-00
             +2h (100) 100 status=discharging plug=ac health=good temp=280
             +1h (80) 80 status=discharging plug=none health=good temp=280
        """.trimIndent()
        // level 100 + plug=ac（状态串不是 status=full）也判充满：08:00:00 + 2h = 10:00:00
        assertEquals(histEpoch("2022-01-01-10-00-00"), BatteryStatsParser.parseLastFullChargeTime(dump))
    }

    @Test
    fun parseLastFullChargeTime_noFull_returnsNull() {
        val dump = """
            Battery History (100% to 20%, 3h) 2022-01-01-08-00-00
             RESET:TIME: 2022-01-01-08-00-00
             +1h (80) 80 status=discharging plug=none health=good temp=280
             +1h (60) 60 status=discharging plug=none health=good temp=280
        """.trimIndent()
        assertNull(BatteryStatsParser.parseLastFullChargeTime(dump))
    }

    @Test
    fun parseLastFullChargeTime_accumulatesIncrements() {
        val dump = """
            Battery History (100% to 10%, 5h) 2022-01-01-08-00-00
             RESET:TIME: 2022-01-01-08-00-00
             +1h23m45s (70) 70 status=discharging plug=none health=good temp=280
             +500ms (70) 70 status=discharging plug=none health=good temp=280
             +10m (100) 100 status=full plug=usb health=good temp=280
        """.trimIndent()
        // 累计：1h23m45s + 500ms + 10m = 1h33m45s500ms → 08:00:00 + 该值 = 09:33:45.500
        assertEquals(
            histEpoch("2022-01-01-09-33-45", 500),
            BatteryStatsParser.parseLastFullChargeTime(dump)
        )
    }

    @Test
    fun parseLastFullChargeTime_noResetBase_returnsNull() {
        // 只有 header 时间戳、没有 RESET:TIME: 基准 → 不产出
        val dump = """
            Battery History (100% to 20%, 3h) 2022-01-01-08-00-00
             +1h (100) 100 status=full plug=ac health=good temp=280
        """.trimIndent()
        assertNull(BatteryStatsParser.parseLastFullChargeTime(dump))
    }

    @Test
    fun parseLastFullChargeTime_datedHyperOsFormat_parsesLatestFull() {
        // Android 14+ / HyperOS：每行以 "MM-dd HH:mm:ss.SSS level ..." 开头，无 RESET:TIME 与 +增量前缀
        val dump = """
            Battery History [Format: 2] (101% used, 4144KB used of 4096KB, 260 strings using 11KB):
              12-22 22:00:00.000 TIME: 2026-12-22-22-00-00
              12-22 22:11:24.992 100 status=full charge=6081
              12-22 23:40:10.120 095 status=discharging plug=none health=good temp=300
              12-23 07:59:00.000 099 status=charging plug=ac health=good temp=300
              12-23 08:00:16.860 100 status=full volt=4453 charge=6096 +tmpwhitelist=1000:"x"
                  Details: cpu=210600u+277200s
              12-23 08:05:00.000 100
            Estimated power use (mAh):
                UID u0a398: 986
        """.trimIndent()
        val nowMs = histEpoch("2026-12-23-08-30-00")
        // 12-23 08:00:16 在 now 之前 → 归到 2026 年；后面的空状态行不覆盖
        assertEquals(
            histEpoch("2026-12-23-08-00-16"),
            BatteryStatsParser.parseLastFullChargeTime(dump, nowMs)
        )
    }

    // ---------- 双口径 raw 解析 ----------

    @Test
    fun parseEstimatedPower_parsesUserUids_skipsSystem() {
        val dump = """
            Estimated power use (mAh):
              Uid u0a436: 45.0
              UID u0a1000: 12.3
              Uid 1000: 5.0
              Uid u0a123: 7.5
              Total: 69.8

            Estimated power use (uAh):
              Uid u0a436: 45000
        """.trimIndent()
        val out = BatteryStatsParser.parseEstimatedPower(dump)
        assertEquals(3, out.size)
        assertEquals(45.0, out["10436"]!!, 0.001)
        assertEquals(12.3, out["11000"]!!, 0.001) // u0a1000 → user0 app1000 → 10000+1000=11000
        assertEquals(7.5, out["10123"]!!, 0.001)
        assertNull(out["1000"]) // 系统 UID 不进列表
    }

    @Test
    fun parseEstimatedPower_multipleUserUids() {
        val dump = """
            Estimated power use (mAh):
              Uid u10a123: 3.2
              Uid u10a456: 1.1
        """.trimIndent()
        val out = BatteryStatsParser.parseEstimatedPower(dump)
        assertEquals(3.2, out["1010123"]!!, 0.001)
        assertEquals(1.1, out["1010456"]!!, 0.001)
    }

    @Test
    fun parseEstimatedPower_malformedLines_skipped() {
        val dump = """
            Estimated power use (mAh):
              Uid u0a436: N/A
              Uid u0a777: 9.9
              Total: 9.9
        """.trimIndent()
        val out = BatteryStatsParser.parseEstimatedPower(dump)
        assertEquals(1, out.size)
        assertEquals(9.9, out["10777"]!!, 0.001)
    }

    @Test
    fun parseEstimatedPower_noSection_returnsEmpty() {
        assertEquals(emptyMap<String, Double>(), BatteryStatsParser.parseEstimatedPower("no power section here"))
    }

    @Test
    fun startClockTime_parsesLocalTime() {
        val dump = """
            Start clock time: 2025-12-22-10-15-30
            Estimated power use (mAh):
        """.trimIndent()
        val ms = BatteryStatsParser.startClockTime(dump)
        assertNotNull(ms)
        val zdt = java.time.Instant.ofEpochMilli(ms!!).atZone(java.time.ZoneId.systemDefault())
        assertEquals(2025, zdt.year)
        assertEquals(12, zdt.monthValue)
        assertEquals(22, zdt.dayOfMonth)
        assertEquals(10, zdt.hour)
        assertEquals(15, zdt.minute)
    }

    @Test
    fun startClockTime_missing_returnsNull() {
        assertNull(BatteryStatsParser.startClockTime("Estimated power use (mAh):\n  Uid u0a436: 1.0"))
    }

    @Test
    fun parse_hyperOsPowerLine_parsesInlineFgBgDurations() {
        // HyperOS / Android 17 真实格式：fg/bg 后括号里直接给出时长，UID 明细块不是标准 "Uid u..a..:" 头
        val dump = """
            Estimated power use (mAh):
              UID u0a436: 69.7 fg: 42.1 (28m 33s 36ms) bg: 6.52 (10m 11s 339ms) cached: 16.1 (50m 53s 686ms)
              UID u0a398: 986 fg: 10.0 (1m 5s) bg: 4.0 (17ms)

            Battery History [Format: 2]:
        """.trimIndent()
        val r = BatteryStatsParser.parse(dump)
        val usage = r.uids.first { it.uid == 10436 }
        assertEquals(70L, usage.totalMah)
        assertEquals(28L * 60_000L + 33_000L + 36L, usage.fgMs)
        assertEquals(10L * 60_000L + 11_000L + 339L, usage.bgMs)
        val vivo = r.uids.first { it.uid == 10398 }
        assertEquals(65_000L, vivo.fgMs)
        assertEquals(17L, vivo.bgMs) // 17ms 不能被误当成 17 分钟
    }
}
