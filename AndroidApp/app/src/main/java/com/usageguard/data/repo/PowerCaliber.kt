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
)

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
fun onPlug(state: PowerState, raw: Map<String, Double>): PowerState =
    state.copy(pending = raw, lastSeen = raw)

/**
 * 拔掉充电器：
 * - level >= 100（充满后拔电）→ 清空 base / pending / armed；
 * - 否则：pending（没有则用 lastSeen 兜底，再没有则跳过）并入 base 后清空 pending；
 * 两种情况 armed 都清 false。
 */
fun onUnplug(state: PowerState, raw: Map<String, Double>, level: Int): PowerState {
    val st = state.copy(lastSeen = raw)
    if (level >= 100) return st.copy(base = emptyMap(), pending = null, armed = false)
    // 兜底取「插电时的 pending / 最近一次成功读取（本次 unplug 的 raw 不算，它是清零后的新一轮值）」
    val pending = state.pending ?: state.lastSeen ?: return st.copy(pending = null, armed = false)
    return st.copy(base = mergeMap(st.base, pending), pending = null, armed = false)
}

/** 检测到充满：清空 base / pending，armed = true（lastSeen 保留）。 */
fun onFull(state: PowerState): PowerState =
    state.copy(base = emptyMap(), pending = null, armed = true)

/**
 * 漏事件兜底（页面读取时调用）：若当前没插电但 armed 为 true 或 pending 非空，
 * 说明漏掉了拔电/充满广播 → 按拔电规则补处理（armed 清掉；pending 按 level 决定清 base 或并入 base）。
 */
fun reconcileOnRead(state: PowerState, pluggedNow: Boolean, level: Int): PowerState {
    if (pluggedNow) return state
    var st = state
    if (st.armed) st = st.copy(armed = false)
    if (st.pending != null) {
        st = if (level >= 100) st.copy(base = emptyMap(), pending = null)
        else st.copy(base = mergeMap(st.base, st.pending), pending = null)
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
    /** 本次 raw（自上次拔电，系统 batterystats 累计）各 UID 的后台时长 / WakeLock 明细；仅 unplug 口径可展示。 */
    val appStats: Map<Int, UidBatteryStats> = emptyMap(),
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
 * displayMap → 应用行列表（纯函数，可单测）：
 * 每个数字 UID 展开成其全部包（共享 UID 逐包显示同一 mAh）；
 * 占整机百分比的分母按本口径 displayMap 的合计重算；按耗电降序。
 * UID 解析失败 / 无对应包 → 跳过。
 */
fun buildPowerRows(
    display: Map<String, Double>,
    uidPkgs: Map<Int, List<String>>,
    labels: Map<String, String>,
    foreground: Map<String, Long>? = null,
    statsByUid: Map<Int, UidBatteryStats> = emptyMap(),
): List<BatteryAppRow> {
    val total = display.values.sum()
    val rows = mutableListOf<BatteryAppRow>()
    for ((uidStr, mah) in display) {
        val uid = uidStr.toIntOrNull() ?: continue
        if (uid < 10000) continue // 系统 UID 不进列表
        val pkgs = uidPkgs[uid] ?: continue
        val stat = statsByUid[uid]
        for (pkg in pkgs) {
            val mahLong = kotlin.math.round(mah).toLong()
            rows += BatteryAppRow(
                pkg = pkg,
                label = labels[pkg] ?: pkg,
                totalMah = mahLong,
                totalPercent = if (total > 0.0) kotlin.math.round(mah * 100 / total).toInt() else 0,
                fgMah = null,
                bgMah = null,
                fgMs = foreground?.get(pkg),
                bgMs = stat?.bgMs,
                wakeLockCount = stat?.wakeLockCount,
                wakeLockMs = stat?.wakeLockMs,
                sysTotalMah = mahLong,
                sysTotalPercent = if (total > 0.0) kotlin.math.round(mah * 100 / total).toInt() else 0,
            )
        }
    }
    return rows.sortedWith(
        compareByDescending<BatteryAppRow> { it.totalMah ?: 0L }.thenByDescending { it.fgMs ?: 0L }
    )
}
