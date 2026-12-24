package com.kynos88.rog

import java.io.File
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

internal data class BatterySensorSnapshot(
    val level: Int? = null,
    /** Current convention: positive while charging, negative while discharging. */
    val currentNowUa: Long? = null,
    val currentAvgUa: Long? = null,
    val voltageNowUv: Long? = null,
    val chargeCounterUah: Long? = null,
    val chargeFullUah: Long? = null,
    val chargeFullDesignUah: Long? = null,
    val batteryTempC: Double? = null,
    val cpuTempC: Double? = null,
    val gpuTempC: Double? = null,
    val status: String? = null
) {
    val learnedFullMah: Double? get() = chargeFullUah?.takeIf { it > 0L }?.div(1000.0)
    val designMah: Double? get() = chargeFullDesignUah?.takeIf { it > 0L }?.div(1000.0)
    val fgEstimatedMah: Double? get() {
        val counter = chargeCounterUah ?: return null
        val pct = level?.takeIf { it > 0 } ?: return null
        return (kotlin.math.abs(counter).toDouble() / 1000.0) / (pct / 100.0)
    }
    val healthPercent: Double? get() {
        val full = chargeFullUah ?: return null
        val design = chargeFullDesignUah?.takeIf { it > 0L } ?: return null
        // Learned capacity may exceed nominal design capacity after fuel-gauge calibration.
        return full * 100.0 / design
    }
}

/** Name-matched sysfs telemetry with a short shared sample window for consistent UI/notification values. */
internal object BatterySensorReader {
    private const val ROOT_TIMEOUT_MS = 2500L
    private const val ROOT_MIN_INTERVAL_MS = 900L
    // Dashboard and notification share one measurement window to avoid displaying
    // different instantaneous current/voltage samples for the same charge event.
    private const val SNAPSHOT_TTL_MS = 4_500L
    @Volatile private var lastRootAt = 0L
    @Volatile private var cachedSnapshot: BatterySensorSnapshot? = null
    @Volatile private var cachedAtMs = 0L
    // Separate lock: never contend with the synchronized sensor/root read on the UI thread.
    private val fgLock = Any()
    private val fgSamples = java.util.ArrayDeque<Double>()
    private var lastFgCounter: Long? = null
    private var lastFgLevel: Int? = null
    private var stableFgMah: Double? = null
    private var pendingFgMah: Double? = null
    private var pendingFgCount = 0
    @Volatile private var lastKnownChargeFullUah: Long? = null
    @Volatile private var lastKnownDesignUah: Long? = null

