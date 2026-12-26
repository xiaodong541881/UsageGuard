package com.usageguard.domain

import com.usageguard.data.repo.EventLogRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 2C：事件合并结果组（记录页卡片流 / 独立事件详情页共用）。
 * type/pkg/label/op/detail/foreground 取自合并组内末条事件；firstTs/lastTs 为组起止；count 为合并的原始条数。
 */
data class EventGroupRow(
    val type: String,
    val pkg: String,
    val label: String,
    val op: String?,
    val detail: String,
    val foreground: Boolean,
    val firstTs: Long,
    val lastTs: Long,
    val count: Int,
)

/** 合并键：同应用同事件（权限取 op，网络/异常取 detail）同自然日同小时才可能合并。 */
/**
 * 事件"键"（详情页路由与详情页行匹配共用）：权限取 op（如 READ_SMS），网络取连接串（TCP · addr:port，避免
 * 不同连接因同协议被合并），异常取类型标签。
 */
fun eventKeyOf(type: String, op: String?, detail: String): String =
    if (type == "network") detail else op ?: detail

private fun groupKey(type: String, pkg: String, op: String?, detail: String, date: String, hour: Int) =
    "$type|$pkg|${eventKeyOf(type, op, detail)}|$date|$hour"

/** 合并进行中的组槽：key 为分组键（含自然日/小时），group 为组当前状态。 */
private data class MergeSlot(val key: String, val group: EventGroupRow)

/**
 * 把事件行合并为组（输入任意顺序，输出按 firstTs 倒序）。
 * 规则：按 (type, pkg, op ?: detail, 自然日, 小时) 分键；同键行与「该键最近一组」的时间间隔
 * ≤ gapMs 即并入该组（不要求相邻——同一毫秒的同键突发（如 deepseek 的 tcp 连接被其它事件行
 * 交错）必须归入同一组，否则会产生多个 firstTs 相同、仅 count/条目不同的组，导致事件列表
 * LazyColumn 重复 key 闪退，复测真机铁证 2026-12-21）；跨零点/跨天/跨小时不合并；
 * count = 合并的原始条数；firstTs/lastTs = 组内首/末条 ts；foreground = 末条值。
 */
private val ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE

fun mergeEventGroups(
    rows: List<EventLogRow>,
    zone: ZoneId,
    now: Instant,
    gapMs: Long = 60_000L,
): List<EventGroupRow> {
    val asc = rows.sortedBy { it.ts }
    val slots = mutableListOf<MergeSlot>()
    // 同一合并键只可能合并到它最近的一组：按时间升序维护 key -> 最近组索引，整体 O(n)。
    val lastByKey = HashMap<String, Int>(asc.size.coerceAtMost(4096))
    // 同一自然日只格式化一次，减少上万条事件在主线程/后台的重复日期格式化。
    var cachedDate = ""
    var cachedEpochDay = Long.MIN_VALUE
    for (r in asc) {
        val zoned = Instant.ofEpochMilli(r.ts).atZone(zone)
        val epochDay = zoned.toLocalDate().toEpochDay()
        val date = if (epochDay == cachedEpochDay) cachedDate else zoned.toLocalDate().format(ISO_DATE).also {
            cachedEpochDay = epochDay
            cachedDate = it
        }
        val hour = zoned.hour
        val key = groupKey(r.type, r.pkg, r.op, r.detail, date, hour)
        val idx = lastByKey[key]
        if (idx != null && r.ts - slots[idx].group.lastTs <= gapMs) {
            val s = slots[idx]
            slots[idx] = s.copy(
                group = s.group.copy(count = s.group.count + 1, lastTs = r.ts, foreground = r.foreground)
            )
        } else {
            lastByKey[key] = slots.size
            slots += MergeSlot(key, EventGroupRow(r.type, r.pkg, r.label, r.op, r.detail, r.foreground, r.ts, r.ts, 1))
        }
    }
    return slots.map { it.group }.sortedByDescending { it.firstTs }
}

private val HMS = DateTimeFormatter.ofPattern("HH:mm:ss")
private val MD_HMS = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
private val YMD_HMS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private val MD = DateTimeFormatter.ofPattern("MM-dd")

