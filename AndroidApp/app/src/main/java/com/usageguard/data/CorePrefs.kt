package com.usageguard.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Shared preferences for the collector access layer.
 * Upgrading from older versions copies values out of the legacy settings file once, so existing
 * access method, root readiness, exclusions and domain bypass settings survive the rename.
 */
internal object CorePrefs {
    private const val FILE = "usageguard_core"
    private const val LEGACY_FILE = "jiumi_settings"

    fun open(context: Context): SharedPreferences {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val legacy = app.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE)
        val oldValues = runCatching { legacy.all }.getOrNull().orEmpty()
        if (oldValues.isEmpty()) return prefs

        val editor = prefs.edit()
        var copied = false
        for ((key, value) in oldValues) {
            if (prefs.contains(key)) continue
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> continue
            }
            copied = true
        }
        if (copied && editor.commit()) {
            legacy.edit().clear().commit()
        }
        return prefs
    }
}