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

    /** su 执行命令并读全部输出（先读流再 waitFor，避免阻塞）。基础模式或失败返回 null。 */
    private suspend fun runRoot(cmd: String): String? = withContext(Dispatchers.IO) {
        if (AppGraph.monitor?.isAdvancedMode == false) return@withContext null
        runCatching {
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            val text = p.inputStream.readBytes().decodeToString()
            p.waitFor()
            text
        }.getOrNull()
    }

    /** 一次 dump 同时取回 mAh、整机总耗电与各 UID 的后台时长 / WakeLock 明细（供应用电池详情/列表展示）。 */
    data class Snapshot(
        val raw: Map<String, Double>,
        val statsByUid: Map<Int, UidBatteryStats>,
        val totalMah: Long? = null,
    )

    /** 抓 raw + 明细：同一份 --charged 文本解析，不额外起 root 进程；失败返回空。 */
    suspend fun snapshot(): Snapshot = withContext(Dispatchers.IO) {
        val text = runRoot("/system/bin/dumpsys batterystats --charged")
        Log.d(TAG, "raw length = ${text?.length ?: -1}")
        if (text.isNullOrBlank()) return@withContext Snapshot(emptyMap(), emptyMap())
        val raw = BatteryStatsParser.parseEstimatedPower(text)
        val parsed = runCatching { BatteryStatsParser.parse(text) }.getOrNull()
        val stats = parsed?.uids
            ?.filter { it.uid >= 10000 }
            ?.associateBy { it.uid }
            ?: emptyMap()
        Log.d(TAG, "parsed ${raw.size} power items, ${stats.size} uid detailed stats, total=${parsed?.totalMah}")
        Snapshot(raw, stats, parsed?.totalMah)
    }

    /** 抓 raw：Map<数字 UID 字符串, mAh>（--charged 原值；su 失败 / 解析不到 → 空 Map）。 */
    suspend fun rawByUid(): Map<String, Double> = withContext(Dispatchers.IO) {
        val text = runRoot("/system/bin/dumpsys batterystats --charged")
        Log.d(TAG, "raw length = ${text?.length ?: -1}")
        if (text == null) return@withContext emptyMap()
        val map = BatteryStatsParser.parseEstimatedPower(text)
        Log.d(TAG, "parsed ${map.size} items, top5=${map.toList().sortedByDescending { it.second }.take(5)}")
        map
    }

    /** 最近一次系统重置（拔电清零）时间，取 dump 的 "Start clock time"；取不到返回 null。 */
    suspend fun startClockTime(): Long? = withContext(Dispatchers.IO) {
        val text = runRoot("/system/bin/dumpsys batterystats") ?: return@withContext null
        BatteryStatsParser.startClockTime(text)
    }

    /** 当前是否插着充电器：统一读全 App 唯一的充电状态源 ChargingStatus（sticky 初始化 + 动态广播实时更新）。 */
    suspend fun pluggedNow(context: android.content.Context): Boolean =
        withContext(Dispatchers.IO) {
            ChargingStatus.refresh(context)
            ChargingStatus.plugged.value != 0
        }
}
