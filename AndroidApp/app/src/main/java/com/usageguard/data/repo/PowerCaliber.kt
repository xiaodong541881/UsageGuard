package com.usageguard.data.repo

import com.usageguard.domain.UidBatteryStats

/**
 * 电池耗电 mAh 双口径纯逻辑（不依赖 Android 组件，可单测）。
 *
 * - unplug（自上次拔电）：dumpsys batterystats --charged 原值（系统在拔电时清零）。
 * - full（自上次充满）：App 自己跨多次充电周期累计 base + 当前 raw；
 *   只有真正充满（100% / FULL）才清零，20%→80% 充了再拔不归零。
 *
 * 状态机（power_base / power_pending / power_full_armed）在此实现；
 * prefs 读写、su 抓取、广播时机由调用方（BatteryFullChargeStore / Receiver / Repository）负责。
 */
data class PowerState(
    /** 自上次充满以来、已结束充电周期的累计基数（数字 UID → mAh）。 */
    val base: Map<String, Double> = emptyMap(),
    /** 插上充电器那一刻抓到的 raw 快照（可能为 null=没有快照）。 */
    val pending: Map<String, Double>? = null,
    /** 最近一次成功读到的 raw 快照（兜底用）。 */
    val lastSeen: Map<String, Double>? = null,
    /** 检测到充满后的标记。 */
    val armed: Boolean = false,
    /** 自上次充满以来、已结束充电周期的后台时长/WakeLock 累计基数（跨多次充电周期累计）。 */
    val baseStats: Map<Int, UidBatteryStats> = emptyMap(),
    /** 插上充电器那一刻抓到的后台时长/WakeLock 明细快照（与 pending 同周期）。 */
    val pendingStats: Map<Int, UidBatteryStats>? = null,
)

private fun addLong(a: Long?, b: Long?): Long? =
    if (a == null && b == null) null else (a ?: 0L) + (b ?: 0L)

private fun addInt(a: Int?, b: Int?): Int? =
    if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

private fun combineStat(a: UidBatteryStats?, b: UidBatteryStats?): UidBatteryStats? {
    if (a == null) return b
    if (b == null) return a
    val uid = if (a.uid >= 10000) a.uid else b.uid
    val merged = UidBatteryStats(
        uid = uid,
        totalMah = addLong(a.totalMah, b.totalMah),
        fgMah = addLong(a.fgMah, b.fgMah),
        bgMah = addLong(a.bgMah, b.bgMah),
        fgMs = addLong(a.fgMs, b.fgMs),
        bgMs = addLong(a.bgMs, b.bgMs),
        wakeLockCount = addInt(a.wakeLockCount, b.wakeLockCount),
        wakeLockMs = addLong(a.wakeLockMs, b.wakeLockMs),
    )
    return merged
}

/** 同一 UID 的后台时长 / WakeLock 明细跨充电周期相加。 */
fun mergeStatMaps(
    a: Map<Int, UidBatteryStats>,
    b: Map<Int, UidBatteryStats>,
): Map<Int, UidBatteryStats> {
    if (a.isEmpty()) return b
    if (b.isEmpty()) return a
    val out = a.toMutableMap()
    for ((uid, sb) in b) out[uid] = combineStat(out[uid], sb) ?: sb
    return out
}

/** 当前展示口径应使用的活动明细：上次拔电/刚充满回退用 raw；自上次充满用 baseStats + raw。 */
fun activityStatsFor(
    caliber: String,
    rawStats: Map<Int, UidBatteryStats>,
    baseStats: Map<Int, UidBatteryStats>,
    armed: Boolean = false,
    plugged: Boolean = false,
): Map<Int, UidBatteryStats> = when {
    caliber == "unplug" -> rawStats
    armed && plugged -> rawStats
    else -> mergeStatMaps(baseStats, rawStats)
}

/** 同 UID 的 mAh 相加，返回新 Map（b 覆盖并入 a，一方没有按 0 算）。 */
fun mergeMap(a: Map<String, Double>, b: Map<String, Double>): Map<String, Double> {
    val out = a.toMutableMap()
    for ((k, v) in b) out[k] = (out[k] ?: 0.0) + v
    return out
}

