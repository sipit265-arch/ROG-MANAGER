package com.kynos88.rog

import android.os.BatteryManager

/** Deterministic charging label: mirrors Android BatteryManager status only. */
object ChargeSpeedClassifier {
    enum class Label(val text: String) {
        CHARGING("Charging"),
        DISCHARGING("Discharging"),
        NOT_CHARGING("Not charging"),
        FULL("Full"),
        UNKNOWN("Unknown"),
    }

    fun fromAndroidStatus(status: Int): Label = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> Label.CHARGING
        BatteryManager.BATTERY_STATUS_DISCHARGING -> Label.DISCHARGING
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> Label.NOT_CHARGING
        BatteryManager.BATTERY_STATUS_FULL -> Label.FULL
        else -> Label.UNKNOWN
    }

    fun displayLabel(androidStatus: Int, @Suppress("UNUSED_PARAMETER") nowMs: Long = 0L): Label =
        fromAndroidStatus(androidStatus)
}
