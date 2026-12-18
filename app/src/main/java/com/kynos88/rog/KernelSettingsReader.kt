package com.kynos88.rog

import java.util.concurrent.TimeUnit

/** One read-only Kernel Settings section. Values are raw readings, never written back. */
internal data class KernelSettingsSection(val title: String, val lines: List<String>)

internal object KernelSettingsReader {
    val SECTION_TITLES = listOf("I/O SCHEDULER", "MEMORY / VM", "CPU GOVERNOR", "SOUND CONTROL", "KERNEL")

    /** Read-only script. Uses only cat, ls, basename and uname. Nothing is written. */
    private val script = """
set +e
sec() { echo "@@SEC:§1@@"; }
sec "I/O SCHEDULER"
for d in /sys/block/sd?; do
  [ -d "§d" ] || continue
  n=§(basename "§d")
  echo "§n scheduler: §(cat "§d/queue/scheduler" 2>/dev/null)"
  echo "§n read_ahead_kb: §(cat "§d/queue/read_ahead_kb" 2>/dev/null)"
  echo "§n nr_requests: §(cat "§d/queue/nr_requests" 2>/dev/null)"
done
sec "MEMORY / VM"
for f in swappiness vfs_cache_pressure dirty_ratio dirty_background_ratio min_free_kbytes; do
  echo "§f: §(cat "/proc/sys/vm/§f" 2>/dev/null)"
done
sec "CPU GOVERNOR"
for p in /sys/devices/system/cpu/cpufreq/policy*; do
  [ -d "§p" ] || continue
  n=§(basename "§p")
  echo "§n governor: §(cat "§p/scaling_governor" 2>/dev/null)"
  echo "§n bounds (mode limits): min=§(cat "§p/scaling_min_freq" 2>/dev/null) max=§(cat "§p/scaling_max_freq" 2>/dev/null)"
  echo "§n available: §(cat "§p/scaling_available_governors" 2>/dev/null)"
done
sec "SOUND CONTROL"
if [ -d /sys/kernel/sound_control ]; then
  for f in /sys/kernel/sound_control/*; do
    [ -f "§f" ] || continue
    echo "§(basename "§f"): §(cat "§f" 2>/dev/null)"
  done
else
  echo "Not exposed by this kernel"
fi
sec "KERNEL"
echo "release: §(uname -r 2>/dev/null)"
echo "version: §(uname -v 2>/dev/null)"
""".trimIndent().replace('§', '$')

    /** Splits raw script output into sections in the fixed order above. Pure function, unit-testable. */
    fun parse(output: String): List<KernelSettingsSection> {
        val buckets = SECTION_TITLES.map { StringBuilder() }
        var current = -1
        output.lineSequence().forEach { line ->
            if (line.startsWith("@@SEC:") && line.endsWith("@@")) {
                val name = line.removePrefix("@@SEC:").removeSuffix("@@")
                current = SECTION_TITLES.indexOf(name)
            } else if (current >= 0 && line.isNotBlank() && buckets[current].length < 4_000) {
                buckets[current].append(line.trim()).append('\n')
            }
        }
        return SECTION_TITLES.mapIndexed { i, title ->
            val lines = buckets[i].toString().lines().filter { it.isNotBlank() }
            KernelSettingsSection(title, lines.ifEmpty { listOf("No readable value on this kernel") })
        }
    }

    fun read(): List<KernelSettingsSection> {
        val output = try {
            val process = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return unavailable("Read timed out. Data is temporarily unavailable.")
            }
            process.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return unavailable("Root read unavailable: ${e.javaClass.simpleName}")
        }
        return parse(output)
    }

    private fun unavailable(reason: String): List<KernelSettingsSection> =
        SECTION_TITLES.map { KernelSettingsSection(it, listOf(reason)) }
}
