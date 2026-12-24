package com.kynos88.rog

import android.content.Context
import android.os.SystemClock
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class BatterySessionEngine(context: Context) {

    companion object {
        @Volatile
        private var sharedInstance: BatterySessionEngine? = null

        fun getInstance(context: Context): BatterySessionEngine {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: BatterySessionEngine(
                    context.applicationContext
                ).also { sharedInstance = it }
            }
        }
    }

    private val prefs =
        context.getSharedPreferences("battery_session_v1", Context.MODE_PRIVATE)

    data class Snapshot(
        val status: String,
        val duration: String,
        val consumed: String,
        val screenOn: String,
        val startLevel: String
    )

    @Synchronized
    fun sample(
        batteryStatus: String,
        level: Int,
        chargeCounterUah: Long,
        currentUa: Long,
        screenOn: Boolean,
        metrics: BatteryMonitorMetrics.Snapshot? = null
    ): Snapshot {
        val wallNow = System.currentTimeMillis()
        val elapsedNow = SystemClock.elapsedRealtime()

        var active = prefs.getBoolean("active", false)
        var startAt = prefs.getLong("start_at", 0L)
        var startLevel = prefs.getInt("start_level", -1)
        var consumedUah = prefs.getLong("consumed_uah", 0L)
        var screenMs = prefs.getLong("screen_ms", 0L)
        var durationMs = prefs.getLong("session_duration_ms", 0L)

        val storedPreviousElapsed = prefs.getLong("last_elapsed_ms", -1L)
        val previousBootId = prefs.getString("last_boot_id", null)
        val currentBootId = readBootId()
        val bootIdChanged =
            previousBootId != null &&
            currentBootId != null &&
            previousBootId != currentBootId
        val monotonicClockReset =
            storedPreviousElapsed >= 0L &&
            elapsedNow < storedPreviousElapsed
        val rebooted = bootIdChanged || monotonicClockReset

        // Abaikan baseline lama jika perangkat telah reboot.
        val previousElapsed =
            if (rebooted) -1L else storedPreviousElapsed
        val storedPreviousCounter = prefs.getLong("last_counter", -1L)
        val previousCounter =
            if (rebooted) -1L else storedPreviousCounter
        val previousScreen =
            if (rebooted) screenOn
            else prefs.getBoolean("last_screen", false)

        var pendingStopElapsed =
            prefs.getLong("pending_stop_elapsed_ms", -1L)

        // Timestamp elapsed dari boot lama tidak boleh dipakai lagi.
        if (rebooted) {
            pendingStopElapsed = -1L
        }

        var startedNow = false
        var shouldFinish = false

        // Migrasi satu kali untuk sesi aktif dari versi sebelumnya.
        // start_at tetap berupa timestamp kalender.
        if (active && !prefs.contains("session_duration_ms")) {
            durationMs = (wallNow - startAt).coerceAtLeast(0L)
        }

        // Mulai sesi hanya ketika status benar-benar Discharging.
        if (batteryStatus == "Discharging" && !active) {
            active = true
            startedNow = true
            startAt = wallNow
            startLevel = level
            consumedUah = 0L
            screenMs = 0L
            durationMs = 0L
            pendingStopElapsed = -1L
            if (metrics != null) {
                prefs.edit()
                    .putLong("metrics_base_screen_on", metrics.screenOnMs)
                    .putLong("metrics_base_screen_off", metrics.screenOffMs)
                    .putLong("metrics_base_deep_sleep", metrics.deepSleepMs)
                    .putLong("metrics_base_awake", metrics.awakeMs)
                    .putInt("metrics_base_lost_on", metrics.lostOnPercent)
                    .putInt("metrics_base_lost_off", metrics.lostOffPercent)
                    .apply()
            }
        }

        var dt = 0L
        var durationDelta = 0L

        // Interval hanya dihitung jika dua sampel berurutan sama-sama
        // berada dalam status Discharging. Status sementara memutus baseline.
        if (
            active &&
            !startedNow &&
            batteryStatus == "Discharging" &&
            pendingStopElapsed < 0L &&
            previousElapsed >= 0L
        ) {
            val elapsedDelta = elapsedNow - previousElapsed

            if (elapsedDelta in 1L..30_000L) {
                dt = elapsedDelta
                durationDelta = dt
                durationMs += durationDelta

                if (previousScreen) {
                    screenMs += dt
                }

                val counterAvailable =
                    previousCounter > 0L && chargeCounterUah > 0L

                if (counterAvailable) {
                    val counterDelta = previousCounter - chargeCounterUah

                    // Counter tersedia: gunakan hanya delta yang masuk akal.
                    // Delta 0 tetap 0; delta negatif/lonjakan ditolak.
                    // Jangan fallback ke arus jika counter tersedia.
                    if (BatteryCounterPolicy.isPlausibleDischargeDelta(counterDelta, dt)) {
                        consumedUah += counterDelta
                    }
                } else if (
                    currentUa != Long.MIN_VALUE &&
                    currentUa != 0L
                ) {
                    // Estimasi arus hanya jika charge_counter is unavailable.
                    val current = abs(currentUa)
                    consumedUah += current * dt / 3_600_000L
                }
            }
        }

        if (active) {
            when (batteryStatus) {
                "Charging", "Full" -> {
                    shouldFinish = true
                }

                "Discharging" -> {
                    pendingStopElapsed = -1L
                }

                else -> {
                    if (pendingStopElapsed < 0L) {
                        pendingStopElapsed = elapsedNow
                    } else if (
                        elapsedNow - pendingStopElapsed >= 15_000L
                    ) {
                        shouldFinish = true
                    }
                }
            }
        }

        if (metrics != null) {
            prefs.edit()
                .putLong("metrics_last_screen_on", metrics.screenOnMs)
                .putLong("metrics_last_screen_off", metrics.screenOffMs)
                .putLong("metrics_last_deep_sleep", metrics.deepSleepMs)
                .putLong("metrics_last_awake", metrics.awakeMs)
                .putInt("metrics_last_lost_on", metrics.lostOnPercent)
                .putInt("metrics_last_lost_off", metrics.lostOffPercent)
                .apply()
        }

        if (active && shouldFinish) {
            saveHistory(
                start = startAt,
                end = wallNow,
                startLevel = startLevel,
                endLevel = level,
                consumedMah = consumedUah / 1000.0,
                screenMs = screenMs,
                durationMs = durationMs,
                metrics = metrics
            )

            val summary =
                "${formatLevel(startLevel)} to ${formatLevel(level)}" +
                    " | ${formatMah(consumedUah / 1000.0)}"

            active = false
            pendingStopElapsed = -1L

            prefs.edit()
                .putString("last_summary", summary)
                .putBoolean("active", false)
                .putLong("consumed_uah", consumedUah)
                .putLong("screen_ms", screenMs)
                .putLong("session_duration_ms", durationMs)
                .putLong("pending_stop_elapsed_ms", -1L)
                .putInt("last_level", level)
                .putLong("last_sample_at", wallNow)
                .putLong("last_elapsed_ms", elapsedNow)
                .putString("last_boot_id", currentBootId ?: previousBootId)
                .putLong("last_counter", chargeCounterUah)
                .putBoolean("last_screen", screenOn)
                .apply()
        } else {
            prefs.edit()
                .putBoolean("active", active)
                .putLong("start_at", startAt)
                .putInt("start_level", startLevel)
                .putLong("consumed_uah", consumedUah)
                .putLong("screen_ms", screenMs)
                .putLong("session_duration_ms", durationMs)
                .putLong("pending_stop_elapsed_ms", pendingStopElapsed)
                .putInt("last_level", level)
                .putLong("last_sample_at", wallNow)
                .putLong("last_elapsed_ms", elapsedNow)
                .putString("last_boot_id", currentBootId ?: previousBootId)
                .putLong("last_counter", chargeCounterUah)
                .putBoolean("last_screen", screenOn)
                .apply()
        }

        return Snapshot(
            status = if (active) {
                if (pendingStopElapsed >= 0L) {
                    "Waiting for status confirmation"
                } else {
                    "Active · Discharging"
                }
            } else {
                "Waiting for Discharging"
            },
            duration = if (active) {
                formatDuration(durationMs)
            } else {
                "—"
            },
            consumed = if (active) {
                formatMah(consumedUah / 1000.0)
            } else {
                prefs.getString("last_summary", "No session yet")
                    ?: "No session yet"
            },
            screenOn = if (active) {
                formatDuration(screenMs)
            } else {
                "—"
            },
            startLevel = if (active && startLevel in 0..100) {
                formatLevel(startLevel)
            } else {
                "—"
            }
        )
    }

    @Synchronized
    fun currentSnapshot(): Snapshot {
        val active = prefs.getBoolean("active", false)

        if (!active) {
            return Snapshot(
                status = "Waiting for Discharging",
                duration = "—",
                consumed = prefs.getString(
                    "last_summary",
                    "No session yet"
                ) ?: "No session yet",
                screenOn = "—",
                startLevel = "—"
            )
        }

        val startLevel = prefs.getInt("start_level", -1)
        val consumedUah = prefs.getLong("consumed_uah", 0L)
        val screenMs = prefs.getLong("screen_ms", 0L)
        val pendingStop = prefs.getLong(
            "pending_stop_elapsed_ms",
            -1L
        )

        val baseDuration = prefs.getLong(
            "session_duration_ms",
            0L
        )
        val lastElapsed = prefs.getLong("last_elapsed_ms", -1L)
        val elapsedNow = SystemClock.elapsedRealtime()

        val liveDelta = if (pendingStop < 0L && lastElapsed >= 0L) {
            (elapsedNow - lastElapsed).coerceIn(0L, 30_000L)
        } else {
            0L
        }
        // Waktu berjalan sejak sampel terakhir juga harus masuk ke Screen-On
        // jika status layar pada sampel terakhir adalah menyala.
        val liveScreenDelta = if (
            liveDelta > 0L && prefs.getBoolean("last_screen", false)
        ) {
            liveDelta
        } else {
            0L
        }

        return Snapshot(
            status = if (pendingStop >= 0L) {
                "Waiting for status confirmation"
            } else {
                "Active · Discharging"
            },
            duration = formatDuration(baseDuration + liveDelta),
            consumed = formatMah(consumedUah / 1000.0),
            screenOn = formatDuration(screenMs + liveScreenDelta),
            startLevel = if (startLevel in 0..100) {
                formatLevel(startLevel)
            } else {
                "—"
            }
        )
    }

    @Synchronized
    fun reset() {
        // Reset hanya statistik/sesi aktif. Riwayat dan ringkasan terakhir dipertahankan.
        val preservedKeys = setOf("history", "last_summary")
        val editor = prefs.edit()
        prefs.all.keys.filterNot { it in preservedKeys }.forEach(editor::remove)
        editor.apply()
    }

    fun historyText(): String {
        val output = StringBuilder()

        if (prefs.getBoolean("active", false)) {
            val startAt = prefs.getLong(
                "start_at",
                System.currentTimeMillis()
            )
            val startLevel = prefs.getInt("start_level", -1)
            val currentLevel = prefs.getInt("last_level", startLevel)
            val consumedUah = prefs.getLong("consumed_uah", 0L)
            val screenMs = prefs.getLong("screen_ms", 0L)

            val baseDuration = prefs.getLong(
                "session_duration_ms",
                (System.currentTimeMillis() - startAt).coerceAtLeast(0L)
            )
            val lastElapsed = prefs.getLong("last_elapsed_ms", -1L)
            val elapsedNow = SystemClock.elapsedRealtime()
            val pendingStop = prefs.getLong(
                "pending_stop_elapsed_ms",
                -1L
            )

            val liveDelta = if (pendingStop < 0L && lastElapsed >= 0L) {
                (elapsedNow - lastElapsed).coerceIn(0L, 30_000L)
            } else {
                0L
            }
            val liveScreenDelta = if (
                liveDelta > 0L && prefs.getBoolean("last_screen", false)
            ) {
                liveDelta
            } else {
                0L
            }

            val date = SimpleDateFormat(
                "dd/MM/yyyy HH:mm",
                Locale.getDefault()
            ).format(Date(startAt))

            output.append("● CURRENT SESSION\n")
            output.append(date).append('\n')
            output.append("Level: ")
                .append(formatLevel(startLevel))
                .append(" to ")
                .append(formatLevel(currentLevel))
                .append('\n')
            output.append("Duration: ")
                .append(formatDuration(baseDuration + liveDelta))
                .append('\n')
            output.append("Consumption: ")
                .append(formatMah(consumedUah / 1000.0))
                .append(" | Screen-On: ")
                .append(formatDuration(screenMs + liveScreenDelta))
                .append('\n')
            appendMetricHistory(output, currentMetricValues())
            output.append("\n\n")
        }

        val array = try {
            JSONArray(prefs.getString("history", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

        if (array.length() == 0) {
            return if (output.isEmpty()) {
                "No discharging session history yet."
            } else {
                output.toString().trim()
            }
        }

        output.append("COMPLETED HISTORY\n")

        for (i in array.length() - 1 downTo 0) {
            val item = array.optJSONObject(i) ?: continue

            val start = item.optLong("start", 0L)
            val end = item.optLong("end", start)
            val duration = item.optLong(
                "durationMs",
                (end - start).coerceAtLeast(0L)
            )

            val date = SimpleDateFormat(
                "dd/MM/yyyy HH:mm",
                Locale.getDefault()
            ).format(Date(start))

            output.append("• ").append(date).append('\n')
            output.append("  Level: ")
                .append(formatLevel(item.optInt("startLevel", -1)))
                .append(" to ")
                .append(formatLevel(item.optInt("endLevel", -1)))
                .append('\n')

            output.append("  Duration: ")
                .append(formatDuration(duration))
                .append('\n')

            output.append("  Consumption: ")
                .append(formatMah(item.optDouble("consumedMah", -1.0)))
                .append(" | Screen-On: ")
                .append(formatDuration(item.optLong("screenMs", 0L)))
                .append('\n')
            appendMetricHistory(output, MetricValues(
                screenOnMs = item.optLong("metricsScreenOnMs", 0L),
                screenOffMs = item.optLong("metricsScreenOffMs", 0L),
                deepSleepMs = item.optLong("metricsDeepSleepMs", 0L),
                awakeMs = item.optLong("metricsAwakeMs", 0L),
                activeDrain = item.optString("activeDrain", "0%/h"),
                idleDrain = item.optString("idleDrain", "0%/h")
            ))
            output.append("\n")
        }

        return output.toString().trim()
    }

    private fun saveHistory(
        start: Long,
        end: Long,
        startLevel: Int,
        endLevel: Int,
        consumedMah: Double,
        screenMs: Long,
        durationMs: Long,
        metrics: BatteryMonitorMetrics.Snapshot?
    ) {
        val array = try {
            JSONArray(prefs.getString("history", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

        array.put(JSONObject().apply {
            put("start", start)
            put("end", end)
            put("startLevel", startLevel)
            put("endLevel", endLevel)
            put("consumedMah", consumedMah)
            put("screenMs", screenMs)
            put("durationMs", durationMs)
            if (metrics != null) {
                val values = metricValues(metrics)
                put("metricsScreenOnMs", values.screenOnMs)
                put("metricsScreenOffMs", values.screenOffMs)
                put("metricsDeepSleepMs", values.deepSleepMs)
                put("metricsAwakeMs", values.awakeMs)
                put("activeDrain", values.activeDrain)
                put("idleDrain", values.idleDrain)
            }
        })

        val trimmed = JSONArray()
        val first = (array.length() - 30).coerceAtLeast(0)

        for (i in first until array.length()) {
            trimmed.put(array.get(i))
        }

        prefs.edit()
            .putString("history", trimmed.toString())
            .apply()
    }

    private data class MetricValues(
        val screenOnMs: Long,
        val screenOffMs: Long,
        val deepSleepMs: Long,
        val awakeMs: Long,
        val activeDrain: String,
        val idleDrain: String
    )

    private fun metricValues(metrics: BatteryMonitorMetrics.Snapshot): MetricValues {
        val baseOn = prefs.getLong("metrics_base_screen_on", metrics.screenOnMs)
        val baseOff = prefs.getLong("metrics_base_screen_off", metrics.screenOffMs)
        val baseDeep = prefs.getLong("metrics_base_deep_sleep", metrics.deepSleepMs)
        val baseAwake = prefs.getLong("metrics_base_awake", metrics.awakeMs)
        val baseLostOn = prefs.getInt("metrics_base_lost_on", metrics.lostOnPercent)
        val baseLostOff = prefs.getInt("metrics_base_lost_off", metrics.lostOffPercent)
        val on = (metrics.screenOnMs - baseOn).coerceAtLeast(0L)
        val off = (metrics.screenOffMs - baseOff).coerceAtLeast(0L)
        val deep = (metrics.deepSleepMs - baseDeep).coerceAtLeast(0L)
        val awake = (metrics.awakeMs - baseAwake).coerceAtLeast(0L)
        val lostOn = (metrics.lostOnPercent - baseLostOn).coerceAtLeast(0)
        val lostOff = (metrics.lostOffPercent - baseLostOff).coerceAtLeast(0)
        return MetricValues(on, off, deep, awake, rateText(lostOn, on), rateText(lostOff, off))
    }

    private fun currentMetricValues(): MetricValues {
        val lastOn = prefs.getLong("metrics_last_screen_on", 0L)
        val lastOff = prefs.getLong("metrics_last_screen_off", 0L)
        val lastDeep = prefs.getLong("metrics_last_deep_sleep", 0L)
        val lastAwake = prefs.getLong("metrics_last_awake", 0L)
        val baseOn = prefs.getLong("metrics_base_screen_on", lastOn)
        val baseOff = prefs.getLong("metrics_base_screen_off", lastOff)
        val baseDeep = prefs.getLong("metrics_base_deep_sleep", lastDeep)
        val baseAwake = prefs.getLong("metrics_base_awake", lastAwake)
        val baseLostOn = prefs.getInt("metrics_base_lost_on", 0)
        val baseLostOff = prefs.getInt("metrics_base_lost_off", 0)
        val lostOn = (prefs.getInt("metrics_last_lost_on", baseLostOn) - baseLostOn).coerceAtLeast(0)
        val lostOff = (prefs.getInt("metrics_last_lost_off", baseLostOff) - baseLostOff).coerceAtLeast(0)
        val on = (lastOn - baseOn).coerceAtLeast(0L)
        val off = (lastOff - baseOff).coerceAtLeast(0L)
        return MetricValues(on, off, (lastDeep - baseDeep).coerceAtLeast(0L),
            (lastAwake - baseAwake).coerceAtLeast(0L), rateText(lostOn, on), rateText(lostOff, off))
    }

    private fun appendMetricHistory(output: StringBuilder, values: MetricValues) {
        output.append("  Active drain: ").append(values.activeDrain).append('\n')
        output.append("  Idle drain: ").append(values.idleDrain).append('\n')
        output.append("  Screen-Off: ").append(formatDuration(values.screenOffMs)).append('\n')
        output.append("  Deep sleep: ").append(formatDuration(values.deepSleepMs)).append('\n')
        output.append("  Awake: ").append(formatDuration(values.awakeMs)).append('\n')
    }

    private fun rateText(lostPercent: Int, durationMs: Long): String {
        if (lostPercent <= 0 || durationMs < 60_000L) return "0%/h"
        val rate = lostPercent / (durationMs / 3_600_000.0)
        return if (rate.isFinite() && rate > 0.0) String.format(Locale.US, "%.2f%%/h", rate) else "0%/h"
    }

    private fun formatLevel(level: Int): String =
        if (level in 0..100) "$level%" else "N/A"

    private fun formatMah(value: Double): String =
        if (value.isFinite() && value >= 0.0) {
            String.format(Locale.US, "%.0f mAh", value)
        } else {
            "N/A"
        }

    private fun formatDuration(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val remaining = seconds % 60L

        return when {
            hours > 0L ->
                "$hours h $minutes min"

            minutes > 0L ->
                "$minutes min $remaining sec"

            else ->
                "$remaining sec"
        }
    }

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
