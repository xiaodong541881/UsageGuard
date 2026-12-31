package com.usageguard.domain

import com.usageguard.data.db.BatterySnapshot
import com.usageguard.monitor.BatterySnapshotCalculator
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 电池统计纯函数（无 Android 依赖，可单测）。
 * 口径统一：耗电只按自然日快照/放电段计算（跨天隔离、充电段不计入、电量上升重置）；
 * mAh 严格口径（computed_mah 恒 null 时整机 mAh=未知），禁止把百分比差值当 mAh。
 */
object BatteryMath {

    val DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** 与"往常"（过去 N 天平均）对比的结果，供「比往常少/多 X%」文案。 */
    enum class VsKind { LESS, MORE, SAME, INSUFFICIENT }

    data class VsResult(val kind: VsKind, val percent: Int = 0) {
        val text: String
            get() = when (kind) {
                VsKind.LESS -> "比往常少 $percent%"
                VsKind.MORE -> "比往常多 $percent%"
                VsKind.SAME -> "与往常持平"
                VsKind.INSUFFICIENT -> "暂无足够历史数据"
            }
    }

    /**
     * 过去 N 天平均放电百分比（忽略 null；有效天数不足 [minDays] 返回 null=历史不足）。
     * 注意：drains 应为「过去每天」的值（不含今天），由调用方按自然日准备。
     */
    fun averageOfLast(drains: List<Int?>, days: Int = 7, minDays: Int = 3): Int? {
        val valid = drains.takeLast(days).filterNotNull()
        if (valid.size < minDays) return null
        return valid.sum() / valid.size
    }

    /** 今日 vs 过去 N 天平均：cur 或平均不可得 → INSUFFICIENT（「暂无足够历史数据」）。 */
    fun vsAverage(cur: Int?, avg: Int?): VsResult = when {
        // 平均值为 0 说明没有有效历史基线（而非“比往常多 100%”）
        cur == null || avg == null || avg <= 0 -> VsResult(VsKind.INSUFFICIENT)
        else -> {
            val pct = ((cur - avg) * 100 / avg).coerceIn(-99, 999)
            when {
                pct == 0 -> VsResult(VsKind.SAME)
                pct < 0 -> VsResult(VsKind.LESS, -pct)
                else -> VsResult(VsKind.MORE, pct)
            }
        }
    }

    /** 较昨日增减（百分点，cur-prev）；任一未知 → null（UI 显示暂无足够历史数据）。 */
    fun deltaPoints(cur: Int?, prev: Int?): Int? =
        if (cur == null || prev == null) null else cur - prev

    /** 每小时放电段（自然日快照；只累计电量下降段、充电上升不计，与 computeDayDrain 同逻辑；全充电小时为 0）。 */
    data class HourDrain(
        val hour: Int,
        /** 该小时累计掉电百分比（快照 <2 条为 null；只有充电/持平为 0）。 */
        val drainPercent: Int?,
        /** 该小时内出现过充电段（如实标注）。 */
        val charging: Boolean,
        /** 该小时是否有快照数据（false=取不到小时粒度 → 「暂无按小时数据」）。 */
        val hasData: Boolean,
    )

    fun hourDrains(snapshots: List<BatterySnapshot>, now: Long): List<HourDrain> {
        val byHour = snapshots.filter { it.ts <= now }.groupBy { it.hourId }
        return (0 until 24).map { h ->
            val rows = byHour[h].orEmpty()
            if (rows.isEmpty()) HourDrain(h, drainPercent = null, charging = false, hasData = false)
            else HourDrain(
                hour = h,
                drainPercent = BatterySnapshotCalculator.computeDayDrain(rows).percentDrain,
                charging = rows.any { it.charging },
                hasData = true,
            )
        }
    }

    /** 当日充电次数：charging false→true 转换次数。 */
    fun chargeTransitions(snapshots: List<BatterySnapshot>): Int {
        val sorted = snapshots.sortedBy { it.ts }
        var count = 0
        var prevCharging = false
        for (r in sorted) {
            if (r.charging && !prevCharging) count++
            prevCharging = r.charging
        }
        return count
    }

    /** 屏幕闲置分钟（估算）：当日已过分钟 − 应用屏幕活跃合计分钟；活跃未知 → null。 */
    fun screenIdleMinutes(elapsedMinutes: Long, fgTotalMinutes: Long?): Long? =
        if (fgTotalMinutes == null) null else (elapsedMinutes - fgTotalMinutes).coerceAtLeast(0)

    /**
     * 逐应用当日归因：累计值 − 基线 = 当日耗电。
     * 系统重置边界：当前累计 < 基线（系统重启/充满电重置 batterystats）→ 该 uid 归零并标记，
     * 禁止显示负数或异常。
     */
    data class AttributionResult(val delta: Map<Int, Long>, val resetUids: Set<Int>)

    fun dailyAttribution(baseline: Map<Int, Long>, now: Map<Int, Long>): AttributionResult {
        val delta = HashMap<Int, Long>()
        val reset = HashSet<Int>()
        for ((uid, cur) in now) {
            val base = baseline[uid]
            when {
                base == null -> delta[uid] = 0L // 首日/首次无基线：当日值未知，记 0（不误报）
                cur < base -> {
                    delta[uid] = 0L
                    reset.add(uid)
                }
                else -> delta[uid] = cur - base
            }
        }
        return AttributionResult(delta, reset)
    }

    /** 占整机百分比：uid/total×100；total 不可得 → null。 */
    fun percentOfTotal(uidMah: Long, totalMah: Long?): Int? =
        if (totalMah == null || totalMah <= 0) null
        else ((uidMah * 100) / totalMah).toInt().coerceIn(0, 100)

    /** 近 N 天按自然日补齐（缺日 null）：from 起往前 days 天，返回 (date, drain)。 */
    fun lastNDays(drains: Map<String, Int?>, from: LocalDate, days: Int): List<Pair<String, Int?>> {
        val fmt = DAY_FMT
        return (0 until days).map { i -> from.minusDays(days - 1L - i) }
            .map { d -> d.format(fmt) to drains[d.format(fmt)] }
    }
}
