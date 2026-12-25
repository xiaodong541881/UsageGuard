package com.usageguard.domain

import com.usageguard.data.source.AppOpsAccessEvent
import com.usageguard.data.source.AppOpsParser
import java.time.Instant
import java.time.ZoneId

/** 风险等级（PRD：0-19🟢 20-39🟡 40-59🟠 60-79🔴 80-100🟣）。 */
enum class RiskLevel(val label: String, val colorHex: String, val minScore: Int) {
    NORMAL("正常", "#22A06B", 0),
    ATTENTION("关注", "#D9A406", 20),
    CAUTION("警惕", "#F08C00", 40),
    HIGH("高风险", "#E5484D", 60),
    DANGEROUS("极危险", "#8E4EC6", 80);

    companion object {
        fun of(score: Int): RiskLevel = when {
            score >= 80 -> DANGEROUS
            score >= 60 -> HIGH
            score >= 40 -> CAUTION
            score >= 20 -> ATTENTION
            else -> NORMAL
        }
    }
}

enum class AbnormalType(val label: String) {
    BACKGROUND("后台调用"), NIGHT("深夜调用"), HIGH_FREQUENCY("高频调用")
}

data class AbnormalEvent(
    val pkg: String,
    val type: AbnormalType,
    val timestamp: Long,
    val detail: String,
)

data class RiskBillItem(
    val name: String,
    val count: Int,
    val points: Int,
    val sourceTimestamps: List<Long>,
)

data class ScoreResult(
    val score: Int,
    val level: RiskLevel,
    val bill: List<RiskBillItem>,
    val abnormal: List<AbnormalEvent>,
)

/** 风险分与异常规则的全部常量（PRD 附：关键口径速查）。 */
object RiskRules {
    const val MAX_SCORE = 100                 // 总分封顶
    const val HIGH_SCORE_CUTOFF = 60          // ≥60 计入"风险应用数量"
    const val NIGHT_START_HOUR = 0
    const val NIGHT_END_HOUR = 5              // [0:00, 5:00)
    const val DUP_WINDOW_MS = 5 * 60_000L     // 高频判定窗口：5 分钟
    const val DUP_THRESHOLD = 3               // 窗口内 ≥3 次
    const val HIGH_FREQ_RUN_BONUS = 4         // 每组异常高频只 +4，不再按超出次数无限叠加
    const val HIGH_FREQ_DAILY_CAP = 8         // 高频每天封顶 +8
    const val HIGH_FREQ_CAP = 12              // 高频整段统计封顶 +12
    const val NIGHT_BONUS = 10                // 深夜无人后台调用敏感权限 +10
    const val NIGHT_DAILY_CAP = 10            // 深夜每天封顶 +10
    const val NIGHT_CAP = 20                  // 深夜整段统计封顶 +20
    const val OP_DAILY_CAP = 20               // 同一敏感权限每天封顶 +20
    const val BACKGROUND_CAP = 45             // 后台敏感调用整段统计封顶 +45
    const val BACKEND_RATIO_THRESHOLD = 0.7   // 真实后台占比 >70%
    const val BACKEND_MIN_MS = 30 * 60_000L   // 真实后台时长下限 30 分钟
    const val BACKEND_BONUS = 10              // 单应用封顶 +10；无真实后台数据不计分
    const val RARE_PERMISSION_BONUS = 1       // 非常用权限只轻量提示
    const val RARE_PERMISSION_CAP = 4         // 非常多权限合计最多 +4

    /** 后台调用敏感权限分值：定位/相机/麦克风 +15，通讯录/短信 +12，其他敏感 +8。 */
    val SENSITIVE_OP_POINTS: Map<String, Int> = mapOf(
        "FINE_LOCATION" to 15, "COARSE_LOCATION" to 15,
        "CAMERA" to 15, "RECORD_AUDIO" to 15,
        "READ_CONTACTS" to 12, "READ_SMS" to 12, "RECEIVE_SMS" to 12, "SEND_SMS" to 12,
    )
    const val OTHER_SENSITIVE_POINTS = 8
    val OTHER_SENSITIVE_OPS = setOf(
        "ACCESS_BACKGROUND_LOCATION", "READ_PHONE_STATE",
        // 设备标识类（与实时监控口径一致）：后台读取一律 +8。
        "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", "READ_DEVICE_IDENTIFIERS", "READ_PHONE_NUMBERS",
    )

    /** 非常用权限（仅作轻量提示：每类 +1，最多 +4）：短信/通话记录/身体传感器/管理所有文件。 */
    val RARE_PERMISSION_CATEGORIES: Map<String, String> = mapOf(
        "android.permission.READ_SMS" to "短信",
        "android.permission.RECEIVE_SMS" to "短信",
        "android.permission.SEND_SMS" to "短信",
        "android.permission.READ_CALL_LOG" to "通话记录",
        "android.permission.BODY_SENSORS" to "身体传感器",
        "android.permission.MANAGE_EXTERNAL_STORAGE" to "管理所有文件",
    )

