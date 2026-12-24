package com.usageguard.data.repo

import android.content.Context
import android.content.pm.PackageManager
import com.usageguard.data.source.UsageStatsCollector
import com.usageguard.notify.Notifier
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 应用使用限制：超过当日设定时长后发通知提醒（只提醒，不强制拦截应用）。
 * 每日每个应用最多提醒一次；免打扰时段内不提醒，时段结束后再提醒。
 */
object UsageLimitReminder {
    private const val PREFS = "usageguard_usage_limit_notify"
    private const val KEY_PREFIX = "notified_"

    /** 当日实际生效的限额（毫秒）：周末按「节假日」规则（不识别法定调休）；未设置对应项时回退「每日」。 */
    fun effectiveLimitMs(config: UsageLimitConfig, date: LocalDate): Long? {
        if (!config.enabled) return null
        val weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
        val specific = if (weekend) config.holidayMs else config.workdayMs
        val value = specific ?: config.dailyMs
        return value?.takeIf { it > 0L }
    }

    fun formatMinutes(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(1L)
        return if (totalMin >= 60L) "${totalMin / 60}小时${totalMin % 60}分" else "${totalMin}分钟"
    }

    suspend fun checkAndNotify(
        context: Context,
        now: Long = System.currentTimeMillis(),
        quietNow: () -> Boolean = { false },
    ) = withContext(Dispatchers.IO) {
        if (quietNow()) return@withContext
        val app = context.applicationContext
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val store = AppUsageLimitStore(app)
        val limits = store.all().filter { (_, cfg) -> effectiveLimitMs(cfg, day) != null }
        if (limits.isEmpty()) return@withContext
        val today = day.toString()
        val usage = UsageStatsCollector(app).collectDailyUsage(1, zone)
            .filter { it.date == today }
            .associateBy { it.pkg }
        val notifyPrefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = KEY_PREFIX + today
        val already = (notifyPrefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        var changed = false
        for ((pkg, cfg) in limits) {
            if (pkg in already) continue
            val limitMs = effectiveLimitMs(cfg, day) ?: continue
            val usedMs = usage[pkg]?.foregroundMs ?: 0L
            if (usedMs < limitMs) continue
            val label = runCatching {
                val pm = app.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            Notifier.postUsageLimitAlert(
                app,
                label,
                "今日已使用 ${formatMinutes(usedMs)}，超过设定上限 ${formatMinutes(limitMs)}",
            )
            already.add(pkg)
            changed = true
        }
        if (changed) {
            // 只保留今天的记录，避免跨天累积
            val editor = notifyPrefs.edit()
            for (k in notifyPrefs.all.keys) if (k.startsWith(KEY_PREFIX) && k != key) editor.remove(k)
            editor.putStringSet(key, already).apply()
        }
    }
}