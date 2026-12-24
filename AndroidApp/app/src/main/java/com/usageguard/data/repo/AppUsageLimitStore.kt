package com.usageguard.data.repo

import android.content.Context
import org.json.JSONObject

/**
 * 应用使用限制配置的本地存储（第二批：使用统计 UI）。
 * 保存「每日可用时长 / 工作日可用时长 / 节假日可用时长」设定值与开关；
 * 是否超限提醒由 UsageLimitReminder 读取本配置判断（只提醒、不拦截）。
 * SharedPreferences 读写用 runCatching 兜底：损坏/异常一律返回默认配置或 false，绝不崩溃。
 */
class AppUsageLimitStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(pkg: String): UsageLimitConfig = runCatching {
        val raw = prefs.getString(key(pkg), null) ?: return@runCatching UsageLimitConfig()
        val json = JSONObject(raw)
        UsageLimitConfig(
            enabled = json.optBoolean(KEY_ENABLED, false),
            dailyMs = if (json.has(KEY_DAILY_MS)) json.optLong(KEY_DAILY_MS) else null,
            workdayMs = if (json.has(KEY_WORKDAY_MS)) json.optLong(KEY_WORKDAY_MS) else null,
            holidayMs = if (json.has(KEY_HOLIDAY_MS)) json.optLong(KEY_HOLIDAY_MS) else null,
        )
    }.getOrDefault(UsageLimitConfig())

    fun save(pkg: String, config: UsageLimitConfig): Boolean = runCatching {
        val json = JSONObject()
            .put(KEY_ENABLED, config.enabled)
            .apply {
                config.dailyMs?.let { put(KEY_DAILY_MS, it) }
                config.workdayMs?.let { put(KEY_WORKDAY_MS, it) }
                config.holidayMs?.let { put(KEY_HOLIDAY_MS, it) }
            }
        prefs.edit().putString(key(pkg), json.toString()).commit()
    }.getOrDefault(false)

    /** 已配置（含仅关闭开关）的全部应用限额，供提醒任务遍历。 */
    fun all(): Map<String, UsageLimitConfig> = runCatching {
        prefs.all.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .mapNotNull { k ->
                val pkg = k.removePrefix(KEY_PREFIX)
                if (pkg.isEmpty()) null else pkg to load(pkg)
            }
            .toMap()
    }.getOrDefault(emptyMap())

    companion object {
        const val PREFS_NAME = "usageguard_usage_limits"
        private const val KEY_PREFIX = "app_usage_limit_"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DAILY_MS = "dailyMs"
        private const val KEY_WORKDAY_MS = "workdayMs"
        private const val KEY_HOLIDAY_MS = "holidayMs"
        private fun key(pkg: String) = "$KEY_PREFIX$pkg"
    }
}
