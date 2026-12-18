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
            return ThermalRange(max, valid.minOrNull()!!, valid.average(), max, valid.size)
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
    fun read(): ThermalSnapshot {
        val cpuCore = mutableListOf<Double>()
        val cpuSubsystem = mutableListOf<Double>()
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
                    type.matches(Regex("cpuss-[0-9]+-usr")) -> cpuSubsystem += c
                    type.matches(Regex("gpuss-[0-9]+-(usr|lowf)|gpuss-max-step")) || type.startsWith("gpu_tmu") -> gpu += c
                }
            }
        } catch (_: Exception) { }
        return ThermalSnapshot(
            cpu = ThermalRange.from(cpuCore.ifEmpty { cpuSubsystem }),
            gpu = ThermalRange.from(gpu),
            sampledAtMs = System.currentTimeMillis()
        )
    }
}
