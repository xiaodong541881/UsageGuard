// 用量管家：系统历史（Android 系统自己保留的 AppOps 长期聚合，来自探针 readHistoricalOps）
package com.usageguard.data.repo

import org.json.JSONArray

/** 一个操作在系统历史时间槽内的计数（fg/bg 为该操作在前台/后台的访问次数，*Rejected 为被拒绝次数）。 */
data class SysHistoryOp(
    val uid: Int,
    val pkg: String,
    val op: String,
    val fg: Int,
    val bg: Int,
    val fgRejected: Int,
    val bgRejected: Int,
    val durationMs: Long
) {
    /** appops 全名（android:xxx）→ 短名，与 permission_event 同口径，供中文标签映射。 */
    val shortOp: String get() = op.removePrefix("android:").uppercase()
}

/** 系统保留的一个时间槽（跨度为从小到大：小时→天→周），含该槽内各操作的聚合计数。 */
data class SysHistorySlot(
    val from: Long,
    val to: Long,
    val ops: List<SysHistoryOp>
)

/**
 * 解析探针 readHistoricalOps 返回的 JSON：数组元素 {"from","to","ops":[{"uid","pkg","op",
 * "fg","bg","fgRejected","bgRejected","durationMs"}]}。缺失字段按 0 处理，坏行跳过。
 */
fun parseHistoricalOps(json: String): List<SysHistorySlot> = try {
    val arr = JSONArray(json)
    buildList {
        for (i in 0 until arr.length()) {
            val slot = arr.optJSONObject(i) ?: continue
            val opsArr = slot.optJSONArray("ops") ?: continue
            val ops = buildList {
                for (j in 0 until opsArr.length()) {
                    val o = opsArr.optJSONObject(j) ?: continue
                    val op = o.optString("op")
                    val pkg = o.optString("pkg")
                    if (op.isEmpty() || pkg.isEmpty()) continue
                    add(
                        SysHistoryOp(
                            uid = o.optInt("uid", 0),
                            pkg = pkg,
                            op = op,
                            fg = o.optInt("fg", 0),
                            bg = o.optInt("bg", 0),
                            fgRejected = o.optInt("fgRejected", 0),
                            bgRejected = o.optInt("bgRejected", 0),
                            durationMs = o.optLong("durationMs", 0L)
                        )
                    )
                }
            }
            add(SysHistorySlot(from = slot.optLong("from", 0L), to = slot.optLong("to", 0L), ops = ops))
        }
    }
} catch (_: Exception) {
    emptyList()
}

/** 槽内按（包,操作）合并重复行，计数相加、时长取最大；剔除全零计数的行。 */
fun aggregateSlotOps(slot: SysHistorySlot): List<SysHistoryOp> {
    val merged = LinkedHashMap<Pair<String, String>, SysHistoryOp>()
    for (o in slot.ops) {
        val key = o.pkg to o.shortOp
        val prev = merged[key]
        merged[key] = if (prev == null) {
            o
        } else {
            SysHistoryOp(
                uid = prev.uid,
                pkg = prev.pkg,
                op = prev.op,
                fg = prev.fg + o.fg,
                bg = prev.bg + o.bg,
                fgRejected = prev.fgRejected + o.fgRejected,
                bgRejected = prev.bgRejected + o.bgRejected,
                durationMs = maxOf(prev.durationMs, o.durationMs)
            )
        }
    }
    return merged.values.filter { it.fg > 0 || it.bg > 0 || it.fgRejected > 0 || it.bgRejected > 0 }
}
