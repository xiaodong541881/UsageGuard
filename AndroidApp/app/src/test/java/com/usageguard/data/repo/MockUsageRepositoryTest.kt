package com.usageguard.data.repo

import com.usageguard.domain.RiskLevel
import com.usageguard.util.Range
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockUsageRepositoryTest {

    private val repo = MockUsageRepository()

    @Test
    fun `home today matches mockup overview`() = runTest {
        val h = repo.home(Range.TODAY)
        assertEquals(8, h.appCount)
        assertEquals(1, h.riskAppCount) // 某陌生App 81 分
        assertEquals(81, h.maxRiskScore)
        assertEquals(370, h.totalUsageMs / 60_000) // 125+92+42+35+20+36+8+12 分钟
        assertEquals("某云相册", h.top5.last().label) // 时长前 5：微信/抖音/支付宝/哔哩/云相册
    }

    @Test
    fun `top5 sorted by usage desc`() = runTest {
        val h = repo.home(Range.TODAY)
        assertEquals(listOf("微信", "抖音", "支付宝", "哔哩哔哩", "某云相册"), h.top5.map { it.label })
    }

    @Test
    fun `home permission calls matches records total per range`() = runTest {
        // 第 3 批第 2 项：首页「权限调用」与记录页「共 N 条记录」同口径（权限+网络+异常全类型）、同时间范围枚举
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        for (range in listOf(Range.TODAY, Range.WEEK, Range.MONTH, Range.ALL)) {
            val fromMs = range.start(now, zone).toEpochMilli()
            val h = repo.home(range, now)
            val total = repo.eventLogCount(null, fromMs, now.toEpochMilli(), null)
            assertEquals("range=$range 首页权限调用应等于记录页总条数", total, h.permissionCalls)
        }
    }

    @Test
    fun `apps sort by risk puts 81 score first`() = runTest {
        val rows = repo.apps(Range.TODAY, AppSort.RISK, riskOnly = false, query = "")
        assertEquals("某陌生App", rows.first().label)
        assertEquals(RiskLevel.DANGEROUS, rows.first().level) // 81 ≥ 80 → 极危险
    }

    @Test
    fun `apps sort by usage puts wechat first`() = runTest {
        val rows = repo.apps(Range.TODAY, AppSort.USAGE, riskOnly = false, query = "")
        assertEquals("微信", rows.first().label)
    }

    @Test
    fun `riskOnly keeps only score 60 or above`() = runTest {
        val rows = repo.apps(Range.TODAY, AppSort.USAGE, riskOnly = true, query = "")
        assertEquals(1, rows.size)
        assertTrue(rows.all { it.score >= 60 })
    }

    @Test
    fun `query filters by label or pkg`() = runTest {
        val byLabel = repo.apps(Range.TODAY, AppSort.USAGE, riskOnly = false, query = "微信")
        assertEquals(1, byLabel.size)
        val byPkg = repo.apps(Range.TODAY, AppSort.USAGE, riskOnly = false, query = "com.tencent.mm")
        assertEquals(1, byPkg.size)
    }

    @Test
    fun `range factor scales usage`() = runTest {
        val today = repo.apps(Range.TODAY, AppSort.USAGE, riskOnly = false, query = "")
        val week = repo.apps(Range.WEEK, AppSort.USAGE, riskOnly = false, query = "")
        assertEquals(today.first().usageMs * 7, week.first().usageMs)
    }

    @Test
    fun `permission records sorted desc`() = runTest {
        val rows = repo.permissionRecords(Range.TODAY)
        assertEquals(6, rows.size)
        assertEquals(rows.sortedByDescending { it.timestamp }, rows)
    }

    @Test
    fun `detail of unknown app carries bill`() = runTest {
        val d = repo.detail("com.unknown.app", Range.TODAY)
        assertEquals(81, d!!.score)
        assertEquals(4, d.bill.size)
        assertEquals("后台调用定位", d.bill.first().name)
        assertEquals(8, d.sensitiveCalls) // breakdown: 定位(1+3)+麦克风(0+2)+通讯录(1+1)
    }

    @Test
    fun `detail of missing pkg is null`() = runTest {
        assertNull(repo.detail("com.missing", Range.TODAY))
    }

    @Test
    fun `refresh succeeds and syncInfo reports counts`() = runTest {
        assertTrue(repo.refresh() is SyncResult.Success)
        val info = repo.syncInfo()
        assertEquals(6L, info.eventCount)
        assertEquals(5L, info.abnormalCount)
    }

    @Test
    fun `attention heatmap returns top background apps today`() = runTest {
        val rows = repo.attentionHeatmap()
        assertEquals(3, rows.size)
        // 清理大师总后台调用最多 → 第一位
        assertEquals("com.junk.cleaner", rows[0].pkg)
        assertTrue(rows[0].counts.sum() > rows[1].counts.sum())
        assertEquals(24, rows[0].counts.size)
    }

    @Test
    fun `net records sorted desc and include system process`() = runTest {
        val rows = repo.netRecords(Range.TODAY)
        assertTrue(rows.isNotEmpty())
        assertEquals(rows.sortedByDescending { it.startTime }, rows)
        assertTrue(rows.any { it.pkg.startsWith("system:") }) // uid<10000 系统进程
        assertTrue(rows.all { it.remoteAddr.isNotBlank() && it.port > 0 })
    }

    // ---- v1.4.0 批次 1：Mock 演示数据 ----

    @Test
    fun `event log merges kinds desc and filters pkg`() = runTest {
        val all = repo.eventLog(null, 0, 100)
        assertEquals(6, all.size)
        assertEquals(all.sortedByDescending { it.ts }, all)
        val mm = repo.eventLog("com.tencent.mm", 0, 100)
        assertEquals(3, mm.size)
        assertTrue(mm.all { it.pkg == "com.tencent.mm" })
    }

    @Test
    fun `event log pagination does not overlap`() = runTest {
        val first = repo.eventLog(null, 0, 2)
        val second = repo.eventLog(null, 2, 2)
        assertEquals(2, first.size)
        assertEquals(2, second.size)
        assertTrue(first.none { it in second })
    }

    @Test
    fun `app profile known and unknown`() = runTest {
        val p = repo.appProfile("com.tencent.mm")!!
        assertEquals("微信", p.label)
        assertEquals(183_000_000L, p.apkBytes)
        assertEquals(33, p.targetSdk)
        assertEquals(4, p.requestedPermissions.size)
        assertNull(repo.appProfile("com.missing"))
    }

    @Test
    fun `backup app returns row and list sorted desc`() = runTest {
        val b = repo.backupApp("com.tencent.mm")!!
        assertEquals("微信", b.label)
        assertEquals(1, b.apkCount)
        assertTrue(b.totalBytes > 0)
        val list = repo.backups()
        assertEquals(list.sortedByDescending { it.backedUpAt }, list)
        assertTrue(list.isNotEmpty())
    }

    @Test
    fun `manage app restore and delete always succeed in mock`() = runTest {
        assertTrue(repo.manageApp("com.tencent.mm", "disable"))
        assertTrue(repo.manageApp("com.tencent.mm", "uninstall"))
        assertTrue(repo.restoreBackup("com.tencent.mm"))
        assertTrue(repo.deleteBackup("com.tencent.mm"))
    }

    // ---- v1.5.0：Mock 风险分趋势 ----

    @Test
    fun `risk trend returns 12 weekly points for wechat`() = runTest {
        val trend = repo.riskTrend("com.tencent.mm")
        assertEquals(12, trend.size)
        assertEquals(12, trend.distinctBy { it.label }.size) // 周标签不重复
        assertTrue(trend.any { it.score > 0 })
        assertTrue(trend.all { it.score in 0..100 })
        // 未知应用全 0
        assertTrue(repo.riskTrend("com.missing").all { it.score == 0 })
    }

    @Test
    fun `daily usage returns week and month bars`() = runTest {
        val week = repo.dailyUsage(Range.WEEK)
        assertEquals(7, week.size)
        assertTrue(week.all { it.ms > 0 && it.label.isNotBlank() })
        val month = repo.dailyUsage(Range.MONTH)
        assertEquals(30, month.size)
        assertTrue(month.all { it.ms > 0 })
        assertEquals(0, repo.dailyUsage(Range.TODAY).size)
    }

    // ---- 第二批：使用统计 Mock（屏幕/后台口径） ----

    @Test
    fun `usage apps between ranks by usage desc`() = runTest {
        val rows = repo.usageAppsBetween("2024-01-01", "2024-01-01")
        assertEquals(8, rows.size)
        assertEquals("微信", rows.first().label)
        assertEquals(125 * 60_000L, rows.first().usageMs)
        assertEquals("某陌生App", rows.last().label)
    }

    @Test
    fun `usage days between today matches overview total`() = runTest {
        val today = java.time.LocalDate.now().toString()
        val rows = repo.usageDaysBetween(today, today)
        assertEquals(1, rows.size)
        assertEquals(370 * 60_000L, rows[0].foregroundMs) // 125+92+42+35+20+36+8+12
    }

    @Test
    fun `usage by hour of delegates for today and sparse for past`() = runTest {
        val now = java.time.Instant.now()
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        assertEquals(repo.usageByHour(now), repo.usageByHourOf(today, now))
        val past = repo.usageByHourOf("2000-01-01", now)
        assertEquals(24, past.size)
        assertEquals(25, past[9])
        assertEquals(18, past[12])
        assertEquals(30, past[20])
        assertEquals(0, past[0])
    }

    @Test
    fun `app usage by hour spreads total over three slots`() = runTest {
        val now = java.time.Instant.now()
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        val hours = repo.appUsageByHourOf("com.tencent.mm", today, now)
        assertEquals(24, hours.size)
        assertEquals(125 / 4, hours[9])
        assertEquals(125 / 3, hours[14])
        assertTrue(hours[20] > 0)
        assertEquals(125, hours.sum())
        assertTrue(repo.appUsageByHourOf("com.missing", today, now).all { it == 0 })
    }

    @Test
    fun `bg call days and hours count only background`() = runTest {
        val today = java.time.LocalDate.now().toString()
        val days = repo.bgCallDaysBetween(today, today)
        assertEquals(1, days.size)
        assertEquals(12, days[0].count)
        val hours = repo.bgCallsByHourOf(today)
        assertEquals(24, hours.size)
        assertEquals(5, hours[9])
        assertEquals(36, hours.sum())
        assertTrue(repo.bgCallDaysBetween("2000-01-01", "2000-01-01").first().count >= 0)
    }

    @Test
    fun `bg apps between ranks by count desc`() = runTest {
        val rows = repo.bgAppsBetween("2024-01-01", "2024-01-01")
        assertEquals(5, rows.size)
        assertEquals("清理大师", rows.first().label)
        assertEquals(4, rows.first().bgCalls)
        assertEquals("微信", rows.last().label)
    }

    @Test
    fun `counter day today has values and past is zero`() = runTest {
        val today = java.time.LocalDate.now().toString()
        val day = repo.counterDay(today)
        assertEquals(6, day.screenOn)
        assertEquals(5, day.screenOff)
        assertEquals(8, day.unlock)
        assertTrue(day.firstScreenOnAt > 0L)
        assertTrue(day.firstUnlockAt > 0L)
        val empty = repo.counterDay("2000-01-01")
        assertEquals(0, empty.unlock)
        assertEquals(0L, empty.firstUnlockAt)
    }

    @Test
    fun `notification counts between aggregate mock rows`() = runTest {
        val rows = repo.notificationCountsBetween("2024-01-01", "2024-01-01")
        assertEquals(3, rows.size)
        assertEquals("微信", rows.first().label)
        assertEquals(3, rows.first().count)
    }

    @Test
    fun `usage limit round trip per pkg`() = runTest {
        assertEquals(UsageLimitConfig(), repo.usageLimit("com.tencent.mm"))
        val cfg = UsageLimitConfig(enabled = true, dailyMs = 3_600_000L, workdayMs = 1_800_000L, holidayMs = null)
        assertTrue(repo.setUsageLimit("com.tencent.mm", cfg))
        assertEquals(cfg, repo.usageLimit("com.tencent.mm"))
        assertEquals(UsageLimitConfig(), repo.usageLimit("com.other"))
    }

    @Test
    fun `bg calls by hour of app mock distributes known package`() = runTest {
        val cleaner = repo.bgCallsByHourOfApp("com.cleaner.master", "2024-01-01")
        assertEquals(24, cleaner.size)
        assertEquals(2, cleaner[9])
        assertEquals(1, cleaner[10])
        assertEquals(1, cleaner[20])
        assertEquals(4, cleaner.sum())
        // 未知包名 → 全 0
        assertTrue(repo.bgCallsByHourOfApp("com.tencent.mm", "2024-01-01").all { it == 0 })
    }

    @Test
    fun `app sensitive calls between mock returns known value`() = runTest {
        assertEquals(8, repo.appSensitiveCallsBetween("com.unknown.app", "2024-01-01", "2024-01-01"))
    }

    // ---- 第 4 批（4A）：应用列表/详情 Mock ----

    @Test
    fun `apps sort by name orders by label`() = runTest {
        val rows = repo.apps(Range.TODAY, AppSort.NAME, riskOnly = false, query = "")
        assertEquals(rows.sortedBy { it.label }, rows)
    }

    @Test
    fun `disabled flag marks notes app`() = runTest {
        val rows = repo.apps(Range.TODAY, AppSort.NAME, riskOnly = false, query = "")
        assertEquals("备忘录", rows.first { it.isDisabled }.label)
        assertTrue(rows.count { it.isDisabled } == 1)
    }

    @Test
    fun `manage app disable then enable flips profile and app list`() = runTest {
        val r = repo
        assertFalse(r.appProfile("com.tencent.mm")!!.disabled)
        assertTrue(r.manageApp("com.tencent.mm", "disable"))
        assertTrue(r.appProfile("com.tencent.mm")!!.disabled)
        assertTrue(r.allApps(Range.TODAY).first { it.pkg == "com.tencent.mm" }.isDisabled)
        assertTrue(r.manageApp("com.tencent.mm", "enable"))
        assertFalse(r.appProfile("com.tencent.mm")!!.disabled)
        assertFalse(r.allApps(Range.TODAY).first { it.pkg == "com.tencent.mm" }.isDisabled)
    }

    @Test
    fun `event pkgs lists distinct packages with events plus uninstalled demo`() = runTest {
        val pkgs = repo.eventPkgs(0L, Long.MAX_VALUE)
        assertTrue("com.tencent.mm" in pkgs)
        assertTrue("com.someone.cloudalbum" in pkgs)
        assertTrue("com.removed.app" in pkgs) // 已卸载（仅事件有记录）演示
    }

    @Test
    fun `event pkgs respects foreground filter`() = runTest {
        val bg = repo.eventPkgs(0L, Long.MAX_VALUE, foreground = false)
        assertTrue("com.eg.android.AlipayGphone" in bg)
        assertTrue("com.tencent.mm" !in bg) // 微信事件全为前台
    }

    @Test
    fun `permission event rows filter by pkg and fg desc`() = runTest {
        val mm = repo.permissionEventRows("com.tencent.mm", 0L, Long.MAX_VALUE, null)
        assertEquals(5, mm.size) // RECORD_AUDIO×3 + READ_CONTACTS×2
        assertTrue(mm.all { it.pkg == "com.tencent.mm" && it.type == "permission" })
        assertEquals(mm.sortedByDescending { it.ts }, mm)
        val mmFg = repo.permissionEventRows("com.tencent.mm", 0L, Long.MAX_VALUE, true)
        assertEquals(5, mmFg.size) // 微信权限事件全为前台
        val bg = repo.permissionEventRows(null, 0L, Long.MAX_VALUE, false)
        assertEquals(1, bg.size) // 支付宝 RECORD_AUDIO 后台
        assertEquals("com.eg.android.AlipayGphone", bg.first().pkg)
    }

    // ---- 第二阶段（五）：电池健康 Mock ----

    @Test
    fun `battery health returns real node shaped values`() = runTest {
        val h = repo.batteryHealth()
        assertEquals(42L, h?.cycleCount)
        assertEquals(4120L, h?.chargeFullMah)
        assertEquals(4500L, h?.chargeFullDesignMah)
        assertEquals("Good", h?.healthText)
        assertEquals(91, h?.healthPercent) // 4120 * 100 / 4500
        assertEquals(31.5, h?.tempC)
        assertEquals(4.12, h?.voltageV)
    }

    // ---- 首页「应用活动」直连取数 Mock ----

    @Test
    fun `app power usage returns pkg rows in desc order`() = runTest {
        val rows = repo.appPowerUsage()
        assertEquals(listOf("com.tencent.mm", "com.ss.android.ugc.aweme", "com.unknown.app", "com.eg.android.AlipayGphone"), rows.map { it.pkg })
        assertEquals(listOf(420L, 310L, null, 150L), rows.map { it.totalMah })
        assertEquals("微信", rows[0].label)
        assertEquals(26, rows[0].sysTotalPercent)
    }
}
