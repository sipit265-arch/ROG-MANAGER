package com.kynos88.rog

import android.content.Context
import java.util.Locale

/** Persistent min/average/max over valid CPU and GPU thermal samples collected by BatteryMonitorService. */
object TemperatureStatsStore {
    data class Stats(val minC: Double?, val avgC: Double?, val maxC: Double?, val samples: Long)
    private const val PREFS = "rog_temperature_stats_v1"
    private val lock = Any()

    fun add(context: Context, cpuC: Double?, gpuC: Double?) = synchronized(lock) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = p.edit()
        fun update(prefix: String, value: Double?) {
            if (value == null || !value.isFinite() || value !in 1.0..149.9) return
            val n = p.getLong("${prefix}_n", 0L)
            val sum = java.lang.Double.longBitsToDouble(p.getLong("${prefix}_sum", java.lang.Double.doubleToRawLongBits(0.0)))
            val min = if (n == 0L) value else minOf(p.getFloat("${prefix}_min", value.toFloat()).toDouble(), value)
            val max = if (n == 0L) value else maxOf(p.getFloat("${prefix}_max", value.toFloat()).toDouble(), value)
            e.putLong("${prefix}_n", n + 1)
                .putLong("${prefix}_sum", java.lang.Double.doubleToRawLongBits(sum + value))
                .putFloat("${prefix}_min", min.toFloat())
                .putFloat("${prefix}_max", max.toFloat())
        }
        update("cpu", cpuC); update("gpu", gpuC)
        e.apply()
    }

    fun get(context: Context, prefix: String): Stats {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val n = p.getLong("${prefix}_n", 0L)
        if (n <= 0L) return Stats(null, null, null, 0L)
        val sum = java.lang.Double.longBitsToDouble(p.getLong("${prefix}_sum", java.lang.Double.doubleToRawLongBits(0.0)))
        return Stats(p.getFloat("${prefix}_min", Float.NaN).toDouble(), sum / n,
            p.getFloat("${prefix}_max", Float.NaN).toDouble(), n)
    }

    internal fun formatSnapshot(context: Context, range: ThermalRange?): String {
        if (range == null) return "MIN — · AVG — · MAX —"
        fun f(value: Double): String {
            val fahrenheit = TemperatureUnit.isFahrenheit(context)
            val shown = if (fahrenheit) value * 9.0 / 5.0 + 32.0 else value
            return String.format(Locale.US, "%.1f°%s", shown, if (fahrenheit) "F" else "C")
        }
        return "MIN ${f(range.minC)} · AVG ${f(range.avgC)} · MAX ${f(range.maxC)}"
    }

    fun format(context: Context, prefix: String): String {
        val s = get(context, prefix)
        if (s.samples == 0L) return "MIN — · AVG — · MAX —"
        fun f(v: Double?): String = v?.let {
            val fahrenheit = TemperatureUnit.isFahrenheit(context)
            val shown = if (fahrenheit) it * 9.0 / 5.0 + 32.0 else it
            String.format(Locale.US, "%.1f°%s", shown, if (fahrenheit) "F" else "C")
        } ?: "—"
        return "MIN ${f(s.minC)} · AVG ${f(s.avgC)} · MAX ${f(s.maxC)}"
    }
}

private object TemperatureUnit {
    fun isFahrenheit(context: Context): Boolean = context.getSharedPreferences("battery_monitor_options_v1", Context.MODE_PRIVATE).getString("temperature_unit", "C") == "F"
}
