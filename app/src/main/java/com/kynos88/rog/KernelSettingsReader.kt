package com.kynos88.rog

import java.util.Locale
import java.util.concurrent.TimeUnit

/** One read-only Kernel Settings section. Values are raw readings, never written back. */
internal data class KernelSettingsSection(val title: String, val lines: List<String>)

internal object KernelSettingsReader {
    val SECTION_TITLES = listOf("SOUND CONTROL", "I/O SCHEDULER", "MEMORY / VM", "NETWORK / TCP", "CPU GOVERNOR", "GPU CONTROL", "CAF CPU BOOST", "KERNEL")

    /** Marker prefix for cluster sub-headers rendered by MainActivity.renderKernelSettings(). */
    const val HEADER_PREFIX = "@@HDR:"

    /** Read-only script. Uses only cat, ls, basename and uname. Nothing is written. */
    private val script = """
set +e
sec() { echo "@@SEC:§1@@"; }
sec "I/O SCHEDULER"
_io_first=1
for d in /sys/block/sd?; do
  [ -d "§d" ] || continue
  n=§(basename "§d" | tr 'a-z' 'A-Z')
  if [ "§_io_first" = "0" ]; then echo ""; fi
  _io_first=0
  echo "§n scheduler: §(cat "§d/queue/scheduler" 2>/dev/null)"
  if [ -r "§d/queue/iosched/mode" ]; then
    echo "§n mode: §(cat "§d/queue/iosched/mode" 2>/dev/null)"
  fi
done
sec "MEMORY / VM"
if [ -r /sys/block/zram0/disksize ]; then
  _zbytes=§(cat /sys/block/zram0/disksize 2>/dev/null)
  case "§_zbytes" in
    ''|*[!0-9]*|0) echo "zRAM state: Disabled" ;;
    *)
      echo "zRAM state: Enabled"
      echo "zRAM bytes: §_zbytes"
      ;;
  esac
  if [ -r /sys/block/zram0/comp_algorithm ]; then
    _zalg=§(cat /sys/block/zram0/comp_algorithm 2>/dev/null)
    echo "zRAM algorithm: §_zalg"
  fi
  echo ""
fi
echo "swappiness: §(cat /proc/sys/vm/swappiness 2>/dev/null)"
sec "NETWORK / TCP"
[ -r /proc/sys/net/ipv4/tcp_available_congestion_control ] && echo "available: §(cat /proc/sys/net/ipv4/tcp_available_congestion_control 2>/dev/null)"
[ -r /proc/sys/net/ipv4/tcp_congestion_control ] && echo "active: §(cat /proc/sys/net/ipv4/tcp_congestion_control 2>/dev/null)"
sec "CPU GOVERNOR"
_cpu_first=1
for p in /sys/devices/system/cpu/cpufreq/policy*; do
  [ -d "§p" ] || continue
  n=§(basename "§p")
  if [ "§_cpu_first" = "0" ]; then echo ""; fi
  _cpu_first=0
  echo "§n governors: §(cat "§p/scaling_available_governors" 2>/dev/null)"
  [ -r "§p/scaling_available_frequencies" ] && echo "§n frequencies: §(cat "§p/scaling_available_frequencies" 2>/dev/null)"
done
sec "GPU CONTROL"
if [ -d /sys/class/kgsl/kgsl-3d0 ]; then
  _g=/sys/class/kgsl/kgsl-3d0
  [ -r "§_g/devfreq/available_governors" ] && echo "available governors: §(cat "§_g/devfreq/available_governors" 2>/dev/null)"
  [ -r "§_g/devfreq/available_frequencies" ] && echo "available frequencies: §(cat "§_g/devfreq/available_frequencies" 2>/dev/null)" || { [ -r "§_g/gpu_available_frequencies" ] && echo "available frequencies: §(cat "§_g/gpu_available_frequencies" 2>/dev/null)"; }
else
  echo "Not exposed by this kernel"
fi
sec "CAF CPU BOOST"
_boost_found=0
for _bd in /sys/module/cpu_boost/parameters /sys/module/cpu_input_boost/parameters; do
  [ -d "§_bd" ] || continue
  for _bf in "§_bd"/*; do
    [ -f "§_bf" ] || continue
    [ -r "§_bf" ] || continue
    _boost_found=1
    echo "§(basename "§_bf"): §(cat "§_bf" 2>/dev/null)"
  done
done
[ "§_boost_found" = "1" ] || echo "Not exposed by this kernel"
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
echo "version: §(cat /proc/version 2>/dev/null || uname -v 2>/dev/null)"
""".trimIndent().replace('§', '$')

