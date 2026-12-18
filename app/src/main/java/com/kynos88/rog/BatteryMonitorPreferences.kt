package com.kynos88.rog

import android.content.Context

class BatteryMonitorPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "battery_monitor_options_v1",
        Context.MODE_PRIVATE
    )

    var serviceEnabled: Boolean
        get() = prefs.getBoolean("service_enabled", false)
        set(value) { prefs.edit().putBoolean("service_enabled", value).apply() }

    var temperatureUnit: String
        get() = prefs.getString("temperature_unit", "C") ?: "C"
        set(value) {
            prefs.edit().putString(
                "temperature_unit",
                if (value == "F") "F" else "C"
            ).apply()
        }

    var showNotificationPercentage: Boolean
        get() = prefs.getBoolean("show_notification_percentage", true)
        set(value) {
            prefs.edit().putBoolean("show_notification_percentage", value).apply()
        }

    var showChargingElectrical: Boolean
        get() = prefs.getBoolean("show_charging_electrical", true)
        set(value) {
            prefs.edit().putBoolean("show_charging_electrical", value).apply()
        }

    // Disiapkan untuk Stage 6B/6C; belum ditampilkan sebelum logikanya aktif.
    var resetAtThreshold: Boolean
        get() = prefs.getBoolean("reset_at_threshold", true)
        set(value) { prefs.edit().putBoolean("reset_at_threshold", value).apply() }

    var resetThreshold: Int
        get() = prefs.getInt("reset_threshold", 100).coerceIn(50, 100)
        set(value) {
            prefs.edit().putInt("reset_threshold", value.coerceIn(50, 100)).apply()
        }

    var resetOnPlugIn: Boolean
        get() = prefs.getBoolean("reset_on_plug_in", false)
        set(value) { prefs.edit().putBoolean("reset_on_plug_in", value).apply() }

    var resetOnReboot: Boolean
        get() = prefs.getBoolean("reset_on_reboot", false)
        set(value) { prefs.edit().putBoolean("reset_on_reboot", value).apply() }

    var idleDrainWarning: Boolean
        get() = prefs.getBoolean("idle_drain_warning", false)
        set(value) { prefs.edit().putBoolean("idle_drain_warning", value).apply() }

    var idleDrainThreshold: Int
        get() = prefs.getInt("idle_drain_threshold", 5).coerceIn(1, 30)
        set(value) {
            prefs.edit().putInt("idle_drain_threshold", value.coerceIn(1, 30)).apply()
        }

    // Kapasitas baterai (mAh) untuk statistik drain. 0 berarti pakai kapasitas kernel.
    var capacityOverrideMah: Int
        get() = prefs.getInt("capacity_override_mah", 0)
        set(value) { prefs.edit().putInt("capacity_override_mah", value.coerceIn(0, 20000)).apply() }
}
