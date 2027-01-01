package com.usageguard.data.source

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import com.usageguard.data.db.AppDailyUsage
import com.usageguard.domain.ForegroundSession
import com.usageguard.domain.UsageEvent
import com.usageguard.domain.UsageEventType
import com.usageguard.domain.foregroundSessions
import com.usageguard.monitor.opShortLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 一次敏感权限访问事件（AppOps 解析结果）。纯 JVM 可测。 */
data class AppOpsAccessEvent(
    val pkg: String,
    val op: String,          // OPSTR 简写，如 FINE_LOCATION
    val timestamp: Long,
    val foreground: Boolean,
)

/**
 * dumpsys appops 输出解析器（P1）。
 * 支持两种时间格式：
 *   access: 2024-05-06 08:12:33 (foreground|background|fg|bg[, last])
 *   time=1714975953000 (fg|bg|foreground|background)
 * 真实样本见 research/ 与 AppOpsParserTest 夹具；Android 17 实机样本回传后按需微调。
 */
object AppOpsParser {
    // Android 8–13 旧格式：`    PKG com.foo:`；Android 14+（含 HyperOS/Android 17 实机）：`    Package com.foo:`
    private val PKG = Regex("""^\s*(?:PKG|Package)\s+([\w.\-]+):""")
    // 旧格式 `      OPSTR_CAMERA:`；新格式 `      GET_USAGE_STATS (default):`（行尾可有空白）
    private val OP = Regex("""^\s*(?:OPSTR_)?([A-Z][A-Z_0-9]*)\s*(?:\([^)]*\))?:\s*$""")
    // 新格式：`Access: [fg-s] 2026-12-18 01:49:00.777 (-1m37s452ms)`，括号内为相对时长；
    // 前后台由括号标签编码：fg-s/top-s=前台，bg-s/cch-s/pers-s/fgsvc-s=后台
    private val ACCESS_NEW = Regex(
        """access:\s*\[([a-z-]+)\]\s*(\d{4}-\d{2}-\d{2})[ T](\d{2}):(\d{2}):(\d{2})(?:\.\d+)?\s*\([^)]*\)""",
        RegexOption.IGNORE_CASE
    )
    // 旧格式：`access: 2024-05-06 08:12:33 (foreground)`
    private val ACCESS_OLD = Regex(
        """access:\s*(\d{4}-\d{2}-\d{2})[ T](\d{2}):(\d{2}):(\d{2})(?:\.\d+)?\s*\((foreground|background|fg|bg)[^)]*\)""",
        RegexOption.IGNORE_CASE
    )
    private val ACCESS_MS = Regex(
        """(?:time=)(\d{10,13})\s*\(?(foreground|background|fg|bg)?\)?""",
        RegexOption.IGNORE_CASE
    )

    fun parse(dump: String, zone: ZoneId = ZoneId.systemDefault()): List<AppOpsAccessEvent> {
        val out = ArrayList<AppOpsAccessEvent>()
        var pkg: String? = null
        var op: String? = null
        for (line in dump.lineSequence()) {
            PKG.find(line)?.let { m ->
                pkg = m.groupValues[1]; op = null; return@let
            }
            OP.find(line)?.let { m ->
                op = m.groupValues[1]; return@let
            }
            val amNew = ACCESS_NEW.find(line)
            if (amNew != null && pkg != null && op != null) {
                val tag = amNew.groupValues[1]
                val fg = tag == "fg-s" || tag == "top-s"
                add(out, pkg, op, amNew.groupValues[2], amNew.groupValues[3], amNew.groupValues[4], amNew.groupValues[5], fg, zone)
                continue
            }
            val amOld = ACCESS_OLD.find(line)
            if (amOld != null && pkg != null && op != null) {
                val fg = amOld.groupValues[5].startsWith("f", ignoreCase = true)
                add(out, pkg, op, amOld.groupValues[1], amOld.groupValues[2], amOld.groupValues[3], amOld.groupValues[4], fg, zone)
                continue
            }
            val mm = ACCESS_MS.find(line)
            if (mm != null && pkg != null && op != null) {
                var ms = mm.groupValues[1].toLong()
                if (ms < 1_000_000_000_000L) ms *= 1000
                val fgText = mm.groupValues[2]
                out.add(AppOpsAccessEvent(pkg, op, ms, fgText.startsWith("f", ignoreCase = true)))
            }
        }
        return out
    }

