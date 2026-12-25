package com.usageguard.domain

import com.usageguard.data.db.BatterySnapshot
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * dumpsys batterystats 文本解析（纯函数，宽松正则，缺段容错——任何格式异常都不抛错，返回空/未知）。
 * 解析对象：
 *  - "Estimated power use (mAh)" 段：每 uid 累计估算 mAh（含行内 foreground/background 拆分，如系统提供）；
 *  - 每 Uid 块内的 Foreground/Background 运行时长与 Wakelock 条目（次数与总时长，系统累计口径）。
 * 注意：所有这些均为「自上次系统重置以来的累计值」，UI 必须标注「系统累计」，不得与每日口径并列误导。
 */
data class UidBatteryStats(
    val uid: Int,
    /** 累计估算耗电 mAh（Estimated power use；未提供 → null=未知）。 */
    val totalMah: Long?,
    /** 累计前台 mAh（系统提供才非空；否则未知，禁止推断）。 */
    val fgMah: Long? = null,
    /** 累计后台 mAh。 */
    val bgMah: Long? = null,
    /** 累计前台运行毫秒（Uid 块 Foreground 行，如提供）。 */
    val fgMs: Long? = null,
    /** 累计后台运行毫秒（Uid 块 Background 行，如提供）。 */
    val bgMs: Long? = null,
    /** Wakelock 条目数（系统累计）。 */
    val wakeLockCount: Int? = null,
    /** Wakelock 总时长毫秒（系统累计）。 */
    val wakeLockMs: Long? = null,
)

data class BatteryStatsResult(
    val uids: List<UidBatteryStats>,
    /** 整机累计估算 mAh（"Total"/"Computed drain"，如提供）。 */
    val totalMah: Long? = null,
)

object BatteryStatsParser {

    private val POWER_HEAD = Regex(
        """(?i)^\s*estimated\s+power\s+use(?:\s*\(?mAh\)?)?\s*:""",
    )
    private val UID_POWER = Regex(
        """(?i)^\s*Uid\s+u(\d+)a(\d+)\s*:\s*([\d.]+)""",
    )
    /** 系统 UID（无 u..a.. 前缀的纯数字，如 "Uid 1000: 32.0"）也是段内合法行，不能误判为段结束。 */
    private val UID_SYSTEM_POWER = Regex(
        """(?i)^\s*Uid\s+(\d+)\s*:\s*([\d.]+)""",
    )
    private val UID_POWER_MALFORMED = Regex(
        """(?i)^\s*Uid\s+u(\d+)a\d+\s*:\s*\S""",
    )
    private val UID_BLOCK_HEADER = Regex(
        """(?i)^\s*Uid\s+u(\d+)a(\d+)\s*:\s*$""",
    )
    private val TOTAL_POWER = Regex(
        """(?i)^\s*(?:Total|Computed\s+drain)\s*:\s*([\d.]+)""",
    )
    private val TOTAL_POWER_MALFORMED = Regex(
        """(?i)^\s*(?:Total|Computed\s+drain)\s*:\s*\S""",
    )
    private val FG_BG = Regex(
        """([\d.]+)\s+foreground[^,)]*,\s*([\d.]+)\s+background""",
        RegexOption.IGNORE_CASE,
    )
    private val UID_BLOCK = Regex(
        """(?i)^\s*Uid\s+u(\d+)a(\d+)\s*:\s*$""",
    )
    private val FG_TIME = Regex(
        """(?i)^\s*Foreground\s*:\s*(.+)""",
    )
    private val BG_TIME = Regex(
        """(?i)^\s*Background\s*:\s*(.+)""",
    )
    private val WAKELOCK = Regex(
        """(?i)^\s*Wakelock\s+""",
    )
    /** HyperOS / Android 17 电源行：`fg: 42.1 (28m 33s 36ms) bg: 6.52 (10m 11s 339ms)`，括号内即前后台时长。 */
    private val FG_BG_TIMED = Regex(
        """(?i)\bfg:\s*[\d.]+\s*(?:\(([^)]+)\))?\s*,?\s*\bbg:\s*[\d.]+\s*(?:\(([^)]+)\))?""",
    )
    private val DUR_TOKEN = Regex("""(\d+)(ms|d|h|m|s)""")
    private val H = Regex("""(\d+)\s*h""")
    private val M = Regex("""(\d+)\s*m""")
    private val S = Regex("""(\d+)\s*s""")