/** 自上次充满口径：base + raw 逐 UID 相加（一方没有按 0 算）。 */
fun toFullMap(base: Map<String, Double>, raw: Map<String, Double>): Map<String, Double> =
    mergeMap(base, raw)

/** 插上充电器：抓 pending 快照 + 更新 lastSeen；base / armed 不动。 */
fun onPlug(
    state: PowerState,
    raw: Map<String, Double>,
    stats: Map<Int, UidBatteryStats> = emptyMap(),
): PowerState =
    state.copy(pending = raw, lastSeen = raw, pendingStats = stats.takeIf { it.isNotEmpty() })

/**
 * 拔掉充电器：
 * - level >= 100（充满后拔电）→ 清空 base / pending / armed；
 * - 否则：pending（没有则用 lastSeen 兜底，再没有则跳过）并入 base 后清空 pending；
 * 两种情况 armed 都清 false。
 */
fun onUnplug(
    state: PowerState,
    raw: Map<String, Double>,
    level: Int,
    stats: Map<Int, UidBatteryStats> = emptyMap(),
): PowerState {
    val st = state.copy(lastSeen = raw)
    if (level >= 100) return st.copy(base = emptyMap(), pending = null, armed = false, baseStats = emptyMap(), pendingStats = null)
    // 兜底取「插电时的 pending / 最近一次成功读取（本次 unplug 的 raw 不算，它是清零后的新一轮值）」
    val pending = state.pending ?: state.lastSeen
        ?: return st.copy(pending = null, pendingStats = null, armed = false)
    val baseStats = state.pendingStats?.let { mergeStatMaps(st.baseStats, it) } ?: st.baseStats
    return st.copy(
        base = mergeMap(st.base, pending), pending = null, armed = false,
        baseStats = baseStats, pendingStats = null,
    )
}

/** 检测到充满：清空 base / pending，armed = true（lastSeen 保留）。 */
fun onFull(state: PowerState): PowerState =
    state.copy(base = emptyMap(), pending = null, armed = true, baseStats = emptyMap(), pendingStats = null)

/**
 * 漏事件兜底（页面读取时调用）：若当前没插电但 armed 为 true 或 pending 非空，
 * 说明漏掉了拔电/充满广播 → 按拔电规则补处理（armed 清掉；pending 按 level 决定清 base 或并入 base）。
 */
fun reconcileOnRead(state: PowerState, pluggedNow: Boolean, level: Int): PowerState {
    if (pluggedNow) return state
    var st = state
    if (st.armed) st = st.copy(armed = false)
    if (st.pending != null) {
        st = if (level >= 100) st.copy(base = emptyMap(), pending = null, baseStats = emptyMap(), pendingStats = null)
        else st.copy(
            base = mergeMap(st.base, st.pending), pending = null,
            baseStats = st.pendingStats?.let { mergeStatMaps(st.baseStats, it) } ?: st.baseStats,
            pendingStats = null,
        )
    }
    return st
}

/**
 * 应用电池用量页一次 IO 读取的电源口径源数据：
 * raw=系统 --charged 解析（数字 UID → mAh）、base=power_base_json、
 * armed/plugged=状态机当前标记、uidPkgs/labels=UID→包名/标签缓存。
 */
data class PowerRawBase(
    val raw: Map<String, Double>,
    val base: Map<String, Double>,
    val armed: Boolean,
    val plugged: Boolean,
    val uidPkgs: Map<Int, List<String>>,
    val labels: Map<String, String>,
    /** 口径窗口内各包屏幕活跃（前台）时长（pkg → 毫秒）；窗口起点未知时为 null → 页面显示「未知」。 */
    val foreground: Map<String, Long>? = null,
    /** 本次 raw（自上次拔电，系统 batterystats 累计）各 UID 的后台时长 / WakeLock 明细。 */
    val appStats: Map<Int, UidBatteryStats> = emptyMap(),
    /** 系统整机估算总耗电（mAh；仅 unplug 口径同周期可用，全量「占整机」分母）。 */
    val systemTotalMah: Long? = null,
    /** 包名 → UID 映射（用于判断未计量应用是否已被共享 UID 行覆盖、避免重复展示）。 */
    val pkgToUid: Map<String, Int> = emptyMap(),
    /** 当前电池容量 mAh（优先当前满充容量，缺失时用设计容量；用于系统未提供 mAh 时估算）。 */
    val batteryCapacityMah: Long? = null,
)

