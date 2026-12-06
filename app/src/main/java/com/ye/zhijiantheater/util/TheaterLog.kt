package com.ye.zhijiantheater.util

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

object TheaterLog {
    private const val DISK_LIMIT = 256 * 1024
    private val ring = TheaterLogRing()
    private var diskFile: File? = null
    private val diskLock = Any()
    private var pending = false
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "theater-diagnostics").apply { isDaemon = true }
    }

    fun attachDiskSink(dir: File) {
        if (synchronized(this) { diskFile != null }) return
        val file = File(dir, "theater.log")
        val previous = try {
            dir.mkdirs()
            if (file.isFile && file.length() <= DISK_LIMIT) file.readLines(Charsets.UTF_8).takeLast(400) else emptyList()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
        synchronized(this) {
            if (diskFile != null) return
            if (previous.isNotEmpty()) {
                val current = ring.entries()
                ring.clear()
                (previous + current).forEach(ring::append)
            }
            diskFile = file
            scheduleWrite()
        }
    }

    fun i(tag: String, event: String, fields: Map<String, Any?> = emptyMap()) =
        record("I", tag, event, null, fields)
    fun w(tag: String, event: String, error: Throwable? = null, fields: Map<String, Any?> = emptyMap()) =
        record("W", tag, event, error, fields)
    fun e(tag: String, event: String, error: Throwable? = null, fields: Map<String, Any?> = emptyMap()) =
        record("E", tag, event, error, fields)

    fun recordUncaughtCrashSync(error: Throwable) {
        try {
            val stack = error.stackTrace
            val topFrames = stack.take(2).toMutableList()
            val appFrame = stack.drop(2).firstOrNull { it.className.startsWith("com.ye.zhijiantheater.") }
            if (appFrame != null && topFrames.none { it.className.startsWith("com.ye.zhijiantheater.") }) {
                topFrames += appFrame
            }
            val frames = topFrames.joinToString(" <- ") { frame ->
                "${TheaterLogRedactor.redact(frame.className)}.${TheaterLogRedactor.redact(frame.methodName)}:${frame.lineNumber}"
            }
            val cause = error.cause
            val line = buildString {
                append("${Instant.now()} E Crash uncaught_crash ")
                append(formatField("errorClass", error.javaClass.simpleName))
                if (cause != null && cause !== error) append(" ").append(formatField("causeClass", cause.javaClass.simpleName))
                if (frames.isNotEmpty()) append(" frames=").append(frames)
            }
            synchronized(diskLock) {
                val file = synchronized(this) {
                    ring.append(line)
                    diskFile
                } ?: return
                FileOutputStream(file, true).use { output ->
                    output.write("\n$line".toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
            }
        } catch (_: Throwable) {
            // The original uncaught failure must reach the platform handler even under memory pressure.
        }
    }

    fun exportText(header: Map<String, String> = emptyMap()): String = buildString {
        for ((key, value) in header) appendLine(formatField(key, value))
        appendLine(ring.formatDump())
    }

    private fun formatField(key: String, value: Any?) =
        "${TheaterLogRedactor.redact(key)}=${TheaterLogRedactor.field(key, value)}"

    private fun record(level: String, tag: String, event: String, error: Throwable?, fields: Map<String, Any?>) {
        val line = buildString {
            append("${Instant.now()} $level ${TheaterLogRedactor.redact(tag)} ${TheaterLogRedactor.redact(event)}")
            for ((key, value) in fields) append(" ").append(formatField(key, value))
            // Network and serialization exception messages can contain the entire response body.
            if (error != null) append(" ").append(formatField("errorClass", error.javaClass.simpleName))
        }
        synchronized(this) {
            ring.append(line)
            scheduleWrite()
        }
    }

    // Called under the object monitor. Coalesce bursts and keep all filesystem writes off callers' threads.
    private fun scheduleWrite() {
        val file = diskFile ?: return
        if (pending) return
        pending = true
        writer.execute {
            synchronized(diskLock) { writeSnapshot(file) }
        }
    }

    private fun writeSnapshot(file: File) {
        val lines = synchronized(this) {
            pending = false
            ring.entries()
        }
        diskBestEffort {
            file.parentFile?.mkdirs()
            var bytes = 0
            val retained = lines.asReversed().takeWhile {
                bytes += it.toByteArray(Charsets.UTF_8).size + 1
                bytes <= DISK_LIMIT
            }
            val temp = File(file.parentFile, "theater.tmp")
            temp.writeText(retained.asReversed().joinToString("\n"), Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    private inline fun diskBestEffort(block: () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            // Memory diagnostics stay available.
        } catch (_: RuntimeException) {
            // Diagnostics persistence must never crash caller or background writer threads.
        }
    }
}