    private val HIST_HEAD = Regex("""Battery History\b""")
    private val INCR = Regex("""^\s*(0|\+(?:[0-9]+(?:d|h|ms|m|s))+)\s+""")
    private val INCR_UNIT = Regex("""(\d+)(d|h|ms|m|s)""")
    private val RESET_TIME = Regex("""RESET:TIME:\s*(\d{4}-\d{2}-\d{2}-\d{2}-\d{2}-\d{2})""")
    private val HIST_ROW = Regex("""\(\d+\)\s+(\d+)\s+(.*)$""")
    /** Android 14+ / HyperOS Battery History 新格式：`12-23 08:00:16.860 100 status=full ...`（无年份）。 */
    private val DATED_TIME_PREFIX = Regex("""^\s*\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}""")
    private val DATED_HIST_ROW = Regex("""^\s*(\d{2})-(\d{2})\s+(\d{2}):(\d{2}):(\d{2})(?:\.\d+)?\s+(\d{1,3})(?:\s+(.*))?$""")
    private val PLUGGED_AC = Regex("""plug=(ac|usb|wireless|dock)""")
    private val HIST_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss")

    private fun parseDuration(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        var total = 0L
        var any = false
        DUR_TOKEN.findAll(s).forEach { m ->
            val v = m.groupValues[1].toLongOrNull() ?: return@forEach
            any = true
            total += v * when (m.groupValues[2]) {
                "d" -> 86_400_000L
                "h" -> 3_600_000L
                "m" -> 60_000L
                "s" -> 1_000L
                else -> 1L // ms
            }
        }
        return if (any) total else null
    }

    /** "u0a436" → 10436、"u1a123" → 110123（u{user}a{app} = user*100000 + 10000 + app；忽略大小写）。
     *  非 u..a.. 形式的标签（如系统 UID "1000"）按原数字返回；解析不了返回 null。 */
    fun numericUidOf(label: String): Int? {
        val m = Regex("""u(\d+)a(\d+)""", RegexOption.IGNORE_CASE)
            .matchEntire(label.trim()) ?: return label.trim().toIntOrNull()
        return m.groupValues[1].toInt() * 100000 + 10000 + m.groupValues[2].toInt()
    }

    /** UID→应用映射策略：系统 UID（<10000）不进列表；共享 UID 只取第一个包名；
     *  查询失败 / 无包名 → null（该 UID 不产出行，不展开成多个系统包）。 */
    fun resolveAppPkg(uid: Int, packagesForUid: (Int) -> List<String>?): String? {
        if (uid < 10000) return null
        val pkgs = runCatching { packagesForUid(uid) }.getOrNull()
        return pkgs?.firstOrNull()
    }

    /** 解析 "Estimated power use (mAh)" 段：数字 UID 字符串 → mAh（系统 UID <10000 不产出）。
     *  行格式兼容 "Uid u0a436: 45.0" / "UID 1000: 12.3" / "Uid u0a436: 45.0 mAh"；
     *  段结束=空行或该段后的下一段标题（如 "Estimated power use (mAh):" 之后还有 "Estimated power use (uAh):"）。 */
    fun parseEstimatedPower(text: String): Map<String, Double> {
        val start = text.indexOf("Estimated power use (mAh)")
        if (start < 0) return emptyMap()
        val uidRegex = Regex("""(?i)^\s*Uid\s+u(\d+)a(\d+)\s*:\s*([\d.]+)""")
        val systemUidRegex = Regex("""(?i)^\s*Uid\s+(\d+)\s*:\s*([\d.]+)""")
        val out = LinkedHashMap<String, Double>()
        for (line in text.substring(start).lineSequence().drop(1)) {
            if (line.isBlank()) break
            val m = uidRegex.find(line)
            if (m != null) {
                val uid = uidOf(m.groupValues[1], m.groupValues[2]) ?: continue
                if (uid < 10000) continue
                out[uid.toString()] = m.groupValues[3].toDoubleOrNull() ?: continue
                continue
            }
            val s = systemUidRegex.find(line)
            if (s != null) {
                val uid = s.groupValues[1].toIntOrNull() ?: continue
                if (uid < 10000) continue
                out[uid.toString()] = s.groupValues[2].toDoubleOrNull() ?: continue
            }
        }
        return out
    }

