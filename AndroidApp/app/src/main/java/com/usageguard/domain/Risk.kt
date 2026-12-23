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
    const val HIGH_SCORE_CUTOFF = 60          // ≥60 计入"风险应用数量"
    const val NIGHT_START_HOUR = 0
    const val NIGHT_END_HOUR = 5              // [0:00, 5:00)
    const val DUP_WINDOW_MS = 5 * 60_000L     // 高频判定窗口：5 分钟
    const val DUP_THRESHOLD = 3               // 窗口内 ≥3 次
    const val HIGH_FREQ_BONUS = 8             // 第 3 次起每次 +8
    const val NIGHT_BONUS = 10                // 深夜调用敏感权限每次 +10
    const val BACKEND_RATIO_THRESHOLD = 0.7   // 长期后台 >70%
    const val BACKEND_MIN_MS = 30 * 60_000L   // 后台时长下限 30 分钟
    const val BACKEND_BONUS = 10              // 单应用单日封顶 +10
    const val RARE_PERMISSION_BONUS = 5       // 每类非常用权限 +5

    /** 后台调用敏感权限分值：定位/相机/麦克风 +15，通讯录/短信 +12，其他敏感 +8。 */
    val SENSITIVE_OP_POINTS: Map<String, Int> = mapOf(
        "FINE_LOCATION" to 15, "COARSE_LOCATION" to 15,
        "CAMERA" to 15, "RECORD_AUDIO" to 15,
        "READ_CONTACTS" to 12, "READ_SMS" to 12, "RECEIVE_SMS" to 12, "SEND_SMS" to 12,
    )
    const val OTHER_SENSITIVE_POINTS = 8
    val OTHER_SENSITIVE_OPS = setOf(
        "ACCESS_BACKGROUND_LOCATION", "READ_PHONE_STATE",
        // 设备标识类（与揪咪实时监控口径一致）：后台读取一律 +8。
        "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", "READ_DEVICE_IDENTIFIERS", "READ_PHONE_NUMBERS",
    )

    /** 非常用权限（申请即 +5）：短信/通话记录/身体传感器/管理所有文件。 */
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
        for (e in events) {
            if (!RiskRules.isSensitive(e.op)) continue
            val name = RiskRules.opDisplayName(e.op)
            if (!e.foreground) {
                out += AbnormalEvent(e.pkg, AbnormalType.BACKGROUND, e.timestamp, "后台调用$name")
            }
            val hour = Instant.ofEpochMilli(e.timestamp).atZone(zone).hour
            if (hour in RiskRules.NIGHT_START_HOUR until RiskRules.NIGHT_END_HOUR) {
                out += AbnormalEvent(e.pkg, AbnormalType.NIGHT, e.timestamp, "深夜调用$name")
            }
        }
        // 高频：同一 pkg+op 相邻事件间隔 ≤ 窗口，成组 ≥3 次 → 每组记一条（仅敏感权限）
        for ((key, group) in events
            .sortedBy { it.timestamp }
            .groupBy { it.pkg to it.op }) {
            if (!RiskRules.isSensitive(key.second)) continue
            val runs = splitRuns(group)
            for (run in runs) {
                if (run.size >= RiskRules.DUP_THRESHOLD) {
                    val name = RiskRules.opDisplayName(key.second)
                    out += AbnormalEvent(
                        key.first, AbnormalType.HIGH_FREQUENCY, run.first().timestamp,
                        "5分钟内调用$name ${run.size}次"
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

    data class DailyUsage(val foregroundMs: Long, val totalDeviceMs: Long)

    fun compute(
        events: List<AppOpsAccessEvent>,
        dailyUsage: DailyUsage?,
        rarePermissionCategories: Set<String>,
        isSystemApp: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ScoreResult {
        if (isSystemApp) return ScoreResult(0, RiskLevel.NORMAL, emptyList(), emptyList())
        var score = 0
        // 账单按名称聚合：name -> (次数, 总分, 首次触发时间)
        val billAgg = LinkedHashMap<String, Triple<Int, Int, Long>>()
        val abnormal = ArrayList<AbnormalEvent>()

        fun addBill(name: String, count: Int, points: Int, ts: Long) {
            score += points
            val cur = billAgg[name]
            billAgg[name] = if (cur == null) Triple(count, points, ts) else Triple(cur.first + count, cur.second + points, cur.third)
        }

        // 1) 后台调用敏感权限
        for (e in events) {
            if (!e.foreground && RiskRules.isSensitive(e.op)) {
                val name = RiskRules.opDisplayName(e.op)
                addBill("后台调用$name", 1, RiskRules.sensitivePoints(e.op), e.timestamp)
            }
        }
        // 2) 深夜调用敏感权限（前台/后台都算）
        for (e in events) {
            if (!RiskRules.isSensitive(e.op)) continue
            val hour = Instant.ofEpochMilli(e.timestamp).atZone(zone).hour
            if (hour in RiskRules.NIGHT_START_HOUR until RiskRules.NIGHT_END_HOUR) {
                val name = RiskRules.opDisplayName(e.op)
                addBill("深夜调用$name", 1, RiskRules.NIGHT_BONUS, e.timestamp)
            }
        }
        // 3) 高频调用：窗口内 ≥3 次，第 3 次起每次 +8（仅敏感权限）
        for ((key, group) in events.sortedBy { it.timestamp }.groupBy { it.pkg to it.op }) {
            if (!RiskRules.isSensitive(key.second)) continue
            val run = AbnormalRule.splitRuns(group).maxByOrNull { it.size } ?: continue
            val extra = run.size - (RiskRules.DUP_THRESHOLD - 1)
            if (extra > 0) {
                val name = RiskRules.opDisplayName(key.second)
                addBill("高频调用$name", run.size, extra * RiskRules.HIGH_FREQ_BONUS, run.first().timestamp)
            }
        }
        // 4) 长期后台（近似：该应用不在前台的时间占整机活跃时间比例，>70% 且后台≥30min → +10，封顶一次）
        if (dailyUsage != null) {
            val backendMs = maxOf(0L, dailyUsage.totalDeviceMs - dailyUsage.foregroundMs)
            val ratio = if (dailyUsage.totalDeviceMs > 0) backendMs.toDouble() / dailyUsage.totalDeviceMs else 0.0
            if (ratio > RiskRules.BACKEND_RATIO_THRESHOLD && backendMs >= RiskRules.BACKEND_MIN_MS) {
                addBill("长期后台运行", 1, RiskRules.BACKEND_BONUS, 0L)
            }
        }
        // 5) 非常用权限申请（每类 +5）
        for (cat in rarePermissionCategories) {
            addBill("申请非常用权限($cat)", 1, RiskRules.RARE_PERMISSION_BONUS, 0L)
        }

        val bill = billAgg.map { (name, t) -> RiskBillItem(name, t.first, t.second, listOf(t.third)) }
        abnormal += AbnormalRule.detect(events, zone)
        return ScoreResult(score, RiskLevel.of(score), bill, abnormal)
    }
}
