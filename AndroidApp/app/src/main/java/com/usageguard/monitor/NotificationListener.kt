package com.usageguard.monitor

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.usageguard.data.db.UsageDao
import com.usageguard.data.repo.AppGraph
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * 通知监听（隐私约束：只记 日期/包名/次数/最近时间戳，绝不读取标题/正文/验证码/消息内容）。
 * 用户授权后系统自动绑定本服务并回调；未授权时服务不运行，页面显示「未授权」而非 0。
 */
class NotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationAccess.serviceConnected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationAccess.serviceConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        super.onNotificationPosted(sbn)
        // 只统计其他应用的通知：用量管家自身的常驻、提醒、总结、更新等通知全部不计入。
        if (sbn.packageName == packageName) return
        val dao = AppGraph.database?.usageDao() ?: return
        AppGraph.scope.launch {
            NotificationRecorder(dao).record(sbn.packageName)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        super.onNotificationRemoved(sbn)
        // 只统计“发布”，不统计移除；无需读取内容。
    }
}

/** 通知按日计数的纯记录逻辑（可单测）：按 (date, pkg) 原子累加，仅参数带包名与时间戳。 */
class NotificationRecorder(
    private val dao: UsageDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    suspend fun record(pkg: String, now: Long = System.currentTimeMillis()) {
        if (pkg.isBlank()) return
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().format(FMT)
        dao.bumpNotificationDaily(date, pkg, now)
    }

    companion object {
        private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }
}

/** 通知监听授权状态：系统「通知使用权」列表中是否包含本应用（未授权显示「未授权」）。 */
object NotificationAccess {
    /** 通知监听服务当前是否已连接（用于页面提示监听不可用）。 */
    @Volatile
    var serviceConnected: Boolean = false

    fun isAuthorized(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** 打开系统通知使用权设置页（未授权入口）。 */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                )
            )
        }
    }
}
