package com.usageguard.data

import android.content.Context
import com.usageguard.core.probe.MonitoringExclusions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** 应用侧保存的监控排除名单与 VPN 绕过名单。 */
class MonitoringPreferences(context: Context) {
    private val prefs = CorePrefs.open(context)
    private val _exclusions = MutableStateFlow(
        MonitoringExclusions.parse(prefs.getString(KEY_EXCLUSIONS, null)?.let(::JSONArray))
    )
    val exclusions: StateFlow<MonitoringExclusions> = _exclusions.asStateFlow()

    private val _domainBypass = MutableStateFlow(parsePackageSet(prefs.getString(KEY_DOMAIN_BYPASS, null)))
    val domainBypass: StateFlow<Set<String>> = _domainBypass.asStateFlow()

    /** 保存排除名单；只有成功落盘的规则才会立即发布到状态流。 */
    fun save(next: MonitoringExclusions): Boolean {
        if (next === _exclusions.value) return true
        if (!prefs.edit().putString(KEY_EXCLUSIONS, next.toJson().toString()).commit()) return false
        _exclusions.value = next
        return true
    }

    @Synchronized
    fun setDomainBypass(pkg: String, bypass: Boolean): Boolean {
        val current = _domainBypass.value
        val next = if (bypass) current + pkg else current - pkg
        if (next == current) return true
        if (!prefs.edit().putString(KEY_DOMAIN_BYPASS, JSONArray(next.sorted()).toString()).commit()) return false
        _domainBypass.value = next
        return true
    }

    /** 不经过域名记录 VPN 的应用：绕过名单加监控排除名单。 */
    fun vpnExcluded(): Map<String, Int> =
        _domainBypass.value.associateWith { -1 } + _exclusions.value.active.mapValues { it.value.uid }

    internal companion object {
        const val KEY_EXCLUSIONS = "monitoring_exclusions"
        const val KEY_DOMAIN_BYPASS = "domain_bypass"

        private val PACKAGE_PATTERN = Regex("[a-zA-Z][a-zA-Z0-9_]*([.][a-zA-Z][a-zA-Z0-9_]*)+")

        fun parsePackageSet(text: String?): Set<String> = runCatching {
            val array = JSONArray(text ?: return emptySet())
            (0 until array.length())
                .map { array.getString(it) }
                .filter { PACKAGE_PATTERN.matches(it) }
                .toSet()
        }.getOrDefault(emptySet())

        fun isPackageName(value: String): Boolean = PACKAGE_PATTERN.matches(value)
    }
}