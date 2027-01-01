package com.usageguard.data.repo

import android.util.Log
import com.usageguard.domain.BatteryStatsParser
import com.usageguard.domain.UidBatteryStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 直读 dumpsys batterystats 的每应用 mAh 原值（raw）与系统时钟基准。
 * 供 Repository 与电池广播接收器共用；raw 是系统在拔电时清零的原始值（「自上次拔电」口径）。
 */
object PowerDumpReader {

    private const val TAG = "BatteryUsage"

    /** 经只读通道（Root/无线/Shizuku，按当前监控方式排序）执行命令；基础模式或失败返回 null。 */
    private suspend fun runRoot(cmd: String, timeoutMs: Long = 15_000L, preferRoot: Boolean = false): String? = withContext(Dispatchers.IO) {
        if (AppGraph.monitor?.isAdvancedMode == false) return@withContext null
        runCatching {
            AppGraph.systemQuery?.rawShell(cmd, timeoutMs, preferRoot)?.takeIf { it.isNotBlank() }
        }.onFailure { Log.w(TAG, "runRoot failed: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()
    }

    /** 一次 dump 同时取回 mAh、整机总耗电与各 UID 的后台时长 / WakeLock 明细（供应用电池详情/列表展示）。 */
    data class Snapshot(
        val raw: Map<String, Double>,
        val statsByUid: Map<Int, UidBatteryStats>,
        val totalMah: Long? = null,
        /** 当前满充容量优先，缺失时用设计容量（mAh）；用于系统未提供应用 mAh 时的估算。 */
        val capacityMah: Long? = null,
    )

    @Volatile private var cachedStatsAt: Long = 0L
    @Volatile private var cachedStats: Map<Int, UidBatteryStats> = emptyMap()

    /** 最近一次成功解析到的各 UID 后台时长/WakeLock 明细；只读内存，不执行任何系统命令。 */
    fun peekStats(maxAgeMs: Long = 300_000L): Map<Int, UidBatteryStats>? {
        if (cachedStats.isEmpty()) return null
        val age = System.currentTimeMillis() - cachedStatsAt
        return if (age in 0..maxAgeMs) cachedStats else null
    }

    /** 抓 raw + 明细：同一份 --charged 文本解析，不额外起 root 进程；失败返回空。 */
    suspend fun snapshot(): Snapshot = withContext(Dispatchers.IO) {
        val text = runRoot("/system/bin/dumpsys batterystats --charged", 60_000L, preferRoot = true)
        if (text.isNullOrBlank()) {
            Log.w(TAG, "snapshot raw empty (channel unavailable or command failed)")
            return@withContext Snapshot(emptyMap(), emptyMap())
        }
        val raw = BatteryStatsParser.parseEstimatedPower(text)
        val parsed = runCatching { BatteryStatsParser.parse(text) }.getOrNull()
        val stats = parsed?.uids
            ?.filter { it.uid >= 10000 }
            ?.associateBy { it.uid }
            ?: emptyMap()
        if (raw.isEmpty()) {
            val head = text.lineSequence().take(6).joinToString(" | ").take(240)
            Log.w(TAG, "snapshot raw length=${text.length} but parsed 0 power items, head=$head")
        }
        if (stats.isNotEmpty()) {
            cachedStats = stats
            cachedStatsAt = System.currentTimeMillis()
        }
        val learned = Regex("""Last learned battery capacity:\s*([0-9]+)\s*mAh""").find(text)
            ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }
        val design = Regex("""Estimated battery capacity:\s*([0-9]+)\s*mAh""").find(text)
            ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }
            ?: Regex("""\bCapacity:\s*([0-9]+)""").find(text)
                ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }
        Snapshot(raw, stats, parsed?.totalMah, learned ?: design)
    }

    /** 抓 raw：Map<数字 UID 字符串, mAh>（--charged 原值；su 失败 / 解析不到 → 空 Map）。 */
    suspend fun rawByUid(): Map<String, Double> = withContext(Dispatchers.IO) {
        val text = runRoot("/system/bin/dumpsys batterystats --charged", 60_000L, preferRoot = true)
        if (text == null) return@withContext emptyMap()
        val map = BatteryStatsParser.parseEstimatedPower(text)
        if (map.isEmpty()) Log.w(TAG, "rawByUid raw length=${text.length} but parsed 0 items")
        map
    }

    /** 最近一次系统重置（拔电清零）时间，取 dump 的 "Start clock time"；取不到返回 null。 */
    suspend fun startClockTime(): Long? = withContext(Dispatchers.IO) {
        val text = AppGraph.systemQuery?.batteryStatsSummary() ?: return@withContext null
        BatteryStatsParser.startClockTime(text)
    }

    /** `dumpsys battery` 原文（电量/健康/温度/电压/技术/充电状态）；无通道或失败返回 null。 */
    suspend fun batteryDump(): String? = withContext(Dispatchers.IO) {
        runRoot("/system/bin/dumpsys battery", 15_000L)
    }

    /** `dumpsys batterystats --charged` 摘要（容量字段等；设备端过滤后仅数行）。 */
    suspend fun batteryStatsDump(): String? = withContext(Dispatchers.IO) {
        AppGraph.systemQuery?.batteryStatsSummary()
    }

    /** batterystats 的 Battery History 段（用于解析上次充满时间）。 */
    suspend fun fullBatteryStatsDump(): String? = withContext(Dispatchers.IO) {
        AppGraph.systemQuery?.batteryHistoryDump()
    }

    /** 当前是否插着充电器：统一读全 App 唯一的充电状态源 ChargingStatus（sticky 初始化 + 动态广播实时更新）。 */
    suspend fun pluggedNow(context: android.content.Context): Boolean =
        withContext(Dispatchers.IO) {
            ChargingStatus.refresh(context)
            ChargingStatus.plugged.value != 0
        }
}
