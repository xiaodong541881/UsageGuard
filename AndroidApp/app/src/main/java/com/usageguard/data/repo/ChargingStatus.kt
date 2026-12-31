package com.usageguard.data.repo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 充电判定纯函数（可单测）：
 * plugged != 0（接着电）或 status 为 CHARGING(2)/FULL(5) 即算充电。
 * 不使用 dumpsys 的 "Charging state:" 等非标准字段。
 */
fun isCharging(status: Int, plugged: Int): Boolean =
    plugged != 0 ||
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL

/**
 * 全 App 唯一的充电状态源：sticky 广播初始化 + 动态广播实时更新。
 * Application 启动时调用 init()；页面 ON_RESUME 可调 refresh() 兜底重读。
 */
object ChargingStatus {

    /** 当前是否在充电（含已充满但仍接着电）。 */
    val charging = MutableStateFlow(false)

    /** 当前插电类型（EXTRA_PLUGGED，0=未插电）。 */
    val plugged = MutableStateFlow(0)

    /** 当前电量百分比（0~100，-1 表示暂时读不到）。随电池广播实时更新，供首页电池卡即时刷新。 */
    val level = MutableStateFlow(-1)

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        refresh(context)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent?) = refresh(c)
        }
        val ctx = context.applicationContext
        ctx.registerReceiver(
            receiver,
            filter,
            if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Context.RECEIVER_NOT_EXPORTED else 0
        )
    }

    /** 重新读一次 sticky 电池广播（初始化 / 切回前台兜底）。 */
    fun refresh(context: Context) {
        val intent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Context.RECEIVER_NOT_EXPORTED else 0
        )
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val pl = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        plugged.value = pl
        level.value = if (rawLevel >= 0 && scale > 0) {
            (rawLevel * 100f / scale).toInt().coerceIn(0, 100)
        } else {
            -1
        }
        charging.value = isCharging(status, pl)
    }

    fun resetForTest() {
        initialized = false
        charging.value = false
        plugged.value = 0
        level.value = -1
    }
}
