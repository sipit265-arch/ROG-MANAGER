package com.kynos88.rog

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** Reusable root shell for read-only telemetry. Calls are serialized and bounded. */
internal object RootShellSession {
    private val lock = Any()
    private val ids = AtomicLong(0L)
    private val readerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RogRootShellReader").apply { isDaemon = true }
    }
    private var process: Process? = null
    private var input: BufferedWriter? = null
    private var output: BufferedReader? = null

    private fun ensureStarted(): Boolean {
        if (process?.isAlive == true && input != null && output != null) return true
        closeLocked()
        return try {
            val p = ProcessBuilder("su").redirectErrorStream(true).start()
            process = p
            input = BufferedWriter(OutputStreamWriter(p.outputStream))
            output = BufferedReader(InputStreamReader(p.inputStream))
            true
        } catch (_: Exception) {
            closeLocked()
            false
        }
    }

    fun execute(command: String, timeoutMs: Long = 2500L): String? = synchronized(lock) {
        if (!ensureStarted()) return@synchronized null
        val marker = "__ROG_ROOT_END_${ids.incrementAndGet()}__"
        val writer = input ?: return@synchronized null
        val reader = output ?: return@synchronized null
        try {
            writer.write(command)
            writer.newLine()
            writer.write("printf '%s\\n' '$marker'")
            writer.newLine()
            writer.flush()
            val future = readerExecutor.submit<String> {
                val result = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: throw IllegalStateException("root shell closed")
                    if (line == marker) break
                    if (result.length < 1_000_000) result.append(line).append('\n')
                }
                result.toString()
            }
            try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                future.cancel(true)
                closeLocked()
                null
            } catch (_: Exception) {
                closeLocked()
                null
            }
        } catch (_: Exception) {
            closeLocked()
            null
        }
    }

    fun close() = synchronized(lock) { closeLocked() }

    private fun closeLocked() {
        try { input?.write("exit\n"); input?.flush() } catch (_: Exception) { }
        try { process?.destroy() } catch (_: Exception) { }
        try { output?.close() } catch (_: Exception) { }
        try { input?.close() } catch (_: Exception) { }
        process = null
        input = null
        output = null
    }
}
