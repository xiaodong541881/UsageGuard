package com.usageguard.core.probe

/**
 * Aggregates packet metadata from Perfetto's android.network_packets source (Android 14+).
 * Only byte counts, ports, protocol and owning uid are read; payload and addresses are ignored.
 */
object NetworkPackets {
    data class Flow(val uid: Int, val proto: String, val localPort: Int, val remotePort: Int)

    /** Outgoing trace timestamps and byte counts are retained to place uploads on a timeline. */
    class Bytes {
        var sent = 0L
        var received = 0L
        val sentAt = ArrayList<Pair<Long, Long>>()
    }

    data class Result(val flows: Map<Flow, Bytes>, val watermarkNs: Long)

    fun parse(trace: ByteArray, watermarkNs: Long): Result {
        val flows = HashMap<Flow, Bytes>()
        var latest = watermarkNs

        val traceCursor = ProtoCursor(trace, 0, trace.size)
        while (traceCursor.next()) {
            if (traceCursor.field != 1 || !traceCursor.isMessage) continue
            val packet = traceCursor.child()

            var timestamp = 0L
            var singleEvent: ProtoCursor? = null
            var bundleCursor: ProtoCursor? = null
            while (packet.next()) {
                when (packet.field) {
                    8 -> timestamp = packet.value
                    88 -> if (packet.isMessage) singleEvent = packet.child()
                    92 -> if (packet.isMessage) bundleCursor = packet.child()
                }
            }

            if (timestamp <= watermarkNs) continue
            val event = singleEvent
            val bundle = bundleCursor
            if (event == null && bundle == null) continue
            if (timestamp > latest) latest = timestamp

            if (event != null) {
                val decoded = decodeEvent(event) ?: continue
                accumulate(flows, decoded, decoded.length, timestamp)
            } else if (bundle != null) {
                var context: DecodedEvent? = null
                var totalLength = -1L
                var packedLengths = 0L
                while (bundle.next()) {
                    when (bundle.field) {
                        2 -> if (bundle.isMessage) context = decodeEvent(bundle.child())
                        4 -> if (bundle.isMessage) packedLengths += bundle.sumPacked()
                        else packedLengths += bundle.value
                        7 -> totalLength = bundle.value
                    }
                }
                val decoded = context ?: continue
                val length = if (totalLength >= 0) totalLength else packedLengths
                accumulate(flows, decoded, length, timestamp)
            }
        }
        return Result(flows, latest)
    }

    private class DecodedEvent(val flow: Flow, val outgoing: Boolean, val length: Long)

    private fun decodeEvent(cursor: ProtoCursor): DecodedEvent? {
        var direction = 0L
        var length = 0L
        var uid = -1L
        var ipProto = 0L
        var localPort = 0L
        var remotePort = 0L
        while (cursor.next()) {
            when (cursor.field) {
                1 -> direction = cursor.value
                3 -> length = cursor.value
                4 -> uid = cursor.value
                6 -> ipProto = cursor.value
                8 -> localPort = cursor.value
                9 -> remotePort = cursor.value
            }
        }
        val protoName = when (ipProto) {
            6L -> "tcp"
            17L -> "udp"
            else -> return null
        }
        if (uid < 0 || direction !in 1L..2L) return null
        return DecodedEvent(
            flow = Flow(uid.toInt(), protoName, localPort.toInt(), remotePort.toInt()),
            outgoing = direction == 2L,
            length = length
        )
    }

    private fun accumulate(flows: HashMap<Flow, Bytes>, event: DecodedEvent, length: Long, timestamp: Long) {
        val bytes = flows.getOrPut(event.flow) { Bytes() }
        if (event.outgoing) {
            bytes.sent += length
            bytes.sentAt += timestamp to length
        } else {
            bytes.received += length
        }
    }
}