    private val ROOT_SCRIPT = """
readv() { [ -r "§1" ] || return; _rv=""; IFS= read -r _rv 2>/dev/null < "§1"; printf '%s' "§_rv"; }
for base in /sys/class/power_supply/battery /sys/class/power_supply/bms /sys/class/power_supply/BAT0 /sys/class/power_supply/*; do
  [ -d "§base" ] || continue
  name=§{base##*/}
  case "§name" in battery|bms|BAT0) ;; *) [ "§(readv "§base/type")" = "Battery" ] || continue ;; esac
  for pair in level:capacity current:current_now avg:current_avg voltage:voltage_now counter:charge_counter full:charge_full design:charge_full_design temp:temp status:status; do
    key=§{pair%%:*}; node=§{pair#*:}; value=§(readv "§base/§node")
    [ -n "§value" ] || continue
    case "§key" in status) case "§value" in Charging|Discharging|Full|Not\ charging) echo "status=§value";; esac; continue;; esac
    case "§value" in -*[!0-9]*|*[!0-9-]*|'') continue;; esac
    case "§name:§key" in
      battery:level) echo "level=§value";;
      battery:current) echo "current=§value";;
      bms:current) echo "bms_current=§value";;
      battery:avg|bms:avg) echo "avg=§value";;
      battery:voltage) echo "voltage=§value";;
      bms:voltage) echo "bms_voltage=§value";;
      battery:counter) echo "counter=§value";;
      bms:counter) echo "bms_counter=§value";;
      battery:full) [ "§value" -gt 0 ] && echo "full=§value";;
      bms:full) [ "§value" -gt 0 ] && echo "bms_full=§value";;
      battery:design) [ "§value" -gt 0 ] && echo "design=§value";;
      bms:design) [ "§value" -gt 0 ] && echo "bms_design=§value";;
      battery:temp) echo "battery_temp=§value";;
      bms:temp) echo "bms_battery_temp=§value";;
      *:level) echo "level=§value";;
      *:current) echo "current=§value";;
      *:avg) echo "avg=§value";;
      *:voltage) echo "voltage=§value";;
      *:counter) echo "counter=§value";;
      *:full) [ "§value" -gt 0 ] && echo "full=§value";;
      *:design) [ "§value" -gt 0 ] && echo "design=§value";;
      *:temp) echo "battery_temp=§value";;
    esac
  done
done
# If battery node exists but reports zero, use BMS learned/design value.
[ "§(readv /sys/class/power_supply/battery/charge_full)" -gt 0 ] 2>/dev/null || { v=§(readv /sys/class/power_supply/bms/charge_full); [ -n "§v" ] && [ "§v" -gt 0 ] 2>/dev/null && echo "full=§v"; }
[ "§(readv /sys/class/power_supply/battery/charge_full_design)" -gt 0 ] 2>/dev/null || { v=§(readv /sys/class/power_supply/bms/charge_full_design); [ -n "§v" ] && [ "§v" -gt 0 ] 2>/dev/null && echo "design=§v"; }
cpu_core=0; cpu_sub=0; gpu=0; battery_thermal=0
for zone in /sys/class/thermal/thermal_zone*; do
  [ -r "§zone/type" ] && [ -r "§zone/temp" ] || continue
  mode=§(readv "§zone/mode")
  [ -z "§mode" ] || [ "§mode" = enabled ] || continue
  type=§(readv "§zone/type"); raw=§(readv "§zone/temp")
  case "§raw" in ''|*[!0-9]*) continue;; esac
  [ "§raw" -gt 0 ] 2>/dev/null && [ "§raw" -lt 150000 ] 2>/dev/null || continue
  case "§type" in
    cpu-1-[0-7]-usr|cpu-[0-9]-[0-9]-usr|cpu-[0-9][0-9]-[0-9]-usr) [ "§raw" -gt "§cpu_core" ] && cpu_core=§raw;;
    cpuss-[0-9]*-usr) [ "§raw" -gt "§cpu_sub" ] && cpu_sub=§raw;;
    gpuss-[0-9]*-usr|gpuss-[0-9]*-lowf|gpuss-max-step|gpu_tmu*) [ "§raw" -gt "§gpu" ] && gpu=§raw;;
    *battery*) [ "§raw" -gt "§battery_thermal" ] && battery_thermal=§raw;;
  esac
done
[ "§cpu_core" -gt 0 ] && echo "cpu_milli=§cpu_core" || { [ "§cpu_sub" -gt 0 ] && echo "cpu_milli=§cpu_sub"; }
[ "§gpu" -gt 0 ] && echo "gpu_milli=§gpu"
[ "§battery_thermal" -gt 0 ] && echo "battery_milli=§battery_thermal"
""".replace('§', '$').trimIndent()

    /** Fast, non-root first-frame sample. Only direct sysfs/Android APIs are touched. */
    @Synchronized
    private fun loadPersistedCapacity(context: Context?) {
        if (context == null || (lastKnownChargeFullUah != null && lastKnownDesignUah != null)) return
        val prefs = context.getSharedPreferences("rog_battery_cache", Context.MODE_PRIVATE)
        if (lastKnownChargeFullUah == null) {
            prefs.getLong("charge_full_uah", 0L).takeIf { it > 0L }?.let { lastKnownChargeFullUah = it }
        }
        if (lastKnownDesignUah == null) {
            prefs.getLong("charge_full_design_uah", 0L).takeIf { it > 0L }?.let { lastKnownDesignUah = it }
        }
    }