    private fun add(
        out: ArrayList<AppOpsAccessEvent>, pkg: String, op: String,
        d: String, h: String, mi: String, s: String, fg: Boolean, zone: ZoneId
    ) {
        val ldt = LocalDateTime.of(
            d.substring(0, 4).toInt(), d.substring(5, 7).toInt(), d.substring(8, 10).toInt(),
            h.toInt(), mi.toInt(), s.toInt()
        )
        out.add(AppOpsAccessEvent(pkg, op, ldt.toInstant(zone.rules.getOffset(ldt)).toEpochMilli(), fg))
    }

    /**
     * OP 显示名（记录/详情页展示用）。同时接受两种输入：
     *  - 刷新路径的 OPSTR 简写（如 "FINE_LOCATION"）
     *  - 实时探针事件的 appops 全名（如 "android:fine_location"）
     */
    fun opLabel(op: String): String {
        val short = op.removePrefix("android:").uppercase()
        return when (short) {
            "FINE_LOCATION", "COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "MONITOR_LOCATION" -> "定位"
            "CAMERA" -> "相机"
            "RECORD_AUDIO", "PHONE_CALL_MICROPHONE", "PHONE_CALL_CAMERA" -> "麦克风"
            "RECORD_AUDIO_OUTPUT" -> "录音"
            "READ_CONTACTS", "WRITE_CONTACTS" -> "通讯录"
            "GET_ACCOUNTS" -> "账号"
            "READ_SMS", "RECEIVE_SMS", "SEND_SMS", "READ_ICC_SMS", "RECEIVE_WAP_PUSH", "WRITE_SMS" -> "短信"
            "RECEIVE_MMS" -> "彩信"
            "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "READ_DEVICE_IDENTIFIERS",
            "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", "READ_PRIVILEGED_PHONE_STATE" -> "设备信息(电话)"
            "READ_CALL_LOG", "WRITE_CALL_LOG", "PROCESS_OUTGOING_CALLS", "CALL_PHONE" -> "通话记录"
            "READ_CALENDAR", "WRITE_CALENDAR" -> "日历"
            "READ_CLIPBOARD", "WRITE_CLIPBOARD" -> "剪贴板"
            "READ_MEDIA_AUDIO" -> "媒体(音频)"
            "READ_MEDIA_VIDEO" -> "媒体(视频)"
            "READ_MEDIA_IMAGES", "ACCESS_MEDIA_LOCATION", "READ_MEDIA_VISUAL_USER_SELECTED" -> "媒体(图片)"
            "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE" -> "存储"
            "WIFI_SCAN", "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN" -> "附近设备扫描"
            "BLUETOOTH_CONNECT" -> "蓝牙连接"
            "GET_USAGE_STATS" -> "使用情况访问"
            "BODY_SENSORS" -> "身体传感器"
            "ACTIVITY_RECOGNITION" -> "活动识别"
            "ACCESS_NOTIFICATIONS" -> "通知访问"
            "ACCESS_ACCESSIBILITY" -> "无障碍访问"
            "ACTIVATE_VPN" -> "VPN"
            "SYSTEM_ALERT_WINDOW" -> "悬浮窗"
            "READ_WIFI_INFO" -> "Wi-Fi 信息"
            "LOCATION_UPDATE" -> "定位更新"
            "REQUEST_INSTALL_PACKAGES" -> "安装未知应用"
            "VENDOR:MIUIOP" -> "系统扩展操作"
            else -> if (short.startsWith("VENDOR:")) {
                "系统扩展操作（$short）"
            } else {
                // 其余 AppOps（保持唤醒 / 访问本地网络 / 启动前台服务 / 通知监听等）复用统一中文标签表，避免导出与页面露出原始英文 OP 名
                val label = opShortLabel(short)
                if (label != "其他权限") label else short
            }
        }
    }
}

