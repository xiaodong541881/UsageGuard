package com.usageguard.core.probe

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Executes a short platform command with a hard timeout and a bounded amount of captured output. */
internal object Shell {
    class Result(val exitCode: Int, val output: String, val truncated: Boolean)
    class StartFailed(cause: IOException) : IOException(cause)

    private const val MAX_OUTPUT_CHARS = 8_000_000

    fun run(
        command: List<String>,
        stdin: String? = null,
        timeoutMs: Long = 10_000,
        stdinFile: File? = null
    ): Result {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (error: IOException) {
            throw StartFailed(error)
        }

        val feeder = startFeeder(process, stdin, stdinFile)
        val collector = OutputCollector()
        val reader = Thread({
            runCatching {
                process.inputStream.bufferedReader().use { stream ->
                    val chunk = CharArray(8192)
                    while (true) {
                        val read = stream.read(chunk)
                        if (read < 0) break
                        collector.append(chunk, read)
                    }
                }
            }.onFailure { collector.failure = it }
        }, "shell-reader").apply {
            isDaemon = true
            start()
        }

        if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            runCatching { process.inputStream.close() }
            runCatching { process.outputStream.close() }
            reader.join(1_000)
            feeder?.join(500)
            throw IllegalStateException("${command.first()} timed out")
        }

        reader.join(2_000)
        feeder?.join(1_000)
        check(!reader.isAlive) { "command output did not finish" }
        collector.failure?.let { throw IllegalStateException("command output could not be read", it) }
        return Result(process.exitValue(), collector.text.toString(), collector.truncated)
    }

    private fun startFeeder(process: Process, stdin: String?, stdinFile: File?): Thread? {
        if (stdin == null && stdinFile == null) {
            runCatching { process.outputStream.close() }
            return null
        }
        return Thread({
            runCatching {
                process.outputStream.use { sink ->
                    if (stdin != null) sink.write(stdin.toByteArray())
                    stdinFile?.inputStream()?.use { it.copyTo(sink) }
                }
            }
        }, "shell-feeder").apply {
            isDaemon = true
            start()
        }
    }

    private class OutputCollector {
        val text = StringBuilder()
        var truncated = false
        var failure: Throwable? = null

        fun append(buffer: CharArray, length: Int) {
            val room = (MAX_OUTPUT_CHARS - text.length).coerceAtLeast(0)
            val accepted = minOf(length, room)
            if (accepted > 0) text.append(buffer, 0, accepted)
            if (length > accepted) truncated = true
        }
    }
}