    fun readFast(context: Context? = null): BatterySensorSnapshot {
        loadPersistedCapacity(context)
        val direct = readDirect(context, includeThermals = false)
        val platform = readBatteryManager(context)
        val sticky = readSticky(context)
        val merged = rememberStableCapacity(merge(merge(merge(direct, platform), sticky), cachedSnapshot), context)
        cachedSnapshot = merged
        cachedAtMs = System.currentTimeMillis()
        return merged
    }

    private fun rememberStableCapacity(snapshot: BatterySensorSnapshot, context: Context? = null): BatterySensorSnapshot {
        val full = snapshot.chargeFullUah?.takeIf { it > 0L }
        val design = snapshot.chargeFullDesignUah?.takeIf { it > 0L }
        if (full != null) lastKnownChargeFullUah = full
        if (design != null) lastKnownDesignUah = design
        if (context != null && (full != null || design != null)) {
            context.getSharedPreferences("rog_battery_cache", Context.MODE_PRIVATE).edit().apply {
                if (full != null) putLong("charge_full_uah", full)
                if (design != null) putLong("charge_full_design_uah", design)
            }.apply()
        }
        return snapshot.copy(
            chargeFullUah = snapshot.chargeFullUah ?: lastKnownChargeFullUah,
            chargeFullDesignUah = snapshot.chargeFullDesignUah ?: lastKnownDesignUah
        )
    }

    // SELinux (untrusted_app -> vendor_sysfs_battery_supply) does not change while the process lives, so the
    // direct-sysfs probe runs once. Re-probing on every poll produced a repeating `avc: denied { search/read }`.
    @Volatile private var directSysfsProbe: Boolean? = null
    private fun directSysfsReadable(): Boolean {
        directSysfsProbe?.let { return it }
        val ok = try {
            File("/sys/class/power_supply").listFiles().orEmpty().any { supply ->
                supply.isDirectory && supply.canRead() && (
                    supply.name in setOf("battery", "bms", "BAT0") ||
                        runCatching { File(supply, "type").readText().trim().equals("Battery", true) }.getOrDefault(false)
                    )
            }
        } catch (_: Exception) { false }
        directSysfsProbe = ok
        return ok
    }

    @Synchronized
    fun read(context: Context? = null, forceRefresh: Boolean = false): BatterySensorSnapshot {
        loadPersistedCapacity(context)
        val now = System.currentTimeMillis()
        val cached = cachedSnapshot
        if (!forceRefresh && cached != null && now - cachedAtMs in 0 until SNAPSHOT_TTL_MS) return cached
        val sharedIpc = readTelemetryIpc()
        val canReadDirectSysfs = sharedIpc == null && directSysfsReadable()
        val direct = if (canReadDirectSysfs) {
            readDirect(context, includeThermals = true)
        } else {
            readNonSysfsDirect(context)
        }
        // Prefer direct app-readable nodes; use the root daemon IPC snapshot as a shared fallback
        // before launching the legacy root sampler. This keeps the battery/FPS telemetry window aligned.
        val preliminary = merge(direct, sharedIpc)
        val needsRoot = preliminary.level == null || preliminary.currentNowUa == null ||
            preliminary.voltageNowUv == null || preliminary.chargeCounterUah == null ||
            preliminary.chargeFullUah == null || preliminary.chargeFullDesignUah == null ||
            preliminary.batteryTempC == null || preliminary.cpuTempC == null || preliminary.gpuTempC == null || preliminary.status == null
        val root = if (needsRoot && (forceRefresh || now - lastRootAt >= ROOT_MIN_INTERVAL_MS)) {
            lastRootAt = now
            RootShellSession.execute(ROOT_SCRIPT, ROOT_TIMEOUT_MS)?.let(::parse)
        } else null
        val capRoot = if ((preliminary.chargeFullUah ?: root?.chargeFullUah ?: lastKnownChargeFullUah) == null) {
            val capScript = "for b in /sys/class/power_supply/battery /sys/class/power_supply/bms; do [ -r \"§b/charge_full\" ] && v=§(cat \"§b/charge_full\" 2>/dev/null) && [ -n \"§v\" ] && [ \"§v\" -gt 0 ] 2>/dev/null && echo \"full=§v\" && break; done; for b in /sys/class/power_supply/battery /sys/class/power_supply/bms; do [ -r \"§b/charge_full_design\" ] && v=§(cat \"§b/charge_full_design\" 2>/dev/null) && [ -n \"§v\" ] && [ \"§v\" -gt 0 ] 2>/dev/null && echo \"design=§v\" && break; done".replace('§', '$')
            RootShellSession.execute(capScript, 1500L)?.let(::parse)
        } else null
        val platform = readBatteryManager(context)
        val merged = rememberStableCapacity(merge(merge(merge(merge(merge(preliminary, root), capRoot), platform), readSticky(context)), cachedSnapshot), context)
        cachedSnapshot = merged
        cachedAtMs = System.currentTimeMillis()
        return merged
    }

