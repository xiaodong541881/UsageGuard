package com.usageguard.notify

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
    const val ID_MONITOR = 7301
    const val ID_ALERT = 7302
    const val ACTION_STOP = "com.usageguard.action.STOP_MONITOR"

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
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 监控运行期间的常驻状态通知（含「停止监控」动作）。 */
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
}
