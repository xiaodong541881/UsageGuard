package com.usageguard.data.category

import android.content.Context
import com.usageguard.data.db.AppCategoryAssignment
import com.usageguard.data.db.UsageDao

/** 新装且本地自动归类未命中的应用提示状态（首页顶部提示条）。 */
object NewInstallCategoryPrompt {
    const val PREFS_NAME = "usageguard_prefs"
    const val KEY_PKGS = "pending_new_install_category_pkgs"
    const val KEY_SCAN_BASELINE_AT = "new_install_scan_baseline_at"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun add(context: Context, pkg: String) {
        val p = prefs(context)
        val set = p.getStringSet(KEY_PKGS, emptySet()).orEmpty().toMutableSet()
        if (set.add(pkg)) p.edit().putStringSet(KEY_PKGS, set).apply()
    }

    fun remove(context: Context, pkg: String) {
        val p = prefs(context)
        val set = p.getStringSet(KEY_PKGS, emptySet()).orEmpty().toMutableSet()
        if (set.remove(pkg)) {
            p.edit().putStringSet(KEY_PKGS, set).apply()
        }
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_PKGS).apply()
    }

    /**
     * 新装扫描基线：首次升级到本版本时取应用自身的最后更新时间，避免把更新前已安装的
     * 全部应用误判成新装；此后每次扫描结束把基线推进到当前时间，用于补齐进程被杀期间漏掉的安装。
     */
    fun ensureScanBaseline(context: Context, now: Long = System.currentTimeMillis()): Long {
        val p = prefs(context)
        val stored = p.getLong(KEY_SCAN_BASELINE_AT, 0L)
        if (stored > 0L) return stored
        val selfLastUpdate = runCatching {
            val pm = context.applicationContext.packageManager
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.applicationContext.packageName, 0).lastUpdateTime
        }.getOrDefault(now)
        val baseline = if (selfLastUpdate > 0L) selfLastUpdate else now
        p.edit().putLong(KEY_SCAN_BASELINE_AT, baseline).apply()
        return baseline
    }

    fun setScanBaseline(context: Context, ts: Long) {
        prefs(context).edit().putLong(KEY_SCAN_BASELINE_AT, ts).apply()
    }
}

/** 新装应用自动归类与待分类提示的统一入口，供广播接收器与启动补扫共用。 */
object AppInstallClassifier {
    /**
     * 对指定应用执行自动归类；[allowExistingUnclassified] 为 true 时，已有「未分类」归属也会补提示
     * （用于补扫进程不在期间的新装应用）。已有非未分类归属时永不覆盖也不提示。
     */
    suspend fun assignAndPromptIfNeeded(
        context: Context,
        dao: UsageDao,
        pkg: String,
        appInfo: android.content.pm.ApplicationInfo?,
        now: Long = System.currentTimeMillis(),
        allowExistingUnclassified: Boolean = false,
    ) {
        val existing = dao.categoryAssignmentOf(pkg)
        val cid = if (existing != null) {
            existing.categoryId
        } else {
            val isSys = appInfo != null && (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            val pm = context.applicationContext.packageManager
            val label = runCatching {
                appInfo?.loadLabel(pm)?.toString()
                    ?: pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault("")
            val samples = dao.allCategoryAssignments()
                .filter { it.source == "USER" && it.categoryId != CategoryIds.UNCLASSIFIED }
                .map {
                    ManualCategorySample(
                        pkg = it.pkg,
                        label = runCatching {
                            pm.getApplicationLabel(pm.getApplicationInfo(it.pkg, 0)).toString()
                        }.getOrDefault(""),
                        categoryId = it.categoryId,
                    )
                }
            val (assigned, src) = AppCategoryCatalog.autoAssign(
                pkg,
                appInfo?.category ?: android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
                isSys,
                label,
                samples,
            )
            dao.upsertCategoryAssignment(AppCategoryAssignment(pkg, assigned, src, now))
            assigned
        }
        if (cid == CategoryIds.UNCLASSIFIED && (existing == null || allowExistingUnclassified)) {
            NewInstallCategoryPrompt.add(context, pkg)
        }
    }
}