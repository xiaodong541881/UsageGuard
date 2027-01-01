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
    const val CHANNEL_STANDBY = "usageguard_standby"
    const val CHANNEL_ALERTS = "usageguard_alerts"
    const val CHANNEL_UPDATES = "usageguard_updates"
    const val CHANNEL_REPORTS = "usageguard_reports"
    const val ID_REPORT = 7500
    const val ID_MONITOR = 7301
    const val ID_STANDBY = 7304
    const val ID_ALERT = 7302
    const val ID_UPDATE = 7303
    const val ID_USAGE_LIMIT = 7400
    const val ACTION_STOP = "com.usageguard.action.STOP_MONITOR"
    const val ACTION_OPEN_UPDATE_INSTALL = "com.usageguard.action.OPEN_UPDATE_INSTALL"

    /** 常驻开关当前值（与 MonitorManager 的 PREFS / KEY_NOTIFY_PERSISTENT 同键，避免跨包依赖）。 */
    fun persistentEnabled(context: Context): Boolean =
        context.getSharedPreferences("usageguard_monitor", Context.MODE_PRIVATE)
            .getBoolean("notify_persistent", true)

    /** 常驻开关打开时的通道重要性：IMPORTANCE_MIN 只在通知栏/锁屏显示，不在状态栏显示图标。 */
    private val IMPORTANCE_ON = NotificationManager.IMPORTANCE_MIN

    private fun ensureStatusChannel(
        nm: NotificationManager,
        id: String,
        name: String,
    ) {
        val current = runCatching { nm.getNotificationChannel(id) }.getOrNull()
        if (current != null && current.importance == IMPORTANCE_ON) return
        if (current != null) runCatching { nm.deleteNotificationChannel(id) }
        runCatching {
            nm.createNotificationChannel(
                NotificationChannel(id, name, IMPORTANCE_ON).apply {
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
            )
        }
    }

    /**
     * 常驻开关打开时确保「监控状态」「待机监测状态」两个通道存在且为 MIN（通知栏 / 锁屏可见，无状态栏图标）。
     * 关闭时不再靠把通道重要性改成 NONE 隐藏通知（前台服务通知系统仍会显示），
     * 而是由调用方直接取消通知并让待机服务退出前台。
     */
    fun applyStatusChannels(context: Context, enabled: Boolean) {
        if (!enabled) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureStatusChannel(nm, CHANNEL_MONITOR, "监控状态")
        ensureStatusChannel(nm, CHANNEL_STANDBY, "待机监测状态")
    }

    /** 常驻开关打开时确保待机通道为 MIN；关闭时不做通道改写。 */
    fun applyStandbyChannel(context: Context, enabled: Boolean) {
        if (!enabled) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureStatusChannel(nm, CHANNEL_STANDBY, "待机监测状态")
    }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        applyStatusChannels(context, persistentEnabled(context))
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

    private fun canNotify(context: Context, channelId: String? = null): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (channelId != null) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = runCatching { nm?.getNotificationChannel(channelId) }.getOrNull()
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    /** 监控运行期间的常驻状态通知（含「停止监控」动作）。 */
    @SuppressLint("MissingPermission")
    fun postMonitorStatus(context: Context, text: String) {
        if (!persistentEnabled(context)) {
            clearMonitorStatus(context)
            return
        }
        applyStatusChannels(context, true)
        if (!canNotify(context, CHANNEL_MONITOR)) {
            clearMonitorStatus(context)
            return
        }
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
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .addAction(R.drawable.ic_notification, "停止监控", stop)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_MONITOR, n) }
    }

    /** 常驻开关打开但监控与待机都没有运行时的提示（开关打开后马上显示，启动监控后改为运行状态）。 */
    @SuppressLint("MissingPermission")
    fun postMonitorIdleStatus(context: Context) {
        if (!persistentEnabled(context)) {
            clearMonitorStatus(context)
            return
        }
        applyStatusChannels(context, true)
        if (!canNotify(context, CHANNEL_MONITOR)) {
            clearMonitorStatus(context)
            return
        }
        val open = PendingIntent.getActivity(
            context, 2,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("用量管家监控未运行")
            .setContentText("监控未运行，可在应用内重新开启")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_MONITOR, n) }
    }

    fun clearMonitorStatus(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_MONITOR) }
    }

    /** 待机耗电监测前台服务的常驻通知（独立通道，随常驻开关显隐；点击打开应用）。 */
    @SuppressLint("MissingPermission")
    fun standbyStatusNotification(context: Context, text: String): android.app.Notification {
        val open = PendingIntent.getActivity(
            context, 7,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_STANDBY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("待机耗电监测运行中")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    fun clearStandbyStatus(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_STANDBY) }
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
