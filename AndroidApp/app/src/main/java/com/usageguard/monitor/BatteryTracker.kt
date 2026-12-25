package com.usageguard.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.usageguard.data.db.BatterySnapshot
import com.usageguard.data.db.UsageDao
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.BatteryFullChargeStore
import com.usageguard.data.repo.PowerDumpReader
import com.usageguard.data.repo.PowerState
import com.usageguard.data.repo.isCharging
import com.usageguard.data.repo.onFull
import com.usageguard.data.repo.onPlug
import com.usageguard.data.repo.onUnplug
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * 电池状态快照采集：监听 ACTION_BATTERY_CHANGED（粘性广播），逐次追加 battery_snapshot。
 * charging / plug_type 随行记录，供放电段算法判断；computed_mah 严格保持毫安时口径，
 * 容量不可得时留 null（未知/估算），禁止把百分比差值写入。
 *
 * 同时维护电池耗电 mAh 双口径状态机（power_* prefs）：
 *  - ACTION_POWER_CONNECTED → onPlug：抓 raw 存 power_pending_json（不动 base）；
 *  - ACTION_POWER_DISCONNECTED → onUnplug：level==100 清 base/pending；否则 pending 并入 base；
 *  - 充满（ACTION_BATTERY_CHANGED 判定）→ onFull：清 base/pending + armed=true + 写 last_full_charge_ms；
 *    仅在「非满电 → 充满」跳变时触发一次，避免满电广播重复覆盖上次充满时间；
 *  - ACTION_BATTERY_CHANGED 的 EXTRA_PLUGGED 跳变作为 POWER_* 广播缺失时的兜底；
 *  - 读 raw 失败一律不改状态。
 */
class BatteryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BATTERY_CHANGED -> onBatteryChanged(context, intent)
            Intent.ACTION_POWER_CONNECTED -> {
                lastPlugged = 1
                AppGraph.scope.launch { onPlugEvent(context.applicationContext) }
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                lastPlugged = 0
                lastFull = false
                AppGraph.scope.launch { onUnplugEvent(context.applicationContext) }
            }
        }
    }

    private fun onBatteryChanged(context: Context, intent: Intent) {
        // 充满 → onFull：仅在「非满电 → 充满」跳变时触发一次（清 base/pending + armed=true + 写 last_full_charge_ms）。
        // 满电状态期间系统会持续发 ACTION_BATTERY_CHANGED，若每次都触发会把上次充满时间反复刷成当前时间；
        // 进程重启后若 prefs 已是 armed 也视为已处理，避免重复重置。
        val full = isFullCharge(intent)
        if (full) {
            val alreadyHandled = lastFull || BatteryFullChargeStore(context.applicationContext).armed()
            lastFull = true
            if (!alreadyHandled) AppGraph.scope.launch { onFullEvent(context.applicationContext) }
        } else {
            lastFull = false
        }
        // 插拔跳变检测（POWER_* 广播缺失时的兜底；已在 POWER_* 分支处理过的不会再触发）
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val prev = lastPlugged
        lastPlugged = plugged
        if (prev != null && prev != plugged) {
            if (plugged != 0) AppGraph.scope.launch { onPlugEvent(context) }
            else AppGraph.scope.launch { onUnplugEvent(context) }
        }
        // 快照采集（原有逻辑）
        val dao = AppGraph.database?.usageDao() ?: return
        AppGraph.scope.launch {
            BatteryRecorder(dao).record(intent)
        }
    }

    /** 插上充电器：抓 raw 存 pending + lastSeen；base / armed 不动。raw 失败不改任何状态。 */
    private suspend fun onPlugEvent(context: Context) {
        val store = BatteryFullChargeStore(context)
        val snap = PowerDumpReader.snapshot()
        if (snap.raw.isEmpty()) return
        store.saveState(onPlug(store.fullState(), snap.raw, snap.statsByUid))
    }

    /** 拔掉充电器：记录拔电时间；level==100 清 base/pending；否则 pending（兜底 lastSeen）并入 base。 */
    private suspend fun onUnplugEvent(context: Context) {
        val store = BatteryFullChargeStore(context)
        val now = System.currentTimeMillis()
        store.saveLastUnplugMs(now)
        val level = currentLevel(context)
        val snap = PowerDumpReader.snapshot()
        val raw = snap.raw
        if (raw.isEmpty()) {
            // 读 raw 失败：只记拔电时间；level==100 仍按充满后拔电清状态（level 来自粘性广播，不依赖 raw）
            if (level >= 100) {
                store.saveState(
                    PowerState(
                        base = emptyMap(), pending = null, lastSeen = store.lastSeen(), armed = false,
                        baseStats = emptyMap(), pendingStats = null,
                    )
                )
                if (store.read() == null) store.save(now)
            }
            return
        }
        store.saveState(onUnplug(store.fullState(), raw, level, snap.statsByUid))
        if (level >= 100 && store.read() == null) store.save(now)
    }

    /** 检测到充满：清 base/pending + armed=true + 覆盖写 last_full_charge_ms。 */
    private suspend fun onFullEvent(context: Context) {
        val store = BatteryFullChargeStore(context)
        val now = System.currentTimeMillis()
        store.save(now)
        store.saveState(onFull(store.fullState()))
    }

    companion object {
        @Volatile
        private var lastPlugged: Int? = null
        /** 上一次广播是否已判定为充满（状态跳变去重用，避免满电广播重复刷新上次充满时间）。 */
        @Volatile
        private var lastFull: Boolean = false

        /** 测试复位：清空进程内插拔/充满状态。 */
        fun resetForTest() {
            lastPlugged = null
            lastFull = false
        }
    }
}

