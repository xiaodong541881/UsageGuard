package com.usageguard.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.RealUsageRepository
import com.usageguard.ui.common.fmtDuration
import com.usageguard.util.Range
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 每日 / 每周使用总结的本地定时（AlarmManager，不常驻通知栏）。 */
object ReportAlarms {
    private const val PREFS = "usageguard_prefs"
    private const val REQ_DAILY = 8101
    private const val REQ_WEEKLY = 8102

    fun sync(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val dailyEnabled = prefs.getBoolean("report_daily_enabled", true)
        val weeklyEnabled = prefs.getBoolean("report_weekly_enabled", true)
        schedule(app, am, "daily", dailyEnabled, prefs.getString("report_daily_time", "22:30") ?: "22:30", REQ_DAILY, false)
        schedule(app, am, "weekly", weeklyEnabled, prefs.getString("report_weekly_time", "20:30") ?: "20:30", REQ_WEEKLY, true)
    }

    private fun parseTime(raw: String): LocalTime =
        runCatching { LocalTime.of(raw.substringBefore(":").toInt(), raw.substringAfter(":").toInt()) }
            .getOrDefault(LocalTime.of(22, 30))

    private fun nextTrigger(time: LocalTime, weekly: Boolean): Long {
        val zone = ZoneId.systemDefault()
        val now = Instant.now().atZone(zone)
        var target = now.toLocalDate().atTime(time).atZone(zone)
        if (weekly) target = target.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        if (!target.isAfter(now)) {
            target = target.plusDays(if (weekly) 7 else 1)
        }
        return target.toInstant().toEpochMilli()
    }

    private fun schedule(app: Context, am: AlarmManager?, kind: String, enabled: Boolean, timeStr: String, req: Int, weekly: Boolean) {
        val intent = Intent(app, ReportAlarmReceiver::class.java).setAction("com.usageguard.action.REPORT_$kind")
        val pi = PendingIntent.getBroadcast(app, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (am == null) return
        am.cancel(pi)
        if (!enabled) return
        val at = nextTrigger(parseTime(timeStr), weekly)
        runCatching {
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.set(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}

class ReportAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val weekly = intent.action?.endsWith("weekly") == true
                val prefs = app.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)
                val enabled = prefs.getBoolean(if (weekly) "report_weekly_enabled" else "report_daily_enabled", true)
                if (enabled) {
                    val repo = AppGraph.repository
                    val range = if (weekly) Range.WEEK else Range.TODAY
                    val now = Instant.now()
                    val home = runCatching { repo.home(range, now) }.getOrNull()
                    val apps = runCatching { repo.allApps(range, now) }.getOrNull()
                        ?.filter { it.usageMs > 0 }?.sortedByDescending { it.usageMs }?.take(3)
                    val title = if (weekly) "每周使用总结" else "每日使用总结"
                    val text = buildString {
                        if (home != null) append("屏幕使用 ${fmtDuration(home.totalUsageMs)}")
                        if (!apps.isNullOrEmpty()) {
                            if (isNotEmpty()) append("；")
                            append("最常用：")
                            append(apps.joinToString("、") { "${it.label} ${fmtDuration(it.usageMs)}" })
                        }
                        if (isEmpty()) append("点击查看本期使用报告")
                    }
                    Notifier.postReport(app, title, text)
                }
                ReportAlarms.sync(app)
            } catch (_: Throwable) {
                runCatching { ReportAlarms.sync(app) }
            } finally {
                pending.finish()
            }
        }
    }
}