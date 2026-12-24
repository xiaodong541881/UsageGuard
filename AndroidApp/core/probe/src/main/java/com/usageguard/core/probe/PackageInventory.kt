package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject

/** Turns package-manager command output and dump data into a stable inventory list. */
internal object PackageInventory {
    private val validName = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)*""")
    private val moduleRow = Regex("""package:(.+)=([^\s]+)(?:\s+versionCode:(\d+))?""")
    private const val PER_USER_RANGE = 100_000
    private const val FACTORY_WINDOW_MS = 5 * 60_000L

    fun acceptsName(pkg: String): Boolean = validName.matches(pkg)

    /** Only a complete, well-formed list for the selected user can establish absence. */
    fun installed(output: String, pkg: String): Boolean? {
        var sawPlatform = false
        var found = false
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (!line.startsWith("package:")) return null
            val entry = line.removePrefix("package:")
            if (!acceptsName(entry)) return null
            if (entry == "android") sawPlatform = true
            if (entry == pkg) found = true
        }
        return if (sawPlatform) found else null
    }

    fun packages(
        user: Int,
        dump: PackageDump?,
        all: Map<String, Int>,
        installed: Map<String, Int>?,
        system: Map<String, Int>?,
        installers: Map<String, String>,
        launcher: Set<String>?
    ): JSONArray {
        val bootTime = dump?.firstInstall?.get("android")
        val liveNames = all.keys + installed.orEmpty().keys + system.orEmpty().keys
        val candidates = liveNames + dump?.userStates.orEmpty().keys
        val output = JSONArray()

        for (pkg in candidates) {
            if (!acceptsName(pkg)) continue
            val meta = dump?.packages?.get(pkg)
            val userState = dump?.userStates?.get(pkg)
            val present = userState?.installed ?: installed?.containsKey(pkg) ?: continue
            val preinstalled = meta?.system ?: system?.containsKey(pkg)
            if (!present && pkg !in liveNames && preinstalled != true) continue

            val resolvedUid = sequenceOf(
                all[pkg],
                installed?.get(pkg),
                system?.get(pkg)
            ).firstOrNull { it != null && it >= 0 }
                ?: meta?.appId?.let { user * PER_USER_RANGE + it }
            val installedAt = dump?.firstInstall?.get(pkg)
            val row = JSONObject()
                .put("pkg", pkg)
                .put("uid", resolvedUid)
                .put("system", preinstalled)
                .put("updatedSystemApp", meta?.flags?.contains("UPDATED_SYSTEM_APP"))
                .put("installed", present)
                .put("enabled", userState?.enabled)
                .put("suspended", userState?.suspendedByShell == true)
                .put("hasCode", meta?.hasCode)
                .put("persistent", meta?.persistent)
                .put("sharedUser", meta?.sharedUser)
                .put("codePath", meta?.codePath)
                .put("installer", installers[pkg])
                .put("launcher", launcher?.contains(pkg))
                .put("installedAt", installedAt?.takeIf { it > 0 })
            if (bootTime != null && installedAt != null) {
                row.put("factory", installedAt - bootTime in 0..FACTORY_WINDOW_MS)
            }
            output.put(row)
        }
        return output
    }

    fun modules(output: String): JSONArray? {
        val result = JSONArray()
        val seen = HashSet<String>()
        for (raw in output.lineSequence()) {
            if (raw.isBlank()) continue
            val (path, pkg, version) = moduleRow.matchEntire(raw.trim())?.destructured ?: return null
            if (!acceptsName(pkg)) return null
            if (!seen.add(pkg)) continue
            result.put(JSONObject().put("pkg", pkg).put("path", path).put("version", version.toLongOrNull()))
        }
        return result
    }
}