    private fun readNonSysfsDirect(context: Context?): BatterySensorSnapshot? {
        val sticky = readSticky(context)
        val manager = try { context?.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager } catch (_: Exception) { null }
        val currentFromApi = try {
            manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != Long.MIN_VALUE }
        } catch (_: Exception) { null }
        val counterFromApi = try {
            manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it != Long.MIN_VALUE && it != 0L }
        } catch (_: Exception) { null }
        val design = powerProfileCapacityUah(context)
        val status = sticky?.status
        return BatterySensorSnapshot(
            level = sticky?.level,
            currentNowUa = currentFromApi?.let { normalizeCurrent(it, status, allowMilliHeuristic = false) },
            voltageNowUv = sticky?.voltageNowUv,
            chargeCounterUah = counterFromApi,
            chargeFullDesignUah = design,
            batteryTempC = sticky?.batteryTempC,
            status = status
        ).takeIf { it.values().any { value -> value != null } }
    }


    /** Converts a fresh schema-v2 root telemetry snapshot into the shared battery sensor model. */
    private fun readTelemetryIpc(): BatterySensorSnapshot? {
        val snapshot = TelemetryIpc.latest() ?: return null
        if (snapshot.schema < 2) return null
        val fields = snapshot.fields
        fun number(name: String): Long? = fields[name]
            ?.takeIf { it.valid }
            ?.value?.toLongOrNull()
        fun text(name: String): String? = fields[name]
            ?.takeIf { it.valid }
            ?.value?.takeIf { it.isNotBlank() }
        val status = text("battery_status")
        val current = number("battery_current_ua")
        val average = number("battery_current_avg_ua")
        return BatterySensorSnapshot(
            level = number("battery_level")?.toInt()?.takeIf { it in 0..100 },
            currentNowUa = normalizeCurrent(current, status, allowMilliHeuristic = false),
            currentAvgUa = average,
            voltageNowUv = number("battery_voltage_uv")?.takeIf { it in 2_500_000L..5_000_000L },
            chargeCounterUah = number("battery_charge_counter_uah"),
            chargeFullUah = number("battery_charge_full_uah")?.takeIf { it > 0L },
            chargeFullDesignUah = number("battery_charge_design_uah")?.takeIf { it > 0L },
            batteryTempC = number("battery_temp_deci_c")?.takeIf { it in 1L..800L }?.div(10.0),
            cpuTempC = number("cpu_temp")?.takeIf { it in 1L..150L }?.toDouble(),
            gpuTempC = number("gpu_temp")?.takeIf { it in 1L..150L }?.toDouble(),
            status = status
        ).takeIf { it.values().any { value -> value != null } }
    }

    /** Android API fallback is used only when higher-priority sysfs/root fields are absent. */
    private fun readBatteryManager(context: Context?): BatterySensorSnapshot? {
        context ?: return null
        return try {
            val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
            val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                .takeIf { it != Int.MIN_VALUE && it in 0..100 }
            val counter = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                .takeIf { it != Long.MIN_VALUE && it != 0L }
            val current = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                .takeIf { it != Long.MIN_VALUE }
            val status = readSticky(context)?.status
            BatterySensorSnapshot(level = level, chargeCounterUah = counter,
                currentNowUa = normalizeCurrent(current, status, allowMilliHeuristic = false))
                .takeIf { it.level != null || it.chargeCounterUah != null || it.currentNowUa != null }
        } catch (_: Exception) { null }
    }

    /**
     * Fuel-gauge estimate uses integer SOC, so a one-point level step can move the raw ratio
     * by ~1-2% even when the battery itself has not changed capacity. Keep a short median
     * window and a conservative EMA; larger shifts must repeat before being accepted.
     */
    fun stableFgEstimateMah(snapshot: BatterySensorSnapshot): Double? = synchronized(fgLock) {
        val raw = snapshot.fgEstimatedMah?.takeIf { it.isFinite() && it in 500.0..15_000.0 } ?: return@synchronized stableFgMah
        val counter = snapshot.chargeCounterUah
        val level = snapshot.level
        if (counter == null || level == null) return@synchronized (stableFgMah ?: raw)
        if (counter == lastFgCounter && level == lastFgLevel) return@synchronized (stableFgMah ?: raw)
        lastFgCounter = counter
        lastFgLevel = level
        fgSamples.addLast(raw)
        while (fgSamples.size > 7) fgSamples.removeFirst()
        val sorted = fgSamples.toList().sorted()
        val median = sorted[sorted.size / 2]
        val current = stableFgMah
        if (current == null) {
            stableFgMah = median
            return@synchronized median
        }
        val delta = kotlin.math.abs(median - current) / current.coerceAtLeast(1.0)
        if (delta <= 0.03) {
            stableFgMah = current * 0.80 + median * 0.20
            pendingFgMah = null
            pendingFgCount = 0
        } else {
            val pending = pendingFgMah
            if (pending != null && kotlin.math.abs(median - pending) / pending.coerceAtLeast(1.0) <= 0.01) {
                pendingFgCount++
            } else {
                pendingFgMah = median
                pendingFgCount = 1
            }
            if (pendingFgCount >= 3) {
                stableFgMah = current * 0.50 + median * 0.50
                pendingFgMah = null
                pendingFgCount = 0
            }
        }
        stableFgMah
    }

    private fun readSticky(context: Context?): BatterySensorSnapshot? {
        context ?: return null
        val intent = try { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null } ?: return null
        val levelRaw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val level = if (levelRaw >= 0 && scale > 0) (levelRaw * 100 / scale).takeIf { it in 0..100 } else null
        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> null
        }
        return BatterySensorSnapshot(
            level = level,
            voltageNowUv = (voltageMv.toLong() * 1000L).takeIf { it in 2_500_000L..5_000_000L },
            batteryTempC = tempTenths.takeIf { it in 1..800 }?.div(10.0),
            status = status
        )
    }

    private fun readDirect(context: Context? = null, includeThermals: Boolean = true): BatterySensorSnapshot? {
        fun read(path: String): String? = try { File(path).takeIf { it.canRead() }?.readText()?.trim() } catch (_: Exception) { null }
        fun num(path: String) = read(path)?.toLongOrNull()
        // Prefer the conventional battery and BMS nodes, then discover vendor names such as BAT0
        // from power_supply/*/type. This keeps the reader portable across SoC/ROM naming schemes.
        val supplyRoot = File("/sys/class/power_supply")
        val discovered = try { supplyRoot.listFiles().orEmpty().filter { it.isDirectory && read(File(it, "type").path).equals("Battery", true) }.map { it.absolutePath } } catch (_: Exception) { emptyList() }
        val supplies = (listOf("battery", "bms", "BAT0").map { File(supplyRoot, it).absolutePath } + discovered)
            .distinct().filter { File(it).isDirectory }
        fun supplyNode(node: String): String? = supplies.firstNotNullOfOrNull { base -> read("$base/$node")?.takeIf { it.isNotBlank() } }
        fun supplyNumber(node: String): Long? = supplies.firstNotNullOfOrNull { base -> num("$base/$node") }
        val status = supplyNode("status")?.takeIf { it in setOf("Charging", "Discharging", "Full", "Not charging") }
            ?: readSticky(context)?.status
        val rawCurrent = supplyNumber("current_now")
        val sysfsCurrentUsable = rawCurrent?.takeIf { it != 0L || status !in setOf("Charging", "Discharging") }
        val currentFromApi = if (sysfsCurrentUsable == null) try {
            (context?.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                ?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != Long.MIN_VALUE }
        } catch (_: Exception) { null } else null
        val normalizedCurrent = sysfsCurrentUsable?.let { normalizeCurrent(it, status, allowMilliHeuristic = true) }
            ?: currentFromApi?.let { normalizeCurrent(it, status, allowMilliHeuristic = false) }
        val voltage = supplyNumber("voltage_now")?.takeIf { it in 2_500_000L..5_000_000L }
        val counter = supplyNumber("charge_counter")?.takeIf { it != 0L }
        val full = supplyNumber("charge_full")?.takeIf { it > 0L }
        val design = supplyNumber("charge_full_design")?.takeIf { it > 0L }
            ?: powerProfileCapacityUah(context)
        val thermal = if (includeThermals) scanThermals() else Triple(null, null, null)
        val tempRaw = supplyNumber("temp")
        val batteryTemp = tempRaw?.takeIf { it in 1L..1500L }?.div(10.0)
        return BatterySensorSnapshot(
            level = supplyNumber("capacity")?.toInt()?.takeIf { it in 0..100 },
            currentNowUa = normalizedCurrent,
            currentAvgUa = supplyNumber("current_avg"),
            voltageNowUv = voltage,
            chargeCounterUah = counter,
            chargeFullUah = full,
            chargeFullDesignUah = design,
            batteryTempC = batteryTemp ?: thermal.third,
            cpuTempC = thermal.first,
            gpuTempC = thermal.second,
            status = status
        ).takeIf { it.values().any { value -> value != null } }
    }

    private fun scanThermals(): Triple<Double?, Double?, Double?> {
        var cpuCore = 0L; var cpuSub = 0L; var gpu = 0L; var battery: Double? = null
        try {
            File("/sys/class/thermal").listFiles()?.forEach { zone ->
                val mode = runCatching { File(zone, "mode").readText().trim() }.getOrNull().orEmpty()
                if (mode.isNotEmpty() && mode != "enabled") return@forEach
                val type = try { File(zone, "type").readText().trim() } catch (_: Exception) { return@forEach }
                val raw = try { File(zone, "temp").readText().trim().toLongOrNull() } catch (_: Exception) { null } ?: return@forEach
                if (raw <= 0L || raw >= 150000L) return@forEach
                when {
                    type.matches(Regex("cpu-1-[0-7]-usr")) || type.matches(Regex("cpu-[0-9]+-[0-9]+-usr")) -> cpuCore = maxOf(cpuCore, raw)
                    type.matches(Regex("cpuss-[0-9]+-usr")) -> cpuSub = maxOf(cpuSub, raw)
                    type.matches(Regex("gpuss-([0-9]+-(usr|lowf)|max-step)")) || type.startsWith("gpu_tmu") -> gpu = maxOf(gpu, raw)
                    type.contains("battery", ignoreCase = true) -> battery = maxOf(battery ?: 0.0, raw / 1000.0)
                }
            }
        } catch (_: Exception) { }
        return Triple((if (cpuCore > 0) cpuCore else cpuSub).takeIf { it > 0 }?.div(1000.0), gpu.takeIf { it > 0 }?.div(1000.0), battery)
    }

    private fun normalizeCurrent(raw: Long?, status: String?, allowMilliHeuristic: Boolean = false): Long? {
        raw ?: return null
        // BatteryManager is guaranteed µA. For vendor sysfs nodes only, small integral values
        // are treated as mA; standard µA values remain unchanged when outside that range.
        val magnitude = kotlin.math.abs(raw)
        val ua = if (allowMilliHeuristic && magnitude in 1_000L..20_000L) raw * 1000L else raw
        return when (status) {
            "Charging" -> kotlin.math.abs(ua)
            "Discharging" -> -kotlin.math.abs(ua)
            "Full", "Not charging" -> 0L
            else -> ua
        }
    }

    private fun powerProfileCapacityUah(context: Context?): Long? {
        context ?: return null
        return try {
            val clazz = Class.forName("com.android.internal.os.PowerProfile")
            val constructor = clazz.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
            val profile = constructor.newInstance(context)
            val method = clazz.getMethod("getBatteryCapacity").apply { isAccessible = true }
            val mah = (method.invoke(profile) as? Number)?.toDouble() ?: return null
            (mah * 1000.0).toLong().takeIf { it in 1L..20_000_000L }
        } catch (_: Exception) { null }
    }

    private fun parse(output: String): BatterySensorSnapshot {
        val map = output.lineSequence().mapNotNull { line -> line.substringBefore('=') .takeIf { '=' in line }?.let { it to line.substringAfter('=') } }.toMap()
        fun n(k: String) = map[k]?.toLongOrNull()
        val status = map["status"]
        val temp = n("battery_temp")?.let { raw -> when (raw) { in 1L..800L -> raw / 10.0; in 801L..149999L -> raw / 1000.0; else -> null } }
        val voltage = n("voltage")?.takeIf { it in 2_500_000L..5_000_000L }
            ?: n("bms_voltage")?.takeIf { it in 2_500_000L..5_000_000L }
        val counter = n("counter")?.takeIf { it != 0L } ?: n("bms_counter")?.takeIf { it != 0L }
        return BatterySensorSnapshot(
            level = n("level")?.toInt()?.takeIf { it in 0..100 },
            currentNowUa = normalizeCurrent(n("current") ?: n("bms_current"), status, allowMilliHeuristic = true),
            currentAvgUa = n("avg"), voltageNowUv = voltage,
            chargeCounterUah = counter,
            chargeFullUah = (n("full") ?: n("bms_full"))?.takeIf { it > 0L },
            chargeFullDesignUah = (n("design") ?: n("bms_design"))?.takeIf { it > 0L },
            batteryTempC = temp ?: n("bms_battery_temp")?.takeIf { it in 1L..1500L }?.div(10.0)
                ?: n("battery_milli")?.takeIf { it in 1L until 150000L }?.div(1000.0),
            cpuTempC = n("cpu_milli")?.takeIf { it in 1L until 150000L }?.div(1000.0),
            gpuTempC = n("gpu_milli")?.takeIf { it in 1L until 150000L }?.div(1000.0),
            status = status
        )
    }

    private fun merge(a: BatterySensorSnapshot?, b: BatterySensorSnapshot?): BatterySensorSnapshot {
        if (a == null) return b ?: BatterySensorSnapshot()
        if (b == null) return a
        return BatterySensorSnapshot(
            level = a.level ?: b.level, currentNowUa = a.currentNowUa ?: b.currentNowUa,
            currentAvgUa = a.currentAvgUa ?: b.currentAvgUa, voltageNowUv = a.voltageNowUv ?: b.voltageNowUv,
            chargeCounterUah = a.chargeCounterUah ?: b.chargeCounterUah,
            chargeFullUah = a.chargeFullUah ?: b.chargeFullUah,
            chargeFullDesignUah = a.chargeFullDesignUah ?: b.chargeFullDesignUah,
            batteryTempC = a.batteryTempC ?: b.batteryTempC, cpuTempC = a.cpuTempC ?: b.cpuTempC,
            gpuTempC = a.gpuTempC ?: b.gpuTempC, status = a.status ?: b.status
        )
    }

    private fun BatterySensorSnapshot.values(): List<Any?> = listOf(level, currentNowUa, currentAvgUa, voltageNowUv,
        chargeCounterUah, chargeFullUah, chargeFullDesignUah, batteryTempC, cpuTempC, gpuTempC, status)
}
