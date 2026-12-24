package com.usageguard.core.probe

/**
 * Matches atrace AIDL server slices with binder driver transactions in a Perfetto trace to recover
 * which client thread called which interface method.
 *
 * Server slices are named "AIDL::<lang>::<Interface>::<method>::server" (or "::cppServer" for
 * native services; Android 11 omits the "AIDL::<lang>::" prefix). The server thread's
 * binder_transaction_received identifies a transaction previously emitted by the caller thread.
 * A transaction that no slice claims can still be attributed through [providerOperation].
 */
object BinderCalls {
    /** [timestampNs] uses the trace clock. [clientTid] is a thread ID, not a process ID. */
    data class Call(val timestampNs: Long, val clientTid: Int, val iface: String, val method: String)

    data class Result(val calls: List<Call>, val watermarkNs: Long)

    // Android 11: "<Interface>::<method>::cppServer"; later releases add "AIDL::<lang>::".
    private val serverSlice = Regex("^B\\|\\d+\\|(?:AIDL::\\w+::)?([A-Za-z0-9_.$]+)::(\\w+)::(server|cppServer)\\s*$")

    private class Transaction(val timestampNs: Long, val clientTid: Int, val serverPid: Int, val code: Int)
    private class Received(val timestampNs: Long, val debugId: Long)
    private class Slice(val timestampNs: Long, val serverTid: Int, val iface: String, val method: String)

    /**
     * Collects calls newer than [watermarkNs] that [selected] accepts. The returned watermark is
     * the newest trace timestamp observed, suitable for the next overlapping trace read.
     */
    fun parse(
        trace: ByteArray,
        watermarkNs: Long,
        providerOperation: (serverPid: Int, code: Int) -> Pair<String, String>? = { _, _ -> null },
        selected: (iface: String, method: String) -> Boolean
    ): Result {
        val transactions = HashMap<Long, Transaction>()
        val receivedByThread = HashMap<Int, MutableList<Received>>()
        val slices = ArrayList<Slice>()
        var latest = watermarkNs

        ProtoCursor.forEachFtraceEvent(trace) { event ->
            var timestamp = 0L
            var tid = 0
            while (event.next()) {
                when (event.field) {
                    1 -> timestamp = event.value
                    2 -> tid = event.value.toInt()
                    50 -> if (event.isMessage) {
                        val payload = event.child()
                        var debugId = -1L
                        var reply = 0L
                        var serverPid = 0
                        var code = 0
                        while (payload.next()) {
                            when (payload.field) {
                                1 -> debugId = payload.value
                                3 -> serverPid = payload.value.toInt()
                                5 -> reply = payload.value
                                6 -> code = payload.value.toInt()
                            }
                        }
                        if (debugId >= 0 && reply == 0L) {
                            transactions[debugId] = Transaction(timestamp, tid, serverPid, code)
                        }
                    }
                    51 -> if (event.isMessage) {
                        val payload = event.child()
                        while (payload.next()) {
                            if (payload.field == 1) {
                                receivedByThread.getOrPut(tid) { ArrayList() }
                                    .add(Received(timestamp, payload.value))
                            }
                        }
                    }
                    3 -> if (event.isMessage) {
                        val payload = event.child()
                        while (payload.next()) {
                            if (payload.field == 2 && payload.isMessage) {
                                val match = serverSlice.find(payload.text(256)) ?: continue
                                slices.add(
                                    Slice(
                                        timestampNs = timestamp,
                                        serverTid = tid,
                                        iface = match.groupValues[1].substringAfterLast('.'),
                                        method = match.groupValues[2]
                                    )
                                )
                            }
                        }
                    }
                }
            }
            if (timestamp > latest) latest = timestamp
        }

        receivedByThread.values.forEach { list -> list.sortBy { it.timestampNs } }
        val claimed = HashSet<Long>()
        val calls = ArrayList<Call>()

        for (slice in slices.sortedBy { it.timestampNs }) {
            val received = receivedByThread[slice.serverTid] ?: continue
            val insertion = received.binarySearchBy(slice.timestampNs) { it.timestampNs }
            val index = if (insertion >= 0) insertion else -insertion - 2
            val transactionReceived = received.getOrNull(index) ?: continue
            if (slice.timestampNs - transactionReceived.timestampNs > MAX_DISPATCH_NS) continue
            // Claim the transaction even when this slice is filtered out, so it is not retried as a provider call.
            if (!claimed.add(transactionReceived.debugId)) continue
            if (slice.timestampNs <= watermarkNs || !selected(slice.iface, slice.method)) continue
            val transaction = transactions[transactionReceived.debugId] ?: continue
            calls.add(Call(slice.timestampNs, transaction.clientTid, slice.iface, slice.method))
        }

        for ((debugId, transaction) in transactions) {
            if (transaction.timestampNs <= watermarkNs || debugId in claimed) continue
            val operation = providerOperation(transaction.serverPid, transaction.code) ?: continue
            if (selected(operation.first, operation.second)) {
                calls.add(Call(transaction.timestampNs, transaction.clientTid, operation.first, operation.second))
            }
        }
        return Result(calls.sortedBy { it.timestampNs }, latest)
    }

    private const val MAX_DISPATCH_NS = 100_000_000L
}