package com.usageguard.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.usageguard.data.repo.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 通知栏「停止监控」动作。 */
class MonitorStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Notifier.ACTION_STOP) return
        val mon = AppGraph.monitor ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope.launch {
            Notifier.clearMonitorStatus(context)
            mon.stop()
        }
    }
}
