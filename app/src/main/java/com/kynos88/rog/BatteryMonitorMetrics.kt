package com.kynos88.rog

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Port state machine statistik dari ROG Battery Telemetry Engine:
 * - NewBatteryMonitorService: c() (screen off), O() (screen on), M() (lost), i()/u() (drain).
 * - RunnableC1120n: handler event SCREEN_ON/OFF, POWER_CONNECTED/DISCONNECTED, SHUTDOWN/REBOOT,
 *   dan flush 5 detik saat layar menyala (case 4).
 *
 * Semua total disimpan di prefs "battery_events_v2" dengan nama key yang sama dengan ROG.
 * Level dan status plug dibaca dari ACTION_BATTERY_CHANGED, seperti ROG.
 *
 * Adaptasi karena perbedaan implementasi Android (lihat catatan di bawah):
 * - Event plug dan reboot tidak diterima receiver di sini; dideteksi dari sampling 5 detik
 *   (status plug) dan boot_id (reboot).
 * - Saat reset, keadaan layar saat ini langsung ditandai (ROG baru menandai di flush 5 detik berikutnya).
 */
class BatteryMonitorMetrics(context: Context) {
    data class Snapshot(
        val activeDrain: String,
        val idleDrain: String,
        val screenOn: String,
        val screenOff: String,
        val screenOnPercent: String,
        val screenOffPercent: String,
        val deepSleep: String,
        val awake: String,
        val deepSleepPercent: String,
        val awakePercent: String,
        val screenOnMs: Long = 0L,
        val screenOffMs: Long = 0L,
        val deepSleepMs: Long = 0L,
        val awakeMs: Long = 0L,
        val lostOnPercent: Int = 0,
        val lostOffPercent: Int = 0
    )

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(
        "battery_events_v2",
        Context.MODE_PRIVATE
    )
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private data class BatteryNow(val level: Int, val plugged: Boolean, val valid: Boolean)

    companion object {
        // System-wide Deep sleep = time the CPU was suspended since boot (elapsedRealtime - uptimeMillis).
        // This is exact, needs no sampler or root, and matches what DevCheck-style tools report. The accumulated
        // screen-off total (deep_sleep_millis) remains the source for the Battery Monitor screen-off statistics only.
        fun deepSleepSinceBootMs(): Long =
            max(0L, android.os.SystemClock.elapsedRealtime() - android.os.SystemClock.uptimeMillis())

        fun deepSleepLabel(@Suppress("UNUSED_PARAMETER") context: Context): String =
            durationLabel(deepSleepSinceBootMs())

        // Contoh: 45s, 2m 03s, 1h 16m 56s
        fun durationLabel(durationMs: Long): String {
            val totalSeconds = max(0L, durationMs) / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                hours > 0L -> String.format(Locale.US, "%dh %02dm %02ds", hours, minutes, seconds)
                minutes > 0L -> String.format(Locale.US, "%dm %02ds", minutes, seconds)
                else -> "${seconds}s"
            }
        }

        // Sama dengan ROG: lock bersama agar sampler, receiver, dan reset dari UI tidak bertabrakan.
        private val LOCK = Any()

        // ROG m2284E(): plugged dihitung hanya untuk AC (1), USB (2), wireless (4).
        private val PLUGGED_TYPES = setOf(1, 2, 4)