/** 口径对应的统计窗口起点：unplug→上次拔电；full→上次充满；起点未知 → null（页面显示「未知」，不造假 0）。 */
fun caliberWindowStart(caliber: String, lastFullChargeAt: Long?, lastUnplugAt: Long?): Long? =
    if (caliber == "unplug") lastUnplugAt else lastFullChargeAt

/** 把一段前台会话 [resumeMs, pauseMs) 与窗口 [fromMs, toMs) 的交集累加进 out[pkg]（纯函数，可单测）。 */
fun accumulateForeground(
    out: MutableMap<String, Long>,
    pkg: String,
    resumeMs: Long,
    pauseMs: Long,
    fromMs: Long,
    toMs: Long,
) {
    val start = maxOf(resumeMs, fromMs)
    val end = minOf(pauseMs, toMs)
    if (end > start) out[pkg] = (out[pkg] ?: 0L) + (end - start)
}

/**
 * 口径 → 显示 Map（纯函数，可单测）：
 * - unplug（自上次拔电）→ raw 原值；
 * - full（自上次充满）→ base + raw；armed 且当前仍插着电（刚充满还没拔）→ 空（显示 0）。
 */
fun displayMapFor(
    caliber: String,
    raw: Map<String, Double>,
    base: Map<String, Double>,
    armed: Boolean = false,
    plugged: Boolean = false,
): Map<String, Double> = when {
    caliber == "unplug" -> raw
    armed && plugged -> emptyMap()
    else -> toFullMap(base, raw)
}

/** 首页「应用活动（耗电估算）」实际展示口径与数据：刚充满插电时回退展示「上次拔电」累计并标明口径。 */
data class AppActivityDisplay(
    val caliber: String,
    val map: Map<String, Double>,
    val fallbackFromFull: Boolean,
)

fun resolveAppActivityDisplay(
    caliber: String,
    raw: Map<String, Double>,
    base: Map<String, Double>,
    armed: Boolean = false,
    plugged: Boolean = false,
): AppActivityDisplay = when {
    caliber == "unplug" -> AppActivityDisplay("unplug", raw, false)
    armed && plugged -> AppActivityDisplay("unplug", raw, true)
    else -> AppActivityDisplay("full", toFullMap(base, raw), false)
}

/**
 * displayMap + 候选应用 → 应用行列表（纯函数，可单测）：
 * - 候选集 = 有 mAh 的 UID ∪ 窗口内有真实前台使用的应用（extraPkgs，未计量保留为 null，不伪造 0）；
 * - 共享 UID 作为一个耗电归属单元展示一行（名称用「/」合并），不重复累加同一份 mAh；
 * - 占整机百分比：优先用系统整机估算 mAh 作分母；拿不到时回退已统计合计并标记 percentWholeDevice=false（UI 显示「占已统计」）；
 * - 按耗电降序，未计量应用排在有数值应用之后，再按屏幕活跃降序。
 */
