// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.probe

/** Tracks the projection service's current session as seen by shell. */
internal class ProjectionPoll {
    data class Owner(val uid: Int, val pkg: String)
    data class Change(val owner: Owner, val active: Boolean)

    private var initialized = false
    private var current: Owner? = null
    private var reported: Owner? = null

    fun update(dump: String): List<Change> {
        val line = dump.lineSequence().map(String::trim).dropWhile { it != "Media Projection:" }
            .drop(1).firstOrNull { it.isNotEmpty() } ?: return emptyList()
        val next = if (line == "null") null else {
            val row = ownerLine.matchEntire(line) ?: return emptyList()
            val uid = row.groupValues[2].toIntOrNull() ?: return emptyList()
            when (row.groupValues[3]) {
                "TYPE_SCREEN_CAPTURE", "TYPE_MIRRORING" -> Owner(uid, row.groupValues[1])
                "TYPE_PRESENTATION" -> null
                else -> return emptyList()
            }
        }
        if (!initialized) {
            // A session already running at startup may have been recorded by the previous probe.
            initialized = true
            current = next
            return emptyList()
        }
        if (next == current) return emptyList()
        return buildList {
            reported?.let { add(Change(it, false)) }
            next?.let { add(Change(it, true)) }
            current = next
            reported = next
        }
    }

    private companion object {
        val ownerLine = Regex("""\(([\w.]+), uid=(\d+)\): (TYPE_\w+)""")
    }
}
