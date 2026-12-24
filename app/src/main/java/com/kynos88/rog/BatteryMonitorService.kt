package com.kynos88.rog

import android.content.BroadcastReceiver
import java.io.File

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

class BatteryMonitorService : Service() {

    companion object {
        private const val CHANNEL_ID = "rog_manager_monitor"
        private const val NOTIFICATION_ID = 8701
        private const val INTERVAL_MS = 8_000L
        // Screen off: nobody can see the notification, so sample rarely (session accounting only)
        // and let the root telemetry daemon idle out instead of waking the CPU every few seconds.
        private const val INTERVAL_SCREEN_OFF_MS = 120_000L

        const val ACTION_STOP =
            "com.kynos88.rog.action.STOP_BATTERY_MONITOR"
    }

    private lateinit var batteryManager: BatteryManager
    private lateinit var sessionEngine: BatterySessionEngine
    private lateinit var monitorMetrics: BatteryMonitorMetrics
    private lateinit var monitorPreferences: BatteryMonitorPreferences
    // Sampling (termasuk pembacaan root) berjalan di worker thread, bukan main thread.
    private val samplerThread = HandlerThread("RogManagerSampler")
    @Volatile private var lastObservedBatteryLevel = -1
    @Volatile private var lastObservedPlugged: Boolean? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> {
                    val on = intent.action == Intent.ACTION_SCREEN_ON
                    screenInteractive = on
                    handler.post {
                        monitorMetrics.onScreenChanged(on)
                        if (on) {
                            reapplyLockedModeOnScreenOn()
                        } else {
                            // Release the telemetry lease when screen turns off.
                            TelemetryIpc.stopConsumer("battery")
                            telemetryDaemonReady = false
                        }
                        if (sampling) {
                            handler.removeCallbacks(sampler)
                            handler.post(sampler)
                        }
                    }
                }
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    val isPlugged = intent.action == Intent.ACTION_POWER_CONNECTED
                    handler.post {
                        if (sampling) {
                            val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                            val lvl = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                            val statusStr = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1) {
                                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                                BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                                else -> "Unknown"
                            }
                            handleAutomaticOptions(lvl, statusStr, screenInteractive, isPlugged)
                            if (screenInteractive) {
                                handler.removeCallbacks(sampler)
                                handler.post(sampler)
                            }
                        }
                    }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    if (lvl != lastObservedBatteryLevel || plugged != lastObservedPlugged) {
                        lastObservedBatteryLevel = lvl
                        lastObservedPlugged = plugged
                        val statusStr = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                            BatteryManager.BATTERY_STATUS_FULL -> "Full"
                            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                            else -> "Unknown"
                        }
                        handler.post {
                            if (sampling) {
                                handleAutomaticOptions(lvl, statusStr, screenInteractive, plugged)
                            }
                        }
                    }
                }
            }
        }
    }
    @Volatile private var screenInteractive = true
    private lateinit var handler: Handler
    private var sampling = false
    @Volatile private var telemetryDaemonReady = false
    @Volatile private var lastScreenOnReapplyMs = 0L

    private fun reapplyLockedModeOnScreenOn() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastScreenOnReapplyMs < 8_000L) return
        lastScreenOnReapplyMs = now
        Thread({
            try {
                val cmd = "[ -d /data/adb/rog_manager/rog/.applying ] && exit 0; " +
                    "[ -f /data/adb/rog_manager/rog/preset.sh ] || exit 0; " +
                    "m=\$(cat /data/adb/rog_manager/rog/config/current_mode 2>/dev/null); " +
                    "case \"\$m\" in battery|gaming) sh /data/adb/rog_manager/rog/preset.sh apply \"\$m\" >/dev/null 2>&1 ;; esac"
                val proc = ProcessBuilder("su", "-c", cmd).start()
                proc.waitFor(12, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: Throwable) { }
        }, "RogScreenOnReapply").apply { isDaemon = true }.start()
    }

    private val sampler = object : Runnable {
        override fun run() {
            if (!sampling) return
            sampleBattery()
            handler.postDelayed(this, if (screenInteractive) INTERVAL_MS else INTERVAL_SCREEN_OFF_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        batteryManager =
            getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        sessionEngine = BatterySessionEngine.getInstance(this)
        monitorMetrics = BatteryMonitorMetrics(this)
        monitorPreferences = BatteryMonitorPreferences(this)
        createNotificationChannel()
        samplerThread.start()
        handler = Handler(samplerThread.looper)
        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
        )
        handler.post {
            val interactive = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            screenInteractive = interactive
            // Avoid forcing the heavy FULL FpsDaemon alive just for the battery notification.
            // Battery Monitor reads lightweight sysfs/BatteryManager data directly when screen is on.
            monitorMetrics.onScreenChanged(interactive)
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        if (intent?.action == ACTION_STOP) {
            sampling = false
            handler.removeCallbacksAndMessages(null)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!monitorPreferences.serviceEnabled) {
            sampling = false
            handler.removeCallbacksAndMessages(null)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        startAsForeground()

        if (!sampling) {
            sampling = true
            handler.post { sampleBattery() }
            handler.postDelayed(sampler, INTERVAL_MS)
        }

        return START_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification(
            "Preparing monitoring…",
            "CPU: waiting for sensor",
            "Preparing monitoring…"
        )

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "ROG Battery Monitoring",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = UiLocalization.toEnglish(
                this@BatteryMonitorService,
                "Background battery session monitoring"
            )
            setShowBadge(false)
        }

        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(
        compactTitle: String,
        compactText: String,
        expandedText: String
    ): Notification {
        // Re-create the same channel so its English name/description remain consistent.
        createNotificationChannel()
        val shownTitle = UiLocalization.toEnglish(this, compactTitle)
        val shownCompact = UiLocalization.toEnglish(this, compactText)
        val shownExpanded = UiLocalization.toEnglish(this, expandedText)
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sections = shownExpanded.split("\n\n")
        val chargingLine = sections.getOrNull(0).orEmpty()
        val drainLine = sections.getOrNull(1).orEmpty()
        val screenLine = sections.getOrNull(2).orEmpty()
        val sleepLine = sections.getOrNull(3).orEmpty()
        val temperatureLine = sections.getOrNull(4).orEmpty()

        val timeText = java.text.SimpleDateFormat(
            "HH:mm",
            java.util.Locale.getDefault()
        ).format(java.util.Date())

        val activeDrainText = drainLine
            .substringBefore(" · Idle drain:")
            .trim()

        // RemoteViews do not inherit Notification.Builder text; always pass translated
        // strings here as well or the collapsed notification leaks the source language.
        val collapsedSummary = listOf(
            shownTitle,
            shownCompact.substringBeforeLast(" · ")
        ).filter { it.isNotBlank() }.joinToString(" · ")

        val collapsed = android.widget.RemoteViews(
            packageName,
            R.layout.notification_battery_collapsed
        ).apply {
            setTextViewText(R.id.notification_battery_line, collapsedSummary)
            setViewVisibility(R.id.notification_charging_line, android.view.View.GONE)
            setTextViewText(R.id.notification_temperature_line, temperatureLine)
        }

        val expanded = android.widget.RemoteViews(
            packageName,
            R.layout.notification_battery_expanded
        ).apply {
            setViewVisibility(R.id.notification_time, android.view.View.GONE)
            setTextViewText(R.id.notification_battery_line, shownTitle)
            setTextViewText(R.id.notification_charging_line, chargingLine)
            setViewVisibility(R.id.notification_estimate_line, android.view.View.GONE)
            setTextViewText(R.id.notification_drain_line, drainLine)
            setTextViewText(R.id.notification_screen_line, screenLine)
            setTextViewText(R.id.notification_sleep_line, sleepLine)
            setTextViewText(R.id.notification_temperature_line, temperatureLine)
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.rog_notification)
            .setContentTitle(shownTitle)
            .setContentText(shownCompact)
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(
        compactTitle: String,
        compactText: String,
        expandedText: String
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(compactTitle, compactText, expandedText)
        )
    }

    // Cadangan kapasitas tanpa root: sysfs charge_full biasanya bisa dibaca app.
    private fun readCapacityUah(): Long {
        val paths = listOf(
            "/sys/class/power_supply/battery/charge_full",
            "/sys/class/power_supply/battery/charge_full_design",
            "/sys/class/power_supply/bms/charge_full",
            "/sys/class/power_supply/bms/charge_full_design"
        )
        for (path in paths) {
            val value = try {
                java.io.File(path).readText().trim().toLongOrNull()
            } catch (_: Exception) {
                null
            }
            if (value != null && value > 0L) return value
        }
        return 0L
    }

    private fun readCpuTemperature(): Float? {
        val thermalDir = File("/sys/class/thermal")
        val zones = thermalDir.listFiles() ?: return null

        var coreMax = 0f
        var subsystemMax = 0f
        zones.forEach { zone ->
            try {
                val mode = runCatching { File(zone, "mode").readText().trim() }.getOrNull().orEmpty()
                if (mode.isNotEmpty() && mode != "enabled") return@forEach
                val type = File(zone, "type").readText().trim()
                val raw = File(zone, "temp").readText().trim().toFloatOrNull() ?: return@forEach
                if (raw <= 0f || raw >= 150000f) return@forEach
                val celsius = raw / 1000f
                if (celsius !in 0.1f..149.9f) return@forEach
                when {
                    type.matches(Regex("cpu-1-[0-7]-usr")) || type.matches(Regex("cpu-[0-9]+-[0-9]+-usr")) -> coreMax = maxOf(coreMax, celsius)
                    type.matches(Regex("cpuss-[0-9]+-usr")) -> subsystemMax = maxOf(subsystemMax, celsius)
                }
            } catch (_: Exception) { }
        }
        return (if (coreMax > 0f) coreMax else subsystemMax).takeIf { it > 0f }
    }

    private fun readGpuTemperature(): Float? {
        val thermalDir = File("/sys/class/thermal")
        val zones = thermalDir.listFiles() ?: return null

        val readings = zones.mapNotNull { zone ->
            try {
                val mode = runCatching { File(zone, "mode").readText().trim() }.getOrNull().orEmpty()
                if (mode.isNotEmpty() && mode != "enabled") return@mapNotNull null
                val type = File(zone, "type").readText().trim()
                if (!(type.matches(Regex("gpuss-([0-9]+-(usr|lowf)|max-step)")) || type.startsWith("gpu_tmu"))) {
                    return@mapNotNull null
                }

                val raw = File(zone, "temp").readText().trim().toFloatOrNull()
                    ?: return@mapNotNull null

                val celsius = raw / 1000f
                celsius.takeIf { raw > 0f && raw < 150000f && it in 0.1f..149.9f }
            } catch (_: Exception) {
                null
            }
        }

        return readings.maxOrNull()
    }


    private fun formatTemperature(celsius: Double): String {
        return if (monitorPreferences.temperatureUnit == "F") {
            String.format(java.util.Locale.US, "%.1f°F", celsius * 9.0 / 5.0 + 32.0)
        } else {
            String.format(java.util.Locale.US, "%.1f°C", celsius)
        }
    }

    private fun handleAutomaticOptions(
        level: Int,
        status: String,
        screenOn: Boolean,
        plugged: Boolean
    ) {
        val prefs = getSharedPreferences(
            "battery_monitor_options_v1",
            Context.MODE_PRIVATE
        )

        var resetNow = false

        // Reset satu kali ketika mencapai ambang; aktif kembali setelah turun atau saat kabel baru dicolok.
        val knownPlugState = prefs.contains("last_plugged_state")
        val wasPlugged = prefs.getBoolean("last_plugged_state", false)
        val justPluggedIn = knownPlugState && plugged && !wasPlugged

        if (level in 0..100) {
            val threshold = prefs.getInt("reset_threshold", 100).coerceIn(50, 100)
            val latched = if (justPluggedIn) false else prefs.getBoolean("threshold_latched", false)

            if (level < threshold) {
                prefs.edit().putBoolean("threshold_latched", false).apply()
            } else if (
                prefs.getBoolean("reset_at_threshold", true) &&
                (plugged || status == "Charging" || status == "Full") &&
                !latched
            ) {
                resetNow = true
                prefs.edit().putBoolean("threshold_latched", true).apply()
            }
        }

        // Reset pada transisi unplugged -> plugged.
        if (prefs.getBoolean("reset_on_plug_in", false) && justPluggedIn) {
            resetNow = true
        }

        prefs.edit().putBoolean("last_plugged_state", plugged).apply()

        if (resetNow) {
            sessionEngine.reset()
            monitorMetrics.reset()
        }

        // Idle drain: baseline dimulai saat layar mati dan status Discharging.
        val idleEnabled = prefs.getBoolean("idle_drain_warning", false)
        if (!idleEnabled || screenOn || status != "Discharging" || level !in 0..100) {
            prefs.edit()
                .remove("idle_baseline_level")
                .remove("idle_baseline_elapsed")
                .putBoolean("idle_warning_sent", false)
                .apply()
            return
        }

        val now = android.os.SystemClock.elapsedRealtime()
        val baselineLevel = prefs.getInt("idle_baseline_level", -1)
        val baselineTime = prefs.getLong("idle_baseline_elapsed", -1L)

        if (baselineLevel !in 0..100 || baselineTime < 0L || now < baselineTime) {
            prefs.edit()
                .putInt("idle_baseline_level", level)
                .putLong("idle_baseline_elapsed", now)
                .putBoolean("idle_warning_sent", false)
                .apply()
            return
        }

        val elapsed = now - baselineTime
        val drop = baselineLevel - level
        val limit = prefs.getInt("idle_drain_threshold", 5).coerceIn(1, 30)
        val alreadySent = prefs.getBoolean("idle_warning_sent", false)

        if (elapsed >= 600_000L && drop >= limit && !alreadySent) {
            prefs.edit().putBoolean("idle_warning_sent", true).apply()
            notifyIdleDrainWarning(drop, elapsed)
        }
    }

    private fun notifyIdleDrainWarning(dropPercent: Int, elapsedMs: Long) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val durationMinutes = elapsedMs / 60_000L
            val rawText = "Battery dropped $dropPercent% while the screen was off ($durationMinutes minutes)."
            val text = UiLocalization.toEnglish(this, rawText)

            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                Notification.Builder(this)
            }

            val notification = builder
                .setSmallIcon(R.drawable.rog_notification)
                .setContentTitle("འօց_Ҡ")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build()

            manager.notify(8702, notification)
        } catch (e: Exception) {
            android.util.Log.w("RogManager", "Idle warning could not be displayed", e)
        }
    }

    // Membaca status HOLD terverifikasi dari backend pada worker thread.
    // Last successful Charge Limit read. A slow or failed root read is "unknown", never "not active":
    // treating it as inactive made the charging bolt reappear while HOLD was really in force.
    private var lastLimitActive = false
    private var lastLimitReadMs = 0L

    private fun readChargeLimitActive(): Boolean? {
        val outputFile = File(cacheDir, "fc-applied-notification.txt")
        return try {
            val process = ProcessBuilder(
                "su", "-c",
                "sh /data/adb/rog_manager/fc/backend.sh applied"
            ).redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()

            if (!process.waitFor(4000, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return null
            }
            if (process.exitValue() != 0) return null

            val line = outputFile.takeIf { it.isFile }
                ?.readText()
                ?.lineSequence()
                ?.firstOrNull { it.contains("climit_state=") }
                ?: return null

            val fields = line.split('|').mapNotNull { token ->
                val separator = token.indexOf('=')
                if (separator > 0) {
                    token.substring(0, separator) to token.substring(separator + 1)
                } else null
            }.toMap()

            fields["climit_state"] == "ACTIVE" && fields["hold"] == "1"
        } catch (_: Exception) {
            null
        }
    }

    private fun sampleBattery() {
        try {
            val interactiveNow = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            val batteryIntent = registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )

            val androidStatus = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val status = when (
                batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            ) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                else -> "Unknown"
            }

            // Skip root-capable BatterySensorReader when screen is off to save idle battery.
            val sensors = if (interactiveNow) BatterySensorReader.read(this@BatteryMonitorService) else null
            val rawLevel = batteryManager.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            )
            val level = (sensors?.level ?: rawLevel).takeIf { it in 0..100 } ?: -1

            val rawCounter = batteryManager.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER
            )
            val counterUah = sensors?.chargeCounterUah ?: if (
                rawCounter != Int.MIN_VALUE && rawCounter > 0
            ) rawCounter.toLong() else -1L

            val rawCurrent = batteryManager.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CURRENT_NOW
            )
            val measuredCurrentUa = sensors?.currentNowUa
            val currentUa = measuredCurrentUa ?: if (rawCurrent == Int.MIN_VALUE) {
                Long.MIN_VALUE
            } else {
                when (status) {
                    "Charging" -> kotlin.math.abs(rawCurrent.toLong())
                    "Discharging" -> -kotlin.math.abs(rawCurrent.toLong())
                    "Full", "Not charging" -> 0L
                    else -> rawCurrent.toLong()
                }
            }

            val screenOn = (
                getSystemService(Context.POWER_SERVICE) as PowerManager
            ).isInteractive

            val plugged = (batteryIntent?.getIntExtra(
                BatteryManager.EXTRA_PLUGGED, 0
            ) ?: 0) != 0

            handleAutomaticOptions(
                level = level,
                status = status,
                screenOn = screenOn,
                plugged = plugged
            )

            val metrics = monitorMetrics.sample(screenOn = screenOn)

            val batteryTempTenths = sensors?.batteryTempC?.let { (it * 10.0).toInt() } ?: (batteryIntent?.getIntExtra(
                BatteryManager.EXTRA_TEMPERATURE,
                0
            ) ?: 0)

            sessionEngine.sample(
                batteryStatus = status,
                level = level,
                chargeCounterUah = counterUah,
                currentUa = currentUa,
                screenOn = screenOn,
                metrics = metrics
            )

            // Screen off: accounting above is done. Skip thermal reads, root calls and the
            // notification rebuild; the next screen-on event samples and redraws immediately.
            if (!screenOn) return

            val thermalSnapshot = ThermalSnapshotReader.read()
            val cpuTemp = thermalSnapshot.cpu?.nowC ?: sensors?.cpuTempC ?: readCpuTemperature()
            val gpuTemp = thermalSnapshot.gpu?.nowC ?: sensors?.gpuTempC ?: readGpuTemperature()

            val snapshot = sessionEngine.currentSnapshot()

            val levelText = if (monitorPreferences.showNotificationPercentage && level in 0..100) "$level%" else ""
            val batteryTempText = if (batteryTempTenths in 1..600) {
                formatTemperature(batteryTempTenths / 10.0)
            } else {
                "—"
            }

            // Priority: sysfs current_now, Android BatteryManager, then sysfs current_avg.
            // Keep a valid zero as 0 mA; only sentinel/unavailable values fall through.
            val notificationCurrentUa: Long? = measuredCurrentUa
                ?: rawCurrent.takeIf { it != Int.MIN_VALUE }?.toLong()
                ?: sensors?.currentAvgUa
            val currentText = notificationCurrentUa?.let {
                String.format(java.util.Locale.US, "%.0f mA", kotlin.math.abs(it.toDouble()) / 1000.0)
            } ?: "—"

            val voltageMv = sensors?.voltageNowUv?.div(1000L)?.toInt() ?: 0
            val powerText = if (
                notificationCurrentUa != null && voltageMv in 2500..5000
            ) {
                val watts = kotlin.math.abs(notificationCurrentUa.toDouble()) * voltageMv / 1_000_000_000.0
                String.format(java.util.Locale.US, "%.1f W", watts)
            } else {
                "—"
            }

            val cpuText = cpuTemp?.let { formatTemperature(it.toDouble()) } ?: "—"

            val gpuText = gpuTemp?.let { formatTemperature(it.toDouble()) } ?: "—"

            val screenStats =
                "Screen on: ${metrics.screenOn} (${metrics.screenOnPercent})\n" +
                "Screen off: ${metrics.screenOff} (${metrics.screenOffPercent})"

            val sleepStats =
                "Deep sleep: ${metrics.deepSleep} (${metrics.deepSleepPercent})\n" +
                "Awake: ${metrics.awake} (${metrics.awakePercent})"

            val compactTitle = listOf(
                levelText,
                batteryTempText
            ).filter { it.isNotBlank() }.joinToString(" · ")


            // Charging text follows Android's battery status; no inferred slow/rapid labels.
            val chargeLabel = ChargeSpeedClassifier.fromAndroidStatus(androidStatus)

            val limitCandidate = plugged && (status == "Charging" || status == "Not charging")
            val limitRead = if (limitCandidate) readChargeLimitActive() else false
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (limitRead != null) { lastLimitActive = limitRead; lastLimitReadMs = nowMs }
            // Unknown read: keep the last verified state for up to 60 s instead of flipping to "charging".
            val chargeLimitActive = limitCandidate &&
                (limitRead ?: (lastLimitActive && nowMs - lastLimitReadMs < 60_000L))
            getSharedPreferences("rog_charge_state", Context.MODE_PRIVATE)
                .edit().putBoolean("active", chargeLimitActive).apply()

            val notificationStatus = if (chargeLimitActive) {
                "Not charging · Charge limit active"
            } else when (chargeLabel) {
                ChargeSpeedClassifier.Label.CHARGING -> "${chargeLabel.text} ⚡️"
                ChargeSpeedClassifier.Label.DISCHARGING -> "↓ Discharging"
                else -> chargeLabel.text
            }

            val compactText = listOfNotNull(
                notificationStatus,
                currentText,
                if (monitorPreferences.showChargingElectrical) powerText else null
            ).filter { it.isNotBlank() }.joinToString(" · ")

            val expandedElectricalText = if (
                monitorPreferences.showChargingElectrical
            ) {
                "$currentText · $powerText"
            } else {
                currentText
            }

            val expandedText = buildString {
                append(notificationStatus)
                append(" · ")
                append(expandedElectricalText)
                append("\n\n")
                append(if (chargeLabel == ChargeSpeedClassifier.Label.CHARGING) "Last discharge session · " else "")
                append("Active: ${metrics.activeDrain.replace("/h", "/\u2060h")} · Idle: ${metrics.idleDrain.replace("/h", "/\u2060h")}")
                append("\n\n")
                append(screenStats)
                append("\n\n")
                append(sleepStats)
                append("\n\n")
                append("CPU: $cpuText · GPU: $gpuText")
                append("\n")
                append("CPU ${TemperatureStatsStore.formatSnapshot(this@BatteryMonitorService, thermalSnapshot.cpu)}")
                append("\n")
                append("GPU ${TemperatureStatsStore.formatSnapshot(this@BatteryMonitorService, thermalSnapshot.gpu)}")
                append("\n\n")
                if (status == "Discharging") {
                    append("Session: ${snapshot.duration}")
                    append(" · Consumption: ${snapshot.consumed}")
                } else if (snapshot.consumed != "No session yet") {
                    append("Last discharge session: ${snapshot.consumed}")
                } else {
                    append("Discharge session: none yet")
                }
            }

            updateNotification(compactTitle, compactText, expandedText)

        } catch (e: Exception) {
            android.util.Log.e(
                "RogManager",
                "Battery sampling failed",
                e
            )
        }
    }

    override fun onDestroy() {
        sampling = false
        handler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
        }
        TelemetryIpc.stopConsumer("battery")
        samplerThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