    fun sensitivePoints(op: String): Int = SENSITIVE_OP_POINTS[op] ?: OTHER_SENSITIVE_POINTS
    fun isSensitive(op: String): Boolean =
        SENSITIVE_OP_POINTS.containsKey(op) || op in OTHER_SENSITIVE_OPS

    fun opDisplayName(op: String): String = AppOpsParser.opLabel(op)
}

/**
 * 异常检测（PRD §8.5 组合规则）：
 * 后台调用敏感权限 / 深夜(0:00-5:00)调用敏感权限 / 高频(5min≥3次)调用同一权限。
 */
object AbnormalRule {
    fun detect(
        events: List<AppOpsAccessEvent>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<AbnormalEvent> {
        val out = ArrayList<AbnormalEvent>()
        val clean = events.distinctBy { Triple(it.pkg, it.op, it.timestamp) }.sortedBy { it.timestamp }
        val backgroundSensitive = clean.filter { !it.foreground && RiskRules.isSensitive(it.op) }
        for (e in backgroundSensitive) {
            val name = RiskRules.opDisplayName(e.op)
            out += AbnormalEvent(e.pkg, AbnormalType.BACKGROUND, e.timestamp, "后台调用$name")
            val hour = Instant.ofEpochMilli(e.timestamp).atZone(zone).hour
            // 只有无人时的后台深夜调用才记为异常；前台用户主动使用不算
            if (hour in RiskRules.NIGHT_START_HOUR until RiskRules.NIGHT_END_HOUR) {
                out += AbnormalEvent(e.pkg, AbnormalType.NIGHT, e.timestamp, "深夜后台调用$name")
            }
        }
        // 高频：只统计后台敏感调用；同一 pkg+op 相邻事件间隔 ≤ 窗口，成组 ≥3 次 → 每组一条
        for ((key, group) in backgroundSensitive.groupBy { it.pkg to it.op }) {
            val runs = splitRuns(group)
            for (run in runs) {
                if (run.size >= RiskRules.DUP_THRESHOLD) {
                    val name = RiskRules.opDisplayName(key.second)
                    out += AbnormalEvent(
                        key.first, AbnormalType.HIGH_FREQUENCY, run.first().timestamp,
                        "5分钟内后台调用$name ${run.size}次"
                    )
                }
            }
        }
        return out.sortedBy { it.timestamp }
    }

    /** 相邻事件间隔 ≤ 窗口则并组。 */
    fun splitRuns(sorted: List<AppOpsAccessEvent>): List<List<AppOpsAccessEvent>> {
        val runs = ArrayList<ArrayList<AppOpsAccessEvent>>()
        for (e in sorted) {
            val last = runs.lastOrNull()
            if (last != null && e.timestamp - last.last().timestamp <= RiskRules.DUP_WINDOW_MS) {
                last.add(e)
            } else {
                runs.add(arrayListOf(e))
            }
        }
        return runs
    }
}

/**
 * 风险分引擎（PRD 附：关键口径速查）。纯函数。
 * 加分项：后台敏感权限 / 深夜敏感权限 / 高频 / 长期后台 / 非常用权限申请；
 * 系统 App 不计分；常见权限不加分。
 */
object RiskEngine {

    /**
     * @param foregroundMs 应用前台使用时长
     * @param totalDeviceMs 整机前台活跃时长（仅历史兼容，不再用于推算应用后台）
     * @param backgroundMs 真实后台运行时长；null=无可靠数据，此时「长期后台运行」不计分
     */
    data class DailyUsage(
        val foregroundMs: Long,
        val totalDeviceMs: Long,
        val backgroundMs: Long? = null,
    )

