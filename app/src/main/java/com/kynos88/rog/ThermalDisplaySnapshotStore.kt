package com.kynos88.rog

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.util.Locale
import kotlin.math.roundToInt

/** One process-wide, one-second thermal snapshot shared by UI and foreground services. */
internal data class ThermalDisplaySnapshot(
    val thermal: ThermalSnapshot,
    val batteryTempC: Double?,
    val sampledAtMs: Long
)

internal object ThermalDisplaySnapshotStore {
    private const val INTERVAL_MS = 1_000L
    @Volatile private var cached: ThermalDisplaySnapshot? = null
    private val lock = Any()

    fun read(context: Context, force: Boolean = false): ThermalDisplaySnapshot {
        val now = android.os.SystemClock.elapsedRealtime()
        cached?.let { if (!force && now - it.sampledAtMs < INTERVAL_MS) return it }
        synchronized(lock) {
            val checked = android.os.SystemClock.elapsedRealtime()
            cached?.let { if (!force && checked - it.sampledAtMs < INTERVAL_MS) return it }
            val thermal = ThermalSnapshotReader.read(force)
            val raw = runCatching {
                context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            }.getOrDefault(Int.MIN_VALUE)
            val battery = raw.takeIf { it in 50..850 }?.div(10.0)
            return ThermalDisplaySnapshot(thermal, battery, checked).also { cached = it }
        }
    }
}

internal object TemperatureDisplay {
    fun format(context: Context, celsius: Double, withSpace: Boolean = false): String {
        val fahrenheit = context.getSharedPreferences("battery_monitor_options_v1", Context.MODE_PRIVATE)
            .getString("temperature_unit", "C") == "F"
        val shown = if (fahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
        val degree = if (fahrenheit) "°F" else "°C"
        return "${shown.roundToInt()}${if (withSpace) " " else ""}$degree"
    }
}
