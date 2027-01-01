package com.usageguard.data.source

import com.usageguard.domain.ForegroundSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * UsageStatsCollector.aggregate（事件流按自然日聚合）纯函数测试。
 * 覆盖：多天拆分、跨零点、重复/相邻 RESUME 截断、缺 PAUSE 尾部截断、今日截至 now、
 * 窗口前伸日丢弃、launches 按日计数、空事件、零长会话防护、时区跨日边界。
 */
class UsageStatsCollectorTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private fun ms(date: String, h: Int, m: Int): Long =
        LocalDate.parse(date).atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun fg(agg: Map<Pair<String, String>, LongArray>, pkg: String, date: String): Long =
        agg[pkg to date]?.get(0) ?: 0L

    private fun launches(agg: Map<Pair<String, String>, LongArray>, pkg: String, date: String): Int =
        agg[pkg to date]?.get(1)?.toInt() ?: 0

    @Test
    fun `single session splits across midnight into two days`() {
        // 05-08 23:50 打开 → 05-09 00:20 关闭：前 10 分钟归 05-08，后 20 分钟归 05-09
        val events = listOf(
            RawEvent(ms("2024-05-08", 23, 50), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-09", 0, 20), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-09", 10, 0), zone, 7)
        assertEquals(10 * 60_000L, fg(agg, "com.a", "2024-05-08"))
        assertEquals(20 * 60_000L, fg(agg, "com.a", "2024-05-09"))
    }

    @Test
    fun `session crossing midnight without pause truncates today at now`() {
        // 05-09 23:40 打开后无 PAUSE，now=05-10 00:30：05-09 得 20 分钟，05-10 只算到 00:30 得 30 分钟
        val events = listOf(RawEvent(ms("2024-05-09", 23, 40), "com.a", UsageStatsCollector.TYPE_RESUMED))
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 0, 30), zone, 7)
        assertEquals(20 * 60_000L, fg(agg, "com.a", "2024-05-09"))
        assertEquals(30 * 60_000L, fg(agg, "com.a", "2024-05-10"))
    }

    @Test
    fun `adjacent resumes without pause truncate the previous segment`() {
        // A 10:00 RESUME、10:05 再次 RESUME（无 PAUSE）、10:07 PAUSE：
        // A = 10:00-10:05(5) + 10:05-10:07(2) = 7 分钟，不重复累加
        val events = listOf(
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 5), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 7), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 11, 0), zone, 7)
        assertEquals(7 * 60_000L, fg(agg, "com.a", "2024-05-10"))
        assertEquals(2, launches(agg, "com.a", "2024-05-10"))
    }

    @Test
    fun `switch app truncates previous package without double counting`() {
        // A 10:00 RESUME → B 10:01 RESUME（A 段结束）→ A 10:02 RESUME（B 段结束）→ A 10:05 PAUSE
        val events = listOf(
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 1), "com.b", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 2), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 5), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 11, 0), zone, 7)
        assertEquals(4 * 60_000L, fg(agg, "com.a", "2024-05-10")) // 10:00-10:01 + 10:02-10:05
        assertEquals(1 * 60_000L, fg(agg, "com.b", "2024-05-10")) // 10:01-10:02
        assertEquals(2, launches(agg, "com.a", "2024-05-10"))
        assertEquals(1, launches(agg, "com.b", "2024-05-10"))
    }

    @Test
    fun `pause from non-top package does not cut current foreground session`() {
        // A 10:00 前台 → B 10:01 切到前台（A 段结束）→ A 10:02 迟到 PAUSED（应忽略）→ B 10:05 PAUSED
        val events = listOf(
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 1), "com.b", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 2), "com.a", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-10", 10, 5), "com.b", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 11, 0), zone, 7)
        assertEquals(1 * 60_000L, fg(agg, "com.a", "2024-05-10"))
        assertEquals(4 * 60_000L, fg(agg, "com.b", "2024-05-10"))
    }

    @Test
    fun `overlay packages do not erase long app session`() {
        // A 长时间前台中被系统弹层打断：A 10:00 → 弹层 10:01 → A 迟到 PAUSED 10:02 → 弹层 PAUSED 10:03 → A 回来 10:04-10:10
        val events = listOf(
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 1), "com.systemui", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 2), "com.a", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-10", 10, 3), "com.systemui", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-10", 10, 4), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 10), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 11, 0), zone, 7)
        assertEquals(1 * 60_000L + 6 * 60_000L, fg(agg, "com.a", "2024-05-10"))
        assertEquals(2 * 60_000L, fg(agg, "com.systemui", "2024-05-10"))
    }

    @Test
    fun `missing final pause truncates tail at now`() {
        val events = listOf(RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED))
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 10, 10), zone, 7)
        assertEquals(10 * 60_000L, fg(agg, "com.a", "2024-05-10"))
    }

    @Test
    fun `pause without prior resume is ignored`() {
        val events = listOf(
            RawEvent(ms("2024-05-10", 9, 0), "com.x", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-10", 9, 30), "com.y", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 10, 0), zone, 7)
        assertTrue(agg.isEmpty())
    }

    @Test
    fun `zero-length session is skipped`() {
        val events = listOf(
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 10, 0), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 11, 0), zone, 7)
        assertEquals(0L, fg(agg, "com.a", "2024-05-10"))
        assertEquals(1, launches(agg, "com.a", "2024-05-10"))
    }

    @Test
    fun `today is only counted until now`() {
        // 会话从昨晚 23:50 持续到 00:30，但 now=00:20 → 今天只算 00:00-00:20
        val events = listOf(
            RawEvent(ms("2024-05-09", 23, 50), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-10", 0, 30), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 0, 20), zone, 7)
        assertEquals(10 * 60_000L, fg(agg, "com.a", "2024-05-09"))
        assertEquals(20 * 60_000L, fg(agg, "com.a", "2024-05-10"))
    }

    @Test
    fun `pre-window day only carries cross-midnight session and is dropped`() {
        // days=7，now=05-10：合法日期 05-04..05-10。05-03 23:50→05-04 00:10 的会话：05-03 部分丢弃
        val events = listOf(
            RawEvent(ms("2024-05-03", 23, 50), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-04", 0, 10), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 10, 0), zone, 7)
        assertTrue(agg.keys.none { it.second == "2024-05-03" })
        assertEquals(10 * 60_000L, fg(agg, "com.a", "2024-05-04"))
        assertEquals(0, launches(agg, "com.a", "2024-05-03"))
        // 启动次数按 RESUME 事件发生日归属：本次 RESUME 在 05-03，随 05-03 行一并丢弃，05-04 只有时长
        assertEquals(0, launches(agg, "com.a", "2024-05-04"))
    }

    @Test
    fun `multiple packages and days merge without overlap`() {
        val events = listOf(
            RawEvent(ms("2024-05-08", 22, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-08", 22, 30), "com.a", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-08", 23, 50), "com.b", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-09", 0, 10), "com.b", UsageStatsCollector.TYPE_PAUSED),
            RawEvent(ms("2024-05-09", 8, 0), "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(ms("2024-05-09", 8, 5), "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-09", 10, 0), zone, 7)
        assertEquals(30 * 60_000L, fg(agg, "com.a", "2024-05-08"))
        assertEquals(10 * 60_000L, fg(agg, "com.b", "2024-05-08"))
        assertEquals(10 * 60_000L, fg(agg, "com.b", "2024-05-09")) // 23:50-00:10 跨零点：05-09 只占 10 分钟
        assertEquals(5 * 60_000L, fg(agg, "com.a", "2024-05-09"))
    }

    @Test
    fun `no events yields empty map`() {
        val agg = UsageStatsCollector.aggregate(emptyList(), ms("2024-05-10", 10, 0), zone, 7)
        assertTrue(agg.isEmpty())
    }

    @Test
    fun `dates are local to the zone`() {
        // UTC 2024-05-09T16:30Z = Asia/Shanghai 2024-05-10 00:30 → 归属 05-10
        val resumeUtc = LocalDate.parse("2024-05-09").atTime(16, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val pauseUtc = LocalDate.parse("2024-05-09").atTime(16, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val events = listOf(
            RawEvent(resumeUtc, "com.a", UsageStatsCollector.TYPE_RESUMED),
            RawEvent(pauseUtc, "com.a", UsageStatsCollector.TYPE_PAUSED),
        )
        val agg = UsageStatsCollector.aggregate(events, ms("2024-05-10", 2, 0), zone, 7)
        assertEquals(30 * 60_000L, fg(agg, "com.a", "2024-05-10"))
        assertEquals(0L, fg(agg, "com.a", "2024-05-09"))
    }

    @Test
    fun `daily foreground only includes sessions overlapping the natural day`() {
        val dayStart = ms("2024-12-27", 0, 0)
        val dayEnd = dayStart + 86_400_000L
        // 昨天 18:00-19:28 的会话属于前一天，不能进入今天
        val prev = ForegroundSession("com.yuqi", ms("2024-12-26", 18, 0), ms("2024-12-26", 19, 28))
        // 今天 10:00-10:30
        val today = ForegroundSession("com.a", ms("2024-12-27", 10, 0), ms("2024-12-27", 10, 30))
        val picked = dayForegroundFromSessions(listOf(prev, today), dayStart, dayEnd, ms("2024-12-27", 12, 0))
        assertEquals(30 * 60_000L, picked["com.a"])
        assertEquals(null, picked["com.yuqi"])
        assertEquals(1, picked.size)
    }

    @Test
    fun `session crossing midnight is clipped at day boundary`() {
        val dayStart = ms("2024-12-27", 0, 0)
        val dayEnd = dayStart + 86_400_000L
        // 12-26 23:50 → 12-27 00:10：今天只计 00:00-00:10 的 10 分钟
        val cross = ForegroundSession("com.a", ms("2024-12-26", 23, 50), ms("2024-12-27", 0, 10))
        val today = dayForegroundFromSessions(listOf(cross), dayStart, dayEnd, ms("2024-12-27", 12, 0))
        assertEquals(10 * 60_000L, today["com.a"])
        // 前一日窗口：只计 23:50-24:00 的 10 分钟
        val prevStart = dayStart - 86_400_000L
        val prev = dayForegroundFromSessions(listOf(cross), prevStart, dayStart, ms("2024-12-27", 12, 0))
        assertEquals(10 * 60_000L, prev["com.a"])
    }

    @Test
    fun `today foreground never exceeds elapsed time since midnight`() {
        val dayStart = ms("2024-12-27", 0, 0)
        val dayEnd = dayStart + 86_400_000L
        val now = ms("2024-12-27", 10, 0)
        val sessions = listOf(
            ForegroundSession("com.a", ms("2024-12-27", 1, 0), ms("2024-12-27", 5, 0)),
            ForegroundSession("com.b", ms("2024-12-27", 6, 0), ms("2024-12-27", 9, 0)),
            // 尾部未闭合/超过 now 的会话截到 now
            ForegroundSession("com.c", ms("2024-12-27", 9, 30), ms("2024-12-27", 11, 0)),
        )
        val picked = dayForegroundFromSessions(sessions, dayStart, dayEnd, now)
        assertEquals(4 * 3_600_000L, picked["com.a"])
        assertEquals(3 * 3_600_000L, picked["com.b"])
        assertEquals(30 * 60_000L, picked["com.c"])
        assertTrue("total=${picked.values.sum()}", picked.values.sum() <= now - dayStart)
    }

    @Test
    fun `whole-day total never exceeds elapsed time since midnight`() {
        // 同一包在同一天大量交错事件：总和不得超过 00:00~now 的流逝时间
        val t0 = ms("2024-05-10", 0, 0)
        val now = ms("2024-05-10", 12, 0)
        val events = ArrayList<RawEvent>()
        var t = t0 + 60_000L
        while (t < now - 60_000L) {
            events += RawEvent(t, "com.a", UsageStatsCollector.TYPE_RESUMED)
            events += RawEvent(t + 30_000L, "com.a", UsageStatsCollector.TYPE_PAUSED)
            t += 5 * 60_000L
        }
        val agg = UsageStatsCollector.aggregate(events, now, zone, 7)
        val total = fg(agg, "com.a", "2024-05-10")
        assertTrue("total=$total elapsed=${now - t0}", total <= now - t0)
    }
}
