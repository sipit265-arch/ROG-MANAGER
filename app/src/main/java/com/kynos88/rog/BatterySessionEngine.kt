package com.kynos88.rog

import android.content.Context
import android.os.BatteryManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class BatterySessionEngine(context: Context) {

    companion object {
        const val MAX_HISTORY = 30
        private const val MIN_SESSION_DURATION_MS = 60_000L
        private const val STOP_CONFIRM_MS = 15_000L
        private const val MIN_CAPACITY_GAIN_PCT = 15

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
        metrics: BatteryMonitorMetrics.Snapshot? = null,
        pluggedType: Int = 0,
        voltageMv: Int = 0,
        batteryTempC: Double? = null,
        chargeWatts: Double? = null
    ): Snapshot {
        val wallNow = System.currentTimeMillis()
        val elapsedNow = SystemClock.elapsedRealtime()
        val uptimeNow = SystemClock.uptimeMillis()

        val storedPreviousElapsed = prefs.getLong("last_elapsed_ms", -1L)
        val storedPreviousUptime = prefs.getLong("last_uptime_ms", -1L)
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

        val previousElapsed = if (rebooted) -1L else storedPreviousElapsed
        val previousUptime = if (rebooted) -1L else storedPreviousUptime
        val previousCounter = if (rebooted) -1L else prefs.getLong("last_counter", -1L)
        val previousScreen = if (rebooted) screenOn else prefs.getBoolean("last_screen", screenOn)
        val previousLevel = prefs.getInt("last_level", level)

        // Update both independent session state machines.
        val dischargeSnapshot = sampleDischarging(
            batteryStatus = batteryStatus,
            level = level,
            previousLevel = previousLevel,
            chargeCounterUah = chargeCounterUah,
            previousCounter = previousCounter,
            currentUa = currentUa,
            previousScreen = previousScreen,
            wallNow = wallNow,
            elapsedNow = elapsedNow,
            previousElapsed = previousElapsed,
            uptimeNow = uptimeNow,
            previousUptime = previousUptime,
            rebooted = rebooted
        )

        sampleCharging(
            batteryStatus = batteryStatus,
            level = level,
            previousLevel = previousLevel,
            chargeCounterUah = chargeCounterUah,
            previousCounter = previousCounter,
            currentUa = currentUa,
            previousScreen = previousScreen,
            pluggedType = pluggedType,
            voltageMv = voltageMv,
            batteryTempC = batteryTempC,
            chargeWatts = chargeWatts,
            wallNow = wallNow,
            elapsedNow = elapsedNow,
            previousElapsed = previousElapsed,
            rebooted = rebooted
        )

        // Shared previous-sample baselines (stored once after both engines process the tick).
        prefs.edit()
            .putInt("last_level", level)
            .putLong("last_sample_at", wallNow)
            .putLong("last_elapsed_ms", elapsedNow)
            .putLong("last_uptime_ms", uptimeNow)
            .putString("last_boot_id", currentBootId ?: previousBootId)
            .putLong("last_counter", chargeCounterUah)
            .putBoolean("last_screen", screenOn)
            .apply()

        return dischargeSnapshot
    }

    private fun sampleDischarging(
        batteryStatus: String,
        level: Int,
        previousLevel: Int,
        chargeCounterUah: Long,
        previousCounter: Long,
        currentUa: Long,
        previousScreen: Boolean,
        wallNow: Long,
        elapsedNow: Long,
        previousElapsed: Long,
        uptimeNow: Long,
        previousUptime: Long,
        rebooted: Boolean
    ): Snapshot {
        var active = prefs.getBoolean("active", false)
        var startAt = prefs.getLong("start_at", 0L)
        var startLevel = prefs.getInt("start_level", -1)
        var consumedUah = prefs.getLong("consumed_uah", 0L)
        var consumedOnUah = prefs.getLong("dis_consumed_on_uah", 0L)
        var consumedOffUah = prefs.getLong("dis_consumed_off_uah", 0L)
        var lostOnPct = prefs.getInt("dis_lost_on_pct", 0)
        var lostOffPct = prefs.getInt("dis_lost_off_pct", 0)
        var screenOnMs = prefs.getLong("screen_ms", 0L)
        var screenOffMs = prefs.getLong("dis_screen_off_ms", 0L)
        var deepSleepMs = prefs.getLong("dis_deep_sleep_ms", 0L)
        var awakeMs = prefs.getLong("dis_awake_ms", 0L)
        var pendingStopElapsed = if (rebooted) -1L else prefs.getLong("pending_stop_elapsed_ms", -1L)

        // One-time migration for legacy active discharging sessions missing per-session screen-off keys.
        if (active && !prefs.contains("dis_screen_off_ms")) {
            screenOffMs = 0L
            deepSleepMs = 0L
            awakeMs = 0L
            consumedOnUah = consumedUah
            consumedOffUah = 0L
            lostOnPct = 0
            lostOffPct = 0
        }

        var startedNow = false
        var shouldFinish = false

        if (batteryStatus == "Discharging" && !active) {
            active = true
            startedNow = true
            startAt = wallNow
            startLevel = level
            consumedUah = 0L
            consumedOnUah = 0L
            consumedOffUah = 0L
            lostOnPct = 0
            lostOffPct = 0
            screenOnMs = 0L
            screenOffMs = 0L
            deepSleepMs = 0L
            awakeMs = 0L
            pendingStopElapsed = -1L
        }

        if (
            active &&
            !startedNow &&
            batteryStatus == "Discharging" &&
            pendingStopElapsed < 0L &&
            previousElapsed >= 0L
        ) {
            val dt = elapsedNow - previousElapsed
            if (dt > 0L) {
                val awakeDelta = if (previousUptime >= 0L) {
                    (uptimeNow - previousUptime).coerceIn(0L, dt)
                } else {
                    if (previousScreen) dt else 0L
                }
                val deepDelta = (dt - awakeDelta).coerceAtLeast(0L)

                if (previousScreen) {
                    screenOnMs += dt
                } else {
                    screenOffMs += dt
                    deepSleepMs += deepDelta
                    awakeMs += awakeDelta
                }

                // Exact level drop attributed to whichever screen state was active.
                if (previousLevel in 0..100 && level in 0..100 && level < previousLevel) {
                    val drop = previousLevel - level
                    if (previousScreen) lostOnPct += drop else lostOffPct += drop
                }

                // Discharge energy delta (counter preferred; current fallback only when counter unavailable).
                var deltaUah = 0L
                val counterAvailable = previousCounter > 0L && chargeCounterUah > 0L
                if (counterAvailable) {
                    val counterDelta = previousCounter - chargeCounterUah
                    if (BatteryCounterPolicy.isPlausibleDischargeDelta(counterDelta, dt)) {
                        deltaUah = counterDelta
                    }
                } else if (dt <= 30_000L && currentUa != Long.MIN_VALUE && currentUa != 0L) {
                    deltaUah = abs(currentUa) * dt / 3_600_000L
                }

                if (deltaUah > 0L) {
                    consumedUah += deltaUah
                    if (previousScreen) consumedOnUah += deltaUah else consumedOffUah += deltaUah
                }
            }
        }

        if (active) {
            when (batteryStatus) {
                "Charging", "Full" -> shouldFinish = true
                "Discharging" -> pendingStopElapsed = -1L
                else -> {
                    if (pendingStopElapsed < 0L) {
                        pendingStopElapsed = elapsedNow
                    } else if (elapsedNow - pendingStopElapsed >= STOP_CONFIRM_MS) {
                        shouldFinish = true
                    }
                }
            }
        }

        val durationMs = screenOnMs + screenOffMs
        val editor = prefs.edit()

        if (active && shouldFinish) {
            val levelDrop = if (startLevel in 0..100 && level in 0..100) {
                (startLevel - level).coerceAtLeast(0)
            } else {
                0
            }
            // Ignore micro/noise sessions (e.g., brief charger bounce with 0% drop).
            if (durationMs >= MIN_SESSION_DURATION_MS || levelDrop >= 1) {
                saveDischargingHistory(
                    start = startAt,
                    end = wallNow,
                    startLevel = startLevel,
                    endLevel = level,
                    consumedMah = consumedUah / 1000.0,
                    consumedOnMah = consumedOnUah / 1000.0,
                    consumedOffMah = consumedOffUah / 1000.0,
                    screenOnMs = screenOnMs,
                    screenOffMs = screenOffMs,
                    deepSleepMs = deepSleepMs,
                    awakeMs = awakeMs,
                    lostOnPct = lostOnPct,
                    lostOffPct = lostOffPct,
                    durationMs = durationMs
                )
                val summary = "${formatLevel(startLevel)} to ${formatLevel(level)} | ${formatMah(consumedUah / 1000.0)}"
                editor.putString("last_summary", summary)
            }
            active = false
            pendingStopElapsed = -1L
        }

        editor
            .putBoolean("active", active)
            .putLong("start_at", startAt)
            .putInt("start_level", startLevel)
            .putLong("consumed_uah", consumedUah)
            .putLong("dis_consumed_on_uah", consumedOnUah)
            .putLong("dis_consumed_off_uah", consumedOffUah)
            .putInt("dis_lost_on_pct", lostOnPct)
            .putInt("dis_lost_off_pct", lostOffPct)
            .putLong("screen_ms", screenOnMs)
            .putLong("dis_screen_off_ms", screenOffMs)
            .putLong("dis_deep_sleep_ms", deepSleepMs)
            .putLong("dis_awake_ms", awakeMs)
            .putLong("session_duration_ms", durationMs)
            .putLong("pending_stop_elapsed_ms", pendingStopElapsed)
            .apply()

        return Snapshot(
            status = if (active) {
                if (pendingStopElapsed >= 0L) "Waiting for status confirmation"
                else "Active · Discharging"
            } else {
                "Waiting for Discharging"
            },
            duration = if (active) formatDuration(durationMs) else "—",
            consumed = if (active) formatMah(consumedUah / 1000.0)
            else prefs.getString("last_summary", "No session yet") ?: "No session yet",
            screenOn = if (active) formatDuration(screenOnMs) else "—",
            startLevel = if (active && startLevel in 0..100) formatLevel(startLevel) else "—"
        )
    }

    private fun sampleCharging(
        batteryStatus: String,
        level: Int,
        previousLevel: Int,
        chargeCounterUah: Long,
        previousCounter: Long,
        currentUa: Long,
        previousScreen: Boolean,
        pluggedType: Int,
        voltageMv: Int,
        batteryTempC: Double?,
        chargeWatts: Double?,
        wallNow: Long,
        elapsedNow: Long,
        previousElapsed: Long,
        rebooted: Boolean
    ) {
        var active = prefs.getBoolean("chg_active", false)
        var startAt = prefs.getLong("chg_start_at", 0L)
        var startLevel = prefs.getInt("chg_start_level", -1)
        var chargedUah = prefs.getLong("chg_charged_uah", 0L)
        var chargedOnUah = prefs.getLong("chg_charged_on_uah", 0L)
        var chargedOffUah = prefs.getLong("chg_charged_off_uah", 0L)
        var gainedOnPct = prefs.getInt("chg_gained_on_pct", 0)
        var gainedOffPct = prefs.getInt("chg_gained_off_pct", 0)
        var screenOnMs = prefs.getLong("chg_screen_on_ms", 0L)
        var screenOffMs = prefs.getLong("chg_screen_off_ms", 0L)
        var peakTempTenths = prefs.getInt("chg_peak_temp_tenths", 0)
        var peakWattsMw = prefs.getLong("chg_peak_watts_mw", 0L)
        var chargerType = prefs.getString("chg_type", "") ?: ""
        var pendingStopElapsed = if (rebooted) -1L else prefs.getLong("chg_pending_stop_elapsed_ms", -1L)

        val isChargingNow = batteryStatus == "Charging"
        var startedNow = false
        var shouldFinish = false

        if (isChargingNow && !active) {
            active = true
            startedNow = true
            startAt = wallNow
            startLevel = level
            chargedUah = 0L
            chargedOnUah = 0L
            chargedOffUah = 0L
            gainedOnPct = 0
            gainedOffPct = 0
            screenOnMs = 0L
            screenOffMs = 0L
            peakTempTenths = batteryTempC?.takeIf { it in 1.0..80.0 }?.let { (it * 10.0).roundToInt() } ?: 0
            peakWattsMw = 0L
            chargerType = classifyChargerType(pluggedType, chargeWatts)
            pendingStopElapsed = -1L
        }

        if (active && isChargingNow) {
            pendingStopElapsed = -1L
            val tempTenths = batteryTempC?.takeIf { it in 1.0..80.0 }?.let { (it * 10.0).roundToInt() } ?: 0
            if (tempTenths > peakTempTenths) peakTempTenths = tempTenths

            val measuredWatts = chargeWatts ?: if (voltageMv > 0 && currentUa != Long.MIN_VALUE && currentUa != 0L) {
                (voltageMv / 1000.0) * (abs(currentUa) / 1_000_000.0)
            } else {
                0.0
            }
            val wattsMw = if (measuredWatts.isFinite() && measuredWatts > 0.0 && measuredWatts < 200.0) {
                (measuredWatts * 1000.0).roundToLong()
            } else {
                0L
            }
            if (wattsMw > peakWattsMw) peakWattsMw = wattsMw

            val updatedType = classifyChargerType(pluggedType, peakWattsMw / 1000.0)
            if (updatedType != "Unknown") chargerType = updatedType

            if (!startedNow && previousElapsed >= 0L) {
                val dt = elapsedNow - previousElapsed
                if (dt > 0L) {
                    if (previousScreen) screenOnMs += dt else screenOffMs += dt

                    if (previousLevel in 0..100 && level in 0..100 && level > previousLevel) {
                        val gain = level - previousLevel
                        if (previousScreen) gainedOnPct += gain else gainedOffPct += gain
                    }

                    var deltaUah = 0L
                    val counterAvailable = previousCounter > 0L && chargeCounterUah > 0L
                    if (counterAvailable) {
                        val counterDelta = chargeCounterUah - previousCounter
                        if (counterDelta in 0L..12_000_000L && counterDelta <= (dt / 1000L + 2L) * 20_000L) {
                            deltaUah = counterDelta
                        }
                    } else if (dt <= 30_000L && currentUa != Long.MIN_VALUE && currentUa != 0L) {
                        deltaUah = abs(currentUa) * dt / 3_600_000L
                    }

                    if (deltaUah > 0L) {
                        chargedUah += deltaUah
                        if (previousScreen) chargedOnUah += deltaUah else chargedOffUah += deltaUah
                    }
                }
            }
        } else if (active) {
            when (batteryStatus) {
                "Discharging", "Full" -> shouldFinish = true
                else -> {
                    if (pendingStopElapsed < 0L) {
                        pendingStopElapsed = elapsedNow
                    } else if (elapsedNow - pendingStopElapsed >= STOP_CONFIRM_MS) {
                        shouldFinish = true
                    }
                }
            }
        }

        val durationMs = screenOnMs + screenOffMs
        val editor = prefs.edit()

        if (active && shouldFinish) {
            val levelGain = if (startLevel in 0..100 && level in 0..100) {
                (level - startLevel).coerceAtLeast(0)
            } else {
                0
            }
            if (durationMs >= MIN_SESSION_DURATION_MS || levelGain >= 1) {
                saveChargingHistory(
                    start = startAt,
                    end = wallNow,
                    startLevel = startLevel,
                    endLevel = level,
                    chargedMah = chargedUah / 1000.0,
                    chargedOnMah = chargedOnUah / 1000.0,
                    chargedOffMah = chargedOffUah / 1000.0,
                    screenOnMs = screenOnMs,
                    screenOffMs = screenOffMs,
                    gainedOnPct = gainedOnPct,
                    gainedOffPct = gainedOffPct,
                    peakTempC = if (peakTempTenths > 0) peakTempTenths / 10.0 else null,
                    peakWatts = if (peakWattsMw > 0L) peakWattsMw / 1000.0 else null,
                    chargerType = chargerType.ifBlank { "Unknown" },
                    durationMs = durationMs
                )
            }
            active = false
            pendingStopElapsed = -1L
        }

        editor
            .putBoolean("chg_active", active)
            .putLong("chg_start_at", startAt)
            .putInt("chg_start_level", startLevel)
            .putLong("chg_charged_uah", chargedUah)
            .putLong("chg_charged_on_uah", chargedOnUah)
            .putLong("chg_charged_off_uah", chargedOffUah)
            .putInt("chg_gained_on_pct", gainedOnPct)
            .putInt("chg_gained_off_pct", gainedOffPct)
            .putLong("chg_screen_on_ms", screenOnMs)
            .putLong("chg_screen_off_ms", screenOffMs)
            .putInt("chg_peak_temp_tenths", peakTempTenths)
            .putLong("chg_peak_watts_mw", peakWattsMw)
            .putString("chg_type", chargerType)
            .putLong("chg_pending_stop_elapsed_ms", pendingStopElapsed)
            .apply()
    }

    @Synchronized
    fun currentSnapshot(): Snapshot {
        val active = prefs.getBoolean("active", false)
        if (!active) {
            return Snapshot(
                status = "Waiting for Discharging",
                duration = "—",
                consumed = prefs.getString("last_summary", "No session yet") ?: "No session yet",
                screenOn = "—",
                startLevel = "—"
            )
        }
        val startLevel = prefs.getInt("start_level", -1)
        val consumedUah = prefs.getLong("consumed_uah", 0L)
        val screenOnMs = prefs.getLong("screen_ms", 0L)
        val screenOffMs = prefs.getLong("dis_screen_off_ms", 0L)
        val pendingStop = prefs.getLong("pending_stop_elapsed_ms", -1L)
        val lastElapsed = prefs.getLong("last_elapsed_ms", -1L)
        val liveDelta = if (pendingStop < 0L && lastElapsed >= 0L) {
            (SystemClock.elapsedRealtime() - lastElapsed).coerceIn(0L, 30_000L)
        } else {
            0L
        }
        val liveScreenDelta = if (liveDelta > 0L && prefs.getBoolean("last_screen", false)) liveDelta else 0L
        return Snapshot(
            status = if (pendingStop >= 0L) "Waiting for status confirmation" else "Active · Discharging",
            duration = formatDuration(screenOnMs + screenOffMs + liveDelta),
            consumed = formatMah(consumedUah / 1000.0),
            screenOn = formatDuration(screenOnMs + liveScreenDelta),
            startLevel = if (startLevel in 0..100) formatLevel(startLevel) else "—"
        )
    }

    @Synchronized
    fun reset() {
        // Resets active session state while preserving both completed histories.
        val preservedKeys = setOf("history", "charging_history", "last_summary")
        val editor = prefs.edit()
        prefs.all.keys.filterNot { it in preservedKeys }.forEach(editor::remove)
        editor.apply()
    }

    @Synchronized
    fun resetDischargingHistory() {
        val dischargingActiveKeys = setOf(
            "history", "last_summary", "active", "start_at", "start_level",
            "consumed_uah", "dis_consumed_on_uah", "dis_consumed_off_uah",
            "dis_lost_on_pct", "dis_lost_off_pct", "screen_ms",
            "dis_screen_off_ms", "dis_deep_sleep_ms", "dis_awake_ms",
            "session_duration_ms", "pending_stop_elapsed_ms"
        )
        val editor = prefs.edit()
        dischargingActiveKeys.forEach(editor::remove)
        editor.apply()
    }

    @Synchronized
    fun resetChargingHistory() {
        val chargingKeys = setOf(
            "charging_history", "chg_active", "chg_start_at", "chg_start_level",
            "chg_charged_uah", "chg_charged_on_uah", "chg_charged_off_uah",
            "chg_gained_on_pct", "chg_gained_off_pct", "chg_screen_on_ms",
            "chg_screen_off_ms", "chg_peak_temp_tenths", "chg_peak_watts_mw",
            "chg_type", "chg_pending_stop_elapsed_ms"
        )
        val editor = prefs.edit()
        chargingKeys.forEach(editor::remove)
        editor.apply()
    }

    fun historyText(): String {
        val blocks = dischargingHistoryBlocks()
        return if (blocks.isEmpty()) "No discharging session history yet."
        else blocks.joinToString("\n\n")
    }

    fun dischargingHistoryBlocks(): List<String> {
        val blocks = mutableListOf<String>()

        if (prefs.getBoolean("active", false)) {
            val startAt = prefs.getLong("start_at", System.currentTimeMillis())
            val startLevel = prefs.getInt("start_level", -1)
            val currentLevel = prefs.getInt("last_level", startLevel)
            val consumedMah = prefs.getLong("consumed_uah", 0L) / 1000.0
            val consumedOnMah = prefs.getLong("dis_consumed_on_uah", 0L) / 1000.0
            val consumedOffMah = prefs.getLong("dis_consumed_off_uah", 0L) / 1000.0
            val lostOnPct = prefs.getInt("dis_lost_on_pct", 0)
            val lostOffPct = prefs.getInt("dis_lost_off_pct", 0)
            val baseScreenOn = prefs.getLong("screen_ms", 0L)
            val baseScreenOff = prefs.getLong("dis_screen_off_ms", 0L)
            val deepSleepMs = prefs.getLong("dis_deep_sleep_ms", 0L)
            val awakeMs = prefs.getLong("dis_awake_ms", 0L)
            val pendingStop = prefs.getLong("pending_stop_elapsed_ms", -1L)
            val lastElapsed = prefs.getLong("last_elapsed_ms", -1L)
            val liveDelta = if (pendingStop < 0L && lastElapsed >= 0L) {
                (SystemClock.elapsedRealtime() - lastElapsed).coerceIn(0L, 30_000L)
            } else 0L
            val lastScreen = prefs.getBoolean("last_screen", false)
            val screenOnMs = baseScreenOn + if (lastScreen) liveDelta else 0L
            val screenOffMs = baseScreenOff + if (!lastScreen) liveDelta else 0L
            val totalDurationMs = screenOnMs + screenOffMs
            val totalLostPct = (if (startLevel in 0..100 && currentLevel in 0..100) {
                (startLevel - currentLevel).coerceAtLeast(0)
            } else lostOnPct + lostOffPct)

            blocks += formatDischargingBlock(
                header = "● CURRENT SESSION\n${formatTimestamp(startAt)}",
                startLevel = startLevel,
                endLevel = currentLevel,
                durationMs = totalDurationMs,
                consumedMah = consumedMah,
                totalLostPct = totalLostPct,
                screenOnMs = screenOnMs,
                consumedOnMah = consumedOnMah,
                lostOnPct = lostOnPct,
                screenOffMs = screenOffMs,
                consumedOffMah = consumedOffMah,
                lostOffPct = lostOffPct,
                deepSleepMs = deepSleepMs,
                awakeMs = awakeMs
            )
        }

        val array = readArray("history")
        for (i in array.length() - 1 downTo 0) {
            val item = array.optJSONObject(i) ?: continue
            val start = item.optLong("start", 0L)
            val startLevel = item.optInt("startLevel", -1)
            val endLevel = item.optInt("endLevel", -1)
            val screenOnMs = item.optLong("screenMs", 0L)
            val screenOffMs = item.optLong("metricsScreenOffMs", 0L)
            val deepSleepMs = item.optLong("metricsDeepSleepMs", 0L)
            val awakeMs = item.optLong("metricsAwakeMs", 0L)
            val storedDuration = item.optLong("durationMs", screenOnMs + screenOffMs)
            val consistentDuration = if (item.optBoolean("v2Clock", false)) {
                screenOnMs + screenOffMs
            } else storedDuration
            val consumedMah = item.optDouble("consumedMah", -1.0)
            val consumedOnMah = item.optDouble("consumedOnMah", -1.0)
            val consumedOffMah = item.optDouble("consumedOffMah", -1.0)
            val lostOnPct = item.optInt("lostOnPct", -1)
            val lostOffPct = item.optInt("lostOffPct", -1)
            val totalLostPct = if (startLevel in 0..100 && endLevel in 0..100) {
                (startLevel - endLevel).coerceAtLeast(0)
            } else 0
            val prefix = if (i == array.length() - 1) "COMPLETED HISTORY\n• " else "• "

            blocks += formatDischargingBlock(
                header = "$prefix${formatTimestamp(start)}",
                startLevel = startLevel,
                endLevel = endLevel,
                durationMs = consistentDuration,
                consumedMah = consumedMah,
                totalLostPct = totalLostPct,
                screenOnMs = screenOnMs,
                consumedOnMah = consumedOnMah,
                lostOnPct = lostOnPct,
                screenOffMs = screenOffMs,
                consumedOffMah = consumedOffMah,
                lostOffPct = lostOffPct,
                deepSleepMs = deepSleepMs,
                awakeMs = awakeMs,
                fallbackActiveDrain = item.optString("activeDrain", "").takeIf { it.isNotBlank() },
                fallbackIdleDrain = item.optString("idleDrain", "").takeIf { it.isNotBlank() }
            )
        }

        return blocks
    }

    fun chargingHistoryBlocks(): List<String> {
        val blocks = mutableListOf<String>()

        if (prefs.getBoolean("chg_active", false)) {
            val startAt = prefs.getLong("chg_start_at", System.currentTimeMillis())
            val startLevel = prefs.getInt("chg_start_level", -1)
            val currentLevel = prefs.getInt("last_level", startLevel)
            val chargedMah = prefs.getLong("chg_charged_uah", 0L) / 1000.0
            val chargedOnMah = prefs.getLong("chg_charged_on_uah", 0L) / 1000.0
            val chargedOffMah = prefs.getLong("chg_charged_off_uah", 0L) / 1000.0
            val gainedOnPct = prefs.getInt("chg_gained_on_pct", 0)
            val gainedOffPct = prefs.getInt("chg_gained_off_pct", 0)
            val baseScreenOn = prefs.getLong("chg_screen_on_ms", 0L)
            val baseScreenOff = prefs.getLong("chg_screen_off_ms", 0L)
            val pendingStop = prefs.getLong("chg_pending_stop_elapsed_ms", -1L)
            val lastElapsed = prefs.getLong("last_elapsed_ms", -1L)
            val liveDelta = if (pendingStop < 0L && lastElapsed >= 0L) {
                (SystemClock.elapsedRealtime() - lastElapsed).coerceIn(0L, 30_000L)
            } else 0L
            val lastScreen = prefs.getBoolean("last_screen", false)
            val screenOnMs = baseScreenOn + if (lastScreen) liveDelta else 0L
            val screenOffMs = baseScreenOff + if (!lastScreen) liveDelta else 0L
            val peakTempTenths = prefs.getInt("chg_peak_temp_tenths", 0)
            val peakWattsMw = prefs.getLong("chg_peak_watts_mw", 0L)
            val chargerType = prefs.getString("chg_type", "Unknown") ?: "Unknown"

            blocks += formatChargingBlock(
                header = "● CURRENT SESSION\n${formatTimestamp(startAt)}",
                startLevel = startLevel,
                endLevel = currentLevel,
                durationMs = screenOnMs + screenOffMs,
                chargedMah = chargedMah,
                screenOnMs = screenOnMs,
                chargedOnMah = chargedOnMah,
                gainedOnPct = gainedOnPct,
                screenOffMs = screenOffMs,
                chargedOffMah = chargedOffMah,
                gainedOffPct = gainedOffPct,
                peakTempC = if (peakTempTenths > 0) peakTempTenths / 10.0 else null,
                peakWatts = if (peakWattsMw > 0L) peakWattsMw / 1000.0 else null,
                chargerType = chargerType.ifBlank { "Unknown" }
            )
        }

        val array = readArray("charging_history")
        for (i in array.length() - 1 downTo 0) {
            val item = array.optJSONObject(i) ?: continue
            val start = item.optLong("start", 0L)
            val prefix = if (i == array.length() - 1) "COMPLETED HISTORY\n• " else "• "
            val peakTemp = item.optDouble("peakTempC", -1.0).takeIf { it > 0.0 }
            val peakWatts = item.optDouble("peakWatts", -1.0).takeIf { it > 0.0 }
            blocks += formatChargingBlock(
                header = "$prefix${formatTimestamp(start)}",
                startLevel = item.optInt("startLevel", -1),
                endLevel = item.optInt("endLevel", -1),
                durationMs = item.optLong("durationMs", 0L),
                chargedMah = item.optDouble("chargedMah", -1.0),
                screenOnMs = item.optLong("screenOnMs", 0L),
                chargedOnMah = item.optDouble("chargedOnMah", 0.0),
                gainedOnPct = item.optInt("gainedOnPct", 0),
                screenOffMs = item.optLong("screenOffMs", 0L),
                chargedOffMah = item.optDouble("chargedOffMah", 0.0),
                gainedOffPct = item.optInt("gainedOffPct", 0),
                peakTempC = peakTemp,
                peakWatts = peakWatts,
                chargerType = item.optString("chargerType", "Unknown").ifBlank { "Unknown" }
            )
        }

        return blocks
    }

    private fun formatDischargingBlock(
        header: String,
        startLevel: Int,
        endLevel: Int,
        durationMs: Long,
        consumedMah: Double,
        totalLostPct: Int,
        screenOnMs: Long,
        consumedOnMah: Double,
        lostOnPct: Int,
        screenOffMs: Long,
        consumedOffMah: Double,
        lostOffPct: Int,
        deepSleepMs: Long,
        awakeMs: Long,
        fallbackActiveDrain: String? = null,
        fallbackIdleDrain: String? = null
    ): String {
        val activeDrain = if (lostOnPct >= 0) rateText(lostOnPct, screenOnMs)
        else fallbackActiveDrain ?: "0%/h"
        val idleDrain = if (lostOffPct >= 0) rateText(lostOffPct, screenOffMs)
        else fallbackIdleDrain ?: "0%/h"
        val overallRate = rateText(totalLostPct, durationMs)
        val overallMa = avgMaText(consumedMah, durationMs)
        val onMa = if (consumedOnMah >= 0.0) avgMaText(consumedOnMah, screenOnMs) else null
        val offMa = if (consumedOffMah >= 0.0) avgMaText(consumedOffMah, screenOffMs) else null

        val sb = StringBuilder()
        sb.append(header).append('\n')
        sb.append("Level: ").append(formatLevel(startLevel)).append(" to ").append(formatLevel(endLevel)).append('\n')
        sb.append("Duration: ").append(formatDuration(durationMs)).append('\n')
        sb.append("Used: ").append(formatMah(consumedMah))
        if (totalLostPct > 0) sb.append(" (-").append(totalLostPct).append("%)")
        sb.append('\n')
        sb.append("Drain rate: ").append(overallRate)
        if (overallMa != null) sb.append(" • ~").append(overallMa)
        sb.append('\n')
        sb.append("Screen-On: ").append(formatDuration(screenOnMs)).append('\n')
        sb.append("Active drain: ").append(activeDrain)
        if (onMa != null) sb.append(" • ~").append(onMa)
        sb.append('\n')
        sb.append("Screen-Off: ").append(formatDuration(screenOffMs)).append('\n')
        sb.append("Idle drain: ").append(idleDrain)
        if (offMa != null) sb.append(" • ~").append(offMa)
        sb.append('\n')
        sb.append("Deep sleep: ").append(formatDuration(deepSleepMs)).append('\n')
        sb.append("Awake: ").append(formatDuration(awakeMs))
        return sb.toString()
    }

    private fun formatChargingBlock(
        header: String,
        startLevel: Int,
        endLevel: Int,
        durationMs: Long,
        chargedMah: Double,
        screenOnMs: Long,
        chargedOnMah: Double,
        gainedOnPct: Int,
        screenOffMs: Long,
        chargedOffMah: Double,
        gainedOffPct: Int,
        peakTempC: Double?,
        peakWatts: Double?,
        chargerType: String
    ): String {
        val levelGain = if (startLevel in 0..100 && endLevel in 0..100) {
            (endLevel - startLevel).coerceAtLeast(0)
        } else 0
        val totalRate = rateText(levelGain, durationMs)
        val totalMa = avgMaText(chargedMah, durationMs)
        val onRate = rateText(gainedOnPct, screenOnMs)
        val onMa = avgMaText(chargedOnMah, screenOnMs)
        val offRate = rateText(gainedOffPct, screenOffMs)
        val offMa = avgMaText(chargedOffMah, screenOffMs)
        val estCapacity = if (levelGain >= MIN_CAPACITY_GAIN_PCT && chargedMah > 0.0) {
            formatMah(chargedMah / (levelGain / 100.0))
        } else "—"
        val peakTempText = if (peakTempC != null && peakTempC > 0.0) {
            "${peakTempC.roundToInt()}°C"
        } else "—"
        val peakPowerText = if (peakWatts != null && peakWatts > 0.0) {
            String.format(Locale.US, "%.1f W", peakWatts)
        } else "—"

        val sb = StringBuilder()
        sb.append(header).append('\n')
        sb.append("Level: ").append(formatLevel(startLevel)).append(" to ").append(formatLevel(endLevel)).append('\n')
        sb.append("Duration: ").append(formatDuration(durationMs)).append('\n')
        sb.append("Charged: ").append(formatMah(chargedMah))
        if (levelGain > 0) sb.append(" (+").append(levelGain).append("%)")
        sb.append('\n')
        sb.append("Charge rate: ").append(totalRate)
        if (totalMa != null) sb.append(" • ~").append(totalMa)
        sb.append('\n')
        sb.append("Screen-On: ").append(formatDuration(screenOnMs)).append('\n')
        sb.append("On rate: ").append(onRate)
        if (onMa != null) sb.append(" • ~").append(onMa)
        sb.append('\n')
        sb.append("Screen-Off: ").append(formatDuration(screenOffMs)).append('\n')
        sb.append("Off rate: ").append(offRate)
        if (offMa != null) sb.append(" • ~").append(offMa)
        sb.append('\n')
        sb.append("Est. capacity: ").append(estCapacity).append('\n')
        sb.append("Peak temp: ").append(peakTempText).append('\n')
        sb.append("Charger type: ").append(chargerType).append('\n')
        sb.append("Peak power: ").append(peakPowerText)
        return sb.toString()
    }

    private fun saveDischargingHistory(
        start: Long,
        end: Long,
        startLevel: Int,
        endLevel: Int,
        consumedMah: Double,
        consumedOnMah: Double,
        consumedOffMah: Double,
        screenOnMs: Long,
        screenOffMs: Long,
        deepSleepMs: Long,
        awakeMs: Long,
        lostOnPct: Int,
        lostOffPct: Int,
        durationMs: Long
    ) {
        val array = readArray("history")
        array.put(JSONObject().apply {
            put("v2Clock", true)
            put("start", start)
            put("end", end)
            put("startLevel", startLevel)
            put("endLevel", endLevel)
            put("consumedMah", consumedMah)
            put("consumedOnMah", consumedOnMah)
            put("consumedOffMah", consumedOffMah)
            put("screenMs", screenOnMs)
            put("metricsScreenOnMs", screenOnMs)
            put("metricsScreenOffMs", screenOffMs)
            put("metricsDeepSleepMs", deepSleepMs)
            put("metricsAwakeMs", awakeMs)
            put("lostOnPct", lostOnPct)
            put("lostOffPct", lostOffPct)
            put("activeDrain", rateText(lostOnPct, screenOnMs))
            put("idleDrain", rateText(lostOffPct, screenOffMs))
            put("durationMs", durationMs)
        })
        writeTrimmedArray("history", array)
    }

    private fun saveChargingHistory(
        start: Long,
        end: Long,
        startLevel: Int,
        endLevel: Int,
        chargedMah: Double,
        chargedOnMah: Double,
        chargedOffMah: Double,
        screenOnMs: Long,
        screenOffMs: Long,
        gainedOnPct: Int,
        gainedOffPct: Int,
        peakTempC: Double?,
        peakWatts: Double?,
        chargerType: String,
        durationMs: Long
    ) {
        val array = readArray("charging_history")
        array.put(JSONObject().apply {
            put("start", start)
            put("end", end)
            put("startLevel", startLevel)
            put("endLevel", endLevel)
            put("chargedMah", chargedMah)
            put("chargedOnMah", chargedOnMah)
            put("chargedOffMah", chargedOffMah)
            put("screenOnMs", screenOnMs)
            put("screenOffMs", screenOffMs)
            put("gainedOnPct", gainedOnPct)
            put("gainedOffPct", gainedOffPct)
            if (peakTempC != null) put("peakTempC", peakTempC)
            if (peakWatts != null) put("peakWatts", peakWatts)
            put("chargerType", chargerType)
            put("durationMs", durationMs)
        })
        writeTrimmedArray("charging_history", array)
    }

    private fun readArray(key: String): JSONArray = try {
        JSONArray(prefs.getString(key, "[]") ?: "[]")
    } catch (_: Exception) {
        JSONArray()
    }

    private fun writeTrimmedArray(key: String, array: JSONArray) {
        val trimmed = JSONArray()
        val first = (array.length() - MAX_HISTORY).coerceAtLeast(0)
        for (i in first until array.length()) {
            trimmed.put(array.get(i))
        }
        prefs.edit().putString(key, trimmed.toString()).apply()
    }

    private fun classifyChargerType(pluggedType: Int, watts: Double?): String = when (pluggedType) {
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_AC -> when {
            watts != null && watts >= 18.0 -> "AC Fast"
            watts != null && watts > 0.0 -> "AC"
            else -> "AC"
        }
        else -> "Unknown"
    }

    private fun avgMaText(mah: Double, durationMs: Long): String? {
        if (!mah.isFinite() || mah <= 0.0 || durationMs < 60_000L) return null
        val ma = mah / (durationMs / 3_600_000.0)
        return if (ma.isFinite() && ma > 0.0) String.format(Locale.US, "%.0f mA", ma) else null
    }

    private fun rateText(percentDelta: Int, durationMs: Long): String {
        if (percentDelta <= 0 || durationMs < 60_000L) return "0%/h"
        val rate = percentDelta / (durationMs / 3_600_000.0)
        return if (rate.isFinite() && rate > 0.0) String.format(Locale.US, "%.2f%%/h", rate) else "0%/h"
    }

    private fun formatTimestamp(ms: Long): String =
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(ms))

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
            hours > 0L -> "$hours h $minutes min"
            minutes > 0L -> "$minutes min $remaining sec"
            else -> "$remaining sec"
        }
    }

    private fun readBootId(): String? = try {
        File("/proc/sys/kernel/random/boot_id")
            .readText()
            .trim()
            .takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }
}
