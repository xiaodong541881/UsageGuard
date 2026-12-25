package com.usageguard.data.repo

import android.content.Context
import android.content.SharedPreferences
import com.usageguard.domain.UidBatteryStats
import org.json.JSONObject

/**
 * 上次充满电时间（本地记录，主来源）：SharedPreferences 单键 `last_full_charge_ms`
 * （毫秒时间戳 System.currentTimeMillis()）。
 * 由 ACTION_BATTERY_CHANGED 监听在「充满」时覆盖写入；电池页读取时如为空再走 root 回填
 * （dumpsys batterystats → parseLastFullChargeTime），回填成功后写回本键，之后不再跑 dumpsys。
 *
 * 同时承载电池耗电 mAh 双口径状态（power_* 键）：
 *  - power_base_json：数字 UID → Double mAh（自上次充满以来、已结束充电周期的累计基数），默认 "{}"；
 *  - power_pending_json：插上充电器那一刻抓到的 raw 快照（可能为 ""）；
 *  - power_last_seen_json：最近一次成功读到的 raw 快照（兜底用）；
 *  - power_caliber：字符串 "full" 或 "unplug"，默认 "full"；
 *  - power_last_unplug_ms：最近一次识别到拔电的时间；
 *  - power_full_armed：检测到充满后的标记。
 * 所有读写异常兜底返回空/默认值，不崩溃；升级兼容：老用户没有这些 key 按 base={}、pending=null 处理。
 */
class BatteryFullChargeStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("battery_prefs", Context.MODE_PRIVATE)

    /** 读取上次充满时间；无记录或数据损坏返回 null。 */
    fun read(): Long? = runCatching {
        val v = prefs.getLong(KEY_FULL_MS, -1L)
        if (v > 0) v else null
    }.getOrNull()

    /** 写入（覆盖式）；失败返回 false，不崩溃。 */
    fun save(ms: Long): Boolean = runCatching {
        prefs.edit().putLong(KEY_FULL_MS, ms).commit()
    }.getOrDefault(false)

    /**
     * 一次性修复旧版「满电期间每次读取电量都把 last_full_charge_ms 覆盖为当前时间」留下的偏移记录：
     * 升级后首次启动且当前仍为满电时清掉旧值，让页面用系统 batterystats 回填真实充满时间；只执行一次。
     */
    fun repairLegacyFullTimeOnce(currentlyFull: Boolean): Boolean = runCatching {
        if (prefs.getBoolean(KEY_FULL_TIME_REPAIRED, false)) return@runCatching false
        val e = prefs.edit().putBoolean(KEY_FULL_TIME_REPAIRED, true)
        if (currentlyFull) e.remove(KEY_FULL_MS)
        e.commit()
    }.getOrDefault(false)

    // ---------- 双口径状态 ----------

    /** 当前口径："full"（默认）或 "unplug"。 */
    fun caliber(): String = runCatching {
        prefs.getString(KEY_CALIBER, "full") ?: "full"
    }.getOrDefault("full")

    fun setCaliber(c: String): Boolean = runCatching {
        if (c != "full" && c != "unplug") false
        else prefs.edit().putString(KEY_CALIBER, c).commit()
    }.getOrDefault(false)

    /** 自上次充满的累计基数（数字 UID → mAh）。 */
    fun base(): Map<String, Double> = readMap(KEY_BASE)

    /** 插电快照；无快照返回 null。 */
    fun pending(): Map<String, Double>? = readMapOrNull(KEY_PENDING)

    /** 最近一次成功读到的 raw 快照；无返回 null。 */
    fun lastSeen(): Map<String, Double>? = readMapOrNull(KEY_LAST_SEEN)

    /** 充满标记。 */
    fun armed(): Boolean = runCatching { prefs.getBoolean(KEY_ARMED, false) }.getOrDefault(false)

    /** 最近拔电时间；无返回 null。 */
    fun lastUnplugMs(): Long? = runCatching {
        val v = prefs.getLong(KEY_UNPLUG_MS, -1L)
        if (v > 0) v else null
    }.getOrNull()

    fun saveLastUnplugMs(ms: Long): Boolean = runCatching {
        prefs.edit().putLong(KEY_UNPLUG_MS, ms).commit()
    }.getOrDefault(false)

    /** 整体读写 PowerState（mAh + 活动明细累计一次提交）。 */
    fun fullState(): PowerState = PowerState(
        base = base(),
        pending = pending(),
        lastSeen = lastSeen(),
        armed = armed(),
        baseStats = readStats(KEY_BASE_STATS),
        pendingStats = readStatsOrNull(KEY_PENDING_STATS),
    )

    fun saveState(st: PowerState): Boolean = runCatching {
        val e = prefs.edit()
        e.putString(KEY_BASE, encodeMap(st.base))
        e.putString(KEY_PENDING, st.pending?.let { encodeMap(it) } ?: "")
        e.putString(KEY_LAST_SEEN, st.lastSeen?.let { encodeMap(it) } ?: "")
        e.putBoolean(KEY_ARMED, st.armed)
        e.putString(KEY_BASE_STATS, encodeStats(st.baseStats))
        e.putString(KEY_PENDING_STATS, st.pendingStats?.let { encodeStats(it) } ?: "")
        e.commit()
    }.getOrDefault(false)

    // ---------- 内部 ----------

    private fun readMap(key: String): Map<String, Double> =
        readMapOrNull(key) ?: emptyMap()

    private fun readMapOrNull(key: String): Map<String, Double>? = runCatching {
        val s = prefs.getString(key, null) ?: return@runCatching null
        if (s.isBlank()) return@runCatching null
        val obj = JSONObject(s)
        val out = HashMap<String, Double>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = obj.optDouble(k, 0.0)
        }
        out
    }.getOrNull()

    private fun encodeMap(m: Map<String, Double>): String {
        val obj = JSONObject()
        for ((k, v) in m) obj.put(k, v)
        return obj.toString()
    }

    private fun readStats(key: String): Map<Int, UidBatteryStats> =
        readStatsOrNull(key) ?: emptyMap()

    private fun readStatsOrNull(key: String): Map<Int, UidBatteryStats>? = runCatching {
        val s = prefs.getString(key, null) ?: return@runCatching null
        if (s.isBlank()) return@runCatching null
        val obj = JSONObject(s)
        val out = HashMap<Int, UidBatteryStats>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val uid = k.toIntOrNull() ?: continue
            val o = obj.optJSONObject(k) ?: continue
            fun longOrNull(name: String): Long? =
                if (!o.has(name) || o.isNull(name)) null else o.optLong(name)
            fun intOrNull(name: String): Int? =
                if (!o.has(name) || o.isNull(name)) null else o.optInt(name)
            out[uid] = UidBatteryStats(
                uid = uid,
                totalMah = longOrNull("totalMah"),
                fgMah = longOrNull("fgMah"),
                bgMah = longOrNull("bgMah"),
                fgMs = longOrNull("fgMs"),
                bgMs = longOrNull("bgMs"),
                wakeLockCount = intOrNull("wakeLockCount"),
                wakeLockMs = longOrNull("wakeLockMs"),
            )
        }
        out
    }.getOrNull()

    private fun encodeStats(m: Map<Int, UidBatteryStats>): String {
        val obj = JSONObject()
        for ((uid, st) in m) {
            val o = JSONObject()
            o.put("totalMah", st.totalMah ?: JSONObject.NULL)
            o.put("fgMah", st.fgMah ?: JSONObject.NULL)
            o.put("bgMah", st.bgMah ?: JSONObject.NULL)
            o.put("fgMs", st.fgMs ?: JSONObject.NULL)
            o.put("bgMs", st.bgMs ?: JSONObject.NULL)
            o.put("wakeLockCount", st.wakeLockCount ?: JSONObject.NULL)
            o.put("wakeLockMs", st.wakeLockMs ?: JSONObject.NULL)
            obj.put(uid.toString(), o)
        }
        return obj.toString()
    }

    private companion object {
        const val KEY_FULL_MS = "last_full_charge_ms"
        const val KEY_FULL_TIME_REPAIRED = "full_time_repeat_write_repaired_v1"
        const val KEY_BASE = "power_base_json"
        const val KEY_PENDING = "power_pending_json"
        const val KEY_LAST_SEEN = "power_last_seen_json"
        const val KEY_CALIBER = "power_caliber"
        const val KEY_UNPLUG_MS = "power_last_unplug_ms"
        const val KEY_ARMED = "power_full_armed"
        const val KEY_BASE_STATS = "power_base_stats_json"
        const val KEY_PENDING_STATS = "power_pending_stats_json"
    }
}