/** 通过当前可用通道（Root / 无线调试 / Shizuku，无硬编码 su）拉取系统 AppOps 记录。
 *  无可用通道返回 null，由上层（SyncManager）判同步失败并保留旧数据。 */
class AppOpsCollector(private val query: SystemQuery) {
    suspend fun collectDump(): String? = query.appOpsDump()
}

/** 事件流中的一条前台活动事件（聚合纯函数入参，可按单元测试直接构造）。 */
data class RawEvent(val timeStamp: Long, val pkg: String, val type: Int)

/**
 * 按本地自然日 [dayStart, dayEndExclusive) 汇总顶层前台会话时长：
 * 会话与当天窗口求交集（今日截到 nowMs），严格 00:00 起算、24:00 结束，
 * 跨午夜会话只计落在当天内的那一段；同一包多段会话累加，但所有包总时长不会超过已过去时长。
 * 与每小时分布图共用同一套事件会话算法，避免各机型 UsageStats 日桶口径不一致导致多算应用。
 */
fun dayForegroundFromSessions(
    sessions: List<ForegroundSession>,
    dayStart: Long,
    dayEndExclusive: Long,
    nowMs: Long,
): Map<String, Long> {
    val windowEnd = minOf(dayEndExclusive, nowMs)
    if (windowEnd <= dayStart) return emptyMap()
    val out = LinkedHashMap<String, Long>()
    for (s in sessions) {
        val start = maxOf(s.startMs, dayStart)
        val end = minOf(s.endMs, windowEnd)
        if (end > start) out[s.pkg] = (out[s.pkg] ?: 0L) + (end - start)
    }
    return out
}

/** UsageStats：每日前台时长与启动次数。 */
class UsageStatsCollector(private val context: Context) {

