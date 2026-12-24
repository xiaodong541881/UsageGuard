package com.usageguard.core.probe

/** Tracks the active MediaProjection session exposed by dumpsys. */
internal class ProjectionPoll {
    data class Owner(val uid: Int, val pkg: String)
    data class Change(val owner: Owner, val active: Boolean)

    private var initialized = false
    private var activeOwner: Owner? = null
    private var lastReported: Owner? = null

    fun update(dump: String): List<Change> {
        val lines = dump.lineSequence().map { it.trim() }
        val sessionLine = lines.dropWhile { it != "Media Projection:" }
            .drop(1)
            .firstOrNull { it.isNotEmpty() }
            ?: return emptyList()

        val parsed: Owner? = if (sessionLine == "null") {
            null
        } else {
            val match = OWNER_LINE.matchEntire(sessionLine) ?: return emptyList()
            val uid = match.groupValues[2].toIntOrNull() ?: return emptyList()
            when (match.groupValues[3]) {
                "TYPE_SCREEN_CAPTURE", "TYPE_MIRRORING" -> Owner(uid, match.groupValues[1])
                "TYPE_PRESENTATION" -> null
                else -> return emptyList()
            }
        }

        if (!initialized) {
            initialized = true
            activeOwner = parsed
            return emptyList()
        }
        if (parsed == activeOwner) return emptyList()

        val changes = ArrayList<Change>(2)
        lastReported?.let { changes += Change(it, false) }
        parsed?.let { changes += Change(it, true) }
        activeOwner = parsed
        lastReported = parsed
        return changes
    }

    private companion object {
        val OWNER_LINE = Regex("""\(([\w.]+), uid=(\d+)\): (TYPE_\w+)""")
    }
}