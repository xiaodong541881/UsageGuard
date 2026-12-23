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
            val pkg = e.packageName ?: continue
            val type = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageEventType.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageEventType.PAUSED
                else -> null
            } ?: continue
            out += UsageEvent(e.timeStamp, pkg, type)
        }
        return out
    }
}