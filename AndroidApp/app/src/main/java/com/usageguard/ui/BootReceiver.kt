package com.usageguard.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.usageguard.data.repo.AppGraph

/** 开机自启：系统开机广播后恢复监控（受设置页「监控自启」开关控制）。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        // 应用进程可能尚未初始化，先建仓库与监控再按偏好自启。
        AppGraph.init(context.applicationContext)
        AppGraph.monitor?.autoStartIfNeeded()
        // 待机监测前台服务同样需要开机恢复（开机广播允许启动前台服务）
        com.usageguard.monitor.StandbyMonitorService.ensureRunning(context.applicationContext)
    }
}
