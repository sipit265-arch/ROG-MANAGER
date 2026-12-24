package com.kynos88.rog

import android.content.Context
import android.os.FileObserver
import android.util.Base64
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** Read-only app side of the root telemetry IPC. The daemon publishes by same-directory rename. */
internal object TelemetryIpc {
    data class Snapshot(
        val line: String,
        val pkg: String,
        val statsDump: String,
        val seq: Long?,
        val tsMs: Long?,
        val schema: Int = 1,
        val uptimeMs: Long? = null,
        val timestampMs: Long? = null,
        val fields: Map<String, FieldValue> = emptyMap()
    )

    data class FieldValue(val value: String, val valid: Boolean, val source: String, val error: String)

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RogTelemetryIpc").apply { isDaemon = true }
    }
    private val current = AtomicReference<Snapshot?>(null)
    @Volatile private var directory: File? = null
    @Volatile private var observer: FileObserver? = null
    @Volatile private var appContext: Context? = null
    private val lastBeats = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Synchronized
    fun start(context: Context) {
        appContext = context.applicationContext
        val dir = File(context.cacheDir, "ipc")
        if (!dir.exists()) dir.mkdirs()
        if (directory?.absolutePath == dir.absolutePath && observer != null && dir.isDirectory) {
            refresh(dir)
            return
        }
        observer?.stopWatching()
        directory = dir
        observer = object : FileObserver(dir.absolutePath,
            FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.CREATE or
                FileObserver.ATTRIB or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF) {
            override fun onEvent(event: Int, path: String?) {
                if ((event and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF)) != 0) {
                    current.set(null)
                    io.execute { appContext?.let { recoverObserver(it) } }
                } else if (path == null || path == "telemetry.state") {
                    io.execute { refresh(dir) }
                }
            }
        }.also { it.startWatching() }
        refresh(dir)
    }

    @Synchronized
    private fun recoverObserver(context: Context) {
        observer?.stopWatching()
        observer = null
        directory = null
        current.set(null)
        start(context)
    }

    private fun refresh(dir: File) {
        val file = File(dir, "telemetry.state")
        val text = try {
            if (!dir.isDirectory || !file.isFile || !file.canRead()) { current.set(null); return }
            file.readText()
        } catch (_: Exception) { current.set(null); return }
        val values = LinkedHashMap<String, String>()
        text.lineSequence().forEach { row ->
            val at = row.indexOf('=')
            if (at > 0) values[row.substring(0, at)] = row.substring(at + 1)
        }
        val tick = values["fps_tick"].orEmpty()
        val tickParts = tick.split(' ', limit = 4)
        val seq = tickParts.getOrNull(0)?.toLongOrNull()
        val ts = tickParts.getOrNull(1)?.toLongOrNull()
        val schema = values["schema"]?.toIntOrNull() ?: 1
        if (schema !in 1..2) { current.set(null); return }
        if (schema == 2 && values["end_marker"] != "ROG_TELEMETRY_END") { current.set(null); return }
        val line = values["fps_line"] ?: tickParts.getOrNull(2)
        if (line == null) { current.set(null); return }
        val pkg = values["fps_pkg"] ?: tickParts.getOrNull(3) ?: ""
        val stats = try {
            val encoded = values["fps_stats_b64"].orEmpty()
            if (encoded.isEmpty()) "" else String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Exception) { "" }
        val rawTimestamp = values["timestamp_ms"]?.toLongOrNull()
        val fileMtime = file.lastModified()
        val now = System.currentTimeMillis()
        val timestamp = when {
            rawTimestamp != null && kotlin.math.abs(now - rawTimestamp) <= 30_000L -> rawTimestamp
            fileMtime > 0L && kotlin.math.abs(now - fileMtime) <= 30_000L -> fileMtime
            else -> 0L
        }
        if (schema == 2 && (values["seq"]?.toLongOrNull() == null ||
                values["uptime_ms"]?.toLongOrNull() == null || rawTimestamp == null ||
                seq == null || seq != values["seq"]?.toLongOrNull())) {
            current.set(null); return
        }
        if (timestamp <= 0L || now - timestamp > 5_000L || timestamp - now > 30_000L) {
            current.set(null); return
        }
        val fields = LinkedHashMap<String, FieldValue>()
        if (schema == 2) {
            values.forEach { (key, value) ->
                if (key.endsWith(".value")) {
                    val name = key.removeSuffix(".value")
                    fields[name] = FieldValue(
                        value, values["$name.valid"] == "1",
                        values["$name.source"].orEmpty(), values["$name.error"].orEmpty()
                    )
                }
            }
        }
        current.set(Snapshot(line, pkg, stats, seq, ts, schema, values["uptime_ms"]?.toLongOrNull(), timestamp, fields))
    }

    fun latest(): Snapshot? {
        val now = System.currentTimeMillis()
        var snap = current.get()
        val dir = directory
        if (dir != null && (snap == null || (snap.timestampMs ?: 0L) <= 0L || now - (snap.timestampMs ?: 0L) > 1_200L)) {
            refresh(dir)
            snap = current.get()
        }
        val ts = snap?.timestampMs ?: return null
        if (System.currentTimeMillis() - ts > 5_000L) { current.compareAndSet(snap, null); return null }
        return snap
    }

    /** Per-consumer liveness. The root daemon never interprets an FPS target as a telemetry consumer. */
    fun heartbeat(consumer: String) {
        if (consumer !in setOf("fps", "battery", "perfmon")) return
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = lastBeats[consumer] ?: 0L
        if (now - previous < 5_000L) return
        lastBeats[consumer] = now
        val dir = directory ?: return
        try {
            val beat = File(dir, "$consumer.heartbeat")
            beat.writeText(System.currentTimeMillis().toString())
        } catch (_: Exception) { }
    }

    fun heartbeatFpsTarget() {
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = lastBeats["fps_target"] ?: 0L
        if (now - previous < 5_000L) return
        lastBeats["fps_target"] = now
        val dir = directory ?: return
        try { File(dir, "fps_target.heartbeat").writeText(System.currentTimeMillis().toString()) } catch (_: Exception) { }
    }

    fun stopConsumer(consumer: String) {
        if (consumer !in setOf("fps", "battery", "perfmon")) return
        lastBeats.remove(consumer)
        val dir = directory ?: return
        try { File(dir, "$consumer.heartbeat").delete() } catch (_: Exception) { }
        if (consumer == "fps") {
            lastBeats.remove("fps_target")
            try { File(dir, "fps_target.heartbeat").delete() } catch (_: Exception) { }
        }
    }

    @Synchronized
    fun stop() {
        observer?.stopWatching()
        observer = null
        directory = null
        appContext = null
        current.set(null)
        lastBeats.clear()
    }
}