fun fmtHMS(ts: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(ts).atZone(zone).format(HMS)

/** 首页「最近活动」专用合并结果：group 为合并组（卡片渲染用），rows 为组内原始事件（展开明细逐行渲染用）。 */
data class HomeRecentGroup(
    val group: EventGroupRow,
    val rows: List<EventLogRow>,
)

/**
 * 首页「最近活动」专用合并（第 2 批第 3.4 项；不动记录页用的 mergeEventGroups）。
 * 规则：同一应用 pkg + 同一秒（ts/1000）+ 同一事件类别 type（权限/网络/异常）合并为 1 条卡片；
 * 不做自然日/小时分界（首页输入已是最新 50 条原始事件，先取 50 条再合并）。
 * 组内任意一条为后台 → 组为后台（foreground = 组内全部为前台才为 true）；组时间用组内最新一条的 ts（lastTs）。
 * 副标题规则（写入 group.detail，组内仅 1 条时保持原 detail 不出现 ×1）：
 *  网络组内协议相同 → "TCP ×N"/"UDP ×N"，协议不同 → "网络 ×N"；
 *  权限组内 op 相同 → "{中文名} ×N"（中文名取组内 detail），op 不同 → "权限 ×N"；
 *  异常 → "异常 ×N"。
 * 返回按组内最新事件 ts（lastTs）倒序。
 */
fun mergeHomeRecent(
    rows: List<EventLogRow>,
    zone: ZoneId,
): List<HomeRecentGroup> {
    val byKey = LinkedHashMap<String, MutableList<EventLogRow>>()
    for (r in rows) {
        val second = r.ts / 1000L
        byKey.getOrPut("${r.type}|${r.pkg}|$second") { mutableListOf() }.add(r)
    }
    return byKey.values.map { list ->
        val sorted = list.sortedBy { it.ts }
        val first = sorted.first()
        val last = sorted.last()
        val n = sorted.size
        val subtitle = when (first.type) {
            "network" -> {
                val protos = sorted.mapNotNull { it.op?.uppercase() }.distinct()
                if (protos.size == 1) "${protos.first()} ×$n" else "网络 ×$n"
            }
            "permission" -> {
                val ops = sorted.map { it.op }.distinct()
                if (ops.size == 1 && ops.first() != null) "${first.detail} ×$n" else "权限 ×$n"
            }
            "abnormal" -> "异常 ×$n"
            else -> "事件 ×$n"
        }
        val group = EventGroupRow(
            type = first.type,
            pkg = first.pkg,
            label = first.label,
            op = when (first.type) {
                "network" -> sorted.mapNotNull { it.op?.uppercase() }.distinct().singleOrNull()
                "permission" -> sorted.map { it.op }.distinct().singleOrNull()
                else -> null
            },
            detail = if (n > 1) subtitle else first.detail,
            foreground = sorted.all { it.foreground },
            firstTs = first.ts,
            lastTs = last.ts,
            count = n,
        )
        HomeRecentGroup(group, sorted)
    }.sortedByDescending { it.group.lastTs }
}

/** 事件时间文本：今天/昨天 HH:mm:ss；同年 MM-dd HH:mm:ss；跨年 yyyy-MM-dd HH:mm:ss（秒来自真实毫秒，不补假秒）。 */
fun fmtEventTime(ts: Long, now: Instant, zone: ZoneId): String {
    val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when {
        d == today -> "今天 ${fmtHMS(ts, zone)}"
        d == today.minusDays(1) -> "昨天 ${fmtHMS(ts, zone)}"
        d.year == today.year -> Instant.ofEpochMilli(ts).atZone(zone).format(MD_HMS)
        else -> Instant.ofEpochMilli(ts).atZone(zone).format(YMD_HMS)
    }
}

/** 组时间文本：单条 = 单个时间；多条 = "今天 09:59:41–09:59:44 · ×20"（今天/昨天/更早前缀只挂起始端，结束端恒 HH:mm:ss）。 */
fun groupTimeText(g: EventGroupRow, now: Instant, zone: ZoneId): String {
    if (g.count == 1) return fmtEventTime(g.firstTs, now, zone)
    return "${fmtEventTime(g.firstTs, now, zone)}–${fmtHMS(g.lastTs, zone)} · ×${g.count}"
}

/** 小时桶标签（记录页折叠摘要条用）：今天 14:00 / 昨天 10:00 / MM-dd HH:00 / yyyy-MM-dd HH:00。 */
fun hourBucketLabel(ts: Long, now: Instant, zone: ZoneId): String {
    val z = Instant.ofEpochMilli(ts).atZone(zone)
    val d = z.toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    val hh = z.format(DateTimeFormatter.ofPattern("HH:00"))
    return when {
        d == today -> "今天 $hh"
        d == today.minusDays(1) -> "昨天 $hh"
        d.year == today.year -> "${z.format(MD)} $hh"
        else -> "${z.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))} $hh"
    }
}
