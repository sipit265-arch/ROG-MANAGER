package com.kynos88.rog

import android.app.ActivityManager
import android.content.Context
import java.util.Locale
import java.io.File

/**
 * One CPU policy core.
 * mhz      = scaling_cur_freq (actual frequency at read time).
 * maxMhz   = scaling_max_freq (active cap, changed by the ROG mode).
 * hwMaxMhz = cpuinfo_max_freq (hardware maximum, informational only).
 * Unreadable values are null, never 0.
 */
internal data class DashboardCpuCore(
    val index: Int, val cluster: String, val mhz: Int?, val loadPercent: Int?,
    val governor: String, val minMhz: Int?, val maxMhz: Int?,
    val hwMaxMhz: Int? = null,
    val online: Boolean? = true
)

internal data class DeviceDashboardSnapshot(
    val uptime: String = "—", val ramUsedMb: Long? = null, val ramTotalMb: Long? = null,
    val zramUsedMb: Long? = null, val zramTotalMb: Long? = null,
    val gpuLoad: Int? = null, val gpuMhz: Int? = null, val gpuMinMhz: Int? = null,
    val gpuMaxMhz: Int? = null, val gpuGovernor: String = "—",
    val cpuCores: List<DashboardCpuCore> = emptyList(),
    val running: List<String> = emptyList(), val cpuTempC: Double? = null,
    val gpuTempC: Double? = null, val loadAverage: String? = null,
    val entropy: String? = null, val deepSleep: String? = null,
    val gpuModel: String? = null, val wireguardVersion: String? = null,
    val gpuGles: String? = null,
    val kernelRelease: String? = null,
    val kernelVersion: String? = null,
    val kernelBuildUserHost: String? = null,
    val kernelCompiler: String? = null,
    val kernelBuildDate: String? = null,
    val architecture: String? = null,
    val zramRamMb: Long? = null
)

internal data class DashboardLiveFrequencies(
    val cpuMhzByIndex: Map<Int, Int?>,
    val gpuMhz: Int?
)
/** All sysfs/procfs reads run on the caller's worker thread. */
internal object DeviceDashboardReader {
    private val previousCpuTicks = mutableMapOf<Int, List<Long>>()
    private val liveFrequencyLock = Any()
    private val lastLiveCpuMhz = mutableMapOf<Int, Pair<Int, Long>>()
    private const val LIVE_FREQUENCY_HOLD_MS = 10_000L

    // Retain only immutable device identity strings after a transient read failure.
    // Live temperatures, frequencies, loads and battery values are never replayed from an old snapshot.
    private var lastGood: DeviceDashboardSnapshot? = null
    private var lastGoodAt = 0L
    private const val STATIC_INFO_HOLD_MS = 10_000L
    private data class ZramReading(val usedMb: Long, val totalMb: Long, val originalMb: Long? = null)
    @Volatile private var lastGoodZram: ZramReading? = null

