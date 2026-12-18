package com.kynos88.rog

import java.io.File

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

    fun resetAll(): Boolean {
        val script = """
count=0
for node in /sys/devices/system/cpu/cpufreq/policy*/stats/reset; do
  [ -e "${'$'}node" ] || continue
  if [ -w "${'$'}node" ] && echo 1 > "${'$'}node" 2>/dev/null; then count=1; fi
done
if [ "${'$'}count" -eq 0 ]; then
  for node in /sys/devices/system/cpu/cpu*/cpufreq/stats/reset; do
    [ -e "${'$'}node" ] || continue
    if [ -w "${'$'}node" ] && echo 1 > "${'$'}node" 2>/dev/null; then count=1; fi
  done
fi
printf '%s\n' "${'$'}count"
""".trimIndent()
        val output = try { RootShellSession.execute(script, 3000L) } catch (_: Exception) { null }
        return output?.lineSequence()?.any { it.trim() == "1" } == true
    }

    fun readAll(): List<Cluster> {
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
                if (values.isEmpty()) null else Triple(dir, cpus, values)
            }.sortedBy { it.third.maxOfOrNull { row -> row.first } ?: 0L }
        return policies.mapIndexed { index, item ->
            val total = item.third.sumOf { it.second }.coerceAtLeast(0L)
            val label = when {
                policies.size == 1 -> "CPU"
                policies.size == 2 -> if (index == 0) "LITTLE" else "BIG"
                policies.size == 3 -> listOf("LITTLE", "BIG", "PRIME")[index]
                else -> "CLUSTER ${index + 1}"
            }
            Cluster(label, item.second.joinToString(",").ifBlank { "—" }, item.third.sortedByDescending { it.first }.map { (khz, duration) ->
                Entry(khz, duration, if (total > 0L) duration * 100.0 / total else 0.0)
            })
        }
    }
}
