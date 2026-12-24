package com.usageguard.core.probe

/**
 * Decodes Linux /proc/net/{tcp,tcp6,udp,udp6} tables. Each socket row carries its owner UID,
 * which lets the caller attribute network activity without inspecting process file descriptors.
 */
object ProcNet {
    data class Socket(
        val proto: String,
        val inode: Long,
        val uid: Int,
        val addr: String,
        val port: Int,
        val localPort: Int
    )

    /** Returns connected sockets whose remote peer is not local; listeners and closed sockets are skipped. */
    fun parse(table: String, proto: String): List<Socket> {
        val tcp = proto == "tcp"
        val sockets = ArrayList<Socket>()
        var lineStart = table.indexOf('\n') + 1
        if (lineStart <= 0) return sockets
        while (lineStart < table.length) {
            val newline = table.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) table.length else newline
            decodeRow(table, lineStart, lineEnd, proto, tcp)?.let(sockets::add)
            lineStart = lineEnd + 1
        }
        return sockets
    }

    private fun decodeRow(
        text: String,
        begin: Int,
        end: Int,
        proto: String,
        tcp: Boolean
    ): Socket? {
        val columns = IntArray(20) // start/end pairs for the first ten columns
        var count = 0
        var cursor = begin
        while (count < 10) {
            while (cursor < end && text[cursor] <= ' ') cursor++
            if (cursor >= end) break
            val tokenStart = cursor
            while (cursor < end && text[cursor] > ' ') cursor++
            columns[count * 2] = tokenStart
            columns[count * 2 + 1] = cursor
            count++
        }
        if (count < 10) return null

        val state = parseHexInt(text, columns[6], columns[7])
        if (state < 0) return null
        if ((tcp && state !in ACTIVE_TCP_STATES) || (!tcp && state != 1)) return null

        val uid = parseDecimalInt(text, columns[14], columns[15])
        if (uid < 0) return null
        val inode = parseDecimalLong(text, columns[18], columns[19])
        if (inode <= 0L) return null

        val localColon = text.lastIndexOf(':', columns[3] - 1)
        if (localColon < columns[2]) return null
        val localPort = parseHexInt(text, localColon + 1, columns[3])
        if (localPort < 0) return null

        val remoteColon = text.indexOf(':', columns[4])
        if (remoteColon < 0 || remoteColon >= columns[5]) return null
        val remotePort = parseHexInt(text, remoteColon + 1, columns[5])
        if (remotePort <= 0) return null

        val host = address(text.substring(columns[4], remoteColon)) ?: return null
        if (isLocal(host)) return null
        return Socket(proto, inode, uid, host, remotePort, localPort)
    }

    private fun parseHexInt(text: String, from: Int, to: Int): Int {
        if (from >= to || to - from > 8) return -1
        var value = 0
        for (i in from until to) {
            val digit = hexValue(text[i])
            if (digit < 0) return -1
            value = (value shl 4) or digit
        }
        return value
    }

    private fun parseDecimalInt(text: String, from: Int, to: Int): Int {
        if (from >= to) return -1
        var value = 0
        for (i in from until to) {
            val c = text[i]
            if (c !in '0'..'9') return -1
            value = value * 10 + (c - '0')
        }
        return value
    }

    private fun parseDecimalLong(text: String, from: Int, to: Int): Long {
        if (from >= to) return -1L
        var value = 0L
        for (i in from until to) {
            val c = text[i]
            if (c !in '0'..'9') return -1L
            value = value * 10L + (c - '0')
        }
        return value
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /**
     * The kernel exposes each 32-bit address word in host byte order, little-endian on Android.
     * IPv4-mapped IPv6 addresses are returned in IPv4 notation.
     */
    internal fun address(hex: String): String? {
        if (hex.length != 8 && hex.length != 32) return null
        val bytes = ByteArray(hex.length / 2)
        val words = hex.length / 8
        for (word in 0 until words) {
            for (byteIndex in 0 until 4) {
                val pos = word * 8 + (3 - byteIndex) * 2
                val high = hexValue(hex[pos])
                val low = hexValue(hex[pos + 1])
                if (high < 0 || low < 0) return null
                bytes[word * 4 + byteIndex] = ((high shl 4) or low).toByte()
            }
        }
        if (bytes.size == 4) return dottedQuad(bytes, 0)
        val mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        if (mapped) return dottedQuad(bytes, 12)
        val groups = IntArray(8) { index ->
            ((bytes[index * 2].toInt() and 0xFF) shl 8) or (bytes[index * 2 + 1].toInt() and 0xFF)
        }
        return compressedIpv6(groups)
    }

    private fun dottedQuad(bytes: ByteArray, offset: Int): String {
        val out = StringBuilder(15)
        for (i in 0 until 4) {
            if (i > 0) out.append('.')
            out.append(bytes[offset + i].toInt() and 0xFF)
        }
        return out.toString()
    }

    /** Replaces the longest run of at least two zero groups with "::". */
    private fun compressedIpv6(groups: IntArray): String {
        var runStart = -1
        var bestStart = -1
        var bestLength = 0
        for (i in 0..8) {
            val zero = i < 8 && groups[i] == 0
            if (zero) {
                if (runStart < 0) runStart = i
                continue
            }
            if (runStart >= 0) {
                val length = i - runStart
                if (length > 1 && length > bestLength) {
                    bestStart = runStart
                    bestLength = length
                }
            }
            runStart = -1
        }
        val out = StringBuilder(39)
        var index = 0
        while (index < 8) {
            if (index == bestStart) {
                out.append("::")
                index += bestLength
                continue
            }
            if (index > 0 && index != bestStart + bestLength) out.append(':')
            out.append(Integer.toHexString(groups[index]))
            index++
        }
        return out.toString()
    }

    private fun isLocal(host: String): Boolean =
        host == "0.0.0.0" || host.startsWith("127.") || host == "::" || host == "::1" || host.startsWith("fe80:")

    private val ACTIVE_TCP_STATES = setOf(0x01, 0x02, 0x04, 0x05, 0x08, 0x09, 0x0B)
}