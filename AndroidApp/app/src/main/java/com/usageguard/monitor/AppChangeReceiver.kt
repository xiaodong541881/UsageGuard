package com.usageguard.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.usageguard.data.category.AppInstallClassifier
import com.usageguard.data.category.NewInstallCategoryPrompt
import com.usageguard.data.db.AppInstallHistory
import com.usageguard.data.db.InstallEventEntity
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.source.SystemQueryCache
import kotlinx.coroutines.launch

/** 记录应用安装/卸载/更新事件与归类（新装自动归类、卸载重装保留手动类）。 */
class AppChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        val dao = AppGraph.database?.usageDao() ?: return
        // 包清单缓存失效：下一次系统扫描必须包含这次新装/卸载的应用
        SystemQueryCache.invalidate()
        val now = System.currentTimeMillis()
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        val pm = context.packageManager
        fun labelOf(): String = runCatching {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        fun versionOf(): String? = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0).versionName
        }.getOrNull()
        val appInfo: ApplicationInfo? = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
        val label = labelOf()
        when (intent.action) {
            Intent.ACTION_PACKAGE_REMOVED -> {
                if (replacing) return
                NewInstallCategoryPrompt.remove(context.applicationContext, pkg)
                AppGraph.scope.launch {
                    dao.markUninstalled(pkg, now)
                    dao.insertInstallEvent(
                        InstallEventEntity(pkg = pkg, label = label, type = "UNINSTALL", ts = now, source = null)
                    )
                }
            }
            Intent.ACTION_PACKAGE_ADDED -> {
                AppGraph.scope.launch {
                    if (replacing) {
                        dao.upsertInstallHistory(
                            AppInstallHistory(pkg, label, runCatching { pm.getInstallerPackageName(pkg) }.getOrNull(), installedAt = now, uninstalledAt = null, lastSeenAt = now)
                        )
                        dao.insertInstallEvent(
                            InstallEventEntity(pkg = pkg, label = label, type = "UPDATE", ts = now, source = null, versionName = versionOf())
                        )
                    } else {
                        dao.upsertInstallHistory(
                            AppInstallHistory(pkg, label, runCatching { pm.getInstallerPackageName(pkg) }.getOrNull(), installedAt = now, uninstalledAt = null, lastSeenAt = now)
                        )
                        dao.insertInstallEvent(
                            InstallEventEntity(pkg = pkg, label = label, type = "INSTALL", ts = now, source = null, versionName = versionOf())
                        )
                        // 新装自动归类；已有归属（含卸载重装保留的手动分类）不覆盖
                        AppInstallClassifier.assignAndPromptIfNeeded(
                            context.applicationContext, dao, pkg, appInfo, now,
                        )
                    }
                }
            }
        }
    }
}

