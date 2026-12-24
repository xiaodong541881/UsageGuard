package com.usageguard.core.probe

/** Detects explicit Oplus protection messages; a generic failure reason is never treated as proof. */
internal object PackageProtection {
    private val LOG_LINE = Regex("""(\d+)\.(\d{3})\s+(\d+)\s+\d+\s+W\s+(.+)""")

    fun evidence(log: String, pid: Int, pkg: String, disable: Boolean, start: Long, end: Long): String? {
        val expected = if (disable) {
            "OplusForbidHideOrDisableManager: Cannot disable protect app $pkg"
        } else {
            "OplusForbidUninstallAppManager: Cannot uninstall customize protect app $pkg"
        }
        val matched = log.lineSequence().any { raw ->
            val groups = LOG_LINE.matchEntire(raw.trim())?.groupValues ?: return@any false
            if (groups[3] != pid.toString() || groups[4] != expected) return@any false
            val seconds = groups[1].toLongOrNull() ?: return@any false
            val millis = groups[2].toLongOrNull() ?: return@any false
            val timestamp = seconds * 1000 + millis
            timestamp in start..end
        }
        return if (matched) expected else null
    }

    fun query(pkg: String, disable: Boolean, start: Long): String? = runCatching {
        val end = System.currentTimeMillis()
        val systemPid = Shell.run(listOf("pidof", "system_server"), timeoutMs = 1_000).output.trim().toInt()
        val log = Shell.run(
            listOf(
                "logcat", "-d", "-b", "system", "--pid=$systemPid", "-v", "epoch",
                "-t", "256", "OplusForbidHideOrDisableManager:W", "OplusForbidUninstallAppManager:W", "*:S"
            ),
            timeoutMs = 1_500
        )
        if (log.exitCode == 0) evidence(log.output, systemPid, pkg, disable, start, end) else null
    }.getOrNull()
}