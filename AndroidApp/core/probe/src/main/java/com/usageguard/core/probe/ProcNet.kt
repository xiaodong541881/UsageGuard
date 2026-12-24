// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.probe

/**
 * Parses the kernel socket tables in /proc/net/{tcp,tcp6,udp,udp6}. Each row carries the owning
 * uid, so reading them attributes connections without touching any process.
 */
object ProcNet {
    data class Socket(val proto: String, val inode: Long, val uid: Int, val addr: String, val port: Int, val localPort: Int)

    /** Sockets with a remote peer that is not on this device; listening and closed sockets are skipped. */
    fun parse(table: String, proto: String): List<Socket> {
        val tcp = proto == "tcp"
        val out = ArrayList<Socket>()
        var lineStart = table.indexOf('\n') + 1
        if (lineStart <= 0) return out
        val len = table.length
        while (lineStart < len) {
            val lineEnd = table.indexOf('\n', lineStart).let { if (it < 0) len else it }
            parseLine(table, lineStart, lineEnd, proto, tcp)?.let(out::add)
            lineStart = lineEnd + 1
        }
        return out
    }

    private fun parseLine(s: String, from: Int, to: Int, proto: String, tcp: Boolean): Socket? {
        var i = from
        fun nextToken(): Pair<Int, Int>? {
            while (i < to && s[i] <= ' ') i++
            if (i >= to) return null
            val start = i
            while (i < to && s[i] > ' ') i++
            return start to i
        }
        nextToken() ?: return null // sl
        val local = nextToken() ?: return null
        val remote = nextToken() ?: return null
        val stTok = nextToken() ?: return null
        val state = parseHexInt(s, stTok.first, stTok.second)
        if (state < 0) return null
        if (tcp && state !in OWNED_TCP_STATES || !tcp && state != 1) return null
        nextToken() ?: return null // tx/rx
        nextToken() ?: return null // tr/tm
        nextToken() ?: return null // retrnsmt
        val uidTok = nextToken() ?: return null
        nextToken() ?: return null // timeout
        val inodeTok = nextToken() ?: return null

        val inode = parseDecLong(s, inodeTok.first, inodeTok.second)
        if (inode <= 0L) return null
        val uid = parseDecInt(s, uidTok.first, uidTok.second)
        if (uid < 0) return null
        val localColon = s.lastIndexOf(':', local.second - 1)
        if (localColon < local.first) return null
        val localPort = parseHexInt(s, localColon + 1, local.second)
        if (localPort < 0) return null
        val remoteColon = s.indexOf(':', remote.first)
        if (remoteColon < 0 || remoteColon >= remote.second) return null
        val port = parseHexInt(s, remoteColon + 1, remote.second)
        if (port <= 0) return null
        val addr = address(s.substring(remote.first, remoteColon)) ?: return null
        if (isLocal(addr)) return null
        return Socket(proto, inode, uid, addr, port, localPort)
    }

    private fun parseHexInt(s: String, from: Int, to: Int): Int {
        if (from >= to || to - from > 8) return -1
        var v = 0
        for (i in from until to) {
            val d = hexDigit(s[i])
            if (d < 0) return -1
            v = (v shl 4) or d
        }
        return v
    }

    private fun parseDecInt(s: String, from: Int, to: Int): Int {
        if (from >= to) return -1
        var v = 0
        for (i in from until to) {
            val c = s[i]
            if (c !in '0'..'9') return -1
            v = v * 10 + (c - '0')
        }
        return v
    }

    private fun parseDecLong(s: String, from: Int, to: Int): Long {
        if (from >= to) return -1L
        var v = 0L
        for (i in from until to) {
            val c = s[i]
            if (c !in '0'..'9') return -1L
            v = v * 10L + (c - '0')
        }
        return v
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /**
     * The kernel prints each 32-bit word of the address in host byte order (little-endian on
     * Android devices). IPv4-mapped IPv6 addresses are reported as IPv4.
     */
    internal fun address(hex: String): String? {
        val len = hex.length
        if (len != 8 && len != 32) return null
        val bytes = ByteArray(len ushr 1)
        for (word in 0 until (len ushr 3)) {
            for (i in 0 until 4) {
                val pos = word * 8 + (3 - i) * 2
                val hi = hexDigit(hex[pos])
                val lo = hexDigit(hex[pos + 1])
                if (hi < 0 || lo < 0) return null
                bytes[word * 4 + i] = ((hi shl 4) or lo).toByte()
            }
        }
        if (bytes.size == 4) return v4(bytes, 0)
        val mapped = (0 until 10).all { bytes[it] == 0.toByte() } && bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        if (mapped) return v4(bytes, 12)
        val groups = IntArray(8) { i -> ((bytes[i * 2].toInt() and 0xFF) shl 8) or (bytes[i * 2 + 1].toInt() and 0xFF) }
        return compressV6(groups)
    }

    private fun v4(b: ByteArray, at: Int): String = buildString(15) {
        append(b[at].toInt() and 0xFF).append('.')
        append(b[at + 1].toInt() and 0xFF).append('.')
        append(b[at + 2].toInt() and 0xFF).append('.')
        append(b[at + 3].toInt() and 0xFF)
    }

    /** Shortens the longest run of zero groups to "::", as addresses are usually written. */
    private fun compressV6(groups: IntArray): String {
        var bestStart = -1; var bestLen = 0; var start = -1
        for (i in 0..8) {
            if (i < 8 && groups[i] == 0) { if (start < 0) start = i; continue }
            if (start >= 0 && i - start > bestLen && i - start > 1) { bestStart = start; bestLen = i - start }
            start = -1
        }
        return buildString(39) {
            var i = 0
            while (i < 8) {
                if (i == bestStart) {
                    append("::")
                    i += bestLen
                    continue
                }
                if (i > 0 && i != bestStart + bestLen) append(':')
                append(Integer.toHexString(groups[i]))
                i++
            }
        }
    }

    private fun isLocal(addr: String): Boolean =
        addr == "0.0.0.0" || addr.startsWith("127.") || addr == "::" || addr == "::1" || addr.startsWith("fe80:")

    private val OWNED_TCP_STATES = setOf(0x01, 0x02, 0x04, 0x05, 0x08, 0x09, 0x0B)
}
