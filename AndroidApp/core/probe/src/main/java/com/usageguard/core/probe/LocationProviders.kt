package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the bound location providers from `dumpsys location` as {"name","uid","pkg"} entries.
 * Android 12+ prints `identity=<uid>/<pkg>`; Android 11 prints a bound service component, whose
 * package is resolved through [uidOf].
 */
internal object LocationProviders {
    private const val SECTION_HEADER = "Location Providers:"
    private val PROVIDER_HEADER = Regex("^(\\w+) provider(?: \\[mock])?:$")
    private val IDENTITY_LINE = Regex("^identity=(\\d+)/([A-Za-z0-9_.]+)(?:\\[[^]]*])?$")
    private val SERVICE_LINE = Regex("^service=\\{([A-Za-z0-9_.]+)/[^}]+\\}@-?\\d+\\[u\\d+\\]$")

    fun parse(dump: String, uidOf: (String) -> Int? = { null }): JSONArray {
        val result = JSONArray()
        val lines = dump.lineSequence().iterator()

        var sectionIndent = -1
        while (lines.hasNext()) {
            val raw = lines.next()
            if (raw.trim() == SECTION_HEADER) {
                sectionIndent = indentOf(raw)
                break
            }
        }
        if (sectionIndent < 0) return result

        var currentProvider: String? = null
        while (lines.hasNext()) {
            val raw = lines.next()
            if (raw.isBlank()) continue
            if (indentOf(raw) <= sectionIndent) break

            val text = DumpText.normalize(raw)
            val providerMatch = PROVIDER_HEADER.matchEntire(text)
            if (providerMatch != null) {
                currentProvider = providerMatch.groupValues[1]
                continue
            }
            val provider = currentProvider ?: continue

            val identityMatch = IDENTITY_LINE.matchEntire(text)
            val resolved: Pair<Int, String>? = if (identityMatch != null) {
                val uid = identityMatch.groupValues[1].toIntOrNull()
                if (uid != null) uid to identityMatch.groupValues[2] else null
            } else {
                val serviceMatch = SERVICE_LINE.matchEntire(text)
                val pkg = serviceMatch?.groupValues?.get(1)
                val uid = pkg?.let(uidOf)
                if (pkg != null && uid != null) uid to pkg else null
            }
            if (resolved == null) continue

            result.put(
                JSONObject()
                    .put("name", provider)
                    .put("uid", resolved.first)
                    .put("pkg", resolved.second)
            )
            currentProvider = null
        }
        return result
    }

    private fun indentOf(line: String): Int = line.length - line.trimStart().length
}