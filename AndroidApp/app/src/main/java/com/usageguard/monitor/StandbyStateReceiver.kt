package com.usageguard.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import com.usageguard.data.db.StandbyRecordEntity
import com.usageguard.data.repo.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 待机耗电监测：熄屏且未充电时自动记录，亮屏或接通电源时结束。只记录电量变化，不修改系统设置。 */
class StandbyStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 冷启动/进程被系统拉起时 AppGraph 可能还没初始化，先建一次再取库，避免静默丢事件
        if (AppGraph.database == null) runCatching { AppGraph.init(context.applicationContext) }
        val dao = AppGraph.database?.usageDao() ?: return
        val action = intent.action ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefs = context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
                val autoEnabled = prefs.getBoolean("standby_auto_enabled", true)
                val level = readLevel(context)
                val charging = readCharging(context)
                val now = System.currentTimeMillis()
                when (action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        if (!autoEnabled) return@launch
                        if (charging == true) return@launch
                        val open = dao.latestOpenStandbyRecord()
                        if (open == null) {
                            dao.insertStandbyRecord(StandbyRecordEntity(startAt = now, endAt = null, startLevel = level, endLevel = null, auto = true))
                        }
                    }
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT, Intent.ACTION_POWER_CONNECTED -> {
                        val open = dao.latestOpenStandbyRecord()
                        if (open != null) {
                            dao.closeStandbyRecord(open.id, now, level)
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }
    }

    private fun readLevel(context: Context): Int? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        val l = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (l in 0..100) return l
        val sticky = runCatching { context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val raw = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (raw >= 0 && scale > 0) raw * 100 / scale else null
    }

    private fun readCharging(context: Context): Boolean? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        return runCatching { bm.isCharging }.getOrNull()
    }
}