    private fun readNode(path: String): String? = try {
        File(path).takeIf { it.isFile && it.canRead() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) { null }

    private fun readLongNode(path: String): Long? = readNode(path)?.toLongOrNull()?.takeIf { it >= 0L }

    /** CPU clock telemetry is deliberately non-root: reading scaling_cur_freq must not fork su. */
    private fun readCpuCoresDirect(): List<DashboardCpuCore> {
        val policyDirs = try { File("/sys/devices/system/cpu/cpufreq").listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("policy") } } catch (_: Exception) { emptyList() }
        fun includesCpu(list: String, index: Int): Boolean = list.split(Regex("[,\\s]+")).any { token ->
            val range = token.split('-', limit = 2)
            if (range.size == 2) {
                val first = range[0].toIntOrNull(); val last = range[1].toIntOrNull()
                first != null && last != null && index in first..last
            } else token.toIntOrNull() == index
        }
        fun policyFor(index: Int): File? = policyDirs.firstOrNull { dir ->
            val related = readNode(File(dir, "related_cpus").path) ?: readNode(File(dir, "affected_cpus").path)
            related?.let { includesCpu(it, index) } == true
        }
        fun mhz(value: Long?): Int? = value?.takeIf { it > 0L }?.div(1000L)?.toInt()?.takeIf { it > 0 }
        fun expandCpuList(raw: String?): List<Int> = raw.orEmpty().split(',').flatMap { token ->
            val parts = token.trim().split('-', limit = 2)
            if (parts.size == 2) {
                val first = parts[0].toIntOrNull(); val last = parts[1].toIntOrNull()
                if (first != null && last != null && first >= 0 && last >= first && last - first <= 512) (first..last).toList() else emptyList()
            } else listOfNotNull(parts[0].toIntOrNull()?.takeIf { it >= 0 })
        }.distinct().sorted()
        val present = expandCpuList(readNode("/sys/devices/system/cpu/present"))
        val cpuIndices = present.ifEmpty {
            try { File("/sys/devices/system/cpu").listFiles().orEmpty().mapNotNull { Regex("cpu(\\d+)").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.sorted() } catch (_: Exception) { emptyList() }
        }
        val policyOrder = policyDirs.sortedBy { dir ->
            readLongNode(File(dir, "cpuinfo_max_freq").path) ?: readLongNode(File(dir, "scaling_max_freq").path) ?: Long.MAX_VALUE
        }
        fun clusterFor(index: Int): String {
            val policy = policyFor(index) ?: return "CPU"
            val rank = policyOrder.indexOf(policy)
            return when {
                policyOrder.size <= 1 -> "CPU"
                policyOrder.size == 2 -> if (rank == 0) "LITTLE" else "BIG"
                policyOrder.size == 3 -> listOf("LITTLE", "BIG", "PRIME").getOrElse(rank) { "CLUSTER ${rank + 1}" }
                else -> "CLUSTER ${rank + 1}"
            }
        }
        return cpuIndices.map { index ->
            val cpuDir = File("/sys/devices/system/cpu/cpu$index")
            val cpuFreq = File(cpuDir, "cpufreq")
            val policy = policyFor(index)
            val onlineRaw = readNode(File(cpuDir, "online").path)?.toIntOrNull()
            val online = if (!cpuDir.exists()) false else onlineRaw != 0
            val minRaw = readLongNode(File(cpuFreq, "scaling_min_freq").path)
                ?: policy?.let { readLongNode(File(it, "scaling_min_freq").path) }
            val maxRaw = readLongNode(File(cpuFreq, "scaling_max_freq").path)
                ?: policy?.let { readLongNode(File(it, "scaling_max_freq").path) }
            // scaling_cur_freq is the primary live snapshot. Hardware current/average
            // nodes are fallback only; scaling_max_freq is never a current-frequency substitute.
            val hardwareCurrent = if (online) {
                readLongNode(File(cpuFreq, "cpuinfo_cur_freq").path)
                    ?: policy?.let { readLongNode(File(it, "cpuinfo_cur_freq").path) }
                    ?: readLongNode(File(cpuFreq, "cpuinfo_avg_freq").path)
                    ?: policy?.let { readLongNode(File(it, "cpuinfo_avg_freq").path) }
            } else null
            val scalingCurrent = if (online) {
                readLongNode(File(cpuFreq, "scaling_cur_freq").path)
                    ?: policy?.let { readLongNode(File(it, "scaling_cur_freq").path) }
            } else null
            val current = CpuFrequencySelection.actualKhz(hardwareCurrent, scalingCurrent, maxRaw)
            val min = minRaw
            val max = maxRaw
            val hw = readLongNode(File(cpuFreq, "cpuinfo_max_freq").path)
                ?: policy?.let { readLongNode(File(it, "cpuinfo_max_freq").path) }
            val governor = readNode(File(cpuFreq, "scaling_governor").path)
                ?: policy?.let { readNode(File(it, "scaling_governor").path) } ?: "—"
            val cluster = clusterFor(index)
            DashboardCpuCore(index, cluster, mhz(current), null, governor, mhz(min), mhz(max), mhz(hw), online)
        }
    }

    /**
     * Do not probe /sys/block/zram0 from the app UID: some enforcing ROMs deny
     * traversal and emit repeated AVCs. The privileged dashboard script reads
     * /proc/swaps and supplies the same total/used values in its root snapshot.
     */
    private fun readZramDirect(): ZramReading? = null

    // GLES string never changes at runtime; dumpsys SurfaceFlinger is expensive, so it is read once.
    private var cachedGles: String? = null
    // One-shot: set after the first attempt that reached the end marker, whether or not GLES returned text.
    // The dumpsys call is never repeated after that.
    @Volatile private var glesReadAttempted = false

    private val SCRIPT_BASE = """
set +f
rd() { [ -r "§1" ] || return; _rv=""; IFS= read -r _rv 2>/dev/null < "§1"; printf '%s' "§_rv"; }
div() { case "§1" in ''|*[!0-9]*) ;; *) echo "§((§1 / §2))" ;; esac; }
printf 'uptime=%s\n' "§(cut -d' ' -f1 /proc/uptime 2>/dev/null)"
echo "loadavg=§(cat /proc/loadavg 2>/dev/null)"
echo "entropy=§(cat /proc/sys/kernel/random/entropy_avail 2>/dev/null)/§(cat /proc/sys/kernel/random/poolsize 2>/dev/null)"
# FKM zRAM view = swap (free -m Swap): Total = /proc/swaps Size, Used = /proc/swaps Used (KiB -> MiB).
awk '/zram/ {printf "zram_total=%d\nzram_used=%d\n", §3/1024, §4/1024; exit}' /proc/swaps 2>/dev/null
awk '§1 ~ /^cpu[0-7]§/ {printf "stat%s=%s,%s,%s,%s,%s,%s,%s,%s\n", substr(§1,4),§2,§3,§4,§5,§6,§7,§8,§9}' /proc/stat 2>/dev/null
# CPU current clocks are read directly by Java File (non-root) to avoid su fork/CPU boost.
# Adreno KGSL first, generic devfreq GPU fallback. Normalize Hz/kHz/MHz consistently.
normalize_mhz() { v="§1"; case "§v" in ''|*[!0-9]*) return;; esac; if [ "§v" -gt 2000000 ]; then echo §((v / 1000000)); elif [ "§v" -gt 2000 ]; then echo §((v / 1000)); else echo "§v"; fi; }
G=/sys/class/kgsl/kgsl-3d0/devfreq
[ -d "§G" ] || { for x in /sys/class/devfreq/*gpu*; do [ -d "§x" ] && { G="§x"; break; }; done; }
if [ -d "§G" ]; then
 f=§(rd "§G/cur_freq" 2>/dev/null); mn=§(rd "§G/min_freq" 2>/dev/null); mx=§(rd "§G/max_freq" 2>/dev/null); g=§(rd "§G/governor" 2>/dev/null)
 echo "gpu=§(normalize_mhz "§f"),§(normalize_mhz "§mn"),§(normalize_mhz "§mx"),§{g:-—}"
 K=/sys/class/kgsl/kgsl-3d0
 load=
 if [ -r "§K/gpubusy" ]; then
   set -- §(rd "§K/gpubusy" 2>/dev/null); busy="§{1:-}"; total="§{2:-}"
   case "§busy:§total" in *[!0-9:]*|:*) ;; *) if [ "§total" -gt 0 ] 2>/dev/null; then load=§((busy * 100 / total)); fi;; esac
 fi
 if [ -z "§load" ]; then
   for p in "§K/gpu_busy_percentage" "§G/gpu_busy_percentage" "§G/load"; do
     if [ -r "§p" ]; then candidate=§(rd "§p" 2>/dev/null | tr -cd '0-9'); [ -n "§candidate" ] && { load=§candidate; break; }; fi
   done
 fi
 [ -n "§load" ] && echo "gpuload=§load"
fi
cpu_core=0; cpu_sub=0; gpu_temp=0
for z in /sys/class/thermal/thermal_zone*; do
 [ -r "§z/type" ] && [ -r "§z/temp" ] || continue
 mode=§(rd "§z/mode" 2>/dev/null)
 [ -z "§mode" ] || [ "§mode" = enabled ] || continue
 t=§(rd "§z/type" 2>/dev/null); v=§(rd "§z/temp" 2>/dev/null)
 case "§v" in ''|*[!0-9]*) continue;; esac
 [ "§v" -gt 0 ] 2>/dev/null && [ "§v" -lt 150000 ] 2>/dev/null || continue
 case "§t" in
   cpu-1-[0-7]-usr|cpu-[0-9]-[0-9]-usr|cpu-[0-9][0-9]-[0-9]-usr) [ "§v" -gt "§cpu_core" ] && cpu_core=§v;;
   cpuss-[0-9]*-usr) [ "§v" -gt "§cpu_sub" ] && cpu_sub=§v;;
   gpuss-[0-9]*-usr|gpuss-[0-9]*-lowf|gpuss-max-step|gpu_tmu*) [ "§v" -gt "§gpu_temp" ] && gpu_temp=§v;;
 esac
done
[ "§cpu_core" -gt 0 ] && echo "cputemp=§cpu_core" || { [ "§cpu_sub" -gt 0 ] && echo "cputemp=§cpu_sub"; }
[ "§gpu_temp" -gt 0 ] && echo "gputemp=§gpu_temp"
echo "gpumodel=§(cat /sys/class/kgsl/kgsl-3d0/gpu_model 2>/dev/null)"
echo "wireguard=§(cat /sys/module/wireguard/version 2>/dev/null)"
echo "kernel_release=§(uname -r 2>/dev/null)"
echo "kernel_version=§(cat /proc/version 2>/dev/null)"
echo "architecture=§(uname -m 2>/dev/null)"
ps -A -o NAME=,ETIME= 2>/dev/null | head -n 8 | while read -r name etime; do [ -n "§name" ] && echo "proc=§name|§etime"; done
""".replace('§', '$')

    // Appended only until the GLES string has been read once.
    private val SCRIPT_GLES = """
echo "gles=§(/system/bin/dumpsys SurfaceFlinger 2>/dev/null | grep -m1 'GLES:' | sed 's/^GLES: *//')"
""".replace('§', '$')

    // Order matters: GLES (only while not yet attempted) runs before the end marker, so "end=1"
    // is printed only after every command used in this read has finished.
    private val SCRIPT_END = "echo \"end=1\"\n"

    private fun scriptFor(): String =
        if (glesReadAttempted) SCRIPT_BASE + SCRIPT_END else SCRIPT_BASE + SCRIPT_GLES + SCRIPT_END


    /**
     * Fast live clock-only path. Prefer a short read through the already-reused root
     * shell because cpufreq sysfs is commonly unreadable or virtualized for app UIDs
     * on enforcing ROMs. Read each online CPU's scaling current clock first, then hardware instantaneous/average fallback
     * first, then the driver-reported scaling clock. No writes, dumpsys, thermal scans,
     * process enumeration, or full dashboard snapshot are performed here.
     */
    fun readLiveFrequencies(): DashboardLiveFrequencies {
        val rootScript = """
            for d in /sys/devices/system/cpu/cpu[0-9]*; do
              [ -d "${'$'}d" ] || continue
              id=${'$'}(basename "${'$'}d" | sed 's/^cpu//')
              case "${'$'}id" in ''|*[!0-9]*) continue ;; esac
              online="${'$'}d/online"
              [ ! -r "${'$'}online" ] || [ "${'$'}(cat "${'$'}online" 2>/dev/null)" != 0 ] || continue
              p="${'$'}d/cpufreq"
              policy=""
              for q in /sys/devices/system/cpu/cpufreq/policy*; do
                [ -d "${'$'}q" ] || continue
                cpus=${'$'}(cat "${'$'}q/related_cpus" 2>/dev/null); [ -n "${'$'}cpus" ] || cpus=${'$'}(cat "${'$'}q/affected_cpus" 2>/dev/null)
                cpus=${'$'}(printf '%s' "${'$'}cpus" | tr ',' ' ')
                found=0
                for token in ${'$'}cpus; do
                  case "${'$'}token" in
                    *-*) lo=${'$'}{token%-*}; hi=${'$'}{token#*-}; case "${'$'}lo:${'$'}hi" in *[!0-9:]*|:*) ;; *) [ "${'$'}id" -ge "${'$'}lo" ] 2>/dev/null && [ "${'$'}id" -le "${'$'}hi" ] 2>/dev/null && found=1;; esac;;
                    *) [ "${'$'}token" = "${'$'}id" ] && found=1;;
                  esac
                  [ "${'$'}found" -eq 1 ] && break
                done
                [ "${'$'}found" -eq 1 ] && { policy="${'$'}q"; break; }
              done
              v=""; max=""; src=""
              [ -r "${'$'}p/scaling_max_freq" ] && max=${'$'}(cat "${'$'}p/scaling_max_freq" 2>/dev/null | tr -d '\r\n ')
              [ -z "${'$'}max" ] && [ -n "${'$'}policy" ] && max=${'$'}(cat "${'$'}policy/scaling_max_freq" 2>/dev/null | tr -d '\r\n ')
              # scaling_cur_freq is the primary FKM live snapshot. It may equal the active
              # scaling_max_freq; that is still a valid current reading, not a reason to discard it.
              node="${'$'}p/scaling_cur_freq"; [ -r "${'$'}node" ] || node="${'$'}policy/scaling_cur_freq"
              v=${'$'}(cat "${'$'}node" 2>/dev/null | tr -d '\r\n ')
              case "${'$'}v" in ''|*[!0-9]*) v="" ;; esac
              if [ -n "${'$'}v" ] && [ "${'$'}v" -gt 0 ] 2>/dev/null; then
                src=scaling
              else
                v=""
                for n in cpuinfo_cur_freq cpuinfo_avg_freq; do
                  node="${'$'}p/${'$'}n"; [ -r "${'$'}node" ] || node="${'$'}policy/${'$'}n"
                  [ -r "${'$'}node" ] || continue
                  v=${'$'}(cat "${'$'}node" 2>/dev/null | tr -d '\r\n ')
                  case "${'$'}v" in ''|*[!0-9]*) v="" ;; *) [ "${'$'}v" -gt 0 ] 2>/dev/null && { src=hw; break; } || v="" ;; esac
                done
              fi
              [ -n "${'$'}v" ] && printf 'CPU|%s|%s|%s\n' "${'$'}id" "${'$'}v" "${'$'}src"
            done
        """.trimIndent()
        val rootOutput = try { RootShellSession.execute(rootScript, 2500L) } catch (_: Exception) { null }
        val rootCpu = rootOutput.orEmpty().lineSequence().mapNotNull { line ->
            val fields = line.trim().split('|')
            if ((fields.size != 3 && fields.size != 4) || fields[0] != "CPU") return@mapNotNull null
            val index = fields[1].toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val khz = fields[2].toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
            val src = fields.getOrNull(3).orEmpty()
            if (src != "hw" && src != "scaling") return@mapNotNull null
            val mhz = (khz / 1000L).toInt().takeIf { it > 0 } ?: return@mapNotNull null
            index to mhz
        }.toMap()
        // If root is unavailable, retain the direct non-root read as a fallback.
        // A short last-good hold avoids a single transient sysfs/root-shell miss
        // flashing '-' in the eight-core dashboard. Only validated measured clocks
        // are cached; scaling_max_freq is never substituted for current frequency.
        val sampled = if (rootCpu.isNotEmpty()) rootCpu else readCpuCoresDirect().associate { core -> core.index to core.mhz }
        val nowMs = System.currentTimeMillis()
        val cpu = synchronized(liveFrequencyLock) {
            sampled.forEach { (index, mhz) ->
                if (mhz != null && mhz > 0) lastLiveCpuMhz[index] = mhz to nowMs
            }
            lastLiveCpuMhz.entries.removeAll { nowMs - it.value.second > LIVE_FREQUENCY_HOLD_MS }
            val merged = sampled.toMutableMap()
            lastLiveCpuMhz.forEach { (index, cached) ->
                if (merged[index] == null && nowMs - cached.second <= LIVE_FREQUENCY_HOLD_MS) merged[index] = cached.first
            }
            merged
        }
        // GPU devfreq telemetry remains sourced from the privileged dashboard/FPS snapshot.
        val gpuMhz: Int? = null
        return DashboardLiveFrequencies(cpu, gpuMhz)
    }

    fun read(context: Context): DeviceDashboardSnapshot {
        val directCpuCores = readCpuCoresDirect()
        val directZram = readZramDirect()?.also { lastGoodZram = it } ?: lastGoodZram
        // FKM uses ActivityManager.MemoryInfo: availMem is the OS-estimated available RAM,
        // and used RAM is totalMem - availMem. Read it on this worker thread, never on UI.
        var ramUsed: Long? = null
        var ramTotal: Long? = null
        try {
            val manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val totalBytes = info.totalMem.takeIf { it > 0L }
            val availableBytes = info.availMem.coerceIn(0L, totalBytes ?: Long.MAX_VALUE)
            if (totalBytes != null) {
                ramTotal = totalBytes / 1_048_576L
                ramUsed = ((totalBytes - availableBytes).coerceAtLeast(0L)) / 1_048_576L
            }
        } catch (_: Exception) { }

        // On a failed or slow root read, keep the last complete snapshot and refresh only the RAM and deep sleep fields.
        fun degraded(): DeviceDashboardSnapshot {
            val base = lastGood?.takeIf { System.currentTimeMillis() - lastGoodAt <= STATIC_INFO_HOLD_MS }
                ?: DeviceDashboardSnapshot()
            // Last-known-good: a single slow/failed root read must not blank the CPU/GPU card ("value -> — -> value"
            // flicker). The previous complete values are kept for up to STATIC_INFO_HOLD_MS (base is empty after that,
            // so the UI then falls back to "—"). Direct (non-root) core data wins only when it actually has frequencies.
            val directHasData = directCpuCores.any { it.mhz != null }
            return base.copy(
                uptime = "—", ramUsedMb = ramUsed, ramTotalMb = ramTotal,
                zramUsedMb = directZram?.usedMb, zramTotalMb = directZram?.totalMb, zramRamMb = directZram?.originalMb,
                cpuCores = if (directHasData || base.cpuCores.isEmpty()) directCpuCores else base.cpuCores,
                deepSleep = null
            )
        }

        val output = try {
            val text = RootShellSession.execute(scriptFor(), 3500L) ?: return degraded()
            text.lineSequence().toList()
        } catch (_: Exception) { return degraded() }
        var endSeen = false
        var uptime = "—"
        var zramUsed: Long? = null; var zramTotal: Long? = null; var zramRam: Long? = null; var gpuLoad: Int? = null
        var gpuMhz: Int? = null; var gpuMin: Int? = null; var gpuMax: Int? = null; var gpuGov = "—"
        var cpuTemp: Double? = null; var gpuTemp: Double? = null
        var loadAverage: String? = null; var entropy: String? = null
        var gpuModel: String? = null; var wireguardVersion: String? = null; var gpuGles: String? = null
        var kernelRelease: String? = null; var kernelVersion: String? = null; var architecture: String? = null
        // Deep sleep is not computed here; the UI reads the single stored total (BatteryMonitorMetrics).
        val deepSleep: String? = null
        val processes = mutableListOf<String>()
        val cpuLoads = mutableMapOf<Int, Int>()
        output.forEach { line ->
            val k = line.substringBefore('='); val v = line.substringAfter('=', "")
            when {
                // /proc/loadavg also contains running/total tasks and last PID.
                // Keep only the three actual load-average windows in the dashboard.
                k == "loadavg" -> loadAverage = v.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotBlank() }
                k == "entropy" -> entropy = v
                k == "gpumodel" -> gpuModel = v.takeIf { it.isNotBlank() }
                k == "wireguard" -> wireguardVersion = v.takeIf { it.isNotBlank() }
                k == "kernel_release" -> kernelRelease = v.takeIf { it.isNotBlank() }
                k == "kernel_version" -> kernelVersion = v.takeIf { it.isNotBlank() }
                k == "architecture" -> architecture = v.takeIf { it.isNotBlank() }
                k == "gles" -> gpuGles = v.takeIf { it.isNotBlank() }
                k == "uptime" -> uptime = v.toDoubleOrNull()?.toLong()?.let { s -> fkmDurationText(s) } ?: "—"
                // Nilai nol atau negatif dianggap is invalid (bukan 0 MiB yang nyata).
                k == "zram_used" -> zramUsed = v.toLongOrNull()?.takeIf { it >= 0L }
                k == "zram_total" -> zramTotal = v.toLongOrNull()?.takeIf { it > 0L }
                k == "zram_ram" -> zramRam = v.toLongOrNull()?.takeIf { it >= 0L }
                k.startsWith("stat") && k.drop(4).toIntOrNull()!=null -> {
                    val index=k.drop(4).toInt(); val ticks=v.split(',').mapNotNull { it.toLongOrNull() }
                    if (ticks.size >= 5) {
                        val old=previousCpuTicks[index]
                        if (old != null && old.size == ticks.size) {
                            val delta=ticks.indices.map { (ticks[it]-old[it]).coerceAtLeast(0L) }
                            val total=delta.sum(); val idle=delta[3]+delta.getOrElse(4){0L}
                            if (total>0) cpuLoads[index]=(((total-idle)*100)/total).toInt().coerceIn(0,100)
                        }
                        previousCpuTicks[index]=ticks
                    }
                }
                // Empty fields mean the node was unreadable: keep them null instead of 0.
                k == "gpu" -> v.split(',').takeIf { it.size >= 4 }?.let { a -> gpuMhz=a[0].toIntOrNull();gpuMin=a[1].toIntOrNull();gpuMax=a[2].toIntOrNull();gpuGov=a[3].ifBlank { "—" } }
                k == "gpuload" -> gpuLoad=v.toIntOrNull()?.coerceIn(0,100)
                // Several CPU thermal zones: report the hottest one, consistent with BatterySensorReader.
                k == "cputemp" -> v.toDoubleOrNull()?.let { raw -> val c = if (raw > 200) raw / 1000.0 else raw / 10.0; cpuTemp = maxOf(cpuTemp ?: c, c) }
                k == "gputemp" -> v.toDoubleOrNull()?.let { raw -> val c = if (raw > 200) raw / 1000.0 else raw / 10.0; gpuTemp = maxOf(gpuTemp ?: c, c) }
                k == "proc" -> processes += v
                k == "end" -> endSeen = true
            }
        }
        val coresWithLoad = directCpuCores.map { c -> c.copy(loadPercent = cpuLoads[c.index]) }
        val version = kernelVersion
        val userHost = version?.let { Regex("""Linux version \S+ \(([^)]+)\)""").find(it)?.groupValues?.getOrNull(1) }
        val compiler = version?.let { text ->
            val groups = Regex("""\(([^()]*(?:clang|gcc|GCC)[^()]*)\)""").findAll(text).map { it.groupValues[1].trim() }.toList()
            groups.lastOrNull()?.takeIf { it.isNotBlank() }
                ?: Regex("""((?:Android )?(?:clang|gcc|GCC)[^#]*)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
        }
        val buildDate = version?.let { text ->
            Regex("""(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s+[A-Z][a-z]{2}\s+\d{1,2}\s+\d{2}:\d{2}:\d{2}\s+\S+\s+\d{4}""").find(text)?.value
        }
        val snapshot = DeviceDashboardSnapshot(
            uptime, ramUsed, ramTotal, directZram?.usedMb ?: zramUsed, directZram?.totalMb ?: zramTotal, gpuLoad, gpuMhz, gpuMin, gpuMax,
            gpuGov, coresWithLoad, processes, cpuTemp, gpuTemp, loadAverage, entropy, deepSleep,
            gpuModel, wireguardVersion, gpuGles ?: cachedGles, kernelRelease, version, userHost, compiler,
            buildDate, architecture, zramRamMb = directZram?.originalMb ?: zramRam
        )
        // Only a complete read replaces the last good snapshot: the script reached its end marker
        // and returned CPU data. A partial or truncated output never overwrites valid data.
        // The end marker is printed after the GLES line, so an end-marked read has finished the GLES attempt.
        // That attempt is one-shot even if this particular read turns out to be invalid.
        if (endSeen && !glesReadAttempted && output.any { it.startsWith("gles=") }) {
            glesReadAttempted = true
            cachedGles = gpuGles
        }
        // A complete root payload plus direct CPU/ZRAM telemetry is enough to refresh the dashboard.
        if (endSeen && (coresWithLoad.isNotEmpty() || directZram != null)) {
            lastGood = snapshot
            lastGoodAt = System.currentTimeMillis()
            return snapshot
        }
        return degraded()
    }
}

// Format durasi seperti FKM: jam dan menit hanya tampil jika tidak nol; detik tanpa padding (contoh: "31m 2s", "6h 12s").
internal fun fkmDurationText(totalSeconds: Long): String {
    val s = kotlin.math.max(0L, totalSeconds)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val sec = s % 60L
    return buildString {
        if (h > 0L) append(h).append("h ")
        if (m > 0L) append(m).append("m ")
        append(sec).append("s")
    }
}
