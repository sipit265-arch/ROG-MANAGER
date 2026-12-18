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
 * Port state machine statistik dari FKM (Franco Kernel Manager):
 * - NewBatteryMonitorService: c() (screen off), O() (screen on), M() (lost), i()/u() (drain).
 * - RunnableC1120n: handler event SCREEN_ON/OFF, POWER_CONNECTED/DISCONNECTED, SHUTDOWN/REBOOT,
 *   dan flush 5 detik saat layar menyala (case 4).
 *
 * Semua total disimpan di prefs "battery_events_v2" dengan nama key yang sama dengan FKM.
 * Level dan status plug dibaca dari ACTION_BATTERY_CHANGED, seperti FKM.
 *
 * Adaptasi karena perbedaan implementasi Android (lihat catatan di bawah):
 * - Event plug dan reboot tidak diterima receiver di sini; dideteksi dari sampling 5 detik
 *   (status plug) dan boot_id (reboot).
 * - Saat reset, keadaan layar saat ini langsung ditandai (FKM baru menandai di flush 5 detik berikutnya).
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

    private data class BatteryNow(val level: Int, val plugged: Boolean)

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

        // Sama dengan FKM: lock bersama agar sampler, receiver, dan reset dari UI tidak bertabrakan.
        private val LOCK = Any()

        // FKM m2284E(): plugged dihitung hanya untuk AC (1), USB (2), wireless (4).
        private val PLUGGED_TYPES = setOf(1, 2, 4)

        // FKM i()/u(): drain tidak dihitung sebelum 1 menit.
        private const val MIN_RATE_DURATION_MS = 60_000L
    }

    // ----- Event layar (FKM SCREEN_ON / SCREEN_OFF) -----

    fun onScreenChanged(screenOn: Boolean) {
        synchronized(LOCK) { onScreenChangedLocked(screenOn) }
    }

    private fun onScreenChangedLocked(screenOn: Boolean) {
        ensureBootStateLocked()
        val battery = readBattery()
        val now = System.currentTimeMillis()

        if (screenOn) {
            // FKM case 6 (SCREEN_ON)
            prefs.edit()
                .putBoolean("screen_state", true)
                .putLong("screen_on_epoch_millis", now)
                .apply()
            if (!battery.plugged) {
                accumulateScreenOffLocked()
                addLostLocked("battery_lost_during_screen_off", battery.level)
            }
            prefs.edit().putInt("battery_level", battery.level).apply()
        } else {
            // FKM case 5 (SCREEN_OFF)
            prefs.edit()
                .putBoolean("screen_state", false)
                .putLong("screen_off_epoch_millis", now)
                .putLong("last_uptime_millis", SystemClock.uptimeMillis())
                .apply()
            if (!battery.plugged) {
                accumulateScreenOnLocked()
                addLostLocked("battery_lost_during_screen_on", battery.level)
            }
            prefs.edit().putInt("battery_level", battery.level).apply()
        }
    }

    // ----- Sampling periodik (FKM case 4 + deteksi plug) -----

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

            // FKM POWER_CONNECTED / POWER_DISCONNECTED, dideteksi dari perubahan status plug.
            if (prefs.contains("last_plugged")) {
                val wasPlugged = prefs.getBoolean("last_plugged", false)
                if (battery.plugged && !wasPlugged) {
                    onPluggedInLocked(battery)
                } else if (!battery.plugged && wasPlugged) {
                    onUnpluggedLocked()
                }
            }
            prefs.edit().putBoolean("last_plugged", battery.plugged).apply()

            // FKM case 4: flush selama layar menyala (periodik 5 detik, sama dengan interval sampler).
            if (prefs.getBoolean("screen_state", screenOn)) {
                flushScreenOnLocked(battery)
            }

            return snapshotLocked()
        }
    }

    /** Current accumulated FKM-style stats snapshot without sampling or advancing counters. */
    fun currentSnapshot(): Snapshot = synchronized(LOCK) { snapshotLocked() }

    // ----- Reset (FKM J(): hapus seluruh prefs) -----

    fun reset() {
        synchronized(LOCK) {
            prefs.edit().clear().apply()
            // Tandai keadaan layar saat ini agar layar yang sedang menyala langsung tercatat.
            onScreenChangedLocked(powerManager.isInteractive)
        }
    }

    // ----- Logika inti FKM -----

    // FKM O(): screen_on_duration += (now - screen_on_epoch)
    private fun accumulateScreenOnLocked() {
        val now = System.currentTimeMillis()
        val epoch = prefs.getLong("screen_on_epoch_millis", now)
        val total = prefs.getLong("screen_on_duration", 0L) + (now - epoch)
        prefs.edit().putLong("screen_on_duration", total).apply()
    }

    // FKM c(): dipanggil saat layar menyala dan perangkat tidak tercolok.
    // wall  = waktu dinding sejak layar mati
    // awake = delta uptimeMillis sejak layar mati (waktu CPU aktif)
    // deep  = wall - awake
    private fun accumulateScreenOffLocked() {
        val now = System.currentTimeMillis()
        val wall = now - prefs.getLong("screen_off_epoch_millis", now)
        val uptimeNow = SystemClock.uptimeMillis()
        val awake = max(0L, uptimeNow - prefs.getLong("last_uptime_millis", uptimeNow))
        val deep = wall - awake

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

    // FKM M(): lost = max(0, level_tersimpan - level_current value) + lost_sebelumnya
    private fun addLostLocked(key: String, level: Int) {
        val saved = prefs.getInt("battery_level", level)
        val drop = max(0, saved - level)
        prefs.edit().putInt(key, drop + prefs.getInt(key, 0)).apply()
    }

    // FKM case 4 (flush layar menyala)
    private fun flushScreenOnLocked(battery: BatteryNow) {
        if (!battery.plugged) {
            accumulateScreenOnLocked()
            addLostLocked("battery_lost_during_screen_on", battery.level)
        }
        prefs.edit()
            .putLong("screen_on_epoch_millis", System.currentTimeMillis())
            .putInt("battery_level", battery.level)
            .apply()
    }

    // FKM case 2 (POWER_CONNECTED)
    private fun onPluggedInLocked(battery: BatteryNow) {
        if (prefs.getBoolean("screen_state", true)) {
            accumulateScreenOnLocked()
            addLostLocked("battery_lost_during_screen_on", battery.level)
        } else {
            accumulateScreenOffLocked()
            addLostLocked("battery_lost_during_screen_off", battery.level)
        }
        prefs.edit().putInt("battery_level", battery.level).apply()
    }

    // FKM case 3 (POWER_DISCONNECTED)
    private fun onUnpluggedLocked() {
        val now = System.currentTimeMillis()
        if (prefs.getBoolean("screen_state", true)) {
            prefs.edit().putLong("screen_on_epoch_millis", now).apply()
        } else {
            prefs.edit()
                .remove("screen_off_epoch_millis")
                .remove("last_uptime_millis")
                .apply()
        }
    }

    // FKM case 7 (SHUTDOWN / REBOOT): hanya hapus penanda waktu, total tidak dihapus.
    private fun ensureBootStateLocked() {
        val bootId = readBootId()
        val storedBootId = prefs.getString("boot_id", null)
        val elapsed = SystemClock.elapsedRealtime()
        val storedElapsed = prefs.getLong("last_elapsed", -1L)

        val rebooted =
            (bootId != null && storedBootId != null && bootId != storedBootId) ||
                (storedElapsed >= 0L && elapsed < storedElapsed)

        val editor = prefs.edit().putLong("last_elapsed", elapsed)
        if (bootId != null) editor.putString("boot_id", bootId)
        if (rebooted) {
            editor
                .remove("screen_on_epoch_millis")
                .remove("screen_off_epoch_millis")
                .remove("last_uptime_millis")
        }
        editor.apply()
    }

    // ----- Pembacaan dan tampilan -----

    private fun readBattery(): BatteryNow {
        val intent: Intent? = appContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = intent?.getIntExtra("level", 0) ?: 0
        val plugged = intent?.getIntExtra("plugged", -1) ?: -1
        return BatteryNow(level, PLUGGED_TYPES.contains(plugged))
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
            // FKM H(): bagian / screen off. Deep + Awake = Screen off.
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

    // FKM i()/u(): persen yang hilang / jam layar. Di bawah 1 menit tampil 0.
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

    // FKM H(): DecimalFormat max 2 digit desimal, dibatasi 100.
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
