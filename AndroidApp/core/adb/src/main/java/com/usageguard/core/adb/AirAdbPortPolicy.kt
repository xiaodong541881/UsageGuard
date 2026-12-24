package com.usageguard.core.adb

object AirAdbPortPolicy {
    private const val ADB_TCPIP_PORT = 5555

    /**
     * Orders candidate wireless-debugging ports: the last working port first as a fast path, then
     * the current port from Settings/mDNS. The legacy tcpip port and out-of-range values are skipped.
     */
    fun connectPorts(lastPort: Int?, settingsPort: Int?): List<Int> = buildList {
        appendIfUsable(lastPort)
        appendIfUsable(settingsPort)
    }.distinct()

    private fun MutableList<Int>.appendIfUsable(port: Int?) {
        if (port != null && port in 1..65535 && port != ADB_TCPIP_PORT) add(port)
    }
}

internal fun readAdbPortProperty(name: String): Int? = runCatching {
    ProcessBuilder("/system/bin/getprop", name).start().inputStream.bufferedReader().use { reader ->
        reader.readText().trim().toIntOrNull()?.takeIf { it in 1..65535 }
    }
}.getOrNull()