/** 当前电量百分比（读系统粘性电池广播；失败返回 0）。 */
fun currentLevel(context: Context): Int {
    val intent = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull() ?: return 0
    val levelRaw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    if (levelRaw < 0 || scale <= 0) return 0
    return (levelRaw * 100 / scale).coerceIn(0, 100)
}

/** 是否达到「充满」：status=FULL；或按 EXTRA_LEVEL*100/EXTRA_SCALE 计算电量 >=100% 且正在插电（EXTRA_PLUGGED != 0）。 */
fun isFullCharge(intent: Intent): Boolean {
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    if (status == BatteryManager.BATTERY_STATUS_FULL) return true
    val levelRaw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    if (scale <= 0) return false
    val level = levelRaw * 100 / scale
    return level >= 100 && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
}

/** 电池快照记录的纯逻辑（可单测）：解析 intent → 入库；同一秒内的重复广播只记一次。 */
class BatteryRecorder(
    private val dao: UsageDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    suspend fun record(intent: Intent, now: Long = System.currentTimeMillis()) {
        if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
        val levelRaw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (levelRaw < 0 || scale <= 0) return
        val level = (levelRaw * 100 / scale).coerceIn(0, 100)
        val status = intent.getIntExtra(
            BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN
        )
        val plugType = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        // 统一充电判定（与全 App 唯一充电状态源同一纯函数）：plugged != 0 或 status 为 CHARGING/FULL
        val charging = isCharging(status, plugType)
        // 进程内去重：同一秒内的重复广播不产生重复行（静态跨实例，测试可复位）
        if (now - lastInsertTs < 1_000L) return
        lastInsertTs = now
        val zdt = Instant.ofEpochMilli(now).atZone(zone)
        val dayId = zdt.toLocalDate().format(DAY_FMT)
        dao.insertBatterySnapshot(
            BatterySnapshot(
                dayId = dayId, hourId = zdt.hour, ts = now,
                level = level, charging = charging, plugType = plugType,
                computedMah = null, // 阶段二：容量换算/batterystats 差值未接入 → 一律未知/估算
            )
        )
    }

    companion object {
        private val DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")

        /** 最近一次入库时间（进程内；跨实例共享保证接收器单例去重生效）。 */
        private var lastInsertTs = 0L

        /** 测试复位：清空进程内去重状态。 */
        fun resetForTest() {
            lastInsertTs = 0L
        }
    }
}

/** 放电段算法（纯函数，可单测）：
 *  只按电量下降累计；充电段（charging=true）与电量上升都重置放电段起点；
 *  数据不足（无下降段 / 快照太少）返回未知，禁止 max-min 猜测。
 */
object BatterySnapshotCalculator {

    data class DrainResult(
        /** 累计放电百分比（0-100，按下降段累加；未知为 null）。 */
        val percentDrain: Int? = null,
        /** 是否“估算”（充电段内部分下降按段计，非实测）。 */
        val estimated: Boolean = false,
        /** 毫安时（严格口径；容量/batterystats 不可得时为 null=未知）。 */
        val computedMah: Long? = null,
        /** 信息缺失原因（null=可计算）。 */
        val reason: String? = null,
    )

    /**
     * 输入某日已按 ts 排序的快照，返回当日累计放电。
     * - 充电段：快照 charging=true → 重置段起点（此前放电不计入结果）。
     * - 电量上升：视为换电/校准 → 重置段起点，不计入。
     * - 电量下降：若处于放电段，累加 (prev - cur)。
     * - 全程充电或下降段为空 → 未知（reason 说明）。
     */
    fun computeDayDrain(snapshots: List<BatterySnapshot>): DrainResult {
        if (snapshots.size < 2) {
            return DrainResult(reason = "快照不足（${snapshots.size} 条）")
        }
        val sorted = snapshots.sortedBy { it.ts }
        var totalDrop = 0
        var inDischargeSegment = false
        var sawCharge = false
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            if (cur.charging) {
                // 充电段：重置放电段起点
                inDischargeSegment = false
                sawCharge = true
                continue
            }
            if (cur.level >= prev.level) {
                // 电量上升（或持平）：重置起点
                inDischargeSegment = false
                continue
            }
            inDischargeSegment = true
            totalDrop += prev.level - cur.level
        }
        if (totalDrop == 0) {
            return DrainResult(reason = if (sawCharge) "当日处于充电段，无放电记录" else "当日无放电记录")
        }
        // 充电段后存在放电段 → 估算（段起点重置，未覆盖充电期间未知变化）
        val estimated = sawCharge
        return DrainResult(
            percentDrain = totalDrop.coerceAtMost(100),
            estimated = estimated,
            computedMah = null, // 容量换算未接入前保持未知
        )
    }
}