    /** 解析 "Start clock time: yyyy-MM-dd-HH-mm-ss"（本地时区）→ epoch 毫秒；解析不了返回 null。 */
    fun startClockTime(text: String): Long? {
        val re = Regex("""Start clock time:\s*(\d{4}-\d{2}-\d{2}-\d{2}-\d{2}-\d{2})""")
        val m = re.find(text) ?: return null
        return runCatching {
            LocalDateTime.parse(m.groupValues[1], HIST_DATE)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }

    private fun uidOf(user: String, app: String): Int? {
        val u = user.toIntOrNull() ?: return null
        val a = app.toIntOrNull() ?: return null
        return u * 100000 + 10000 + a
    }

    /** 解析 Battery History 行首增量时间（"0"/"+11s945ms"/"+1h23m45s"/"+500ms" 等，单位 d/h/ms/m/s 任意组合）。 */
    private fun parseIncr(s: String): Long {
        var total = 0L
        INCR_UNIT.findAll(s).forEach { m ->
            val v = m.groupValues[1].toLongOrNull() ?: return@forEach
            total += v * when (m.groupValues[2]) {
                "d" -> 86_400_000L
                "h" -> 3_600_000L
                "m" -> 60_000L
                "s" -> 1_000L
                else -> 1L // ms
            }
        }
        return total
    }

    /**
     * 解析 dumpsys batterystats 的 "Battery History" 段，取最近一次「充满」时间（毫秒时间戳）。
     * 规则（按任务规格，勿改格式）：
     *  - 只处理 Battery History ( 开头到段结束（空行或下一段标题）之间的行；
     *  - 每行行首增量（0 / +11s945ms 等）换算毫秒累加到 totalMs（每一行都累加，漏一行时间就偏）；
     *  - 行含 RESET:TIME: yyyy-MM-dd-HH-mm-ss → baseMs 设为该时刻（本地时区）、totalMs 清零；
     *  - 行匹配 (level) 状态串：状态串含 status=full，或 level==100 且 plug=(ac|usb|wireless|dock) → lastMs = baseMs + totalMs（后出现覆盖先出现）。
     * 没有 RESET 基准、没有充满记录、解析失败 → 返回 null，绝不抛异常；匹配不上的行跳过继续扫。
     */
    /**
     * 解析 Battery History 段为电量快照序列（用于补全进程被杀/未打开时段漏记的整日电量曲线与耗电）。
     * 兼容 Android 14+/HyperOS 新格式（`MM-dd HH:mm:ss.SSS level status=... plug=...`，无年份按当前年推断）
     * 与旧格式（RESET:TIME + `+5m (level) level status=...` 增量行）。只保留 <= nowMs 的点，按时间去重排序。
     */
    fun parseHistorySnapshots(dump: String, nowMs: Long = System.currentTimeMillis()): List<BatterySnapshot> {
        val zone = ZoneId.systemDefault()
        val nowLocal = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDateTime()
        val out = LinkedHashMap<Long, BatterySnapshot>()
        var inHistory = false
        var newFormat = false
        var baseMs: Long? = null
        var totalMs = 0L

        fun plugTypeOf(status: String): Int = when {
            status.contains("plug=ac") -> 1
            status.contains("plug=usb") -> 2
            status.contains("plug=wireless") -> 4
            status.contains("plug=dock") -> 8
            else -> 0
        }
        fun add(ts: Long, level: Int, status: String) {
            if (ts > nowMs + 60_000L || level !in 0..100) return
            val zdt = java.time.Instant.ofEpochMilli(ts).atZone(zone)
            val plug = plugTypeOf(status)
            val charging = status.contains("status=charging") || status.contains("status=full") || plug != 0
            out[ts] = BatterySnapshot(
                dayId = BatteryMath.DAY_FMT.format(zdt.toLocalDate()),
                hourId = zdt.hour,
                ts = ts,
                level = level,
                charging = charging,
                plugType = plug,
                computedMah = null,
            )
        }

        for (line in dump.lineSequence()) {
            if (!inHistory) {
                if (line.startsWith("Battery History [")) {
                    inHistory = true
                    newFormat = true
                } else if (HIST_HEAD.containsMatchIn(line)) {
                    inHistory = true
                    newFormat = false
                    baseMs = null
                    totalMs = 0L
                }
                continue
            }
            if (line.isBlank()) {
                inHistory = false
                newFormat = false
                continue
            }
            if (newFormat) {
                if (!DATED_TIME_PREFIX.containsMatchIn(line)) continue
                val dated = DATED_HIST_ROW.find(line) ?: continue
                val month = dated.groupValues[1].toIntOrNull() ?: continue
                val day = dated.groupValues[2].toIntOrNull() ?: continue
                val hour = dated.groupValues[3].toIntOrNull() ?: continue
                val minute = dated.groupValues[4].toIntOrNull() ?: continue
                val second = dated.groupValues[5].toIntOrNull() ?: continue
                val level = dated.groupValues[6].toIntOrNull() ?: continue
                val status = dated.groupValues[7]
                var year = nowLocal.year
                var dt = runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull()
                if (dt == null) {
                    dt = runCatching { LocalDateTime.of(year - 1, month, day, hour, minute, second) }.getOrNull()
                }
                if (dt != null && dt.isAfter(nowLocal.plusDays(1))) {
                    dt = runCatching { LocalDateTime.of(year - 1, month, day, hour, minute, second) }.getOrNull()
                }
                if (dt != null) add(dt.atZone(zone).toInstant().toEpochMilli(), level, status)
                continue
            }
            val incr = INCR.find(line)
            val reset = RESET_TIME.find(line)
            val row = HIST_ROW.find(line)
            if (incr == null && reset == null && row == null) {
                // 兼容段内其他说明行（如 Time on battery 统计等），不立即结束整段
                if (line.contains("Battery History")) {
                    inHistory = true; newFormat = false
                }
                continue
            }
            if (incr != null) totalMs += parseIncr(incr.value)
            if (reset != null) {
                baseMs = runCatching {
                    LocalDateTime.parse(reset.groupValues[1], HIST_DATE)
                        .atZone(zone).toInstant().toEpochMilli()
                }.getOrNull()
                totalMs = 0L
                continue
            }
            if (row != null) {
                val level = row.groupValues[1].toIntOrNull() ?: continue
                val status = row.groupValues[2]
                val base = baseMs ?: continue
                add(base + totalMs, level, status)
            }
        }
        return out.values.sortedBy { it.ts }
    }

    fun parseLastFullChargeTime(dump: String, nowMs: Long = System.currentTimeMillis()): Long? {
        var baseMs: Long? = null
        var totalMs = 0L
        var lastMs: Long? = null
        var inHistory = false
        var newFormat = false
        val zone = ZoneId.systemDefault()
        val nowLocal = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDateTime()
        for (line in dump.lineSequence()) {
            if (!inHistory) {
                if (line.contains("Battery History [Format:") || line.startsWith("Battery History [")) {
                    inHistory = true
                    newFormat = true
                } else if (HIST_HEAD.containsMatchIn(line)) {
                    inHistory = true
                    newFormat = false
                }
                continue
            }
            if (line.isBlank()) {
                inHistory = false
                newFormat = false
                continue
            }
            if (newFormat) {
                // Android 14+ / HyperOS 新格式：只认以 "MM-dd HH:mm:ss.SSS level ..." 开头的状态行；
                // 段内还夹着 "Details: cpu=..." 等续行，直接忽略但不能结束本段，直到空行/下一段。
                if (!DATED_TIME_PREFIX.containsMatchIn(line)) continue
                val dated = DATED_HIST_ROW.find(line) ?: continue
                val month = dated.groupValues[1].toIntOrNull() ?: continue
                val day = dated.groupValues[2].toIntOrNull() ?: continue
                val hour = dated.groupValues[3].toIntOrNull() ?: continue
                val minute = dated.groupValues[4].toIntOrNull() ?: continue
                val second = dated.groupValues[5].toIntOrNull() ?: continue
                val level = dated.groupValues[6].toIntOrNull() ?: continue
                var year = nowLocal.year
                var dt = runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull()
                if (dt == null) {
                    year -= 1
                    dt = runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull()
                }
                if (dt != null && dt.isAfter(nowLocal.plusDays(1))) {
                    dt = runCatching { LocalDateTime.of(year - 1, month, day, hour, minute, second) }.getOrNull()
                }
                if (dt != null) {
                    val status = dated.groupValues[7]
                    val full = status.contains("status=full") ||
                        (level == 100 && PLUGGED_AC.containsMatchIn(status))
                    if (full) lastMs = dt.atZone(zone).toInstant().toEpochMilli()
                }
                continue
            }
            val incr = INCR.find(line)
            val reset = RESET_TIME.find(line)
            val row = HIST_ROW.find(line)
            // 段结束：既无增量、无 RESET、也无历史状态行 → 视为下一段标题
            if (incr == null && reset == null && row == null) {
                inHistory = false
                continue
            }
            if (incr != null) totalMs += parseIncr(incr.value)
            if (reset != null) {
                baseMs = runCatching {
                    LocalDateTime.parse(reset.groupValues[1], HIST_DATE)
                        .atZone(zone).toInstant().toEpochMilli()
                }.getOrNull()
                totalMs = 0L
                continue
            }
            if (row != null) {
                val level = row.groupValues[1].toIntOrNull() ?: continue
                val status = row.groupValues[2]
                val full = status.contains("status=full") ||
                    (level == 100 && PLUGGED_AC.containsMatchIn(status))
                if (full) {
                    val base = baseMs ?: continue // 无 RESET 基准 → 不产出（最终返回 null）
                    lastMs = base + totalMs
                }
            }
        }
        return lastMs
    }

    /** 解析完整 batterystats 输出。任何段缺失都返回对应未知字段，绝不抛异常。 */
    fun parse(dump: String): BatteryStatsResult {
        val powerUids = HashMap<Int, Triple<Long?, Long?, Long?>>() // uid -> (total, fg, bg)
        val powerDurations = HashMap<Int, Pair<Long?, Long?>>() // uid -> (fgMs, bgMs)，HyperOS 电源行括号内时长
        var total: Long? = null
        val uids = ArrayList<UidBatteryStats>()
        val uidPos = HashMap<Int, Int>()
        var curPos = -1
        var inPower = false

        for (line in dump.lineSequence()) {
            if (POWER_HEAD.containsMatchIn(line)) {
                inPower = true
                continue
            }
            if (inPower) {
                // 空行即电源段结束（实际 HyperOS/AOSP 输出在下一个段标题前有空行）
                if (line.isBlank()) {
                    inPower = false
                    continue
                }
                val powerMatch = UID_POWER.find(line)
                if (powerMatch != null) {
                    val uid = uidOf(powerMatch.groupValues[1], powerMatch.groupValues[2])
                    if (uid != null) {
                        val mah = powerMatch.groupValues[3].toDoubleOrNull()
                            ?.let { kotlin.math.round(it).toLong() }
                        val fgbg = FG_BG.find(line)
                        val fg = fgbg?.groupValues?.get(1)?.toDoubleOrNull()
                            ?.let { kotlin.math.round(it).toLong() }
                        val bg = fgbg?.groupValues?.get(2)?.toDoubleOrNull()
                            ?.let { kotlin.math.round(it).toLong() }
                        powerUids[uid] = Triple(mah, fg, bg)
                        val timed = FG_BG_TIMED.find(line)
                        val fgMs = parseDuration(timed?.groupValues?.getOrNull(1))
                        val bgMs = parseDuration(timed?.groupValues?.getOrNull(2))
                        if (fgMs != null || bgMs != null) powerDurations[uid] = fgMs to bgMs
                    }
                    continue
                }
                val sysPower = UID_SYSTEM_POWER.find(line)
                if (sysPower != null) {
                    val uid = sysPower.groupValues[1].toIntOrNull()
                    if (uid != null) {
                        val mah = sysPower.groupValues[2].toDoubleOrNull()
                            ?.let { kotlin.math.round(it).toLong() }
                        powerUids[uid] = Triple(mah, null, null)
                    }
                    continue
                }
                val totalMatch = TOTAL_POWER.find(line)
                if (totalMatch != null) {
                    total = totalMatch.groupValues[1].toDoubleOrNull()
                        ?.let { kotlin.math.round(it).toLong() }
                    continue
                }
                if (UID_BLOCK_HEADER.containsMatchIn(line)) {
                    // 裸块头（无数值）：电源段结束，按 Uid 块处理
                    inPower = false
                } else if (UID_POWER_MALFORMED.containsMatchIn(line) || TOTAL_POWER_MALFORMED.containsMatchIn(line)) {
                    // 畸形 Uid/Total 行（有内容但非数值）：容错，留在段内
                    continue
                } else if (line.isNotBlank() && !line.first().isWhitespace()) {
                    // 顶格新段标题：电源段结束
                    inPower = false
                } else {
                    // 缩进的明细子行（cpu=... / (on battery...) 等）跳过，不能因此提前结束电源段
                    continue
                }
            }
            val blockMatch = UID_BLOCK.find(line)
            if (blockMatch != null) {
                val uid = uidOf(blockMatch.groupValues[1], blockMatch.groupValues[2]) ?: continue
                val pos = uidPos.getOrElse(uid) {
                    uids.add(UidBatteryStats(uid = uid, totalMah = null))
                    uidPos[uid] = uids.lastIndex
                    uids.lastIndex
                }
                curPos = pos
                continue
            }
            if (curPos >= 0) {
                val base = uids[curPos]
                FG_TIME.find(line)?.let { m ->
                    uids[curPos] = base.copy(fgMs = parseDuration(m.groupValues[1]))
                    return@let
                }
                BG_TIME.find(line)?.let { m ->
                    uids[curPos] = base.copy(bgMs = parseDuration(m.groupValues[1]))
                    return@let
                }
                if (WAKELOCK.containsMatchIn(line)) {
                    val prev = uids[curPos]
                    uids[curPos] = prev.copy(
                        wakeLockCount = (prev.wakeLockCount ?: 0) + 1,
                        wakeLockMs = (prev.wakeLockMs ?: 0L) + (parseDuration(line) ?: 0L),
                    )
                }
            }
        }

        // 合并电源段独有条目（无 Uid 块时仍产出行），并给已有行补电源段数值
        val merged = ArrayList<UidBatteryStats>(uids)
        for ((uid, power) in powerUids) {
            val pos = uidPos[uid]
            val timed = powerDurations[uid]
            if (pos != null) {
                val prev = merged[pos]
                merged[pos] = prev.copy(
                    totalMah = power.first ?: prev.totalMah,
                    fgMah = power.second ?: prev.fgMah,
                    bgMah = power.third ?: prev.bgMah,
                    fgMs = prev.fgMs ?: timed?.first,
                    bgMs = prev.bgMs ?: timed?.second,
                )
            } else {
                merged.add(
                    UidBatteryStats(
                        uid = uid,
                        totalMah = power.first,
                        fgMah = power.second,
                        bgMah = power.third,
                        fgMs = timed?.first,
                        bgMs = timed?.second,
                    )
                )
            }
        }
        return BatteryStatsResult(
            uids = merged.filter { it.uid > 0 },
            totalMah = total,
        )
    }
}