    fun compute(
        events: List<AppOpsAccessEvent>,
        dailyUsage: DailyUsage?,
        rarePermissionCategories: Set<String>,
        isSystemApp: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ScoreResult {
        if (isSystemApp) return ScoreResult(0, RiskLevel.NORMAL, emptyList(), emptyList())
        var score = 0
        val billAgg = LinkedHashMap<String, Triple<Int, Int, Long>>()

        fun addBill(name: String, count: Int, points: Int, ts: Long) {
            if (points <= 0) return
            score += points
            val cur = billAgg[name]
            billAgg[name] = if (cur == null) Triple(count, points, ts)
            else Triple(cur.first + count, cur.second + points, cur.third)
        }

        // 同一访问去重（同包同权限同时间只算一次）；正常前台、用户主动调用一律不计分
        val backgroundSensitive = events
            .distinctBy { Triple(it.pkg, it.op, it.timestamp) }
            .filter { !it.foreground && RiskRules.isSensitive(it.op) }
            .sortedBy { it.timestamp }
        fun dayKey(ts: Long): java.time.LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

        // 1) 后台调用敏感权限：同一权限每天封顶 +20，后台项合计封顶 +45
        var backgroundSpent = 0
        val bgByOpDay = backgroundSensitive.groupBy { RiskRules.opDisplayName(it.op) to dayKey(it.timestamp) }
        for ((key, list) in bgByOpDay.entries.sortedWith(compareBy({ it.key.second }, { it.key.first }))) {
            if (backgroundSpent >= RiskRules.BACKGROUND_CAP) break
            val opName = key.first
            val perCall = RiskRules.sensitivePoints(list.first().op)
            val opPoints = (list.size * perCall).coerceAtMost(RiskRules.OP_DAILY_CAP)
            val allowed = opPoints.coerceAtMost(RiskRules.BACKGROUND_CAP - backgroundSpent)
            val usedCount = if (perCall > 0) (allowed / perCall).coerceAtLeast(1).coerceAtMost(list.size) else 1
            addBill("后台调用$opName", usedCount, allowed, list.first().timestamp)
            backgroundSpent += allowed
        }

        // 2) 深夜无人后台调用（仅后台，且 0:00-5:00）：每天封顶 +10，合计封顶 +20
        var nightSpent = 0
        val nightByDay = backgroundSensitive.filter {
            Instant.ofEpochMilli(it.timestamp).atZone(zone).hour in
                RiskRules.NIGHT_START_HOUR until RiskRules.NIGHT_END_HOUR
        }.groupBy { it.op to dayKey(it.timestamp) }
        for ((key, list) in nightByDay.entries.sortedWith(compareBy({ it.key.second }, { it.key.first }))) {
            if (nightSpent >= RiskRules.NIGHT_CAP) break
            val dayCap = (list.size * RiskRules.NIGHT_BONUS).coerceAtMost(RiskRules.NIGHT_DAILY_CAP)
            val allowed = dayCap.coerceAtMost(RiskRules.NIGHT_CAP - nightSpent)
            addBill("深夜后台调用${RiskRules.opDisplayName(key.first)}", 1, allowed, list.first().timestamp)
            nightSpent += allowed
        }

        // 3) 高频后台调用：5 分钟内 ≥3 次只按组加分（+4/组），每天封顶 +8，合计封顶 +12
        var highSpent = 0
        val highDaySpent = HashMap<java.time.LocalDate, Int>()
        val runsByDay = backgroundSensitive.groupBy { it.op to dayKey(it.timestamp) }
        for ((key, list) in runsByDay.entries.sortedWith(compareBy({ it.key.second }, { it.key.first }))) {
            if (highSpent >= RiskRules.HIGH_FREQ_CAP) break
            val day = key.second
            for (run in AbnormalRule.splitRuns(list)) {
                if (run.size < RiskRules.DUP_THRESHOLD) continue
                val dayUsed = highDaySpent[day] ?: 0
                if (dayUsed >= RiskRules.HIGH_FREQ_DAILY_CAP || highSpent >= RiskRules.HIGH_FREQ_CAP) break
                val allowed = RiskRules.HIGH_FREQ_RUN_BONUS
                    .coerceAtMost(RiskRules.HIGH_FREQ_DAILY_CAP - dayUsed)
                    .coerceAtMost(RiskRules.HIGH_FREQ_CAP - highSpent)
                addBill("高频后台调用${RiskRules.opDisplayName(run.first().op)}", 1, allowed, run.first().timestamp)
                highSpent += allowed
                highDaySpent[day] = dayUsed + allowed
            }
        }

        // 4) 长期后台运行：只使用真实后台运行时长；无数据不计分
        val bgMs = dailyUsage?.backgroundMs
        if (bgMs != null && bgMs >= RiskRules.BACKEND_MIN_MS) {
            val fgMs = (dailyUsage.foregroundMs).coerceAtLeast(0L)
            val total = bgMs + fgMs
            val ratio = if (total > 0) bgMs.toDouble() / total else 0.0
            if (ratio > RiskRules.BACKEND_RATIO_THRESHOLD) {
                addBill("长期后台运行", 1, RiskRules.BACKEND_BONUS, 0L)
            }
        }

        // 5) 非常用权限申请：仅作轻量提示（每类 +1，最多 +4），不与调用重复重罚
        val rareCap = rarePermissionCategories.take(RiskRules.RARE_PERMISSION_CAP)
        for (cat in rareCap) {
            addBill("申请非常用权限($cat)", 1, RiskRules.RARE_PERMISSION_BONUS, 0L)
        }

        val finalScore = score.coerceIn(0, RiskRules.MAX_SCORE)
        val bill = billAgg.map { (name, t) -> RiskBillItem(name, t.first, t.second, listOf(t.third)) }
        return ScoreResult(finalScore, RiskLevel.of(finalScore), bill, AbnormalRule.detect(events, zone))
    }
}