fun buildPowerRows(
    display: Map<String, Double>,
    uidPkgs: Map<Int, List<String>>,
    labels: Map<String, String>,
    foreground: Map<String, Long>? = null,
    statsByUid: Map<Int, UidBatteryStats> = emptyMap(),
    systemTotalMah: Long? = null,
    extraPkgs: Set<String> = emptySet(),
    pkgToUid: Map<String, Int> = emptyMap(),
    /** 电池容量 mAh（优先当前满充容量，缺失时用设计容量）；为 null 时无法按容量估算。 */
    batteryCapacityMah: Long? = null,
): List<BatteryAppRow> {
    val validDisplay = display.filter { (uidStr, _) ->
        val uid = uidStr.toIntOrNull()
        uid != null && uid >= 10000 && !uidPkgs[uid].isNullOrEmpty()
    }
    val displayTotal = validDisplay.values.sum()
    val wholeTotal = systemTotalMah?.takeIf { it > 0L }?.toDouble()
    val pctBase = wholeTotal ?: displayTotal
    val percentIsWhole = wholeTotal != null
    val rows = mutableListOf<BatteryAppRow>()
    val handledPkgs = mutableSetOf<String>()
    val handledUids = mutableSetOf<Int>()

    for ((uidStr, mah) in validDisplay) {
        val uid = uidStr.toIntOrNull() ?: continue
        val pkgs = uidPkgs[uid] ?: continue
        val pkgFirst = pkgs.firstOrNull() ?: continue
        val stat = statsByUid[uid]
        val mahLong = kotlin.math.round(mah).toLong()
        val pct = if (pctBase > 0.0) kotlin.math.round(mah * 100 / pctBase).toInt() else 0
        val groupLabel = pkgs.map { labels[it] ?: it }.distinct().joinToString(" / ")
        val groupFg = if (foreground != null && pkgs.any { foreground.containsKey(it) }) {
            pkgs.sumOf { foreground[it] ?: 0L }
        } else null
        rows += BatteryAppRow(
            pkg = pkgFirst,
            label = groupLabel,
            totalMah = mahLong,
            totalPercent = pct,
            fgMah = null,
            bgMah = null,
            fgMs = groupFg,
            bgMs = stat?.bgMs,
            wakeLockCount = stat?.wakeLockCount,
            wakeLockMs = stat?.wakeLockMs,
            sysTotalMah = mahLong,
            sysTotalPercent = pct,
            percentWholeDevice = percentIsWhole,
            groupPkgs = pkgs,
        )
        handledPkgs += pkgs
        handledUids += uid
    }

    // 窗口内有真实使用但系统未给出估算耗电的应用：优先按电量百分比 × 电池容量估算并标注「估算」，无法估算时保留未知，不编造 0
    val unmeasured = (extraPkgs + (foreground?.keys ?: emptySet()))
        .filter { it.isNotBlank() && it !in handledPkgs }
        .distinct()
    val totalFgAcross = foreground?.values?.sumOf { it } ?: rows.sumOf { it.fgMs ?: 0L }
    val usedMahForEstimate = wholeTotal ?: displayTotal
    val deviceUsedPercent = batteryCapacityMah?.takeIf { it > 0L }?.let { cap ->
        if (usedMahForEstimate > 0.0) usedMahForEstimate * 100.0 / cap else 0.0
    }
    for (pkg in unmeasured) {
        val uid = pkgToUid[pkg]
        // 已由共享 UID 行统一展示（避免同一份耗电重复成多行）则跳过
        val occupied = uid != null && uid in handledUids
        if (occupied) continue
        val fg = foreground?.get(pkg)
        val estMah: Long? = if (deviceUsedPercent != null && batteryCapacityMah != null && batteryCapacityMah > 0L &&
            fg != null && fg > 0L && totalFgAcross > 0L && usedMahForEstimate > 0.0
        ) {
            val share = fg.toDouble() / totalFgAcross.toDouble()
            kotlin.math.round(deviceUsedPercent * share / 100.0 * batteryCapacityMah).toLong().coerceAtLeast(1L)
        } else null
        val estPct = estMah?.let { m ->
            if (pctBase > 0.0) kotlin.math.round(m * 100 / pctBase).toInt() else null
        }
        rows += BatteryAppRow(
            pkg = pkg,
            label = labels[pkg] ?: pkg,
            totalMah = estMah,
            totalPercent = estPct,
            fgMah = null,
            bgMah = null,
            fgMs = fg,
            bgMs = uid?.let { statsByUid[it]?.bgMs },
            wakeLockCount = uid?.let { statsByUid[it]?.wakeLockCount },
            wakeLockMs = uid?.let { statsByUid[it]?.wakeLockMs },
            sysTotalMah = null,
            sysTotalPercent = null,
            percentWholeDevice = percentIsWhole,
            groupPkgs = listOf(pkg),
            estimated = estMah != null,
        )
    }
    return rows.sortedWith(
        compareByDescending<BatteryAppRow> { it.totalMah != null }
            .thenByDescending { it.totalMah ?: 0L }
            .thenByDescending { it.fgMs ?: 0L }
            .thenBy { it.label }
    )
}
