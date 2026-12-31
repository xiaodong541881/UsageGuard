package com.usageguard

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import com.usageguard.core.adb.AdbPairingHost
import com.usageguard.crash.CrashReporter
import com.usageguard.core.adb.AirModePairingManager
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.BatteryFullChargeStore
import com.usageguard.data.repo.ChargingStatus
import com.usageguard.data.repo.RealUsageRepository
import kotlinx.coroutines.launch
import com.usageguard.monitor.AppChangeReceiver
import com.usageguard.monitor.BatteryReceiver
import com.usageguard.monitor.BatteryRecorder
import com.usageguard.monitor.ScreenStateReceiver
import com.usageguard.monitor.isFullCharge
import androidx.core.content.ContextCompat

/**
 * 应用 Application：实现 AdbPairingHost，让「无线调试配对」通知里的配对码输入
 * （AirModePairingReceiver）能直达活跃的配对管理器。
 * 阶段二：启动即初始化仓库并注册 亮屏/息屏/解锁 与 电池状态 动态接收器
 * （进程存活期间计数；进程被杀期间不计，如实从安装后累计）。
 */
class UsageGuardApp : Application(), AdbPairingHost {

    override val pairingManager: AirModePairingManager
        get() = AppGraph.monitor?.pairing
            ?: run {
                AppGraph.init(applicationContext)
                AppGraph.monitor?.pairing
                    ?: error("MonitorManager 未初始化")
            }

    override fun onCreate() {
        super.onCreate()
        // 崩溃采集必须最先安装：越早能捕获到初始化阶段的闪退（本地私有目录，不联网）
        CrashReporter.install(applicationContext)
        AppGraph.init(applicationContext)
        com.usageguard.update.UpdateManager.initialize(applicationContext)
        // 全 App 唯一充电状态源：sticky 初始化 + 动态广播实时更新（插拔立即生效；页面 ON_RESUME 可 refresh 兜底）
        ChargingStatus.init(applicationContext)

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(ScreenStateReceiver(), screenFilter, RECEIVER_EXPORTED)

        registerReceiver(
            BatteryReceiver(),
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            RECEIVER_EXPORTED
        )
        // 电池耗电 mAh 双口径状态机：监听插/拔电广播触发 onPlug/onUnplug（快照采集仍走 ACTION_BATTERY_CHANGED）
        val powerFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(BatteryReceiver(), powerFilter, RECEIVER_EXPORTED)

        // Android 8.0+ 不再向清单静态接收器投递 PACKAGE_ADDED / PACKAGE_REMOVED 隐式广播，
        // 改为进程存活期间动态注册；进程被杀期间的安装由 RealRepository.syncInstallHistory 补扫。
        val appChangeFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this,
            AppChangeReceiver(),
            appChangeFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )

        // 启动补读粘性 ACTION_BATTERY_CHANGED：进程被杀期间的电量变化以最新粘性值为准，
        // 立即补一条当前快照（computed_mah 仍为 null，毫安时口径不变）
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            // 一次性修复旧版满电期间反复覆盖「上次充满时间」留下的偏移（仅当前满电时清掉，随后由 batterystats 回填）
            BatteryFullChargeStore(applicationContext).repairLegacyFullTimeOnce(isFullCharge(sticky))
            // 后台单次回填上次充满时间（不阻塞 UI，且整个进程只尝试一次）
            (AppGraph.repository as? RealUsageRepository)?.let { repo ->
                AppGraph.scope.launch { repo.prefetchLastFullChargeIfNeeded() }
            }
            val dao = AppGraph.database?.usageDao()
            if (dao != null) AppGraph.scope.launch { BatteryRecorder(dao).record(sticky) }
        }
    }
}
