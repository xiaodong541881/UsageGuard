package com.usageguard.data.category

import android.content.Context

/** 新装且本地自动归类未命中的应用提示状态（首页汇总提示条使用）。 */
object NewInstallCategoryPrompt {
    const val PREFS_NAME = "usageguard_prefs"
    const val KEY_PKGS = "pending_new_install_category_pkgs"

    fun add(context: Context, pkg: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_PKGS, emptySet()).orEmpty().toMutableSet()
        if (set.add(pkg)) prefs.edit().putStringSet(KEY_PKGS, set).apply()
    }

    fun remove(context: Context, pkg: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_PKGS, emptySet()).orEmpty().toMutableSet()
        if (set.remove(pkg)) prefs.edit().putStringSet(KEY_PKGS, set).apply()
    }
}