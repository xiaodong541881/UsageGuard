package com.usageguard.domain

import com.usageguard.data.repo.EventLogRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** 2C：事件合并 / 时间文本格式化单测（纯函数，固定时区 Asia/Shanghai）。 */
class EventMergeTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    // 2026-12-20 18:00 +08 = 2026-12-20T10:00:00Z
    private val now = Instant.parse("2026-12-20T10:00:00Z")

    private fun at(dt: String): Long =
        LocalDateTime.parse(dt).atZone(zone).toInstant().toEpochMilli()

    private fun row(type: String, ts: Long, pkg: String = "com.tencent.mm", label: String = "微信",
                   op: String? = null, detail: String = "x", fg: Boolean = true) =
        EventLogRow(type, ts, pkg, label, op, detail, fg)

    @Test
    fun `same op within gap merges with count and bounds`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("permission", t0 - 5_000L, op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("permission", t0 - 30_000L, op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("permission", t0 - 90_000L, op = "RECORD_AUDIO", detail = "麦克风访问"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(1, g.size)
        assertEquals(3, g[0].count)
        assertEquals(t0 - 90_000L, g[0].firstTs)
        assertEquals(t0 - 5_000L, g[0].lastTs)
    }

    @Test
    fun `gap over threshold splits group`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("permission", t0, op = "RECORD_AUDIO"),
            row("permission", t0 - 120_000L, op = "RECORD_AUDIO"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
    }

    @Test
    fun `cross hour never merges even within gap`() {
        val rows = listOf(
            row("permission", at("2026-12-20T10:00:10"), op = "RECORD_AUDIO"),
            row("permission", at("2026-12-20T09:59:50"), op = "RECORD_AUDIO"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
        // 倒序输出
        assertTrue(g[0].firstTs > g[1].firstTs)
    }

    @Test
    fun `cross midnight never merges`() {
        val rows = listOf(
            row("permission", at("2026-12-21T00:00:10"), op = "RECORD_AUDIO"),
            row("permission", at("2026-12-20T23:59:50"), op = "RECORD_AUDIO"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
    }

    @Test
    fun `network merges by detail and separates on different addr`() {
        val t0 = at("2026-12-20T10:15:00")
        val same = listOf(
            row("network", t0, pkg = "com.qq", label = "QQ", op = "tcp", detail = "1.2.3.4:443"),
            row("network", t0 - 10_000L, pkg = "com.qq", label = "QQ", op = "tcp", detail = "1.2.3.4:443"),
            row("network", t0 - 20_000L, pkg = "com.qq", label = "QQ", op = "tcp", detail = "5.6.7.8:443"),
        )
        val g = mergeEventGroups(same, zone, now)
        assertEquals(2, g.size)
        assertEquals(2, g[0].count)
        assertEquals(1, g[1].count)
    }

    @Test
    fun `different op same pkg does not merge`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("permission", t0, op = "RECORD_AUDIO"),
            row("permission", t0 - 10_000L, op = "READ_SMS"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
    }

    @Test
    fun `foreground takes last row value`() {
        val t0 = at("2026-12-20T10:15:00")
        val rows = listOf(
            row("permission", t0, op = "RECORD_AUDIO", fg = true),
            row("permission", t0 - 10_000L, op = "RECORD_AUDIO", fg = false),
            row("permission", t0 - 20_000L, op = "RECORD_AUDIO", fg = true),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(1, g.size)
        assertTrue(g[0].foreground)
    }

    @Test
    fun `output sorted desc by firstTs`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("abnormal", t0 - 3_600_000L, pkg = "com.a", label = "A", detail = "后台调用 · 深夜"),
            row("permission", t0, op = "RECORD_AUDIO"),
            row("permission", t0 - 7_200_000L, op = "READ_SMS"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(3, g.size)
        assertEquals("permission", g[0].type)
        assertEquals("abnormal", g[1].type)
        assertEquals("permission", g[2].type)
    }

    @Test
    fun `same ms different ops produce distinct groups`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("permission", t0, op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("permission", t0, op = "READ_CONTACTS", detail = "通讯录访问"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
        // 同毫秒不同 op：各组 firstTs 相同，但 key 必须能区分（列表 key 含 op，防真机重复 key 崩溃）
        assertEquals(t0, g[0].firstTs)
        assertEquals(t0, g[1].firstTs)
        assertTrue(g.any { it.op == "RECORD_AUDIO" })
        assertTrue(g.any { it.op == "READ_CONTACTS" })
    }

    @Test
    fun `same ms same op interleaved rows merge into one group`() {
        // 复现真机崩溃数据（2026-12-21）：同一毫秒、同 op 的突发事件被其它事件行交错（不相邻），
        // 旧「相邻才合并」算法会拆成多个 firstTs 相同的组 → 事件列表 LazyColumn 重复 key 闪退
        // （Key "g-network-com.deepseek.chat-tcp-…" already used）。
        // 新算法：同键行与「该键最近一组」间隔 ≤ gapMs 即并入（不要求相邻），同毫秒必然命中。
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("network", t0, pkg = "com.deepseek.chat", detail = "TCP · 1.2.3.4:443"),
            row("permission", t0, pkg = "com.deepseek.chat", op = "READ_PHONE_STATE"),
            row("network", t0, pkg = "com.deepseek.chat", detail = "TCP · 1.2.3.4:443"),
            row("network", t0, pkg = "com.deepseek.chat", detail = "TCP · 1.2.3.4:443"),
        )
        val g = mergeEventGroups(rows, zone, now)
        val nets = g.filter { it.type == "network" }
        // 3 条同毫秒同连接必须并成一组，绝不能出现两个 firstTs 相同的组
        assertEquals(1, nets.size)
        assertEquals(3, nets[0].count)
        assertEquals(t0, nets[0].firstTs)
        assertEquals(t0, nets[0].lastTs)
    }

    @Test
    fun `same key beyond gap stays separate groups`() {
        val t0 = at("2026-12-20T10:00:00")
        val rows = listOf(
            row("permission", t0, op = "RECORD_AUDIO"),
            row("permission", t0 + 30_000L, op = "RECORD_AUDIO"),
            row("permission", t0 + 180_000L, op = "RECORD_AUDIO"),
        )
        val g = mergeEventGroups(rows, zone, now)
        // 0s 与 30s 相邻合并（一组），180s 距组末 150s > gap → 另起一组
        // 输出按 firstTs 倒序：新组（t0+180s）在前，合并组在后
        assertEquals(2, g.size)
        assertEquals(1, g.first().count)
        assertEquals(2, g.last().count)
    }

    @Test
    fun `same ms same op different addr distinct groups with unique list keys`() {
        // 第二层崩溃复现（2026-12-21 13:38）：同毫秒、同协议（op="tcp"）、不同地址（detail 不同）的
        // 两条连接 → merge 按 detail 分成两个组（firstTs 相同、op 相同）——旧列表 key 只含
        // (type,pkg,op,firstTs) 会撞 key 闪退；key 必须含 eventKeyOf(type,op,detail)。
        // 此处断言「列表 key 基元」唯一性，直接守护真机 LazyColumn 重复 key 崩溃。
        val t0 = at("2026-12-20T10:15:00")
        val rows = listOf(
            row("network", t0, pkg = "com.deepseek.chat", label = "DeepSeek", op = "tcp", detail = "1.2.3.4:443"),
            row("network", t0, pkg = "com.deepseek.chat", label = "DeepSeek", op = "tcp", detail = "5.6.7.8:443"),
        )
        val g = mergeEventGroups(rows, zone, now)
        assertEquals(2, g.size)
        val keys = g.map { "${it.type}-${it.pkg}-${eventKeyOf(it.type, it.op, it.detail)}-${it.firstTs}" }
        assertEquals(2, keys.distinct().size)
    }

    @Test
    fun `fmtEventTime today yesterday same year cross year`() {
        assertEquals("今天 18:00:00", fmtEventTime(at("2026-12-20T18:00:00"), now, zone))
        assertEquals("昨天 10:05:09", fmtEventTime(at("2026-12-19T10:05:09"), now, zone))
        assertEquals("12-10 08:00:00", fmtEventTime(at("2026-12-10T08:00:00"), now, zone))
        assertEquals("2025-12-31 23:59:59", fmtEventTime(at("2025-12-31T23:59:59"), now, zone))
    }

    @Test
    fun `groupTimeText single and merged`() {
        val t0 = at("2026-12-20T18:00:00")
        val single = EventGroupRow("permission", "com.a", "A", "READ_SMS", "x", true, t0, t0, 1)
        assertEquals("今天 18:00:00", groupTimeText(single, now, zone))
        val merged = EventGroupRow("permission", "com.a", "A", "READ_SMS", "x", true, t0 - 20_000L, t0, 20)
        assertEquals("今天 17:59:40–18:00:00 · ×20", groupTimeText(merged, now, zone))
        val older = EventGroupRow("permission", "com.a", "A", "READ_SMS", "x", true, at("2026-12-19T09:59:41"), at("2026-12-19T09:59:44"), 20)
        assertEquals("昨天 09:59:41–09:59:44 · ×20", groupTimeText(older, now, zone))
    }

    @Test
    fun `hourBucketLabel today yesterday older`() {
        assertEquals("今天 14:00", hourBucketLabel(at("2026-12-20T14:23:00"), now, zone))
        assertEquals("昨天 10:00", hourBucketLabel(at("2026-12-19T10:05:00"), now, zone))
        assertEquals("12-10 08:00", hourBucketLabel(at("2026-12-10T08:59:00"), now, zone))
    }

    // ============ 第 2 批第 3.4 项：首页同应用同秒同类合并（mergeHomeRecent） ============

    @Test
    fun `home same app same second different tcp addrs merge with count and TCP xN subtitle`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443"),
            row("network", t0 + 1L, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "2.2.2.2:443"),
            row("network", t0 + 2L, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "3.3.3.3:443"),
            row("network", t0 + 3L, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "4.4.4.4:443"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertEquals(4, hs[0].group.count)
        assertEquals("TCP ×4", hs[0].group.detail)
        assertEquals("TCP", hs[0].group.op) // op 归一为大写（与 EventCard 副标题前缀一致）
        assertEquals(t0, hs[0].group.firstTs)
        assertEquals(t0 + 3L, hs[0].group.lastTs)
        assertEquals(4, hs[0].rows.size)
    }

    @Test
    fun `home same second different apps do not merge`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443"),
            row("network", t0, pkg = "com.tencent.mm", label = "微信", op = "tcp", detail = "2.2.2.2:443"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(2, hs.size)
        assertEquals(1, hs[0].group.count)
        assertEquals(1, hs[1].group.count)
    }

    @Test
    fun `home same app different seconds do not merge`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443"),
            row("network", t0 + 1_100L, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "2.2.2.2:443"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(2, hs.size)
    }

    @Test
    fun `home same app same second permission and network do not merge`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("permission", t0, pkg = "com.doubao", label = "豆包", op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(2, hs.size)
        assertTrue(hs.any { it.group.type == "permission" })
        assertTrue(hs.any { it.group.type == "network" })
    }

    @Test
    fun `home mixed protocols get network xN subtitle`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443"),
            row("network", t0 + 1L, pkg = "com.doubao", label = "豆包", op = "udp", detail = "2.2.2.2:53"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertEquals(2, hs[0].group.count)
        assertEquals("网络 ×2", hs[0].group.detail)
        assertEquals(null, hs[0].group.op)
    }

    @Test
    fun `home same op permission gets op name xN`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("permission", t0, pkg = "com.doubao", label = "豆包", op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("permission", t0 + 1L, pkg = "com.doubao", label = "豆包", op = "RECORD_AUDIO", detail = "麦克风访问"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertEquals("麦克风访问 ×2", hs[0].group.detail)
        assertEquals("RECORD_AUDIO", hs[0].group.op)
    }

    @Test
    fun `home different ops permission gets generic xN`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("permission", t0, pkg = "com.doubao", label = "豆包", op = "RECORD_AUDIO", detail = "麦克风访问"),
            row("permission", t0 + 1L, pkg = "com.doubao", label = "豆包", op = "READ_SMS", detail = "短信读取"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertEquals("权限 ×2", hs[0].group.detail)
    }

    @Test
    fun `home abnormal gets xN and single row keeps original detail`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("abnormal", t0, pkg = "com.doubao", label = "豆包", detail = "后台调用 · 深夜"),
            row("abnormal", t0 + 1L, pkg = "com.doubao", label = "豆包", detail = "后台调用 · 深夜"),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertEquals("异常 ×2", hs[0].group.detail)
        val single = mergeHomeRecent(listOf(row("abnormal", t0, pkg = "com.doubao", label = "豆包", detail = "后台调用 · 深夜")), zone)
        assertEquals(1, single.size)
        assertEquals("后台调用 · 深夜", single[0].group.detail)
        assertEquals(1, single[0].group.count)
    }

    @Test
    fun `home any background row marks group background and latest time wins`() {
        val t0 = at("2026-12-20T10:20:35")
        val rows = listOf(
            row("network", t0, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "1.1.1.1:443", fg = false),
            row("network", t0 + 1L, pkg = "com.doubao", label = "豆包", op = "tcp", detail = "2.2.2.2:443", fg = true),
        )
        val hs = mergeHomeRecent(rows, zone)
        assertEquals(1, hs.size)
        assertTrue(!hs[0].group.foreground)
        assertEquals(t0 + 1L, hs[0].group.lastTs)
    }
}
