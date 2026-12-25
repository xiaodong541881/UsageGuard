package com.usageguard.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.usageguard.data.db.AppInstallHistory
import com.usageguard.data.repo.AppGraph
import kotlinx.coroutines.launch

/** 记录应用安装/卸载历史，供「已卸载」页在事件记录缺失时也能追溯。 */
class AppChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        val dao = AppGraph.database?.usageDao() ?: return
        val now = System.currentTimeMillis()
        when (intent.action) {
            Intent.ACTION_PACKAGE_REMOVED -> {
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                AppGraph.scope.launch { dao.markUninstalled(pkg, now) }
            }
            Intent.ACTION_PACKAGE_ADDED -> {
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val label = runCatching {
                    val pm = context.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                AppGraph.scope.launch {
                    dao.upsertInstallHistory(
                        AppInstallHistory(pkg, label, null, installedAt = now, uninstalledAt = null, lastSeenAt = now)
                    )
                }
            }
        }
    }
}