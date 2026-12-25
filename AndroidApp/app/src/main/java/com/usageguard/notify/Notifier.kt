package com.usageguard.notify

import android.annotation.SuppressLint
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.usageguard.R

/** 常驻监控状态 + 异常实时提醒。通道在 MainActivity/App 启动时创建。 */
object Notifier {
    const val CHANNEL_MONITOR = "usageguard_monitor"
    const val CHANNEL_ALERTS = "usageguard_alerts"
    const val CHANNEL_UPDATES = "usageguard_updates"
    const val CHANNEL_REPORTS = "usageguard_reports"
    const val ID_REPORT = 7500
    const val ID_MONITOR = 7301
    const val ID_ALERT = 7302
    const val ID_UPDATE = 7303
    const val ID_USAGE_LIMIT = 7400
    const val ACTION_STOP = "com.usageguard.action.STOP_MONITOR"
    const val ACTION_OPEN_UPDATE_INSTALL = "com.usageguard.action.OPEN_UPDATE_INSTALL"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MONITOR, "监控状态", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "异常提醒", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, "软件更新", NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REPORTS, "使用总结", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 监控运行期间的常驻状态通知（含「停止监控」动作）。 */
    @SuppressLint("MissingPermission")
    fun postMonitorStatus(context: Context, text: String) {
        if (!canNotify(context)) return
        val stop = PendingIntent.getBroadcast(
            context, 1,
            Intent(context, MonitorStopReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            context, 2,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("用量管家监控运行中")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(R.drawable.ic_notification, "停止监控", stop)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_MONITOR, n) }
    }

    fun clearMonitorStatus(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_MONITOR) }
    }

    /** 新检测到的后台敏感调用/异常行为提醒。 */
    @SuppressLint("MissingPermission")
    fun postAbnormalAlert(context: Context, pkgLabel: String, typeLabel: String) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, 3,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("检测到异常调用")
            .setContentText("$pkgLabel：$typeLabel")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(
                (ID_ALERT + (pkgLabel.hashCode() % 90)).coerceAtLeast(ID_ALERT),
                n,
            )
        }
    }

    /** 应用使用时长超过设定上限的提醒（只提醒，不强制拦截应用）。 */
    @SuppressLint("MissingPermission")
    fun postUsageLimitAlert(context: Context, pkgLabel: String, detail: String) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, 5,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("使用时长超限：$pkgLabel")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(
                ID_USAGE_LIMIT + (kotlin.math.abs(pkgLabel.hashCode()) % 90),
                n,
            )
        }
    }

    /** 新版本 APK 下载完成（App 在后台或已退出）时发普通通知，点击进入系统安装确认。 */
    @SuppressLint("MissingPermission")
    fun postUpdateReady(context: Context, version: String) {
        if (!canNotify(context)) return
        val intent = Intent(context, com.usageguard.ui.MainActivity::class.java).apply {
            action = ACTION_OPEN_UPDATE_INSTALL
            putExtra("update_version", version)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val open = PendingIntent.getActivity(
            context, 4, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("新版本已下载")
            .setContentText("点击安装用量管家 v$version")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_UPDATE, n) }
    }

    /** 每日 / 每周使用总结到点提醒（非常驻，点击打开应用）。 */
    @SuppressLint("MissingPermission")
    fun postReport(context: Context, title: String, text: String) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 5,
            Intent(context, com.usageguard.ui.MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_REPORTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_REPORT, n) }
    }
}
