package com.liuml.apptimelimiter.diagnostics

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal class DiagnosticStorageState {
    val lock = Any()
    val generation = AtomicLong()
}

/** Production file/queue boundary. All append work (including settings reads) is deferred. */
internal class DiagnosticFileStore(
    private val logFile: () -> File,
    private val exportDirectory: () -> File,
    private val enabled: () -> Boolean,
    private val execute: (() -> Unit) -> Unit,
    private val state: DiagnosticStorageState,
) {
    fun enqueueAuthorized(work: () -> Unit) {
        val generation = state.generation.get()
        runCatching {
            execute {
                // Catch inside the task too: a failing diagnostic must never kill a worker/process.
                runCatching {
                    synchronized(state.lock) {
                        if (generation == state.generation.get() && enabled()) work()
                    }
                }
            }
        }
    }

    fun append(line: () -> String) = enqueueAuthorized {
        val file = logFile()
        val entry = line().toByteArray(Charsets.UTF_8)
        if (file.exists() && file.length() + entry.size > MAX_BYTES) {
            // Retain a byte-bounded suffix, aligned to the next complete line.
            val bytes = file.readBytes()
            val start = (bytes.size - MAX_BYTES / 2).coerceAtLeast(0)
            val newline = (start until bytes.size).firstOrNull { bytes[it] == '\n'.code.toByte() }
            file.writeBytes(if (newline == null) byteArrayOf() else bytes.copyOfRange(newline + 1, bytes.size))
        }
        file.appendBytes(entry.takeLast(MAX_BYTES / 2).toByteArray())
    }

    fun readLatest(limit: Int): List<String> = synchronized(state.lock) {
        val file = logFile()
        if (!file.exists()) emptyList() else file.readLines().takeLast(limit.coerceIn(1, 2_000)).asReversed()
    }

    fun clear(clearTimeline: () -> Unit) = synchronized(state.lock) {
        state.generation.incrementAndGet()
        logFile().takeIf { it.exists() }?.writeText("")
        exportDirectory().listFiles()?.filter { it.isFile && it.name.startsWith(EXPORT_PREFIX) }
            ?.forEach { check(it.delete() || !it.exists()) { "diagnostic_export_clear_failed" } }
        clearTimeline()
    }

    fun export(headerAndEvents: () -> Pair<String, String>): File {
        val generation = state.generation.get()
        // Do not hold the file lock while querying authority/outbox state.
        val (header, events) = headerAndEvents()
        return synchronized(state.lock) {
            check(generation == state.generation.get()) { "diagnostics_cleared_during_export" }
            val directory = exportDirectory().apply { check(isDirectory || mkdirs()) }
            val file = File(directory, "$EXPORT_PREFIX-${UUID.randomUUID()}.txt")
            val contents = logFile().takeIf { it.exists() }?.readText().orEmpty()
            file.writeText(header + contents + events)
            directory.listFiles()?.filter { it.isFile && it.name.startsWith(EXPORT_PREFIX) && it != file }
                ?.sortedByDescending { it.lastModified() }?.drop(MAX_EXPORTS - 1)
                ?.forEach { check(it.delete() || !it.exists()) { "diagnostic_export_prune_failed" } }
            file
        }
    }

    private companion object {
        const val MAX_BYTES = 256 * 1024
        const val MAX_EXPORTS = 4
        const val EXPORT_PREFIX = "app-time-limiter-diagnostics"
    }
}