    // unsafeCheckOpNoThrow 在高版本 SDK 被标记 deprecated，但仍是 minSdk 26 全版本可用的查询入口（仅查本应用 UID）
    @Suppress("DEPRECATION")
    fun hasUsageAccess(): Boolean {
        val am = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            am.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            am.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * 每日前台时长 + 启动次数：统一从系统 UsageEvents 事件流还原顶层前台会话（与每小时分布图同一来源），
     * 每条会话按本地自然日 00:00–24:00 切分，今日只截至当前时间。
     * 不用 queryUsageStats 日桶累加，避免部分机型返回错桶/陈旧桶把前一天的应用算进今天，且全品牌口径一致。
     */
    fun collectDailyUsage(days: Int = 7, zone: ZoneId = ZoneId.systemDefault()): List<AppDailyUsage> {
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return collectDailyUsageRange(today.minusDays((days - 1).coerceAtLeast(0).toLong()), today, now, zone)
    }

    /**
     * 按本地自然日 [fromDate, toDate] 从系统前台事件重算每日应用时长与启动次数。
     * 历史日期打开时按需重算，今日数据随前台节拍刷新。
     */
    fun collectDailyUsageRange(
        fromDate: LocalDate,
        toDate: LocalDate,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<AppDailyUsage> {
        if (!hasUsageAccess()) return emptyList()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val endDate = if (toDate.isAfter(today)) today else toDate
        if (fromDate.isAfter(endDate)) return emptyList()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val fromStr = fromDate.format(fmt)
        val endStr = endDate.format(fmt)
        // 事件窗口前伸一天，捕获跨午夜会话（昨日 23:50 resume、今日 00:10 pause）
        val windowStart = fromDate.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val windowEnd = minOf(endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), nowMs)
        val events = UsageSessionReader.readEvents(context, windowStart, windowEnd)
        val sessions = foregroundSessions(events, windowEnd)
        val launchByPkgDay = HashMap<Pair<String, String>, Int>()
        for (ev in events) {
            if (ev.type != UsageEventType.RESUMED) continue
            val date = Instant.ofEpochMilli(ev.ts).atZone(zone).toLocalDate().format(fmt)
            if (date < fromStr || date > endStr) continue
            launchByPkgDay[ev.pkg to date] = (launchByPkgDay[ev.pkg to date] ?: 0) + 1
        }
        val out = ArrayList<AppDailyUsage>()
        var date = fromDate
        while (!date.isAfter(endDate)) {
            val dateStr = date.format(fmt)
            val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val dayEndExclusive = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val msByPkg = dayForegroundFromSessions(sessions, dayStart, dayEndExclusive, nowMs)
            val pkgs = msByPkg.keys + launchByPkgDay.keys.filter { it.second == dateStr }.map { it.first }
            for (pkg in pkgs) {
                val ms = msByPkg[pkg] ?: 0L
                val launches = launchByPkgDay[pkg to dateStr] ?: 0
                if (ms > 0L || launches > 0) out += AppDailyUsage(pkg, dateStr, ms, launches)
            }
            date = date.plusDays(1)
        }
        return out
    }

    companion object {
        /** 与框架常量同值（ACTIVITY_RESUMED=1 / ACTIVITY_PAUSED=2，API 21 起稳定）。 */
        const val TYPE_RESUMED = 1
        const val TYPE_PAUSED = 2

        /**
         * 事件流按 (包, 本地日期) 聚合：返回 [0]=前台毫秒、[1]=启动次数。
         * 纯函数，不依赖系统服务，可单测。时长统一走 foregroundSessions 顶层会话算法：
         * 新的 RESUME 结束上一段，迟到/其他包的 PAUSED 不会打断当前前台会话，尾部未闭合会话截到 nowMs。
         */
        fun aggregate(
            raw: List<RawEvent>,
            nowMs: Long,
            zone: ZoneId,
            days: Int,
        ): Map<Pair<String, String>, LongArray> {
            val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            val byPkgDate = HashMap<Pair<String, String>, LongArray>()

            fun addSession(pkg: String, fromMs: Long, toMs: Long) {
                val end = minOf(toMs, nowMs) // 今日只累计到 now；会话不可能超过 now
                if (end <= fromMs) return
                var cur = fromMs
                while (cur < end) {
                    val zdt = Instant.ofEpochMilli(cur).atZone(zone)
                    val dayStart = zdt.toLocalDate().atStartOfDay(zone)
                    val next = minOf(dayStart.plusDays(1).toInstant().toEpochMilli(), end)
                    if (next > cur) {
                        val date = zdt.toLocalDate().format(fmt)
                        byPkgDate.getOrPut(pkg to date) { LongArray(2) }[0] += (next - cur)
                    }
                    cur = next
                }
            }

            val sessionEvents = raw.map { ev ->
                UsageEvent(
                    ts = ev.timeStamp,
                    pkg = ev.pkg,
                    type = if (ev.type == TYPE_RESUMED) UsageEventType.RESUMED else UsageEventType.PAUSED,
                )
            }
            for (s in foregroundSessions(sessionEvents, nowMs)) {
                addSession(s.pkg, s.startMs, s.endMs)
            }
            // 启动次数：每个 RESUME 事件都算一次（与时长会话拆分无关），按事件发生日归属
            for (ev in raw) {
                if (ev.type != TYPE_RESUMED) continue
                val date = Instant.ofEpochMilli(ev.timeStamp).atZone(zone).toLocalDate().format(fmt)
                byPkgDate.getOrPut(ev.pkg to date) { LongArray(2) }[1]++
            }
            // 丢弃窗口前伸日（仅承接跨午夜会话），只保留 days 个自然日
            val firstDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                .minusDays((days - 1).toLong()).format(fmt)
            return byPkgDate.filterKeys { (_, date) -> date >= firstDate }
        }
    }
}
