package com.kynos88.rog

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Independent draggable performance overlay. FPS recording remains owned by FpsRecorderService. */
class PerfMonService : Service() {
    companion object {
        const val ACTION_START = "com.kynos88.rog.PERFMON_START"
        const val ACTION_STOP = "com.kynos88.rog.PERFMON_STOP"
        const val ACTION_RETURN_DETAIL = "com.kynos88.rog.PERFMON_RETURN_DETAIL"
        const val PREFS = "rog_perfmon"
        const val MODE_MANUAL = "manual"
        const val MODE_AUTOMATIC = "automatic"
        @Volatile var isActive = false
    }

    private data class HudSnapshot(
        val fpsText: String,
        val fpsValue: Float?,
        val fpsPackage: String,
        val batteryTempC: Int?,
        val cpuTempC: Int?,
        val gpuTempC: Int?,
        val ramPercent: Int?,
        val ramUsedGb: Float?,
        val gpuMhz: Int?,
        val batteryPowerW: Double?,
        val coreItems: List<Triple<String, Int?, Int>>, // label, currentMhz, maxMhz
        val miniLine: String,
        val recording: Boolean
    )

    /** Lightweight rounded card with a cyan-to-purple gradient stroke matching the Game HUD style. */
    private class GradientBorderDrawable(
        private val fillColor: Int,
        private val radiusPx: Float,
        private val strokePx: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
        }
        private val rect = RectF()

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            val half = strokePx / 2f
            rect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half)
            strokePaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFF2FE6D8.toInt(), 0xFF7B61FF.toInt(), 0xFFB85CFF.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { fillPaint.colorFilter = colorFilter; strokePaint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Circular arc gauge for CPU core frequency. */
    private class CoreRingView(context: Context) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x3328E0D4
            strokeCap = Paint.Cap.ROUND
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF2CE6DA.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB6C7D6.toInt()
            textAlign = Paint.Align.CENTER
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val rect = RectF()
        private var label = "LITTLE"
        private var valueText = "—"
        private var subText: String? = null
        private var progress = 0f

        fun update(coreLabel: String, mhz: Int?, maxMhz: Int, showLoad: Boolean = false, showFreq: Boolean = true, loadPct: Int? = null) {
            label = coreLabel
            val denom = maxMhz.coerceAtLeast(300)
            val freqPct = if (mhz != null && mhz > 0) ((mhz.toFloat() / denom.toFloat()) * 100f).toInt().coerceIn(0, 100) else null
            val displayLoad = loadPct ?: freqPct
            val freqStr = mhz?.let { if (it >= 1000) String.format(Locale.US, "%.2fG", it / 1000f) else "${it}M" }
            valueText = when {
                showLoad && !showFreq -> displayLoad?.let { "$it%" } ?: "N/A"
                showLoad && showFreq -> displayLoad?.let { "$it%" } ?: (freqStr ?: "N/A")
                else -> freqStr ?: "N/A"
            }
            subText = if (showLoad && showFreq && displayLoad != null) freqStr else null
            progress = when {
                showLoad && displayLoad != null -> (displayLoad / 100f).coerceIn(0.04f, 1f)
                mhz != null && mhz > 0 -> (mhz.toFloat() / denom.toFloat()).coerceIn(0.06f, 1f)
                else -> 0f
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            val stroke = 4.5f * d
            trackPaint.strokeWidth = stroke
            arcPaint.strokeWidth = stroke
            labelPaint.textSize = 9.5f * d
            valuePaint.textSize = 10.5f * d

            val size = minOf(width, height).toFloat()
            val pad = stroke / 2f + 2f * d
            val left = (width - size) / 2f + pad
            val top = (height - size) / 2f + pad
            rect.set(left, top, left + size - pad * 2f, top + size - pad * 2f)

            canvas.drawArc(rect, -90f, 360f, false, trackPaint)
            if (progress > 0f) {
                canvas.drawArc(rect, -90f, 360f * progress, false, arcPaint)
            }
            val cx = width / 2f
            val cy = height / 2f
            val sub = subText
            if (sub != null) {
                labelPaint.textSize = 8.0f * d
                valuePaint.textSize = 10.5f * d
                canvas.drawText(label, cx, cy - 8f * d, labelPaint)
                canvas.drawText(valueText, cx, cy + 5f * d, valuePaint)
                labelPaint.textSize = 7.5f * d
                canvas.drawText(sub, cx, cy + 16f * d, labelPaint)
            } else {
                canvas.drawText(label, cx, cy - 2f * d, labelPaint)
                canvas.drawText(valueText, cx, cy + 11f * d, valuePaint)
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val dashWorker = Executors.newSingleThreadScheduledExecutor()
    private var task: ScheduledFuture<*>? = null
    private var dashTask: ScheduledFuture<*>? = null
    @Volatile private var hudWanted = false
    @Volatile private var screenOn = true
    @Volatile private var stoppingByUser = false
    @Volatile private var hideForRecording = false
    @Volatile private var recorderWasVisible = false
    @Volatile private var fpsLeaseActive = false
    @Volatile private var lastFpsEnsureMs = 0L
    @Volatile private var dashCache: DeviceDashboardSnapshot? = null
    @Volatile private var dashCacheAt = 0L
    @Volatile private var lastValidFps: Float? = null
    @Volatile private var lastValidFpsAt = 0L
    @Volatile private var fgPkgCache: String? = null
    @Volatile private var fgPkgCacheAt = 0L

    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var detailContainer: LinearLayout? = null
    private var miniTextView: TextView? = null
    private var fpsHeadline: TextView? = null
    private var fpsStatusPill: TextView? = null
    private var recButton: TextView? = null
    private var battTempValue: TextView? = null
    private var cpuTempValue: TextView? = null
    private var gpuTempValue: TextView? = null
    private var ramValue: TextView? = null
    private var gpuClockValue: TextView? = null
    private var batteryPowerValue: TextView? = null
    private var battTempCardRef: View? = null
    private var cpuTempCardRef: View? = null
    private var gpuTempCardRef: View? = null
    private var ramCardRef: View? = null
    private var gpuClockCardRef: View? = null
    private var battPowerCardRef: View? = null
    private var coresCardRef: View? = null
    private var coreRings: List<CoreRingView> = emptyList()
    private var layoutToggleBtn: TextView? = null
    private var hideButton: TextView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var lastSnapshot: HudSnapshot? = null

    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private fun isManualMode(): Boolean = prefs.getString("display_mode", MODE_AUTOMATIC) == MODE_MANUAL
    private fun shouldDisplayWindow(gameForeground: Boolean): Boolean = isManualMode() || gameForeground
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun isMiniLayout(): Boolean = prefs.getString("hud_layout", "detail") == "mini"

    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> pauseForScreenOff()
                Intent.ACTION_SCREEN_ON -> resumeForScreenOn()
            }
        }
    }

    private fun buildPerfMonNotification(): Notification {
        val channel = "rog_perfmon_silent"
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "PerfMon", NotificationManager.IMPORTANCE_MIN)
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel) else Notification.Builder(this)
        return builder.setContentTitle("ROG Manager PerfMon")
            .setContentText("Performance monitoring active")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .build()
    }

    private fun dismissPerfMonNotification() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(8704) } catch (_: Exception) { }
    }

    private fun pauseForScreenOff() {
        screenOn = false
        hudWanted = false
        task?.cancel(false); task = null
        dashTask?.cancel(false); dashTask = null
        TelemetryIpc.stopConsumer("perfmon")
        main.post {
            hideHudWindow()
            dismissPerfMonNotification()
        }
    }

    private fun resumeForScreenOn() {
        if (!prefs.getBoolean("enabled", false)) return
        screenOn = true
        hudWanted = isManualMode()
        if (hudWanted && Settings.canDrawOverlays(this)) main.post {
            try { startForeground(8704, buildPerfMonNotification()) } catch (_: Exception) { }
            showWindow()
        } else {
            main.post { dismissPerfMonNotification() }
        }
        if (task == null) scheduleSampler()
        if (dashTask == null) scheduleDashboardRefresh()
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(8704, buildPerfMonNotification())
        TelemetryIpc.start(this)
        registerReceiver(screenReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        screenOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        if (screenOn && prefs.getBoolean("enabled", false)) {
            hudWanted = isManualMode()
            if (hudWanted && Settings.canDrawOverlays(this)) main.post { showWindow() }
            else main.post { dismissPerfMonNotification() }
            scheduleDashboardRefresh()
            scheduleSampler()
        } else {
            main.post { dismissPerfMonNotification() }
        }
    }

    private fun scheduleDashboardRefresh() {
        dashTask?.cancel(false)
        dashTask = dashWorker.scheduleWithFixedDelay({
            if (!hudWanted) return@scheduleWithFixedDelay
            try {
                dashCache = DeviceDashboardReader.read(applicationContext)
                dashCacheAt = System.currentTimeMillis()
            } catch (_: Exception) { }
        }, 0, 2000L, TimeUnit.MILLISECONDS)
    }

    private fun currentForegroundPackage(): String? {
        val now = System.currentTimeMillis()
        val snap = TelemetryIpc.latest()
        if (snap != null && now - (snap.timestampMs ?: 0L) <= 5_000L) {
            if (!snap.line.substringBefore("|").equals("bg", ignoreCase = true)) {
                val p = snap.pkg.takeIf { it.isNotBlank() && it != "auto" && it != "-" }
                if (p != null) {
                    fgPkgCache = p; fgPkgCacheAt = now
                    return p
                }
            }
        }
        if (now - fgPkgCacheAt <= 1500L) return fgPkgCache
        val detected = try {
            val out = RootShellSession.execute(
                "dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity|ResumedActivity:'",
                1200L
            ).orEmpty()
            Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/").find(out)?.groupValues?.get(1)
        } catch (_: Exception) { null }
        fgPkgCache = detected
        fgPkgCacheAt = now
        return detected
    }

    private fun isGameForeground(): Boolean {
        val pkg = currentForegroundPackage() ?: return false
        if (pkg == packageName) return false
        val perfSelected = prefs.getStringSet("perfmon_auto_packages", emptySet()) ?: emptySet()
        if (perfSelected.isNotEmpty()) return pkg in perfSelected
        val selected = getSharedPreferences("rog_fps_overlay", Context.MODE_PRIVATE)
            .getStringSet("auto_overlay_packages", emptySet()) ?: emptySet()
        if (pkg in selected) return true
        return try {
            val info = packageManager.getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)
            Build.VERSION.SDK_INT < 26 || info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME
        } catch (_: Exception) { false }
    }

    private fun hideHudWindow(immediate: Boolean = false) {
        val current = panel ?: return
        try {
            if (immediate) wm?.removeViewImmediate(current) else wm?.removeView(current)
        } catch (_: Exception) {
            try { wm?.removeView(current) } catch (_: Exception) { }
        }
        panel = null
        detailContainer = null
        miniTextView = null
        fpsHeadline = null
        fpsStatusPill = null
        recButton = null
        battTempValue = null
        cpuTempValue = null
        gpuTempValue = null
        ramValue = null
        gpuClockValue = null
        coreRings = emptyList()
        layoutToggleBtn = null
        windowParams = null
        isActive = false
        if (fpsLeaseActive) {
            fpsLeaseActive = false
            FpsDaemon.releasePerfMonTarget()
        }
    }

    private fun disableAndStop() {
        stoppingByUser = true
        hudWanted = false
        prefs.edit().putBoolean("enabled", false).apply()
        task?.cancel(true); task = null
        dashTask?.cancel(true); dashTask = null
        hideHudWindow(immediate = true)
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(8704) } catch (_: Exception) { }
        if (!FpsRecorderService.isRecording) {
            try {
                val closeFps = Intent(this, FpsRecorderService::class.java).apply { action = FpsRecorderService.ACTION_CLOSE }
                startService(closeFps)
            } catch (_: Exception) { }
        }
        stopSelf()
    }

    private fun dashboardSnapshot(): DeviceDashboardSnapshot? =
        dashCache?.takeIf { System.currentTimeMillis() - dashCacheAt <= 10_000L }

    private fun pickRepresentativeCores(
        liveMhz: Map<Int, Int?>,
        dashCores: List<DashboardCpuCore>
    ): List<Triple<String, Int?, Int>> {
        val maxByCpu = mutableMapOf<Int, Int>()
        val ids = (dashCores.map { it.index }.ifEmpty { liveMhz.keys.toList() }).distinct().sorted()
        ids.forEach { id ->
            val maxK = try {
                File("/sys/devices/system/cpu/cpu$id/cpufreq/cpuinfo_max_freq").readText().trim().toLongOrNull()
            } catch (_: Exception) { null }
            val dashMax = dashCores.firstOrNull { it.index == id }?.maxMhz
            maxByCpu[id] = dashMax ?: maxK?.let { (it / 1000L).toInt() } ?: 2400
        }
        val selected = when {
            ids.size >= 3 -> listOf(ids[0], ids[ids.size / 2], ids.last()).distinct()
            ids.isNotEmpty() -> ids
            else -> listOf(0, 1, 2)
        }
        val clusterLabels = when (selected.size) {
            3 -> listOf("LITTLE", "BIG", "PRIME")
            2 -> listOf("LITTLE", "BIG")
            else -> listOf("CPU")
        }
        return selected.take(3).mapIndexed { idx, id ->
            val label = clusterLabels.getOrElse(idx) { "CPU $id" }
            val mhz = liveMhz[id] ?: dashCores.firstOrNull { it.index == id }?.mhz
            val maxM = maxByCpu[id] ?: 2400
            Triple(label, mhz, maxM)
        }
    }

    private fun collectSnapshot(): HudSnapshot {
        val snap = TelemetryIpc.latest()
        val rawFps = snap?.line?.trim()?.substringBefore('|')?.toFloatOrNull()
            ?.takeIf { it.isFinite() && it > 0f }
        val nowMs = System.currentTimeMillis()
        if (rawFps != null) {
            lastValidFps = rawFps
            lastValidFpsAt = nowMs
        }
        val measuredFps = rawFps ?: lastValidFps?.takeIf { nowMs - lastValidFpsAt <= 3000L }
        val fpsText = measuredFps?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
        val fpsPackage = snap?.pkg?.takeIf { it.isNotBlank() && it != "-" && it != "auto" } ?: "No sample"

        val liveFreqs = try { DeviceDashboardReader.readLiveFrequencies().cpuMhzByIndex } catch (_: Exception) { emptyMap() }
        val dash = dashboardSnapshot()
        val coreItems = pickRepresentativeCores(liveFreqs, dash?.cpuCores.orEmpty())

        fun sensorC(name: String): Int? = snap?.fields?.get(name)
            ?.takeIf { it.valid }
            ?.value?.toDoubleOrNull()
            ?.takeIf { it in 0.0..150.0 }
            ?.toInt()

        val sharedThermals = runCatching { ThermalDisplaySnapshotStore.read(this) }.getOrNull()
        val thermalFb = sharedThermals?.thermal
        val gpuTemp = thermalFb?.gpu?.avgC?.takeIf { it in 1.0..150.0 }?.let { it.roundToInt() }
        val cpuTemp = thermalFb?.cpu?.avgC?.takeIf { it in 1.0..150.0 }?.let { it.roundToInt() }
        val batteryTemp = sharedThermals?.batteryTempC?.takeIf { it in 1.0..85.0 }?.let { it.roundToInt() }

        val gpuMhz = snap?.fields?.get("gpu_mhz")?.takeIf { it.valid }?.value?.toIntOrNull()?.takeIf { it > 0 }
            ?: dash?.gpuMhz?.takeIf { it > 0 }

        var ramPct: Int? = null
        var ramUsedGb: Float? = null
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            if (info.totalMem > 0L) {
                val used = (info.totalMem - info.availMem).coerceAtLeast(0L)
                ramPct = ((used * 100L) / info.totalMem).toInt()
                ramUsedGb = used.toFloat() / (1024f * 1024f * 1024f)
            }
        } catch (_: Exception) { }

        val powerW = try {
            val sticky = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val mv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
            val ua = (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (mv in 2500..5500 && ua != Int.MIN_VALUE) kotlin.math.abs(mv.toDouble() * ua.toDouble()) / 1_000_000_000.0 else null
        } catch (_: Exception) { null }

        val selectedMini = prefs.getStringSet("mini_metrics", setOf("cpu_temp", "gpu_clock", "ram")).orEmpty().take(3).toSet()
        val miniParts = mutableListOf<String>()
        if ("cpu_temp" in selectedMini) miniParts += "CPU ${cpuTemp?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"}"
        if ("gpu_temp" in selectedMini) miniParts += "GPU ${gpuTemp?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"}"
        if ("battery_temp" in selectedMini) miniParts += "Battery ${batteryTemp?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"}"
        if ("gpu_clock" in selectedMini) miniParts += "GPU ${gpuMhz?.let { "$it MHz" } ?: "N/A"}"
        if ("ram" in selectedMini) miniParts += "RAM ${ramPct?.let { "$it%" } ?: "N/A"}"
        if ("battery_power" in selectedMini) miniParts += "Power ${powerW?.let { String.format(Locale.US, "%.1f W", it) } ?: "N/A"}"
        val miniLine = miniParts.joinToString("  ·  ").ifBlank { "FPS" }

        return HudSnapshot(
            fpsText = fpsText,
            fpsValue = measuredFps,
            fpsPackage = fpsPackage,
            batteryTempC = batteryTemp,
            cpuTempC = cpuTemp,
            gpuTempC = gpuTemp,
            ramPercent = ramPct,
            ramUsedGb = ramUsedGb,
            gpuMhz = gpuMhz,
            batteryPowerW = powerW,
            coreItems = coreItems,
            miniLine = miniLine,
            recording = FpsRecorderService.isRecording
        )
    }

    private fun scheduleSampler() {
        task?.cancel(false)
        task = worker.scheduleWithFixedDelay({
            try {
                if (!screenOn || stoppingByUser || !prefs.getBoolean("enabled", false)) return@scheduleWithFixedDelay
                TelemetryIpc.heartbeat("perfmon")
                val gameForeground = isGameForeground()
                val shouldShow = shouldDisplayWindow(gameForeground) && !hideForRecording
                hudWanted = shouldShow
                if (shouldShow) {
                    val nowEnsure = System.currentTimeMillis()
                    val latestFpsAge = TelemetryIpc.latest()?.timestampMs?.let { nowEnsure - it } ?: Long.MAX_VALUE
                    if (!fpsLeaseActive || (latestFpsAge > 4_500L && nowEnsure - lastFpsEnsureMs > 5_000L)) {
                        lastFpsEnsureMs = nowEnsure
                        runCatching {
                            TelemetryIpc.heartbeat("fps")
                            TelemetryIpc.heartbeatFpsTarget()
                            if (FpsDaemon.ensureRunning(this, "MINIMAL").isSuccess) {
                                FpsDaemon.acquirePerfMonTarget()
                                fpsLeaseActive = true
                            }
                        }
                    } else {
                        TelemetryIpc.heartbeat("fps")
                        TelemetryIpc.heartbeatFpsTarget()
                    }
                } else if (fpsLeaseActive) {
                    fpsLeaseActive = false
                    FpsDaemon.releasePerfMonTarget()
                }
                val snap = if (shouldShow) collectSnapshot() else null
                main.post {
                    if (stoppingByUser || !prefs.getBoolean("enabled", false)) {
                        hideHudWindow(immediate = true)
                        return@post
                    }
                    if (shouldShow && snap != null) {
                        if (panel == null && Settings.canDrawOverlays(this)) showWindow()
                        bindSnapshot(snap)
                    } else {
                        hideHudWindow()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("RogManager", "PerfMon sample failed", e)
            }
        }, 0, 1_000L, TimeUnit.MILLISECONDS)
    }

    private fun bindSnapshot(s: HudSnapshot) {
        lastSnapshot = s
        fpsHeadline?.text = s.fpsText
        val fpsVal = s.fpsValue
        val (statusLabel, statusBg, statusFg) = when {
            fpsVal == null && lastValidFpsAt > 0L && (System.currentTimeMillis() - lastValidFpsAt) > 4500L -> Triple("IDLE", 0x337A8B9C, 0xFFB8C7D6.toInt())
            fpsVal == null -> Triple("WAIT", 0x337A8B9C, 0xFFB8C7D6.toInt())
            fpsVal >= 50f -> Triple("SMOOTH", 0x3322C55E, 0xFF4ADE80.toInt())
            fpsVal >= 30f -> Triple("STABLE", 0x33F59E0B, 0xFFFBBF24.toInt())
            else -> Triple("LOW", 0x33EF4444, 0xFFF87171.toInt())
        }
        fpsStatusPill?.apply {
            text = statusLabel
            setTextColor(statusFg)
            background = GradientDrawable().apply {
                setColor(statusBg)
                cornerRadius = dp(999).toFloat()
            }
        }
        recButton?.apply {
            if (s.recording) {
                text = "■ STOP"
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(0xB3DC2626.toInt())
                    cornerRadius = dp(999).toFloat()
                    setStroke(dp(1), 0xFFF87171.toInt())
                }
            } else {
                text = "● REC"
                setTextColor(0xFFFCA5A5.toInt())
                background = GradientDrawable().apply {
                    setColor(0x66222E3D.toInt())
                    cornerRadius = dp(999).toFloat()
                    setStroke(dp(1), 0x99EF4444.toInt())
                }
            }
        }
        battTempValue?.text = s.batteryTempC?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"
        cpuTempValue?.text = s.cpuTempC?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"
        gpuTempValue?.text = s.gpuTempC?.let { TemperatureDisplay.format(this, it.toDouble()) } ?: "N/A"
        ramValue?.text = if (s.ramPercent != null && s.ramUsedGb != null) {
            String.format(Locale.US, "%d%% (%.1f GB)", s.ramPercent, s.ramUsedGb)
        } else "N/A"
        gpuClockValue?.text = s.gpuMhz?.let { "$it MHz" } ?: "N/A"
        batteryPowerValue?.text = s.batteryPowerW?.let { String.format(Locale.US, "%.1f W", it) } ?: "N/A"
        battTempCardRef?.visibility = if (prefs.getBoolean("show_battery_temp", true)) View.VISIBLE else View.GONE
        cpuTempCardRef?.visibility = if (prefs.getBoolean("show_cpu_temp", true)) View.VISIBLE else View.GONE
        gpuTempCardRef?.visibility = if (prefs.getBoolean("show_gpu_temp", true)) View.VISIBLE else View.GONE
        ramCardRef?.visibility = if (prefs.getBoolean("show_ram", true)) View.VISIBLE else View.GONE
        gpuClockCardRef?.visibility = if (prefs.getBoolean("show_gpu", true)) View.VISIBLE else View.GONE
        battPowerCardRef?.visibility = if (prefs.getBoolean("show_battery_power", true)) View.VISIBLE else View.GONE
        coresCardRef?.visibility = if (prefs.getBoolean("show_cpus", true)) View.VISIBLE else View.GONE
        val showLoad = prefs.getBoolean("show_load_per_core", false)
        val showFreq = prefs.getBoolean("show_current_per_core", true)
        coreRings.forEachIndexed { idx, ring ->
            val item = s.coreItems.getOrNull(idx)
            if (item != null) ring.update(item.first, item.second, item.third, showLoad = showLoad, showFreq = showFreq)
        }
        miniTextView?.text = s.miniLine
        applyLayoutMode()
    }

    private fun applyLayoutMode() {
        val mini = isMiniLayout()
        detailContainer?.visibility = if (mini) View.GONE else View.VISIBLE
        miniTextView?.visibility = if (mini) View.VISIBLE else View.GONE
        layoutToggleBtn?.text = if (mini) "Detail" else "Mini"
        hideButton?.visibility = if (mini) View.VISIBLE else View.GONE
        val currentPanel = panel ?: return
        val params = windowParams ?: return
        val targetWidth = if (mini) dp(248) else dp(prefs.getInt("width_dp", 296).coerceIn(248, 360))
        if (params.width != targetWidth) {
            params.width = targetWidth
            try { wm?.updateViewLayout(currentPanel, params) } catch (_: Exception) { }
        }
    }

    private fun makePillButton(label: String, textColor: Int = 0xFFE6EEF6.toInt(), bgColor: Int = 0xCC1E2936.toInt()): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0x448BA4BD.toInt())
            }
        }
    }

    private fun makeMetricCard(title: String, valueColor: Int = Color.WHITE): Pair<LinearLayout, TextView> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = GradientDrawable().apply {
                setColor(0xC2182230.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), 0x337E96AE.toInt())
            }
        }
        card.addView(TextView(this).apply {
            text = title
            textSize = 9.5f
            setTextColor(0xFF9FB0C2.toInt())
        })
        val valView = TextView(this).apply {
            text = "—"
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(valueColor)
            setPadding(0, dp(2), 0, 0)
        }
        card.addView(valView)
        return card to valView
    }

    private fun toggleFpsRecording() {
        val active = FpsRecorderService.isRecording
        val action = if (active) FpsRecorderService.ACTION_STOP_RECORD else FpsRecorderService.ACTION_RECORD
        val intent = Intent(this, FpsRecorderService::class.java)
            .setAction(action)
            .putExtra("no_overlay", true)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) {
            android.util.Log.e("RogManager", "FPS recording toggle from PerfMon failed", e)
            Toast.makeText(this, "FPS record failed: ${e.message ?: "error"}", Toast.LENGTH_SHORT).show()
        }
        main.postDelayed({ lastSnapshot?.let { bindSnapshot(it.copy(recording = FpsRecorderService.isRecording)) } }, 350L)
    }

    private fun showWindow() {
        if (panel != null) return
        if (!Settings.canDrawOverlays(this)) {
            android.util.Log.w("RogManager", "PerfMon window not shown: overlay permission is missing")
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val alphaPct = prefs.getInt("opacity", 92).coerceIn(35, 100)
        val bgAlpha = alphaPct * 255 / 100

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(11))
            background = GradientDrawable().apply {
                setColor(Color.argb(bgAlpha, 15, 22, 31))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), 0x557EA6C6.toInt())
            }
            elevation = dp(10).toFloat()
        }

        // Header row: ROG _ HUD badge (drag handle) | Mini | Hide | ×
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val dragHandle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = GradientDrawable().apply {
                setColor(0xCC223041.toInt())
                cornerRadius = dp(8).toFloat()
            }
        }
        dragHandle.addView(TextView(this).apply {
            text = "ROG _ "
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF9EB4CA.toInt())
        })
        dragHandle.addView(TextView(this).apply {
            text = "HUD"
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        header.addView(dragHandle, LinearLayout.LayoutParams(-2, -2))
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val miniBtn = makePillButton(if (isMiniLayout()) "Detail" else "Mini").apply {
            contentDescription = "Toggle Game HUD Mini or Detail layout"
            setOnClickListener {
                val next = if (isMiniLayout()) "detail" else "mini"
                prefs.edit().putString("hud_layout", next).apply()
                applyLayoutMode()
            }
        }
        layoutToggleBtn = miniBtn
        header.addView(miniBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        val hideBtn = makePillButton("Hide").apply {
            contentDescription = "Hide or show Game HUD metrics"
            setOnClickListener {
                hideForRecording = true
                hideHudWindow()
                val recorder = Intent(this@PerfMonService, FpsRecorderService::class.java)
                    .setAction(FpsRecorderService.ACTION_SHOW_OVERLAY)
                    .putExtra("from_perfmon", true)
                try {
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(recorder) else startService(recorder)
                } catch (e: Exception) {
                    android.util.Log.e("RogManager", "FPS recording overlay handoff failed", e)
                }
            }
        }
        hideButton = hideBtn
        hideBtn.visibility = if (isMiniLayout()) View.VISIBLE else View.GONE
        header.addView(hideBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        val closeBtn = TextView(this).apply {
            text = "×"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            minWidth = dp(28)
            minHeight = dp(26)
            background = GradientDrawable().apply {
                setColor(0x9933262E.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0x66EF4444.toInt())
            }
            contentDescription = "Close PerfMon overlay"
            setOnClickListener { disableAndStop() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(28), dp(26)))
        box.addView(header)

        // Compact single-row LIVE FPS strip aligned with ● REC
        val fpsCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientBorderDrawable(0xD9101A28.toInt(), dp(10).toFloat(), dp(1).toFloat())
        }
        val fpsLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val fpsValueView = TextView(this).apply {
            text = "--"
            textSize = 19f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        fpsHeadline = fpsValueView
        fpsLeft.addView(fpsValueView)
        fpsLeft.addView(TextView(this).apply {
            text = " FPS"
            textSize = 10f
            setTextColor(0xFF9FB0C2.toInt())
            setPadding(dp(2), dp(2), dp(6), 0)
        })
        val statusPill = TextView(this).apply {
            text = "WAIT"
            textSize = 8f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFB8C7D6.toInt())
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply {
                setColor(0x337A8B9C)
                cornerRadius = dp(999).toFloat()
            }
        }
        fpsStatusPill = statusPill
        fpsLeft.addView(statusPill, LinearLayout.LayoutParams(-2, -2))
        fpsCard.addView(fpsLeft, LinearLayout.LayoutParams(0, -2, 1f))

        val recBtn = TextView(this).apply {
            text = if (FpsRecorderService.isRecording) "■ STOP" else "● REC"
            textSize = 9.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (FpsRecorderService.isRecording) Color.WHITE else 0xFFFCA5A5.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = GradientDrawable().apply {
                setColor(if (FpsRecorderService.isRecording) 0xB3DC2626.toInt() else 0x66222E3D.toInt())
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), if (FpsRecorderService.isRecording) 0xFFF87171.toInt() else 0x99EF4444.toInt())
            }
            contentDescription = "Start or stop FPS recording"
            setOnClickListener { toggleFpsRecording() }
        }
        recButton = recBtn
        fpsCard.addView(recBtn, LinearLayout.LayoutParams(-2, -2))
        box.addView(fpsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // Mini mode compact line
        val miniLine = TextView(this).apply {
            text = "Reading sensors…"
            textSize = 11f
            setTextColor(0xFFDDE7F0.toInt())
            gravity = Gravity.CENTER
            visibility = if (isMiniLayout()) View.VISIBLE else View.GONE
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        miniTextView = miniLine
        box.addView(miniLine)

        // Detail container
        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isMiniLayout()) View.GONE else View.VISIBLE
        }
        detailContainer = detail

        // Row 1: 3-column temps
        val tempRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (battCard, battTv) = makeMetricCard("Battery")
        val (cpuCard, cpuTv) = makeMetricCard("CPU Temp")
        val (gpuCard, gpuTv) = makeMetricCard("GPU Temp")
        battTempCardRef = battCard; cpuTempCardRef = cpuCard; gpuTempCardRef = gpuCard
        battTempValue = battTv; cpuTempValue = cpuTv; gpuTempValue = gpuTv
        tempRow.addView(battCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
        tempRow.addView(cpuCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
        tempRow.addView(gpuCard, LinearLayout.LayoutParams(0, -2, 1f))
        detail.addView(tempRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // Row 2: 3-column RAM, GPU Clock & Battery Power
        val resRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (ramCard, ramTv) = makeMetricCard("RAM Memory")
        val (clkCard, clkTv) = makeMetricCard("GPU Clock", 0xFFF5B759.toInt())
        val (pwrCard, pwrTv) = makeMetricCard("Power", 0xFFF5FFF6.toInt())
        ramCardRef = ramCard; gpuClockCardRef = clkCard; battPowerCardRef = pwrCard
        ramValue = ramTv; gpuClockValue = clkTv; batteryPowerValue = pwrTv
        resRow.addView(ramCard, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = dp(5) })
        resRow.addView(clkCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
        resRow.addView(pwrCard, LinearLayout.LayoutParams(0, -2, 0.85f))
        detail.addView(resRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Row 3: CPU CORES circular gauges
        val coresCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = GradientDrawable().apply {
                setColor(0xC2141E2B.toInt())
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), 0x337E96AE.toInt())
            }
        }
        coresCard.addView(TextView(this).apply {
            text = "CPU CORES"
            textSize = 9.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF9FB0C2.toInt())
            letterSpacing = 0.08f
            setPadding(dp(2), 0, 0, dp(4))
        })
        val ringsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val rings = List(3) { CoreRingView(this) }
        coreRings = rings
        rings.forEach { ring ->
            ringsRow.addView(ring, LinearLayout.LayoutParams(0, dp(76), 1f))
        }
        coresCard.addView(ringsRow)
        coresCardRef = coresCard
        detail.addView(coresCard)
        box.addView(detail)

        val widthDp = if (isMiniLayout()) 248 else prefs.getInt("width_dp", 296).coerceIn(248, 360)
        val params = WindowManager.LayoutParams(
            dp(widthDp),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", dp(12)).coerceAtLeast(0)
            y = prefs.getInt("y", dp(72)).coerceAtLeast(0)
        }

        // Allow dragging from the header badge or empty header space.
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        val dragListener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = event.rawX; sy = event.rawY; ox = params.x; oy = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (ox + event.rawX - sx).toInt().coerceAtLeast(0)
                    params.y = (oy + event.rawY - sy).toInt().coerceAtLeast(0)
                    try { wm?.updateViewLayout(box, params) } catch (_: Exception) { }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    true
                }
                else -> false
            }
        }
        dragHandle.setOnTouchListener(dragListener)
        header.setOnTouchListener(dragListener)
        windowParams = params

        try {
            wm?.addView(box, params)
            panel = box
            isActive = true
            lastSnapshot?.let { bindSnapshot(it) }
            android.util.Log.i("RogManager", "PerfMon window attached; mode=${prefs.getString("display_mode", MODE_AUTOMATIC)}")
        } catch (e: Exception) {
            panel = null
            isActive = false
            android.util.Log.e("RogManager", "PerfMon window failed to attach", e)
        }
    }

    private fun hideRecorderOverlayIfVisible(rememberForPerfMonExit: Boolean = true) {
        if (!FpsRecorderService.isOverlayActive) return
        if (rememberForPerfMonExit) recorderWasVisible = true
        val hideRecorder = Intent(this, FpsRecorderService::class.java).setAction(FpsRecorderService.ACTION_HIDE_OVERLAY)
        try { startService(hideRecorder) } catch (e: Exception) {
            android.util.Log.w("RogManager", "Could not hand overlay ownership to PerfMon", e)
        }
    }

    private fun restoreRecorderOverlayIfNeeded() {
        if (!recorderWasVisible || !prefs.getBoolean("enabled", false)) return
        recorderWasVisible = false
        val showRecorder = Intent(this, FpsRecorderService::class.java).setAction(FpsRecorderService.ACTION_SHOW_OVERLAY)
        try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(showRecorder) else startService(showRecorder) } catch (e: Exception) {
            android.util.Log.w("RogManager", "Could not restore standalone FPS overlay", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(8704, buildPerfMonNotification()) } catch (_: Exception) { }
        if (intent?.action == ACTION_STOP) {
            disableAndStop()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RETURN_DETAIL) {
            if (!prefs.getBoolean("enabled", false)) {
                disableAndStop()
                return START_NOT_STICKY
            }
            stoppingByUser = false
            hideForRecording = false
            if (FpsRecorderService.isOverlayActive) hideRecorderOverlayIfVisible(rememberForPerfMonExit = false)
            main.post { showWindow() }
            scheduleDashboardRefresh()
            scheduleSampler()
            return START_STICKY
        }
        if (intent?.action == ACTION_START) {
            stoppingByUser = false
            hideForRecording = false
            hideRecorderOverlayIfVisible()
            if (screenOn && prefs.getBoolean("enabled", false)) {
                val manual = isManualMode()
                hudWanted = manual
                main.post {
                    if (manual || isGameForeground()) {
                        try { startForeground(8704, buildPerfMonNotification()) } catch (_: Exception) { }
                        showWindow()
                    } else {
                        dismissPerfMonNotification()
                    }
                }
                scheduleDashboardRefresh()
                scheduleSampler()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        task?.cancel(true); task = null
        dashTask?.cancel(true); dashTask = null
        worker.shutdownNow(); dashWorker.shutdownNow()
        hideHudWindow(immediate = true)
        if (fpsLeaseActive) {
            fpsLeaseActive = false
            FpsDaemon.releasePerfMonTarget()
        }
        TelemetryIpc.stopConsumer("perfmon")
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(8704) } catch (_: Exception) { }
        restoreRecorderOverlayIfNeeded()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
