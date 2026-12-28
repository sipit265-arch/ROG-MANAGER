package com.kynos88.rog

import java.io.File

internal data class ThermalRange(
    val nowC: Double,
    val minC: Double,
    val avgC: Double,
    val maxC: Double,
    val sensorCount: Int
) {
    companion object {
        fun from(values: List<Double>): ThermalRange? {
            val valid = values.filter { it.isFinite() && it in 1.0..149.9 }
            if (valid.isEmpty()) return null
            val max = valid.maxOrNull()!!
            val avg = valid.average()
            // The aggregate sensor value is the primary live value; MIN/MAX describe this exact sensor snapshot.
            return ThermalRange(avg, valid.minOrNull()!!, avg, max, valid.size)
        }
    }
}

internal data class ThermalSnapshot(
    val cpu: ThermalRange? = null,
    val gpu: ThermalRange? = null,
    val sampledAtMs: Long = 0L
)

/** Reads all matching thermal zones in one pass; no session or rolling-window aggregation. */
internal object ThermalSnapshotReader {
    private const val SAMPLE_INTERVAL_MS = 1_000L
    @Volatile private var cached: ThermalSnapshot? = null
    @Volatile private var cachedAtMs: Long = 0L
    private val cacheLock = Any()

    fun read(force: Boolean = false): ThermalSnapshot {
        val now = System.currentTimeMillis()
        cached?.let { if (!force && now - cachedAtMs < SAMPLE_INTERVAL_MS) return it }
        synchronized(cacheLock) {
            val checkedAt = System.currentTimeMillis()
            cached?.let { if (!force && checkedAt - cachedAtMs < SAMPLE_INTERVAL_MS) return it }
            val snapshot = readUncached()
            cached = snapshot
            cachedAtMs = snapshot.sampledAtMs
            return snapshot
        }
    }

    private fun readUncached(): ThermalSnapshot {
        val cpuCore = mutableListOf<Double>()
        val gpu = mutableListOf<Double>()
        try {
            File("/sys/class/thermal").listFiles()?.forEach { zone ->
                val mode = runCatching { File(zone, "mode").readText().trim() }.getOrNull().orEmpty()
                if (mode.isNotEmpty() && mode != "enabled") return@forEach
                val type = runCatching { File(zone, "type").readText().trim() }.getOrNull() ?: return@forEach
                val raw = runCatching { File(zone, "temp").readText().trim().toLongOrNull() }.getOrNull() ?: return@forEach
                if (raw !in 1L until 150_000L) return@forEach
                val c = raw / 1000.0
                when {
                    type.matches(Regex("cpu-1-[0-7]-usr|cpu-[0-9]+-[0-9]+-usr")) -> cpuCore += c
                    // Only user-space GPU sensor zones are included. lowf and max-step
                    // are control/alias zones and would double-count the same sensor.
                    type.matches(Regex("gpuss-[0-9]+-usr")) -> gpu += c
                }
            }
        } catch (_: Exception) { }
        return ThermalSnapshot(
            cpu = ThermalRange.from(cpuCore),
            gpu = ThermalRange.from(gpu),
            sampledAtMs = System.currentTimeMillis()
        )
    }
}