        // ROG i()/u(): drain tidak dihitung sebelum 1 menit.
        private const val MIN_RATE_DURATION_MS = 60_000L
    }

    // ----- Event layar (ROG SCREEN_ON / SCREEN_OFF) -----

    fun onScreenChanged(screenOn: Boolean) {
        synchronized(LOCK) { onScreenChangedLocked(screenOn) }
    }

    private fun onScreenChangedLocked(screenOn: Boolean) {
        ensureBootStateLocked()
        val battery = readBattery()
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowUptime = SystemClock.uptimeMillis()

        if (screenOn) {
            // Accumulate completed screen-off interval BEFORE overwriting the anchor.
            if (!battery.plugged) {
                accumulateScreenOffLocked()
                if (battery.valid) addLostLocked("battery_lost_during_screen_off", battery.level)
            }
            val editor = prefs.edit()
                .putBoolean("screen_state", true)
                .putLong("screen_on_elapsed_ms", nowElapsed)
                .remove("screen_off_elapsed_ms")
                .remove("last_uptime_millis")
            if (battery.valid) editor.putInt("battery_level", battery.level)
            editor.apply()
        } else {
            // Accumulate completed screen-on interval BEFORE overwriting the anchor.
            if (!battery.plugged) {
                accumulateScreenOnLocked()
                if (battery.valid) addLostLocked("battery_lost_during_screen_on", battery.level)
            }
            val editor = prefs.edit()
                .putBoolean("screen_state", false)
                .remove("screen_on_elapsed_ms")
                .putLong("screen_off_elapsed_ms", nowElapsed)
                .putLong("last_uptime_millis", nowUptime)
            if (battery.valid) editor.putInt("battery_level", battery.level)
            editor.apply()
        }
    }

    // ----- Sampling periodik (ROG case 4 + deteksi plug) -----

    fun sample(screenOn: Boolean): Snapshot {
        synchronized(LOCK) {
            ensureBootStateLocked()

            // Safety net: jika event layar terlewat, samakan dengan keadaan saat ini.
            if (prefs.getBoolean("screen_state", screenOn) != screenOn ||
                !prefs.contains("screen_state")
            ) {
                onScreenChangedLocked(screenOn)
            }

            val battery = readBattery()

            // ROG POWER_CONNECTED / POWER_DISCONNECTED, dideteksi dari perubahan status plug.
            if (prefs.contains("last_plugged")) {
                val wasPlugged = prefs.getBoolean("last_plugged", false)
                if (battery.plugged && !wasPlugged) {
                    onPluggedInLocked(battery)
                } else if (!battery.plugged && wasPlugged) {
                    onUnpluggedLocked()
                }
            }
            prefs.edit().putBoolean("last_plugged", battery.plugged).apply()

            // ROG case 4: flush selama layar menyala (periodik 5 detik, sama dengan interval sampler).
            if (prefs.getBoolean("screen_state", screenOn)) {
                flushScreenOnLocked(battery)
            }

            return snapshotLocked()
        }
    }

    /** Current accumulated ROG stats snapshot without sampling or advancing counters. */
    fun currentSnapshot(): Snapshot = synchronized(LOCK) { snapshotLocked() }

    // ----- Reset (ROG J(): hapus seluruh prefs) -----

    fun reset() {
        synchronized(LOCK) {
            prefs.edit().clear().apply()
            // Tandai keadaan layar saat ini agar layar yang sedang menyala langsung tercatat.
            onScreenChangedLocked(powerManager.isInteractive)
        }
    }

    // ----- Logika inti ROG -----

    // Monotonic elapsedRealtime() prevents NTP/timezone jumps and stale Doze epoch deltas.
    private fun accumulateScreenOnLocked() {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!prefs.contains("screen_on_elapsed_ms")) {
            prefs.edit().putLong("screen_on_elapsed_ms", nowElapsed).apply()
            return
        }
        val startElapsed = prefs.getLong("screen_on_elapsed_ms", nowElapsed)
        val delta = max(0L, nowElapsed - startElapsed)
        if (delta > 0L) {
            val total = prefs.getLong("screen_on_duration", 0L) + delta
            prefs.edit().putLong("screen_on_duration", total).apply()
        }
    }

    // Monotonic screen-off split:
    // wall  = elapsedRealtime delta since screen turned off
    // awake = uptimeMillis delta since screen turned off (CPU awake while screen off)
    // deep  = max(0, wall - awake)
    private fun accumulateScreenOffLocked() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val uptimeNow = SystemClock.uptimeMillis()
        if (!prefs.contains("screen_off_elapsed_ms")) {
            prefs.edit()
                .putLong("screen_off_elapsed_ms", nowElapsed)
                .putLong("last_uptime_millis", uptimeNow)
                .apply()
            return
        }
        val startElapsed = prefs.getLong("screen_off_elapsed_ms", nowElapsed)
        val wall = max(0L, nowElapsed - startElapsed)
        val awake = min(wall, max(0L, uptimeNow - prefs.getLong("last_uptime_millis", uptimeNow)))
        val deep = max(0L, wall - awake)

        val editor = prefs.edit()
        if (wall > 0L) {
            editor.putLong(
                "screen_off_duration",
                prefs.getLong("screen_off_duration", 0L) + wall
            )
        }
        if (awake > 0L) {
            editor.putLong(
                "idle_awake_millis",
                prefs.getLong("idle_awake_millis", 0L) + awake
            )
        }
        if (deep > 0L) {
            editor.putLong(
                "deep_sleep_millis",
                prefs.getLong("deep_sleep_millis", 0L) + deep
            )
        }
        editor.apply()
    }

    // ROG M(): lost = max(0, level_tersimpan - level_current value) + lost_sebelumnya
    private fun addLostLocked(key: String, level: Int) {
        if (level !in 1..100) return
        val saved = prefs.getInt("battery_level", level)
        if (saved !in 1..100) return
        val drop = max(0, saved - level)
        prefs.edit().putInt(key, drop + prefs.getInt(key, 0)).apply()
    }

    // ROG case 4 (flush layar menyala)
    private fun flushScreenOnLocked(battery: BatteryNow) {
        if (!battery.plugged) {
            accumulateScreenOnLocked()
            if (battery.valid) addLostLocked("battery_lost_during_screen_on", battery.level)
        }
        val editor = prefs.edit().putLong("screen_on_elapsed_ms", SystemClock.elapsedRealtime())
        if (battery.valid) editor.putInt("battery_level", battery.level)
        editor.apply()
    }

    // ROG case 2 (POWER_CONNECTED)
    private fun onPluggedInLocked(battery: BatteryNow) {
        val editor = prefs.edit()
        if (battery.valid) editor.putInt("battery_level", battery.level)
        if (prefs.getBoolean("screen_state", true)) {
            accumulateScreenOnLocked()
            if (battery.valid) addLostLocked("battery_lost_during_screen_on", battery.level)
            editor.remove("screen_on_elapsed_ms")
        } else {
            accumulateScreenOffLocked()
            if (battery.valid) addLostLocked("battery_lost_during_screen_off", battery.level)
            editor.remove("screen_off_elapsed_ms").remove("last_uptime_millis")
        }
        editor.apply()
    }

    // ROG case 3 (POWER_DISCONNECTED): cleanly anchor current screen state immediately.
    private fun onUnpluggedLocked() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowUptime = SystemClock.uptimeMillis()
        val battery = readBattery()
        val editor = prefs.edit()
        if (prefs.getBoolean("screen_state", true)) {
            editor.putLong("screen_on_elapsed_ms", nowElapsed)
        } else {
            editor.putLong("screen_off_elapsed_ms", nowElapsed).putLong("last_uptime_millis", nowUptime)
        }
        if (battery.valid) editor.putInt("battery_level", battery.level)
        editor.apply()
    }

    // ROG case 7 (SHUTDOWN / REBOOT): clear stale monotonic anchors; reset totals if reset_on_reboot is enabled.
    private fun ensureBootStateLocked() {
        val bootId = readBootId()
        val storedBootId = prefs.getString("boot_id", null)
        val elapsed = SystemClock.elapsedRealtime()
        val storedElapsed = prefs.getLong("last_elapsed", -1L)

        val rebooted =
            (bootId != null && storedBootId != null && bootId != storedBootId) ||
                (storedElapsed >= 0L && elapsed < storedElapsed)

        val opts = appContext.getSharedPreferences("battery_monitor_options_v1", Context.MODE_PRIVATE)
        if (rebooted && opts.getBoolean("reset_on_reboot", false)) {
            prefs.edit().clear().apply()
        }
        val editor = prefs.edit().putLong("last_elapsed", elapsed)
        if (bootId != null) editor.putString("boot_id", bootId)
        if (rebooted) {
            editor
                .remove("screen_on_elapsed_ms")
                .remove("screen_off_elapsed_ms")
                .remove("screen_on_epoch_millis")
                .remove("screen_off_epoch_millis")
                .remove("last_uptime_millis")
                .remove("battery_level")
        } else if (prefs.contains("screen_state")) {
            // Clear opposite-state stale anchors so they can never be double-counted.
            if (prefs.getBoolean("screen_state", true)) {
                editor.remove("screen_off_elapsed_ms").remove("last_uptime_millis")
            } else {
                editor.remove("screen_on_elapsed_ms")
            }
        }
        editor.apply()
    }

    // ----- Pembacaan dan tampilan -----

    private fun readBattery(): BatteryNow {
        val intent: Intent? = appContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = intent?.getIntExtra("level", -1) ?: -1
        val plugged = intent?.getIntExtra("plugged", -1) ?: -1
        val valid = intent != null && level in 1..100
        return BatteryNow(if (valid) level else 0, PLUGGED_TYPES.contains(plugged), valid)
    }

    private fun snapshotLocked(): Snapshot {
        val screenOnMs = prefs.getLong("screen_on_duration", 0L)
        val screenOffMs = prefs.getLong("screen_off_duration", 0L)
        val deepMs = prefs.getLong("deep_sleep_millis", 0L)
        val awakeMs = prefs.getLong("idle_awake_millis", 0L)
        val lostOn = prefs.getInt("battery_lost_during_screen_on", 0)
        val lostOff = prefs.getInt("battery_lost_during_screen_off", 0)
        val totalMs = screenOnMs + screenOffMs

        return Snapshot(
            activeDrain = rateText(lostOn, screenOnMs),
            idleDrain = rateText(lostOff, screenOffMs),
            screenOn = durationText(screenOnMs),
            screenOff = durationText(screenOffMs),
            screenOnPercent = percentText(screenOnMs, totalMs),
            screenOffPercent = percentText(screenOffMs, totalMs),
            deepSleep = durationText(deepMs),
            awake = durationText(awakeMs),
            // ROG H(): bagian / screen off. Deep + Awake = Screen off.
            deepSleepPercent = percentText(deepMs, screenOffMs),
            awakePercent = percentText(awakeMs, screenOffMs),
            screenOnMs = screenOnMs,
            screenOffMs = screenOffMs,
            deepSleepMs = deepMs,
            awakeMs = awakeMs,
            lostOnPercent = lostOn,
            lostOffPercent = lostOff
        )
    }

    // ROG i()/u(): persen yang hilang / jam layar. Di bawah 1 menit tampil 0.
    private fun rateText(lostPercent: Int, durationMs: Long): String {
        if (lostPercent <= 0 || durationMs < MIN_RATE_DURATION_MS) return "0%/h"
        val perHour = max(0.0, lostPercent / (durationMs / 3_600_000.0))
        if (!perHour.isFinite()) return "0%/h"
        return if (perHour == 0.0) {
            "0%/h"
        } else {
            String.format(Locale.US, "%.2f%%/h", perHour)
        }
    }

    // ROG H(): DecimalFormat max 2 digit desimal, dibatasi 100.
    private fun percentText(partMs: Long, totalMs: Long): String {
        if (totalMs <= 0L) return "0%"
        val percent = min(100.0, max(0.0, partMs * 100.0 / totalMs))
        val format = DecimalFormat("0.##", DecimalFormatSymbols(Locale.US))
        return format.format(percent) + "%"
    }

    // Hanya untuk tampilan. Perhitungan tetap memakai milidetik.
    // Contoh: 45s, 2m 03s, 1h 16m 56s
    private fun durationText(durationMs: Long): String = durationLabel(durationMs)

    private fun readBootId(): String? {
        return try {
            File("/proc/sys/kernel/random/boot_id")
                .readText()
                .trim()
                .takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}
