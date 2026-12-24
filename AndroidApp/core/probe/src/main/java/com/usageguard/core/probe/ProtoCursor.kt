// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.probe

/** Forward-only reader over one protobuf message; enough for the few Perfetto fields we use. */
internal class ProtoCursor(private val data: ByteArray, from: Int, private val to: Int) {
    private var position = from
    var field = 0
        private set
    var isMessage = false
        private set
    /** Value of the current varint field. */
    var value = 0L
        private set
    private var start = 0
    private var end = 0

    fun next(): Boolean {
        if (position >= to) return false
        val key = varint()
        val fieldNumber = key ushr 3
        require(fieldNumber in 1L..Int.MAX_VALUE.toLong()) { "invalid field number" }
        field = fieldNumber.toInt()
        val type = (key and 7).toInt()
        isMessage = type == 2
        value = 0L
        when (type) {
            0 -> value = varint()
            1 -> {
                require(to - position >= 8) { "truncated trace" }
                position += 8
            }
            5 -> {
                require(to - position >= 4) { "truncated trace" }
                position += 4
            }
            2 -> {
                val rawLength = varint()
                require(rawLength in 0L..(to - position).toLong()) { "truncated trace" }
                val length = rawLength.toInt()
                start = position
                end = position + length
                position = end
            }
            else -> throw IllegalArgumentException("unsupported wire type $type")
        }
        return true
    }

    fun child() = ProtoCursor(data, start, end)

    /** Sum of a packed repeated varint field. */
    fun sumPacked(): Long {
        val savedPos = position
        val savedTo = to
        var sum = 0L
        position = start
        try {
            while (position < end) sum += varint(end)
        } finally {
            position = savedPos
        }
        return sum
    }

    fun text(limit: Int = Int.MAX_VALUE) = String(data, start, minOf(end - start, limit), Charsets.UTF_8)

    private fun varint(limit: Int = to): Long {
        var result = 0L
        var shift = 0
        while (true) {
            require(position < limit) { "truncated trace" }
            require(shift < 64) { "malformed varint" }
            val b = data[position++].toInt() and 0xff
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b < 0x80) return result
            shift += 7
        }
    }

    companion object {
        /** Calls [onEvent] with a cursor over every FtraceEvent in a Trace. */
        inline fun forEachFtraceEvent(trace: ByteArray, onEvent: (ProtoCursor) -> Unit) {
            val packets = ProtoCursor(trace, 0, trace.size)
            while (packets.next()) {
                if (packets.field != 1 || !packets.isMessage) continue
                val packet = packets.child()
                while (packet.next()) {
                    if (packet.field != 1 || !packet.isMessage) continue
                    val bundle = packet.child()
                    while (bundle.next()) {
                        if (bundle.field == 2 && bundle.isMessage) onEvent(bundle.child())
                    }
                }
            }
        }
    }
}
