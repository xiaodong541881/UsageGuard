package com.usageguard.core.adb

internal object LoopbackAdbPort {
    private val configuredLoopback = Regex("""tcp:127\.0\.0\.1:(\d+)""")
    private const val TCP_STATE_LISTEN = "0A"
    private val V4_LOOPBACK = setOf("0100007F", "7F000001")
    private val V6_LOOPBACK = setOf(
        "00000000000000000000000001000000",
        "00000000000000000000000000000001",
        "0000000000000000FFFF00000100007F"
    )

    private fun configuredPort(config: String): Int? =
        config.trim().split(',')
            .mapNotNull { entry ->
                configuredLoopback.matchEntire(entry.trim())?.groupValues?.get(1)?.toIntOrNull()
            }
            .distinct()
            .singleOrNull()
            ?.takeIf { it in 1..65535 }

    /** Accepts an explicit loopback configuration only if the port is actually listening. */
    fun verified(config: String, sockets: String): Int? {
        val port = configuredPort(config) ?: return null
        val listeningAddresses = sockets.lineSequence()
            .map { it.trim().split(WHITESPACE) }
            .filter { it.firstOrNull() == "LISTEN" }
            .mapNotNull { it.getOrNull(3) }
            .filter { it.endsWith(":$port") }
            .toList()
        val ipv4 = "127.0.0.1:$port"
        return port.takeIf { ipv4 in listeningAddresses && listeningAddresses.all { it == ipv4 || it == "[::1]:$port" } }
    }

    /**
     * Equivalent check using `/proc/net/tcp` and `/proc/net/tcp6`, available on stock builds where
     * `/system/bin/ss` is not installed.
     */
    fun verifiedFromProcNet(config: String, tcp4: String, tcp6: String = ""): Int? {
        val port = configuredPort(config) ?: return null
        val hexPort = "%04X".format(port)
        var loopbackV4Found = false
        fun scan(table: String, allowedIps: Set<String>, ipv4: Boolean): Boolean {
            for (line in table.lineSequence().drop(1)) {
                val columns = line.trim().split(WHITESPACE)
                if (columns.size < 4 || !columns[3].equals(TCP_STATE_LISTEN, ignoreCase = true)) continue
                val local = columns[1]
                val separator = local.indexOf(':')
                if (separator <= 0) continue
                if (!local.substring(separator + 1).equals(hexPort, ignoreCase = true)) continue
                val address = local.substring(0, separator).uppercase()
                if (address !in allowedIps) return false
                if (ipv4) loopbackV4Found = true
            }
            return true
        }
        if (!scan(tcp4, V4_LOOPBACK, ipv4 = true)) return null
        if (tcp6.isNotBlank() && !scan(tcp6, V6_LOOPBACK, ipv4 = false)) return null
        return port.takeIf { loopbackV4Found }
    }

    private val WHITESPACE = Regex("\\s+")
}