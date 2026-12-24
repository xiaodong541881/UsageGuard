package com.usageguard.core.probe

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom

/**
 * Append-only spool of monitor events, retained until the app has consumed them.
 *
 * Records live in numbered segment files. A segment is removed after the app has acknowledged it,
 * and the oldest segment is also dropped when the configured byte limit is exceeded or free storage
 * runs low. Sequence gaps tell the app that records were lost.
 */
internal class EventSpool(
    private val directory: File,
    private val segmentBytes: Long = SEGMENT_BYTES,
    private val openSegment: (File) -> FileOutputStream = { FileOutputStream(it, true) }
) {
    @Volatile var limitBytes = DEFAULT_LIMIT_BYTES
    @Volatile var exclusions = MonitoringExclusions()
    @Volatile var writeFailureCount = 0L
        private set
    @Volatile var lastWriteError: String? = null
        private set

    @Synchronized fun lastSequence(): Long = seq

    private var seq: Long
    private var current: File
    private var currentBytes: Long
    private var currentStream: FileOutputStream? = null
    private var writesSinceTrim = 0
    private val epoch: Long
    private var rotateOnNextWrite = false
    private var readCursorFile: File? = null
    private var readCursorSeq = 0L
    private var readCursorOffset = 0L

    init {
        directory.mkdirs()
        val existing = segments()
        val newest = existing.lastOrNull()
        val tail = newest?.let(::scanTail)
        seq = tail?.sequence ?: 0L
        current = when {
            newest == null -> segmentFile(seq + 1)
            !endsWithNewline(newest) -> {
                // Keep a partial line where it is. Start a fresh segment so later records cannot
                // be appended onto that damaged line, and preserve a sequence gap if it was bad.
                if (tail?.validLastLine != true) seq++
                segmentFile(seq + 1).also { it.createNewFile() }
            }
            else -> newest
        }
        currentBytes = if (current.exists()) current.length() else 0L
        epoch = loadOrCreateEpoch(existing.isNotEmpty())
    }

    private fun loadOrCreateEpoch(hasSegments: Boolean): Long {
        val identity = File(directory, "events-epoch")
        if (hasSegments) {
            runCatching { identity.readText().toLong() }.getOrNull()?.let { return it }
        }
        val fresh = SecureRandom().nextLong().ushr(1).coerceAtLeast(1L)
        val staging = File(directory, ".events-epoch")
        staging.writeText(fresh.toString())
        Files.move(
            staging.toPath(),
            identity.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
        return fresh
    }

    @Synchronized
    fun append(event: JSONObject) {
        if (exclusions.blocksEvent(event)) return
        event.put("seq", ++seq)
        val needsNewSegment = currentBytes >= segmentBytes || rotateOnNextWrite
        if (needsNewSegment) {
            closeStream()
            current = segmentFile(seq)
            currentBytes = 0L
        }
        if (needsNewSegment || ++writesSinceTrim >= TRIM_EVERY) {
            writesSinceTrim = 0
            trim()
        }
        val line = (event.toString() + "\n").toByteArray(StandardCharsets.UTF_8)
        rotateOnNextWrite = true
        try {
            appendBytes(line)
        } catch (error: IOException) {
            // A failed write may be partially on disk, so truncate before trying once more.
            rollbackToCommittedSize(error)
            trim()
            try {
                appendBytes(line)
            } catch (retryError: IOException) {
                rollbackToCommittedSize(retryError)
                writeFailureCount++
                lastWriteError = "${retryError.javaClass.simpleName}: ${retryError.message.orEmpty().take(120)}"
                throw retryError
            }
        }
        rotateOnNextWrite = false
    }

    private fun appendBytes(bytes: ByteArray) {
        val sink = currentStream ?: openSegment(current).also { currentStream = it }
        sink.write(bytes)
        currentBytes += bytes.size
    }

    private fun rollbackToCommittedSize(error: IOException) {
        closeStream()
        if (current.length() <= currentBytes) return
        try {
            RandomAccessFile(current, "rw").use { it.setLength(currentBytes) }
        } catch (truncateError: IOException) {
            error.addSuppressed(truncateError)
            throw error
        }
    }

    private fun closeStream() {
        runCatching { currentStream?.close() }
        currentStream = null
    }

    /**
     * Returns events newer than [cursor] (oldest first, at most [max]). Segments that end at or
     * before the acknowledged cursor are removed. The response carries the oldest retained sequence
     * so the app can notice a gap.
     */
    @Synchronized
    fun read(knownEpoch: Long, cursor: Long, max: Int): JSONObject {
        val after = if (knownEpoch == epoch && cursor in 0..seq) cursor else 0L
        val initial = segments()
        for (index in 0 until initial.size - 1) {
            val segment = initial[index]
            val successor = initial[index + 1]
            // Older builds could put the next segment's first sequence inside the previous file.
            if (firstSequence(successor) <= after) {
                if (segment == readCursorFile) readCursorFile = null
                segment.delete()
            }
        }

        val remaining = segments()
        val events = JSONArray()
        var more = false
        var cursorFile: File? = null
        var cursorSeq = after
        var cursorOffset = 0L

        for (file in remaining) {
            val start = if (file == readCursorFile && after == readCursorSeq && readCursorOffset <= file.length()) {
                readCursorOffset
            } else 0L
            RandomAccessFile(file, "r").use { input ->
                if (start > 0L) input.seek(start)
                val reader = LineReader(input, start)
                while (true) {
                    val lineStart = reader.position
                    val line = reader.readLineUtf8() ?: break
                    val lineEnd = reader.position
                    val numericSeq = seqFromJsonPrefix(line)
                    if (numericSeq != null && numericSeq <= cursorSeq) continue
                    val event = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    val eventSeq = event.optLong("seq")
                    if (eventSeq <= cursorSeq) continue
                    if (events.length() >= max) {
                        more = true
                        if (cursorFile == null) {
                            cursorFile = file
                            cursorSeq = after
                            cursorOffset = lineStart
                        }
                        break
                    }
                    events.put(event)
                    cursorFile = file
                    cursorSeq = eventSeq
                    cursorOffset = lineEnd
                }
            }
            if (more) break
        }

        if (cursorFile != null) {
            readCursorFile = cursorFile
            readCursorSeq = cursorSeq
            readCursorOffset = cursorOffset
        }
        val first = remaining.firstOrNull()?.let(::firstSequence) ?: (seq + 1)
        return JSONObject()
            .put("epoch", epoch)
            .put("events", events)
            .put("last", seq)
            .put("first", first)
            .put("more", more)
    }

    /** Reads the numeric `"seq":` field directly to skip acknowledged rows without JSON parsing. */
    private fun seqFromJsonPrefix(line: String): Long? {
        val marker = line.indexOf("\"seq\":")
        if (marker < 0) return null
        var index = marker + 6
        while (index < line.length && line[index] == ' ') index++
        if (index >= line.length || line[index] !in '0'..'9') return null
        var value = 0L
        while (index < line.length && line[index] in '0'..'9') {
            value = value * 10L + (line[index] - '0')
            index++
        }
        return value
    }

    /** Reads UTF-8 lines from a random-access file while keeping exact byte offsets. */
    private class LineReader(private val input: RandomAccessFile, startOffset: Long) {
        private val buffer = ByteArray(16_384)
        private var bufferPos = 0
        private var bufferLen = 0
        private val lineBytes = ByteArrayOutputStream(512)
        var position = startOffset
            private set

        fun readLineUtf8(): String? {
            lineBytes.reset()
            var readAnything = false
            while (true) {
                if (bufferPos >= bufferLen) {
                    bufferLen = input.read(buffer)
                    bufferPos = 0
                    if (bufferLen <= 0) break
                }
                readAnything = true
                var newline = -1
                for (i in bufferPos until bufferLen) {
                    if (buffer[i] == '\n'.code.toByte()) {
                        newline = i
                        break
                    }
                }
                if (newline >= 0) {
                    val count = newline - bufferPos
                    if (count > 0) lineBytes.write(buffer, bufferPos, count)
                    position += (count + 1).toLong()
                    bufferPos = newline + 1
                    return lineBytes.toString(StandardCharsets.UTF_8.name()).trimEnd('\r')
                }
                val count = bufferLen - bufferPos
                lineBytes.write(buffer, bufferPos, count)
                position += count.toLong()
                bufferPos = bufferLen
            }
            return if (readAnything) lineBytes.toString(StandardCharsets.UTF_8.name()).trimEnd('\r') else null
        }
    }

    @Synchronized
    fun sizeBytes(): Long = segments().sumOf { it.length() }

    /** Removes oldest segments while above the byte limit or short on free space; keeps the newest. */
    private fun trim() {
        var all = segments()
        var total = all.sumOf { it.length() }
        while (all.size > 1) {
            val tooLarge = limitBytes > 0 && total > limitBytes
            val lowSpace = directory.usableSpace < MIN_FREE_BYTES
            if (!tooLarge && !lowSpace) break
            val oldest = all.first()
            total -= oldest.length()
            if (oldest == readCursorFile) readCursorFile = null
            oldest.delete()
            all = all.drop(1)
        }
    }

    private fun segments(): List<File> =
        directory.listFiles { file -> file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy(::firstSequence)

    private fun segmentFile(firstSeq: Long) = File(directory, "$PREFIX$firstSeq$SUFFIX")

    private fun firstSequence(file: File): Long =
        file.name.removePrefix(PREFIX).removeSuffix(SUFFIX).toLongOrNull() ?: 0L

    private data class Tail(val sequence: Long, val validLastLine: Boolean)

    private fun scanTail(file: File): Tail {
        var lastSequence = firstSequence(file) - 1
        var lastValid = false
        file.forEachLine { line ->
            val value = runCatching { JSONObject(line).getLong("seq") }.getOrNull()
            lastValid = value != null
            if (value != null) lastSequence = value
        }
        return Tail(lastSequence, lastValid)
    }

    private fun endsWithNewline(file: File): Boolean {
        val length = file.length()
        if (length == 0L) return true
        return RandomAccessFile(file, "r").use { input ->
            input.seek(length - 1)
            input.read() == '\n'.code
        }
    }

    companion object {
        private const val PREFIX = "events-"
        private const val SUFFIX = ".jsonl"
        const val SEGMENT_BYTES = 8L * 1024 * 1024
        const val DEFAULT_LIMIT_BYTES = 256L * 1024 * 1024
        /** Regardless of the configured limit, never consume the last part of free storage. */
        const val MIN_FREE_BYTES = 512L * 1024 * 1024
        private const val TRIM_EVERY = 64
    }
}