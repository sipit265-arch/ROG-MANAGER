package com.kynos88.rog

import java.io.File
import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale

/** Read-only cpufreq residency reader. Missing kernel interfaces are reported as unavailable. */
internal object CpuFrequencyStatsReader {
    data class Entry(val khz: Long, val durationMs: Long, val percent: Double)
    data class Cluster(val name: String, val cpus: String, val entries: List<Entry>)

    private fun read(file: File): String? = try { file.takeIf { it.isFile && it.canRead() }?.readText()?.trim() } catch (_: Exception) { null }
    private fun cpuSet(raw: String?): List<Int> = raw.orEmpty().split(Regex("[,\\s]+")) .flatMap { token ->
        val p = token.split('-', limit = 2)
        if (p.size == 2) {
            val a = p[0].toIntOrNull(); val b = p[1].toIntOrNull()
            if (a != null && b != null && b >= a && b - a <= 512) (a..b).toList() else emptyList()
        } else listOfNotNull(p[0].toIntOrNull())
    }.distinct().sorted()

    private const val PREFS = "rog_cpu_frequency_stats"
    private const val BASELINE = "since_reset_baseline"
    private const val BASELINE_BOOT = "since_reset_boot_id"
    private const val BASELINE_WALL = "since_reset_wall_ms"
    private const val BASELINE_DEEP = "since_reset_deep_ms"
    private const val BASELINE_ELAPSED = "since_reset_elapsed_ms"

    private fun bootId(): String = try {
        File("/proc/sys/kernel/random/boot_id").readText().trim().takeIf { it.isNotBlank() } ?: "unknown"
    } catch (_: Exception) { "unknown" }

    private fun deepSleepSinceBootMs(): Long =
        (SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()).coerceAtLeast(0L)

    private fun rawSnapshot(): Map<String, Long> {
        val result = linkedMapOf<String, Long>()
        val root = File("/sys/devices/system/cpu/cpufreq")
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("policy") }.forEach { dir ->
            val cpus = cpuSet(read(File(dir, "related_cpus")).takeUnless { it.isNullOrBlank() } ?: read(File(dir, "affected_cpus")))
            val raw = read(File(dir, "stats/time_in_state")) ?: cpus.asSequence()
                .map { File("/sys/devices/system/cpu/cpu$it/cpufreq/stats/time_in_state") }
                .mapNotNull { read(it) }.firstOrNull() ?: return@forEach
            val clusterKey = cpus.joinToString(",").ifBlank { dir.name }
            raw.lineSequence().forEach lineLoop@ { line ->
                val parts = line.trim().split(Regex("\\s+"))
                val khz = parts.getOrNull(0)?.toLongOrNull()?.takeIf { it > 0L } ?: return@lineLoop
                val ticks = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0L } ?: return@lineLoop
                result["$clusterKey:$khz"] = ticks
            }
        }
        return result
    }

    /** Save an app-local baseline; never write to kernel reset counters. */
    fun saveResetBaseline(context: Context): Boolean {
        val snapshot = rawSnapshot()
        if (snapshot.isEmpty()) return false
        val json = JSONObject()
        snapshot.forEach { (key, value) -> json.put(key, value) }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(BASELINE, json.toString())
            .putString(BASELINE_BOOT, bootId())
            .putLong(BASELINE_WALL, System.currentTimeMillis())
            .putLong(BASELINE_DEEP, deepSleepSinceBootMs())
            .putLong(BASELINE_ELAPSED, SystemClock.elapsedRealtime())
            .commit()
    }

    fun clearResetBaseline(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(BASELINE).remove(BASELINE_BOOT).remove(BASELINE_WALL).remove(BASELINE_DEEP).remove(BASELINE_ELAPSED).commit()
    }

    data class SinceState(val isReset: Boolean, val resetLabel: String, val deepSleepMs: Long)

    private data class Baseline(val values: JSONObject, val deepMs: Long, val wallMs: Long)
    private fun loadBaseline(context: Context): Baseline? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(BASELINE, null) ?: return null
        val sameBoot = prefs.getString(BASELINE_BOOT, null) == bootId()
        val values = try { JSONObject(json) } catch (_: Exception) { null } ?: return null
        val now = rawSnapshot()
        val countersValid = (0 until values.length()).all { i ->
            val key = values.names()?.optString(i).orEmpty()
            key.isNotBlank() && (now[key]?.let { it >= values.optLong(key, 0L) } ?: true)
        }
        val elapsedReset = prefs.getLong(BASELINE_ELAPSED, 0L)
        val elapsedNow = SystemClock.elapsedRealtime()
        if (!sameBoot || !countersValid || elapsedNow < elapsedReset || deepSleepSinceBootMs() < prefs.getLong(BASELINE_DEEP, 0L)) {
            clearResetBaseline(context)
            return null
        }
        return Baseline(values, prefs.getLong(BASELINE_DEEP, 0L), prefs.getLong(BASELINE_WALL, 0L))
    }

    fun sinceState(context: Context): SinceState {
        val baseline = loadBaseline(context)
        val deep = deepSleepSinceBootMs()
        if (baseline == null) return SinceState(false, "Since boot", deep)
        val resetTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(baseline.wallMs))
        return SinceState(true, "Since reset ($resetTime)", (deep - baseline.deepMs).coerceAtLeast(0L))
    }

    fun readAll(context: Context? = null): List<Cluster> {
        val baseline = context?.let { loadBaseline(it) }
        val root = File("/sys/devices/system/cpu/cpufreq")
        val policies = root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("policy") }
            .mapNotNull { dir ->
                val cpus = cpuSet(read(File(dir, "related_cpus")).takeUnless { it.isNullOrBlank() } ?: read(File(dir, "affected_cpus")))
                val stats = File(dir, "stats/time_in_state")
                val perCpuStats = cpus.map { File("/sys/devices/system/cpu/cpu$it/cpufreq/stats/time_in_state") }
                val raw = read(stats) ?: perCpuStats.firstNotNullOfOrNull { read(it) } ?: return@mapNotNull null
                val values = raw.lineSequence().mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    val khz = parts.getOrNull(0)?.toLongOrNull()?.takeIf { it > 0L }
                    val time = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0L }
                    if (khz != null && time != null) khz to time else null
                }.toList()
                if (values.isEmpty()) null else {
                    val clusterKey = cpus.joinToString(",").ifBlank { dir.name }
                    val adjusted = values.map { (khz, ticks) ->
                        val base = baseline?.values?.optLong("$clusterKey:$khz", 0L) ?: 0L
                        khz to (ticks - base).coerceAtLeast(0L)
                    }
                    Triple(dir, cpus, adjusted)
                }
            }.distinctBy { item -> if (item.second.isNotEmpty()) item.second.joinToString(",") else item.first.name }
            .sortedBy { it.third.maxOfOrNull { row -> row.first } ?: 0L }
        return policies.mapIndexed { index, item ->
            val total = item.third.sumOf { it.second }.coerceAtLeast(0L)
            val label = when {
                policies.size == 1 -> "CPU"
                policies.size == 2 -> if (index == 0) "LITTLE" else "BIG"
                policies.size == 3 -> listOf("LITTLE", "BIG", "PRIME")[index]
                else -> "CLUSTER ${index + 1}"
            }
            Cluster(label, item.second.joinToString(",").ifBlank { "—" }, item.third.sortedBy { it.first }.map { (khz, duration) ->
                Entry(khz, duration, if (total > 0L) duration * 100.0 / total else 0.0)
            })
        }
    }
}
