package com.usageguard.core.probe

/** Minimal forward-only protobuf reader covering the wire types used by Perfetto traces. */
internal class ProtoCursor(private val data: ByteArray, from: Int, private val limit: Int) {
    private var position = from
    private var bodyStart = 0
    private var bodyEnd = 0

    var field = 0
        private set
    var isMessage = false
        private set
    var value = 0L
        private set

    fun next(): Boolean {
        if (position >= limit) return false
        val key = readVarint()
        val number = key ushr 3
        require(number in 1L..Int.MAX_VALUE.toLong()) { "invalid field number" }
        field = number.toInt()
        value = 0L

        when (val wireType = (key and 7L).toInt()) {
            0 -> {
                isMessage = false
                value = readVarint()
            }
            1 -> {
                isMessage = false
                require(limit - position >= 8) { "truncated trace" }
                position += 8
            }
            2 -> {
                isMessage = true
                val length = readVarint()
                require(length in 0L..(limit - position).toLong()) { "truncated trace" }
                bodyStart = position
                bodyEnd = position + length.toInt()
                position = bodyEnd
            }
            5 -> {
                isMessage = false
                require(limit - position >= 4) { "truncated trace" }
                position += 4
            }
            else -> throw IllegalArgumentException("unsupported wire type $wireType")
        }
        return true
    }

    fun child(): ProtoCursor = ProtoCursor(data, bodyStart, bodyEnd)

    /** Sums all varints in a packed repeated field without moving this cursor. */
    fun sumPacked(): Long {
        var cursor = bodyStart
        var total = 0L
        while (cursor < bodyEnd) {
            var result = 0L
            var shift = 0
            while (true) {
                require(cursor < bodyEnd) { "truncated trace" }
                require(shift < 64) { "malformed varint" }
                val byte = data[cursor++].toInt() and 0xFF
                result = result or ((byte and 0x7F).toLong() shl shift)
                if (byte < 0x80) break
                shift += 7
            }
            total += result
        }
        return total
    }

    fun text(limit: Int = Int.MAX_VALUE): String =
        String(data, bodyStart, minOf(bodyEnd - bodyStart, limit), Charsets.UTF_8)

    private fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            require(position < limit) { "truncated trace" }
            require(shift < 64) { "malformed varint" }
            val byte = data[position++].toInt() and 0xFF
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte < 0x80) return result
            shift += 7
        }
    }

    companion object {
        /** Visits every FtraceEvent nested in a Perfetto Trace. */
        inline fun forEachFtraceEvent(trace: ByteArray, onEvent: (ProtoCursor) -> Unit) {
            val traceCursor = ProtoCursor(trace, 0, trace.size)
            while (traceCursor.next()) {
                if (traceCursor.field != 1 || !traceCursor.isMessage) continue
                val tracePacket = traceCursor.child()
                while (tracePacket.next()) {
                    if (tracePacket.field != 1 || !tracePacket.isMessage) continue
                    val ftraceBundle = tracePacket.child()
                    while (ftraceBundle.next()) {
                        if (ftraceBundle.field == 2 && ftraceBundle.isMessage) {
                            onEvent(ftraceBundle.child())
                        }
                    }
                }
            }
        }
    }
}