package com.usageguard.core.adb

import android.content.Context
import android.content.SharedPreferences

/** Wireless-debugging preferences, migrating values from the legacy file name on first open. */
internal object AdbPrefs {
    fun open(context: Context, name: String, legacyName: String): SharedPreferences {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val legacy = app.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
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