    /** Splits raw script output into sections in the fixed order above. Pure function, unit-testable. */
    fun parse(output: String): List<KernelSettingsSection> {
        val buckets = SECTION_TITLES.map { StringBuilder() }
        var current = -1
        output.lineSequence().forEach { line ->
            if (line.startsWith("@@SEC:") && line.endsWith("@@")) {
                val name = line.removePrefix("@@SEC:").removeSuffix("@@")
                current = SECTION_TITLES.indexOf(name)
            } else if (current >= 0 && buckets[current].length < 4_000) {
                buckets[current].append(line.trim()).append('\n')
            }
        }
        return SECTION_TITLES.mapIndexed { i, title ->
            val rawLines = buckets[i].toString().lines()
                .dropWhile { it.isBlank() }
                .dropLastWhile { it.isBlank() }
            val cleaned = when (title) {
                "CPU GOVERNOR" -> formatCpuGovernorSection(rawLines)
                "CAF CPU BOOST" -> formatCafBoostSection(rawLines)
                else -> rawLines.map { if (it.isBlank()) "" else formatLine(title, it) }
            }
            val hasContent = cleaned.any { it.isNotBlank() }
            KernelSettingsSection(title, if (hasContent) cleaned else listOf("No readable value on this kernel"))
        }
    }

    private fun hzToMhz(hz: Long): String = "${hz / 1_000_000L} MHz"
    private fun khzToMhz(khz: Long): String = "${khz / 1_000L} MHz"

