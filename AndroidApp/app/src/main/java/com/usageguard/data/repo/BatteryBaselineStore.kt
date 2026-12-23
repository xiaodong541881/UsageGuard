package com.usageguard.data.repo

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 逐应用耗电基线（第三批电池统计）：SharedPreferences 单键 JSON
 * `{"day_id": "yyyy-MM-dd", "uids": {"<uid>": <mah>}}`。
 * 语义：batterystats 为「自上次系统重置以来的累计值」，跨天无法直接差分；
 * 以「记录当日的累计值为基线，次日取差」得到当日逐应用耗电（首日无差值=未知）。
 * 系统重置（当前累计 < 基线）时调用方应立即重置基线，禁止负数。
 * 所有读写异常兜底返回 null/false，不崩溃。
 */
class BatteryBaselineStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("usageguard_battery_baseline", Context.MODE_PRIVATE)

    /** 读取基线；无基线或数据损坏返回 null。 */
    fun read(): Pair<String, Map<Int, Long>>? = runCatching {
        val raw = prefs.getString(KEY, null) ?: return null
        val obj = JSONObject(raw)
        val dayId = obj.getString("day_id")
        val uidsObj = obj.getJSONObject("uids")
        val uids = buildMap {
            val keys = uidsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val uid = k.toIntOrNull() ?: continue
                put(uid, uidsObj.optLong(k))
            }
        }
        dayId to uids
    }.getOrNull()

    /** 保存基线（覆盖式）；失败返回 false，不崩溃。 */
    fun save(dayId: String, uids: Map<Int, Long>): Boolean = runCatching {
        val obj = JSONObject()
        obj.put("day_id", dayId)
        val inner = JSONObject()
        uids.forEach { (uid, mah) -> inner.put(uid.toString(), mah) }
        obj.put("uids", inner)
        prefs.edit().putString(KEY, obj.toString()).commit()
    }.getOrDefault(false)

    private companion object {
        const val KEY = "baseline"
    }
}
