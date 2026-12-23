// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.content.Context
import com.ybblab.jiumi.probe.MonitoringExclusions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

class MonitoringPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE)
    private val _exclusions = MutableStateFlow(MonitoringExclusions.parse(prefs.getString(KEY, null)?.let(::JSONArray)))
    val exclusions = _exclusions.asStateFlow()
    private val _domainBypass = MutableStateFlow(parseBypass(prefs.getString(KEY_BYPASS, null)))

    /**
     * Apps whose lookups do not go through the domain-recording VPN, while everything else about them
     * is still monitored. Kept apart from [exclusions], which also stop monitoring; an app on that list
     * bypasses the VPN as well.
     */
    val domainBypass: StateFlow<Set<String>> = _domainBypass.asStateFlow()

    /** Called under the controller's sync lock. Publish only rules that survive a restart. */
    fun save(next: MonitoringExclusions): Boolean {
        if (next === _exclusions.value) return true
        if (!prefs.edit().putString(KEY, next.toJson().toString()).commit()) return false
        _exclusions.value = next
        return true
    }

    @Synchronized
    fun setDomainBypass(pkg: String, bypass: Boolean): Boolean {
        val current = _domainBypass.value
        val next = if (bypass) current + pkg else current - pkg
        if (next == current) return true
        if (!prefs.edit().putString(KEY_BYPASS, JSONArray(next.sorted()).toString()).commit()) return false
        _domainBypass.value = next
        return true
    }

    /** The packages kept out of the domain-recording VPN: the bypass list and the monitoring allowlist. */
    fun vpnExcluded(): Map<String, Int> =
        _domainBypass.value.associateWith { -1 } + _exclusions.value.active.mapValues { it.value.uid }

    internal companion object {
        const val KEY = "monitoring_exclusions"
        const val KEY_BYPASS = "domain_bypass"

        /** A saved bypass list; anything unreadable counts as none, so an older or damaged value never blocks startup. */
        fun parseBypass(text: String?): Set<String> = runCatching {
            val array = JSONArray(text ?: return emptySet())
            (0 until array.length()).map { array.getString(it) }.filter(::isPackageName).toSet()
        }.getOrDefault(emptySet())

        /** Android package name check (local equivalent of the app module's Management::isPackageName). */
        private val PACKAGE_NAME = Regex("[a-zA-Z][a-zA-Z0-9_]*([.][a-zA-Z][a-zA-Z0-9_]*)+")
        fun isPackageName(value: String): Boolean = PACKAGE_NAME.matches(value)
    }
}
