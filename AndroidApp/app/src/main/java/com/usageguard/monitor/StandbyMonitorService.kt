package com.usageguard.monitor

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.usageguard.data.repo.AppGraph
import com.usageguard.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 待机耗电监测前台服务：Android 8.0+ 熄屏/亮屏广播不再投递给静态注册的接收器，
 * 只有常驻进程里的动态注册才能稳定收到 SCREEN_OFF/SCREEN_ON/POWER_CONNECTED，因此用前台服务兜住。
 * 只做两件事：动态注册 [StandbyStateReceiver]；每 15 分钟写一次心跳（供页面显示「监听中 · 上次心跳 X 分钟前」）。
 * 不修改系统设置、不采集额外隐私数据。
 */
class StandbyMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var receiver: StandbyStateReceiver? = null
    private var loop: Job? = null

    override fun onCreate() {
        super.onCreate()
        runCatching { AppGraph.init(applicationContext) }
        // 先同步通道（仅常驻打开时需要 MIN），再按常驻开关决定是否进入前台：
        // 关闭时常驻通知时以普通后台服务运行，不挂任何通知，避免前台服务通知被系统强制显示。
        val persistent = runCatching { Notifier.persistentEnabled(this) }.getOrDefault(true)
        runCatching { Notifier.ensureChannels(this) }
        if (persistent) {
            runCatching { startForegroundNow() }
        } else {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { Notifier.clearStandbyStatus(this) }
        }
        registerReceivers()
        prefs(this).edit().putBoolean(PREF_SERVICE_ON, true).putLong(PREF_HB_AT, System.currentTimeMillis()).apply()
        loop = scope.launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                prefs(applicationContext).edit().putLong(PREF_HB_AT, System.currentTimeMillis()).apply()
            }
        }
    }

    private fun registerReceivers() {
        if (receiver != null) return
        val r = StandbyStateReceiver()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        runCatching {
            ContextCompat.registerReceiver(this, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = r
        }
    }

    /** 常驻开关打开时进入 / 刷新前台；关闭时不进入前台、不挂通知，服务以普通后台服务运行。 */
    private fun startForegroundNow() {
        val text = "监听中 · 熄屏后自动记录耗电"
        val n = Notifier.standbyStatusNotification(this, text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                Notifier.ID_STANDBY,
                n,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(Notifier.ID_STANDBY, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE_NOTIFICATION) {
            // 常驻开关关闭：退出前台并移除 7304，服务本身继续保留（可能被系统回收）
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { Notifier.clearStandbyStatus(this) }
            return START_STICKY
        }
        if (runCatching { Notifier.persistentEnabled(this) }.getOrDefault(true)) {
            // 常驻开关打开：确保通道可见并重新挂前台通知
            runCatching { Notifier.applyStandbyChannel(this, true) }
            runCatching { startForegroundNow() }
        } else {
            // 常驻开关关闭：不进入前台、不挂通知
            runCatching { Notifier.applyStandbyChannel(this, false) }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { Notifier.clearStandbyStatus(this) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { receiver?.let { unregisterReceiver(it) } }
        receiver = null
        prefs(this).edit().putBoolean(PREF_SERVICE_ON, false).putLong(PREF_HB_AT, 0L).apply()
        runCatching { Notifier.clearStandbyStatus(this) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PREF_AUTO = "standby_auto_enabled"
        const val PREF_HB_AT = "standby_hb_at"
        const val PREF_SERVICE_ON = "standby_service_on"
        const val ACTION_HIDE_NOTIFICATION = "com.usageguard.action.HIDE_STANDBY_NOTIFICATION"
        private const val HEARTBEAT_MS = 15L * 60L * 1000L
        private const val PREFS = "usageguard_prefs"

        private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private fun scope(c: Context) = c.applicationContext

        /** 自动监测开关（默认开，与页面开关同键）。 */
        fun autoEnabled(c: Context): Boolean = prefs(scope(c)).getBoolean(PREF_AUTO, true)

        fun setAutoEnabled(c: Context, on: Boolean) {
            prefs(scope(c)).edit().putBoolean(PREF_AUTO, on).apply()
            if (on) ensureRunning(c) else stop(c)
        }

        /** 上次心跳时刻（0 表示未运行）。 */
        fun heartbeatAt(c: Context): Long = prefs(scope(c)).getLong(PREF_HB_AT, 0L)

        /** 服务是否已在前台运行（以本进程写入的标记为准）。 */
        fun serviceOn(c: Context): Boolean = prefs(scope(c)).getBoolean(PREF_SERVICE_ON, false)

        /** 待机监测服务是否处于运行状态（用于常驻通知状态判断）。 */
        fun isRunning(c: Context): Boolean = serviceOn(c)

        /**
         * 尽力启动前台服务：Android 12+ 在后台启动前台服务会被系统拒绝（ForegroundServiceStartNotAllowedException），
         * 因此调用点应位于前台（页面开关、开机广播、应用可见时）并吞掉异常。
         */
        fun ensureRunning(c: Context) {
            if (!autoEnabled(c)) return
            val ctx = scope(c)
            runCatching {
                if (Notifier.persistentEnabled(ctx)) {
                    // 常驻通知打开：用前台服务（熄屏广播依赖常驻进程）
                    ContextCompat.startForegroundService(
                        ctx, Intent(ctx, StandbyMonitorService::class.java)
                    )
                } else {
                    // 常驻通知关闭：普通后台服务启动，不挂通知（仅应用在前台时可启动，后台失败静默忽略）
                    ctx.startService(Intent(ctx, StandbyMonitorService::class.java))
                }
            }
        }

        /** 常驻开关关闭时立刻移除待机服务的前台状态与 7304 通知；服务继续以普通后台服务运行。 */
        fun hideNotificationNow(c: Context) {
            val ctx = scope(c)
            runCatching { Notifier.clearStandbyStatus(ctx) }
            if (!serviceOn(ctx)) return
            runCatching {
                ctx.startService(
                    Intent(ctx, StandbyMonitorService::class.java).setAction(ACTION_HIDE_NOTIFICATION)
                )
            }
        }

        fun stop(c: Context) {
            runCatching { scope(c).stopService(Intent(scope(c), StandbyMonitorService::class.java)) }
            runCatching { Notifier.clearStandbyStatus(scope(c)) }
            prefs(scope(c)).edit().putBoolean(PREF_SERVICE_ON, false).putLong(PREF_HB_AT, 0L).apply()
        }
    }
}
