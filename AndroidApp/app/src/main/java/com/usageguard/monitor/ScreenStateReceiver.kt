package com.usageguard.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.usageguard.data.db.DailyCounter
import com.usageguard.data.db.UsageDao
import com.usageguard.data.repo.AppGraph
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * 亮屏 / 息屏 / 解锁计数：动态注册（应用存活期间生效；进程被杀期间不计，如实从安装后累计）。
 * 只记事件类型 + 日期 + 次数 + 首次时间，无任何包名/内容。
 */
class ScreenStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val type = when (intent.action) {
            Intent.ACTION_SCREEN_ON -> ScreenStateRecorder.TYPE_SCREEN_ON
            Intent.ACTION_SCREEN_OFF -> ScreenStateRecorder.TYPE_SCREEN_OFF
            Intent.ACTION_USER_PRESENT -> ScreenStateRecorder.TYPE_UNLOCK
            else -> return
        }
        val dao = AppGraph.database?.usageDao() ?: return
        AppGraph.scope.launch {
            ScreenStateRecorder(dao).record(type)
        }
    }
}

/** 亮屏/息屏/解锁计数的纯记录逻辑（可单测）：按 (date, type, pkg="_system") 原子累加。 */
class ScreenStateRecorder(
    private val dao: UsageDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    suspend fun record(type: String, now: Long = System.currentTimeMillis()) {
        if (type !in TYPES) return
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().format(FMT)
        dao.bumpDailyCounter(date, type, SYSTEM_PKG, 1, now)
    }

    companion object {
        const val TYPE_SCREEN_ON = "screen_on"
        const val TYPE_SCREEN_OFF = "screen_off"
        const val TYPE_UNLOCK = "unlock"
        /** 系统级计数统一占位包名（复合主键三列均 NOT NULL，避免主键空值/冲突）。 */
        const val SYSTEM_PKG = "_system"
        private val TYPES = setOf(TYPE_SCREEN_ON, TYPE_SCREEN_OFF, TYPE_UNLOCK)
        private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }
}
