package com.usageguard.core.probe

/**
 * Extracts process and thread names from Perfetto process-tree packets so callers that exited
 * before the trace was read can still be identified.
 *
 * Protobuf field map used here: Trace.packet = 1; TracePacket.process_tree = 2;
 * ProcessTree.processes = 1 (pid = 1, name = 2, cmdline = 3, uid = 5);
 * ProcessTree.threads = 2 (tid = 1, name = 2, tgid = 3).
 */
object ProcessTreeScan {
    data class Process(val uid: Int, val name: String)
    data class Thread(val pid: Int, val name: String?)
    data class Tree(val processes: Map<Int, Process>, val threads: Map<Int, Thread>)

    fun parse(trace: ByteArray): Tree {
        val processes = HashMap<Int, Process>()
        val threads = HashMap<Int, Thread>()

        val traceCursor = ProtoCursor(trace, 0, trace.size)
        while (traceCursor.next()) {
            if (traceCursor.field != 1 || !traceCursor.isMessage) continue
            val packet = traceCursor.child()
            while (packet.next()) {
                if (packet.field != 2 || !packet.isMessage) continue
                val processTree = packet.child()
                while (processTree.next()) {
                    if (!processTree.isMessage) continue
                    val isProcess = processTree.field == 1
                    val isThread = processTree.field == 2
                    if (!isProcess && !isThread) continue
                    val node = processTree.child()
                    var pidOrTid = -1
                    var uid = -1
                    var tgid = -1
                    var name: String? = null
                    while (node.next()) {
                        when (node.field) {
                            1 -> pidOrTid = node.value.toInt()
                            2 -> if (node.isMessage) name = node.text(256)
                            3 -> if (node.isMessage) {
                                if (name == null) name = node.text(256)
                            } else {
                                tgid = node.value.toInt()
                            }
                            5 -> uid = node.value.toInt()
                        }
                    }
                    if (pidOrTid < 0) continue
                    if (isProcess) {
                        if (uid >= 0 && name != null) {
                            processes[pidOrTid] = Process(uid, name.substringBefore('\u0000'))
                        }
                    } else if (tgid >= 0) {
                        threads[pidOrTid] = Thread(tgid, name)
                    }
                }
            }
        }
        return Tree(processes, threads)
    }
}