    private fun joinBulletTokens(raw: String, transform: (String) -> String = { it }): String =
        raw.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" • ") { transform(it) }

    private fun clusterLabel(policyName: String, orderedPolicies: List<String>): String {
        val idx = orderedPolicies.indexOf(policyName)
        return when (orderedPolicies.size) {
            3 -> when (idx) {
                0 -> "LITTLE CLUSTER"
                1 -> "BIG CLUSTER"
                2 -> "PRIME CLUSTER"
                else -> policyName.uppercase(Locale.ROOT)
            }
            2 -> when (idx) {
                0 -> "LITTLE CLUSTER"
                1 -> "BIG CLUSTER"
                else -> policyName.uppercase(Locale.ROOT)
            }
            else -> policyName.uppercase(Locale.ROOT)
        }
    }

    private fun formatCpuGovernorSection(rawLines: List<String>): List<String> {
        val policyOrder = mutableListOf<String>()
        val entries = linkedMapOf<String, MutableList<String>>()
        for (line in rawLines) {
            if (line.isBlank() || !line.contains(":")) continue
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            val policy = key.substringBefore(" ").trim()
            val field = key.substringAfter(" ", "").trim()
            if (policy.startsWith("policy")) {
                if (policy !in policyOrder) policyOrder.add(policy)
                val bucket = entries.getOrPut(policy) { mutableListOf() }
                when (field) {
                    "governors", "governor" -> {
                        val formatted = joinBulletTokens(value)
                        if (formatted.isNotEmpty()) bucket.add("governor: $formatted")
                    }
                    "frequencies", "frequency" -> {
                        val formatted = joinBulletTokens(value) { tok ->
                            tok.toLongOrNull()?.let { khzToMhz(it) } ?: tok
                        }
                        if (formatted.isNotEmpty()) bucket.add("frequency: $formatted")
                    }
                    else -> bucket.add("$field: $value")
                }
            } else {
                val bucket = entries.getOrPut(policy) { mutableListOf() }
                bucket.add(line)
            }
        }
        if (policyOrder.isEmpty()) {
            return rawLines.map { if (it.isBlank()) "" else formatLine("CPU GOVERNOR", it) }
        }
        val sortedPolicies = policyOrder.sortedBy { it.removePrefix("policy").toIntOrNull() ?: Int.MAX_VALUE }
        val out = mutableListOf<String>()
        sortedPolicies.forEachIndexed { idx, policy ->
            val rows = entries[policy].orEmpty()
            if (rows.isEmpty()) return@forEachIndexed
            if (idx > 0 && out.isNotEmpty()) out.add("")
            out.add("$HEADER_PREFIX${clusterLabel(policy, sortedPolicies)}")
            out.addAll(rows)
        }
        return out
    }

    private fun formatCafBoostSection(rawLines: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (line in rawLines) {
            if (line.isBlank()) continue
            if (!line.contains(":")) {
                out.add(line)
                continue
            }
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            when {
                key == "input_boost_freq" && value.contains(":") -> {
                    val cpuFreqs = mutableMapOf<Int, Long>()
                    value.split(Regex("\\s+")).filter { it.contains(":") }.forEach { pair ->
                        val cpu = pair.substringBefore(":").toIntOrNull()
                        val khz = pair.substringAfter(":").toLongOrNull()
                        if (cpu != null && khz != null) cpuFreqs[cpu] = khz
                    }
                    if (cpuFreqs.isNotEmpty()) {
                        val little = (0..3).mapNotNull { cpuFreqs[it] }.maxOrNull()
                        val big = (4..6).mapNotNull { cpuFreqs[it] }.maxOrNull()
                        val prime = (7..7).mapNotNull { cpuFreqs[it] }.maxOrNull()
                        if (little != null) out.add("LITTLE: ${khzToMhz(little)}")
                        if (big != null) out.add("BIG: ${khzToMhz(big)}")
                        if (prime != null) out.add("PRIME: ${khzToMhz(prime)}")
                    } else {
                        out.add(line)
                    }
                }
                key == "input_boost_ms" -> {
                    val num = value.toLongOrNull()
                    out.add(if (num != null) "duration: $num ms" else "duration: $value")
                }
                key == "sched_boost_on_input" -> {
                    val label = when (value) {
                        "0" -> "Disabled"
                        "1" -> "Enabled"
                        else -> value
                    }
                    out.add("sched_boost: $label")
                }
                else -> {
                    val num = value.toLongOrNull()
                    when {
                        num != null && key.contains("freq") -> out.add("$key: ${khzToMhz(num)}")
                        num != null && key.endsWith("_ms") -> out.add("$key: $num ms")
                        else -> out.add(line)
                    }
                }
            }
        }
        return out
    }

    private fun formatLine(section: String, line: String): String = when (section) {
        "I/O SCHEDULER" -> {
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            if (key.endsWith("scheduler") || key.endsWith("mode")) {
                val formatted = joinBulletTokens(value)
                if (formatted.isNotEmpty()) "$key: $formatted" else line
            } else line
        }
        "GPU CONTROL" -> {
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            when (key) {
                "available governors" -> {
                    val formatted = joinBulletTokens(value)
                    if (formatted.isNotEmpty()) "governor: $formatted" else line
                }
                "available frequencies" -> {
                    val formatted = joinBulletTokens(value) { tok ->
                        tok.toLongOrNull()?.let { hzToMhz(it) } ?: tok
                    }
                    if (formatted.isNotEmpty()) "frequency: $formatted" else line
                }
                else -> line
            }
        }
        "MEMORY / VM" -> {
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            when (key) {
                "zRAM bytes" -> {
                    val bytes = value.toLongOrNull()
                    if (bytes != null && bytes > 0L) "zRAM size: ${bytes / 1_048_576L} MiB" else "zRAM size: —"
                }
                "zRAM algorithm" -> {
                    val formatted = joinBulletTokens(value)
                    if (formatted.isNotEmpty()) "$key: $formatted" else line
                }
                else -> line
            }
        }
        "NETWORK / TCP" -> {
            val key = line.substringBefore(":").trim()
            val value = line.substringAfter(":", "").trim()
            when (key) {
                "available" -> {
                    val formatted = joinBulletTokens(value)
                    if (formatted.isNotEmpty()) "$key: $formatted" else line
                }
                "active" -> if (value.isNotEmpty()) "$key: ${value.uppercase(Locale.ROOT)}" else line
                else -> line
            }
        }
        else -> line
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
