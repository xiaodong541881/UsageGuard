package com.usageguard.data.source

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.usageguard.domain.UsageEvent
import com.usageguard.domain.UsageEventType

/** 统一读取 UsageStatsManager 前台事件（RESUMED / PAUSED），供每日统计、按小时图表、电池窗口共用。 */
object UsageSessionReader {
    fun readEvents(context: Context, fromMs: Long, toMs: Long): List<UsageEvent> {
        if (toMs <= fromMs) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val events = runCatching { usm.queryEvents(fromMs, toMs) }.getOrNull() ?: return emptyList()
        val e = UsageEvents.Event()
        val out = ArrayList<UsageEvent>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = e.packageName ?: continue
                    out += UsageEvent(e.timeStamp, pkg, UsageEventType.RESUMED, e.className?.toString())
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    val pkg = e.packageName ?: continue
                    out += UsageEvent(e.timeStamp, pkg, UsageEventType.PAUSED, e.className?.toString())
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN,
                UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    // 这些系统事件没有包名：保留为 SCREEN_OFF 以结束前台会话，避免熄屏后时长被持续累计
                    out += UsageEvent(e.timeStamp, "", UsageEventType.SCREEN_OFF)
                }
                else -> Unit
            }
        }
        return out
    }
}