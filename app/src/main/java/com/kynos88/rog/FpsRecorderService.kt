package com.kynos88.rog

import android.app.*
import android.content.*
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.abs

/** TCCM-style live FPS bubble. Recording is controlled entirely from the bubble. */
class FpsRecorderService : Service() {
    companion object {
        const val ACTION_RECORD = "com.kynos88.rog.FPS_RECORD"
        const val ACTION_STOP_RECORD = "com.kynos88.rog.FPS_STOP_RECORD"
        const val ACTION_CLOSE = "com.kynos88.rog.FPS_CLOSE_OVERLAY"
        const val ACTION_RELOAD_OVERLAY = "com.kynos88.rog.FPS_RELOAD_OVERLAY"
        const val ACTION_AUTO_MONITOR = "com.kynos88.rog.FPS_AUTO_MONITOR"
        const val ACTION_DISABLE_AUTO_MONITOR = "com.kynos88.rog.FPS_DISABLE_AUTO_MONITOR"
        const val ACTION_TILE_TOGGLE = "com.kynos88.rog.FPS_TILE_TOGGLE"; const val ACTION_SHOW_OVERLAY = "com.kynos88.rog.FPS_SHOW_OVERLAY"; const val ACTION_HIDE_OVERLAY = "com.kynos88.rog.FPS_HIDE_OVERLAY" // visibility-only handoff from PerfMon
        @Volatile var isOverlayActive: Boolean = false
        @Volatile var isAutoMonitorRunning: Boolean = false
        @Volatile var isRecording: Boolean = false
    }

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pollTask: ScheduledFuture<*>? = null
    private var window: WindowManager? = null
    private var panel: LinearLayout? = null
    private var fpsText: TextView? = null
    private var fpsLabel: TextView? = null
    private var recordButton: TextView? = null
    private var closeButton: TextView? = null
    private var returnPerfMonButton: TextView? = null
    @Volatile private var perfMonHandoff = false
    private var statusDot: View? = null
    private var lastDotColor = 0
    private var expanded = false
    private var bubbleScale = 1f
    private val collapseBubble = Runnable { setBubbleExpanded(false) }
    @Volatile private var live = false
    @Volatile private var autoOverlayMode = false
    @Volatile private var autoOverlayVisible = false
    // Set once the service is closing/destroyed so a late updateNotification() cannot resurrect
    // the foreground notification after it has been cancelled.
    @Volatile private var closing = false
    @Volatile private var autoVisibilityCandidate: Boolean? = null
    @Volatile private var autoVisibilityCandidateCount = 0
    @Volatile private var initialized = false
    // Thread model: every read and write of session and recording state runs on `worker` (single thread).
    // pollFps, requestStartRecording, finishRecording and requestClose are all submitted to that thread, so they never overlap.
    // The UI thread only reads the gate (isActive) to choose between start and stop, and then posts to `worker`.
    private val gate = FpsCore.RecordingGate()
    private var session: FpsSession? = null
    private var tick = 0
    private var cpuTemp: Int? = null
    private var gpuTemp: Int? = null
    private var batteryTemp: Int? = null
    private var gpuMhz: String? = null
    private var coreFreqs: String? = null
    private val overlayPrefs by lazy { getSharedPreferences("rog_fps_overlay", Context.MODE_PRIVATE) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate() {
        super.onCreate()
        createChannel()
        closing = false
        startForeground(8703, notification("FPS monitor ready"))
    }

    private fun initializeMonitor(showManualOverlay: Boolean) {
        if (initialized) {
            // A live monitor can outlive its visible bubble (for example after QS hides it).
            // A manual Start is an explicit request to make the bubble visible again.
            if (showManualOverlay && Settings.canDrawOverlays(this)) {
                main.post { if (!isOverlayActive) showOverlay() }
            }
            return
        }
        initialized = true
        if (showManualOverlay && Settings.canDrawOverlays(this)) main.post { if (!isOverlayActive) showOverlay() }
        worker.execute { prepareLiveMonitor() }
    }

    private fun hideOverlay() {
        main.post {
            try { panel?.let { window?.removeView(it) } } catch (_: Exception) { }
            // The next pill is built collapsed; keep the flag and the idle timer consistent with that.
            expanded = false
            main.removeCallbacks(collapseBubble)
            panel = null
            fpsText = null
            fpsLabel = null
            recordButton = null
            closeButton = null
            returnPerfMonButton = null
            statusDot = null
            lastDotColor = 0
            isOverlayActive = false
            if (!autoOverlayMode) overlayPrefs.edit().putBoolean("manual_overlay_visible", false).apply()
            refreshFpsTile()
            dismissIdleNotificationIfHidden()
        }
    }

    private fun dismissIdleNotificationIfHidden() {
        if (closing) return
        if (!isOverlayActive && !autoOverlayVisible && !gate.isActive()) {
            try {
                if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
                else @Suppress("DEPRECATION") stopForeground(true)
            } catch (_: Exception) { }
            try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
        }
    }

    private fun prepareLiveMonitor() {
        val mode = "FULL"
        val ready = FpsDaemon.ensureRunning(this, mode)
        if (ready.isFailure) {
            // Allow a later tile tap/manual start to retry after root or daemon readiness changes.
            live = false
            pollTask?.cancel(false)
            pollTask = null
            initialized = false
            FpsDaemon.releaseConsumer()
            main.post { fpsText?.text = "--" }
            updateNotification("Root or FPS daemon is not ready · Tap FPS to retry")
            return
        }
        // Always follow the foreground app. A one-time focused-window lookup can capture
        // the launcher/ROG activity and then pin the recorder to it after the game opens.
        val target = "auto"
        if (!FpsDaemon.setMode(mode) || !FpsDaemon.setTarget(target)) {
            live = false
            pollTask?.cancel(false)
            pollTask = null
            initialized = false
            FpsDaemon.releaseConsumer()
            main.post { fpsText?.text = "--" }
            updateNotification("FPS daemon configuration failed · Tap FPS to retry")
            return
        }
        live = true
        // An uncaught exception would silently cancel every later run of a fixed-delay task and
        // freeze the HUD on its last value, so each poll is isolated.
        pollTask = worker.scheduleWithFixedDelay({
            try { pollFps() } catch (e: Exception) { android.util.Log.w("RogManager", "FPS poll failed", e) }
        }, 0, 1, TimeUnit.SECONDS)
        updateNotification("Live FPS monitoring")
    }

    private fun pollFps() {
        if (!live) return
        // One cached root snapshot per second feeds every HUD metric. No per-metric su/sysfs calls.
        val snap = FpsDaemon.readLatest()
        if (autoOverlayMode) {
            val selected = overlayPrefs.getStringSet("auto_overlay_packages", emptySet()) ?: emptySet()
            val foregroundSample = snap?.line?.substringBefore("|") != "bg"
            val shouldShow = foregroundSample && snap?.pkg?.let { it in selected } == true
            // Ignore missing/stale samples instead of treating them as background. Require
            // two consecutive matching foreground decisions before changing visibility;
            // this prevents one-second daemon jitter from repeatedly adding/removing the window.
            if (snap != null) {
                val candidate = shouldShow
                if (candidate == autoOverlayVisible) {
                    autoVisibilityCandidate = null
                    autoVisibilityCandidateCount = 0
                } else {
                    if (autoVisibilityCandidate == candidate) autoVisibilityCandidateCount++
                    else { autoVisibilityCandidate = candidate; autoVisibilityCandidateCount = 1 }
                    if (autoVisibilityCandidateCount >= 2) {
                        autoOverlayVisible = candidate
                        autoVisibilityCandidate = null
                        autoVisibilityCandidateCount = 0
                        if (candidate && Settings.canDrawOverlays(this)) main.post { if (!isOverlayActive) showOverlay() }
                        else hideOverlay()
                        updateNotification(if (candidate) "FPS overlay visible" else "FPS monitor active")
                    }
                }
            }
            if (autoOverlayVisible && !isOverlayActive && Settings.canDrawOverlays(this)) {
                // Recover if overlay permission was restored while the selected app stayed foregrounded.
                main.post { if (!isOverlayActive) showOverlay() }
            }
        }
        val parts = snap?.line?.split("|") ?: emptyList()
        val status = parts.firstOrNull().orEmpty()
        val fps = status.toDoubleOrNull()
        if (parts.size >= 5) {
            cpuTemp = parts[1].toIntOrNull()?.takeIf { it in 0..150 }
            gpuMhz = parts[2].takeIf { it != "-" && it.toIntOrNull() != null }
            coreFreqs = parts[3]
            gpuTemp = parts[4].toIntOrNull()?.takeIf { it in 0..150 }
        }
        // Battery temperature shares the one-second telemetry cadence.
        val sharedThermals = runCatching { ThermalDisplaySnapshotStore.read(this) }.getOrNull()
        batteryTemp = sharedThermals?.batteryTempC?.takeIf { it in 1.0..85.0 }?.roundToInt()
        tick++

        if (gate.isActive() && snap != null) {
            val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val recordingBatteryTemp = sharedThermals?.batteryTempC
            val mv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            val batteryManager = getSystemService(BATTERY_SERVICE) as BatteryManager
            val ua = try { batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (_: Exception) { Long.MIN_VALUE }
            val currentMa = if (ua == Long.MIN_VALUE) null else abs(ua.toDouble() / 1000.0).takeIf { it in 0.0..20000.0 }
            val watts = if (mv in 2500..5500 && currentMa != null) (mv / 1000.0) * (currentMa / 1000.0) else null
            session?.let { current ->
                current.addSecond(
                    fps ?: Double.NaN, recordingBatteryTemp, cpuTemp, gpuMhz, coreFreqs, watts,
                    tickSeq = snap.seq, tickTsMs = snap.tsMs, measuredPkg = snap.pkg, statsDump = snap.statsDump
                )
            }
        }

        if (gate.isActive() && (fps == null || fps <= 0.0 || status == "bg")) session?.pause()
        // Only a valid, positive FPS sample is displayed. Anything else (no snapshot, background, zero/NaN)
        // shows nothing: no "--", no PAUSE and no invented number.
        val shown = when {
            snap == null || status == "bg" -> ""
            fps == null || fps <= 0.0 || fps.isNaN() -> ""
            else -> String.format(Locale.US, "%.0f", fps)
        }
        val prefs = overlayPrefs
        val hideInBackground = prefs.getBoolean("auto_hide_background", false) && status == "bg"
        val recordingNow = gate.isActive()
        val hideMetricKeys = getSharedPreferences("rog_perfmon", Context.MODE_PRIVATE)
            .getStringSet("hide_metrics", setOf("cpu_temp", "gpu_clock")).orEmpty().take(3)
        val hideMetricValues = mutableListOf<String>()
        if ("cpu_temp" in hideMetricKeys) hideMetricValues += "CPU ${sharedThermals?.thermal?.cpu?.avgC?.let { TemperatureDisplay.format(this, it) } ?: "N/A"}"
        if ("gpu_temp" in hideMetricKeys) hideMetricValues += "GPU ${sharedThermals?.thermal?.gpu?.avgC?.let { TemperatureDisplay.format(this, it) } ?: "N/A"}"
        if ("battery_temp" in hideMetricKeys) hideMetricValues += "Battery ${sharedThermals?.batteryTempC?.let { TemperatureDisplay.format(this, it) } ?: "N/A"}"
        if ("gpu_clock" in hideMetricKeys) hideMetricValues += "GPU ${gpuMhz?.let { "${it} MHz" } ?: "N/A"}"
        if ("ram" in hideMetricKeys) {
            val mem = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            mem.getMemoryInfo(mi)
            hideMetricValues += "RAM ${((mi.totalMem - mi.availMem).coerceAtLeast(0L) / 1_048_576L)} MiB"
        }
        if ("battery_power" in hideMetricKeys) {
            val battNow = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val mvNow = battNow?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            val uaNow = try { (getSystemService(BATTERY_SERVICE) as BatteryManager).getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (_: Exception) { Long.MIN_VALUE }
            val maNow = if (uaNow == Long.MIN_VALUE) null else abs(uaNow.toDouble() / 1000.0)
            val wNow = if (mvNow in 2500..5500 && maNow != null) mvNow / 1000.0 * maNow / 1000.0 else null
            hideMetricValues += "Power ${wNow?.let { String.format(Locale.US, "%.1f W", it) } ?: "N/A"}"
        }
        main.post {
            // FPS Record keeps its own compact FPS/REC bubble. HUD metrics are rendered only by PerfMon.
            val themedTextColor = RogTextTheme.colorOverride(this@FpsRecorderService)
            fpsText?.apply {
                // "--" = no valid SurfaceFlinger sample yet; never a made-up number.
                text = if (shown.isEmpty()) "--" else shown
                themedTextColor?.let { setTextColor(it) }
                // Keep the numeric slot present so the bubble does not collapse/disappear
                // while SurfaceFlinger has no valid sample; blank means unavailable, never a fake FPS.
                visibility = View.VISIBLE
            }
            fpsLabel?.apply {
                themedTextColor?.let { setTextColor(it) }
                text = if (perfMonHandoff && hideMetricValues.isNotEmpty()) hideMetricValues.joinToString(" · ") else "FPS"
                visibility = if (expanded) View.VISIBLE else View.GONE
            }
            // Collapsed with a valid FPS: the number only. Without a valid FPS the small dot keeps the bubble visible and tappable.
            statusDot?.visibility = if (expanded || shown.isEmpty()) View.VISIBLE else View.GONE
            // The dot doubles as the recording indicator so a collapsed bubble still shows REC state.
            // Red = recording, otherwise green = live recorder. The drawable is replaced only on change.
            val dotColor = when {
                recordingNow -> 0xFFFF2D2D.toInt()
                else -> 0xFF35D6A3.toInt()
            }
            statusDot?.let { dot ->
                if (dotColor != lastDotColor) {
                    lastDotColor = dotColor
                    dot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotColor)
                    }
                }
                dot.contentDescription = if (recordingNow) "FPS recording active" else "FPS monitor active"
            }
            panel?.visibility = if (hideInBackground) View.GONE else View.VISIBLE
        }
    }

    private fun setBubbleExpanded(show: Boolean) {
        expanded = show
        // Compact FPS recorder bubble: expand only to reveal REC/STOP and close controls.
        val hasFps = !fpsText?.text.isNullOrEmpty() && fpsText?.text?.toString() != "--"
        fpsText?.visibility = View.VISIBLE
        fpsLabel?.visibility = if (show) View.VISIBLE else View.GONE
        statusDot?.visibility = if (show || !hasFps) View.VISIBLE else View.GONE
        applyBubbleSize(show)
        recordButton?.visibility = if (show) View.VISIBLE else View.GONE
        closeButton?.visibility = if (show) View.VISIBLE else View.GONE
        returnPerfMonButton?.visibility = if (show && perfMonHandoff) View.VISIBLE else View.GONE
        if (show) {
            main.removeCallbacks(collapseBubble)
            main.postDelayed(collapseBubble, 3_000L)
        } else {
            main.removeCallbacks(collapseBubble)
        }
        try { panel?.requestLayout() } catch (_: Exception) { }
    }

    // Collapsed bubble: a very compact pill that holds only the FPS number. Expanded: the full HUD with REC/close.
    private fun applyBubbleSize(show: Boolean) {
        val sc = bubbleScale
        if (show) {
            panel?.setPadding(dp((11 * sc).toInt()), dp((7 * sc).toInt()), dp((10 * sc).toInt()), dp((7 * sc).toInt()))
            fpsText?.apply { textSize = 22f * sc; minWidth = dp((38 * sc).toInt()); setPadding(dp((4 * sc).toInt()), dp((3 * sc).toInt()), dp((7 * sc).toInt()), dp((3 * sc).toInt())) }
        } else {
            panel?.setPadding(dp((8 * sc).toInt()), dp((4 * sc).toInt()), dp((8 * sc).toInt()), dp((4 * sc).toInt()))
            fpsText?.apply { textSize = 18f * sc; minWidth = dp((24 * sc).toInt()); setPadding(dp((2 * sc).toInt()), 0, dp((2 * sc).toInt()), 0) }
        }
    }

    private fun showOverlay() {
        // A fresh pill starts collapsed (its controls are GONE). Without this reset a stale
        // expanded=true made the first tap "collapse" an already collapsed bubble.
        expanded = false
        lastDotColor = 0
        main.removeCallbacks(collapseBubble)
        window = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = overlayPrefs.getString("size", "medium") ?: "medium"
        val scale = when (size) { "small" -> 0.78f; "large" -> 1.25f; else -> 1f }
        val alpha = overlayPrefs.getInt("opacity", 92).coerceIn(35, 100)
        bubbleScale = scale
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp((11 * scale).toInt()), dp((7 * scale).toInt()), dp((10 * scale).toInt()), dp((7 * scale).toInt()))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb((255 * alpha / 100), 31, 49, 66),
                    Color.argb((255 * alpha / 100), 13, 27, 40)
                )
            ).apply {
                cornerRadius = dp((16 * scale).toInt()).toFloat()
                setStroke(dp(1), 0x9979E8DA.toInt())
            }
            elevation = dp(8).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF35D6A3.toInt())
            }
            contentDescription = "FPS monitor active"
        }
        header.addView(statusDot, LinearLayout.LayoutParams(dp((7 * scale).toInt()), dp((7 * scale).toInt())).apply { marginEnd = dp((6 * scale).toInt()) })
        fpsText = TextView(this).apply {
            text = ""
            textSize = 22f * scale
            setTextColor(RogTextTheme.colorOverride(this@FpsRecorderService) ?: 0xFFE9FFFF.toInt())
            gravity = Gravity.CENTER
            minWidth = dp((38 * scale).toInt())
            setPadding(dp((4 * scale).toInt()), dp((3 * scale).toInt()), dp((7 * scale).toInt()), dp((3 * scale).toInt()))
            contentDescription = "Live FPS; drag to move overlay"
        }
        recordButton = TextView(this).apply {
            text = "▶  Rec"
            textSize = 18f * scale
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp((12 * scale).toInt()), dp((7 * scale).toInt()), dp((12 * scale).toInt()), dp((7 * scale).toInt()))
            background = actionBackground(0xFFC62828.toInt(), 0xFFE04444.toInt())
            isClickable = true
            visibility = View.GONE
            setOnClickListener {
                if (gate.isActive()) requestStopRecording() else requestStartRecording()
                main.removeCallbacks(collapseBubble)
                main.postDelayed(collapseBubble, 3_000L)
            }
        }
        val close = TextView(this).apply {
            text = "×"
            textSize = 23f * scale
            setTextColor(0xFFFF7777.toInt())
            gravity = Gravity.CENTER
            width = dp((34 * scale).toInt())
            height = dp((34 * scale).toInt())
            background = actionBackground(0x553B2527.toInt(), 0x88A94A4A.toInt())
            isClickable = true
            visibility = View.GONE
            contentDescription = "Close overlay and save recording"
            setOnClickListener { requestClose() }
        }
        closeButton = close
        val returnPerfMon = TextView(this).apply {
            text = "➜"
            textSize = 20f * scale
            setTextColor(0xFF35D6A3.toInt())
            gravity = Gravity.CENTER
            width = dp((34 * scale).toInt())
            height = dp((34 * scale).toInt())
            isClickable = true
            visibility = View.GONE
            contentDescription = "Return to PerfMon detail window"
            setOnClickListener {
                perfMonHandoff = false
                hideOverlay()
                val back = Intent(this@FpsRecorderService, PerfMonService::class.java)
                        .setAction(PerfMonService.ACTION_RETURN_DETAIL)
                        .putExtra("fps_overlay_already_closed", true)
                try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(back) else startService(back) } catch (e: Exception) {
                    android.util.Log.e("RogManager", "Cannot return to PerfMon detail", e)
                }
                if (!gate.isActive()) {
                    worker.execute {
                        live = false
                        pollTask?.cancel(false)
                        pollTask = null
                        FpsDaemon.releaseConsumer()
                        main.post {
                            closing = true
                            try { stopForeground(true) } catch (_: Exception) { }
                            try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                            stopSelf()
                        }
                    }
                }
            }
        }
        returnPerfMonButton = returnPerfMon
        fpsLabel = TextView(this).apply {
            text = "FPS"
            textSize = 9f * scale
            letterSpacing = 0.08f
            setTextColor(RogTextTheme.colorOverride(this@FpsRecorderService) ?: 0xFF8CA7B8.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, dp(4), 0)
            visibility = View.GONE
        }
        header.addView(fpsLabel)
        header.addView(fpsText)
        header.addView(recordButton, LinearLayout.LayoutParams(-2, dp((34 * scale).toInt())).apply { marginEnd = dp((6 * scale).toInt()) })
        header.addView(close)
        header.addView(returnPerfMon)
        pill.addView(header)
        statusDot?.visibility = View.GONE
        fpsLabel?.visibility = View.GONE
        recordButton?.visibility = View.GONE
        closeButton?.visibility = View.GONE

        val statusBarResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarInset = if (statusBarResId > 0) resources.getDimensionPixelSize(statusBarResId) else dp(28)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = overlayPrefs.getInt("x", dp(12)).coerceAtLeast(0)
            y = overlayPrefs.getInt("y", statusBarInset + dp(6)).coerceAtLeast(0)
        }

        // Keep pill inside visible screen bounds whenever it expands, collapses, or wraps metrics.
        pill.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val dm = resources.displayMetrics
            val maxX = (dm.widthPixels - pill.width).coerceAtLeast(0)
            val maxY = (dm.heightPixels - pill.height).coerceAtLeast(0)
            val clampedX = params.x.coerceIn(0, maxX)
            val clampedY = params.y.coerceIn(0, maxY)
            if (clampedX != params.x || clampedY != params.y) {
                params.x = clampedX
                params.y = clampedY
                try { window?.updateViewLayout(pill, params) } catch (_: Exception) { }
            }
        }

        // Tap anywhere on the pill toggles controls; movement beyond Android touchSlop drags the entire pill.
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var moved = false
        var dragUpdatePending = false
        val dragFrameUpdate = Runnable {
            dragUpdatePending = false
            if (panel === pill) {
                try { window?.updateViewLayout(pill, params) } catch (_: Exception) { }
            }
        }
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        pill.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    main.removeCallbacks(collapseBubble)
                    downX = event.rawX; downY = event.rawY
                    originX = params.x; originY = params.y; moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) moved = true
                    if (moved) {
                        val dm = resources.displayMetrics
                        params.x = (originX + dx).toInt().coerceIn(0, (dm.widthPixels - pill.width).coerceAtLeast(0))
                        params.y = (originY + dy).toInt().coerceIn(0, (dm.heightPixels - pill.height).coerceAtLeast(0))
                        if (!dragUpdatePending) {
                            dragUpdatePending = true
                            pill.postOnAnimation(dragFrameUpdate)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragUpdatePending) {
                        pill.removeCallbacks(dragFrameUpdate)
                        dragUpdatePending = false
                        try { window?.updateViewLayout(pill, params) } catch (_: Exception) { }
                    }
                    if (moved) {
                        overlayPrefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                        // Dragging the compact FPS pill is an explicit interaction: keep its
                        // top-left position and expand it, then restart the idle-collapse timer.
                        if (event.actionMasked == MotionEvent.ACTION_UP) setBubbleExpanded(true)
                        else if (expanded) main.postDelayed(collapseBubble, 3_000L)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (!expanded) setBubbleExpanded(true)
                        else {
                            // Any deliberate tap while expanded counts as activity; keep the
                            // full HUD open and restart the three-second idle countdown.
                            main.removeCallbacks(collapseBubble)
                            main.postDelayed(collapseBubble, 3_000L)
                        }
                    } else if (expanded) {
                        main.postDelayed(collapseBubble, 3_000L)
                    }
                    true
                }
                else -> true
            }
        }
        try {
            // A recording may continue while QS temporarily hides the bubble.
            // Restore the correct STOP control whenever the bubble is shown again.
            recordButton?.apply {
                if (gate.isActive()) {
                    text = "■  Stop"
                    background = actionBackground(0xFF424242.toInt(), 0xFF777777.toInt())
                } else {
                    text = "▶  Rec"
                    background = actionBackground(0xFFC62828.toInt(), 0xFFE04444.toInt())
                }
            }
            window?.addView(pill, params)
            panel = pill
            applyBubbleSize(false)
            isOverlayActive = true
            if (!autoOverlayMode) overlayPrefs.edit().putBoolean("manual_overlay_visible", true).apply()
            updateNotification(if (gate.isActive()) "FPS overlay visible · Recording in progress" else "FPS overlay visible")
            refreshFpsTile()
        } catch (e: Exception) {
            // Never leave a success-looking state when WindowManager rejected the overlay.
            panel = null
            isOverlayActive = false
            updateNotification("FPS overlay failed · ${e.javaClass.simpleName}")
            main.post { Toast.makeText(this, "FPS overlay failed: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show() }
            refreshFpsTile()
            // No bubble and no active recording: do not leave a permanent live-monitor
            // notification behind after WindowManager rejects the overlay.
            if (!gate.isActive() && !autoOverlayMode) worker.execute {
                live = false
                pollTask?.cancel(false)
                FpsDaemon.releaseConsumer()
                main.post {
                    closing = true; try { stopForeground(true) } catch (_: Exception) { }
                    try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                    stopSelf()
                }
            }
        }
    }

    private fun actionBackground(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(28).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun requestStartRecording() {
        worker.execute {
            if (!live) {
                refreshFpsTile()
                main.post { Toast.makeText(this, "FPS monitor starting… tap REC again in a second", Toast.LENGTH_SHORT).show() }
                return@execute
            }
            if (!gate.tryStart()) { refreshFpsTile(); return@execute }
            isRecording = true
            overlayPrefs.edit().putBoolean("tile_recording", true).apply()
            refreshFpsTile()
            // Keep the daemon in auto foreground-follow mode. FpsCore.Ledger("auto")
            // adopts the first concrete foreground package and ignores ROG/system UI samples.
            val pkg = "auto"
            val dm = resources.displayMetrics
            val refreshRate = try {
                (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
            } catch (_: Exception) { 60f }
            if (!FpsDaemon.setTarget(pkg)) {
                gate.tryFinish() // roll back the start; no session exists yet
                isRecording = false
                overlayPrefs.edit().putBoolean("tile_recording", false).apply()
                refreshFpsTile()
                main.post { Toast.makeText(this, "Failed to configure recording target", Toast.LENGTH_SHORT).show() }
                return@execute
            }
            session = FpsSession(pkg, dm.widthPixels, dm.heightPixels, System.currentTimeMillis(), refreshRate)
            main.post { recordButton?.apply { text = "■  Stop"; background = actionBackground(0xFF424242.toInt(), 0xFF777777.toInt()) } }
            updateNotification("Recording FPS · foreground app")
        }
    }

    private fun requestStopRecording() {
        worker.execute { finishRecording() }
    }

    private fun finishRecording(): Boolean {
        // tryFinish succeeds once per recording, so a second finish (stop, then close) never saves the same session twice.
        if (!gate.tryFinish()) return false
        val completed = session
        session = null
        isRecording = false
        overlayPrefs.edit().putBoolean("tile_recording", false).apply()
        refreshFpsTile()
        completed?.pause()
        val saved = if (completed != null && completed.count > 0) {
            try {
                FpsHistory.insertFirst(this, completed.toJson(System.currentTimeMillis()))
            } catch (_: Exception) { false }
        } else false
        main.post {
            recordButton?.apply { text = "▶  Rec"; background = actionBackground(0xFFC62828.toInt(), 0xFFE04444.toInt()) }
            Toast.makeText(this, if (saved) "FPS recording saved" else "No FPS samples available to save", Toast.LENGTH_SHORT).show()
        }
        // The save result is shown briefly, then the notification reverts to the minimal foreground-service text.
        // With no overlay left on screen the monitor stops and the notification disappears; no permanent "saved" text.
        updateNotification(if (saved) "Recording saved" else "No recording samples to save")
        main.postDelayed({
            if (!live) return@postDelayed
            if (!isOverlayActive && !autoOverlayMode && !gate.isActive()) {
                worker.execute {
                    live = false
                    pollTask?.cancel(false)
                    FpsDaemon.releaseConsumer()
                    main.post { closing = true; try { stopForeground(true) } catch (_: Exception) { }; stopSelf() }
                }
            } else updateNotification("Live FPS monitoring")
        }, 2_500L)
        return saved
    }

    private fun requestClose() {
        closing = true
        val returnToPerfMon = perfMonHandoff
        worker.execute {
            finishRecording() // X always finalizes/saves the active session first.
            if (autoOverlayMode) overlayPrefs.edit().putBoolean("auto_overlay_enabled", false).apply()
            autoOverlayMode = false
            isAutoMonitorRunning = false
            overlayPrefs.edit().putBoolean("manual_overlay_visible", false).apply()
            refreshFpsTile()
            live = false
            pollTask?.cancel(false)
            FpsDaemon.releaseConsumer()
            main.post {
                closing = true; try { stopForeground(true) } catch (_: Exception) { }
                try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                stopSelf()
                if (returnToPerfMon) {
                    val back = Intent(this@FpsRecorderService, PerfMonService::class.java).setAction(PerfMonService.ACTION_RETURN_DETAIL)
                    try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(back) else startService(back) } catch (e: Exception) {
                        android.util.Log.e("RogManager", "Cannot restore PerfMon after FPS bubble close", e)
                    }
                }
            }
        }
    }

    private fun refreshFpsTile() {
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                android.service.quicksettings.TileService.requestListeningState(
                    this, android.content.ComponentName(this, FpsRecordTileService::class.java)
                )
            } catch (_: Exception) { }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("rog_fps_recorder", "FPS Recorder", NotificationManager.IMPORTANCE_LOW))
            // Minimum importance: no status-bar icon / no heads-up while the automatic monitor
            // is idle and no bubble is on screen.
            nm.createNotificationChannel(NotificationChannel("rog_fps_idle", "FPS monitor idle", NotificationManager.IMPORTANCE_MIN))
        }
    }

    private fun notification(message: String): Notification {
        // A foreground service must keep one notification, but when the automatic monitor has no
        // bubble on screen and nothing is recording, demote it to the silent minimum channel.
        val idle = !autoOverlayVisible && !isOverlayActive && !gate.isActive()
        return Notification.Builder(this, "rog_fps_idle")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("ROG MANAGER")
            .setContentText(if (idle) "FPS monitor active" else message)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        main.post {
            if (closing) return@post
            val idle = !autoOverlayVisible && !isOverlayActive && !gate.isActive()
            if (idle) {
                dismissIdleNotificationIfHidden()
                return@post
            }
            try { getSystemService(NotificationManager::class.java).notify(8703, notification(message)) } catch (_: Exception) { }
        }
    }

    private fun reloadOverlay() {
        main.post {
            val wasExpanded = expanded
            val wasRecording = gate.isActive()
            try { panel?.let { window?.removeView(it) } } catch (_: Exception) { }
            panel = null
            isOverlayActive = false
            if (Settings.canDrawOverlays(this) && (!autoOverlayMode || autoOverlayVisible)) {
                showOverlay()
                if (wasRecording) {
                    recordButton?.apply {
                        text = "■  Stop"
                        background = actionBackground(0xFF424242.toInt(), 0xFF777777.toInt())
                    }
                }
                if (wasExpanded) setBubbleExpanded(true)
            }
        }
    }

    // Automatic overlay monitoring watches the foreground app through the root daemon (dumpsys every
    // second). With the screen off there is no foreground game, so release the daemon and resume on
    // screen-on. Manual overlays and active recordings are never paused.
    @Volatile private var pausedForScreenOff = false
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (autoOverlayMode && !gate.isActive() && initialized && !closing && !pausedForScreenOff) {
                        pausedForScreenOff = true
                        worker.execute {
                            live = false
                            pollTask?.cancel(false)
                            FpsDaemon.releaseConsumer()
                            autoOverlayVisible = false
                        }
                        hideOverlay()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (pausedForScreenOff && autoOverlayMode && !closing) {
                        pausedForScreenOff = false
                        worker.execute { prepareLiveMonitor() }
                    }
                }
            }
        }
    }
    private fun registerScreenReceiverOnce() {
        if (screenReceiverRegistered) return
        screenReceiverRegistered = true
        registerReceiver(screenReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 16 (API 36) enforces startForeground() after every startForegroundService(),
        // even when closing immediately or entering idle auto-monitor mode.
        try { startForeground(8703, notification("FPS monitor active")) } catch (_: Exception) { }
        if (intent?.action != ACTION_CLOSE && intent?.action != "STOP_FPS_RECORDER") closing = false
        when (intent?.action) {
            ACTION_AUTO_MONITOR -> {
                autoOverlayMode = true
                registerScreenReceiverOnce()
                isAutoMonitorRunning = true
                overlayPrefs.edit().putBoolean("manual_overlay_visible", false).apply()
                refreshFpsTile()
                if (initialized) {
                    worker.execute { FpsDaemon.setTarget("auto") }
                    hideOverlay()
                } else initializeMonitor(showManualOverlay = false)
                if (!autoOverlayVisible && !isOverlayActive && !gate.isActive()) {
                    main.post {
                        try { stopForeground(true) } catch (_: Exception) { }
                        try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                    }
                } else {
                    updateNotification("Automatic overlay monitoring enabled")
                }
            }
            ACTION_TILE_TOGGLE -> {
                // QS is strictly an overlay visibility shortcut. It must never
                // start/stop a recording or create an FPS history session.
                autoOverlayMode = false
                autoOverlayVisible = false
                if (isOverlayActive) {
                    // Hiding the bubble is visibility-only. Never finish the active
                    // recording; reopening the bubble restores its STOP button.
                    hideOverlay()
                    if (gate.isActive()) {
                        updateNotification("FPS overlay hidden · Recording continues")
                    } else {
                        worker.execute {
                            live = false
                            pollTask?.cancel(false)
                            FpsDaemon.releaseConsumer()
                            main.post {
                                closing = true; try { stopForeground(true) } catch (_: Exception) { }
                                try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                                stopSelf()
                            }
                        }
                    }
                } else if (!Settings.canDrawOverlays(this)) {
                    overlayPrefs.edit().putBoolean("manual_overlay_visible", false).apply()
                    Toast.makeText(this, "Allow display over other apps to show FPS overlay", Toast.LENGTH_LONG).show()
                    refreshFpsTile()
                    if (!gate.isActive()) worker.execute {
                        live = false
                        pollTask?.cancel(false)
                        FpsDaemon.releaseConsumer()
                        main.post {
                            closing = true; try { stopForeground(true) } catch (_: Exception) { }
                            try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                            stopSelf()
                        }
                    }
                } else {
                    if (!initialized) initializeMonitor(showManualOverlay = true)
                    else main.post { showOverlay() }
                    updateNotification(if (gate.isActive()) "FPS overlay visible · Recording in progress" else "FPS overlay visible · Recording off")
                }
            }
            ACTION_HIDE_OVERLAY -> {
                perfMonHandoff = false
                hideOverlay()
                if (gate.isActive()) {
                    updateNotification("FPS recording continues · overlay hidden")
                } else {
                    worker.execute {
                        live = false
                        pollTask?.cancel(false)
                        pollTask = null
                        FpsDaemon.releaseConsumer()
                        main.post {
                            closing = true
                            try { stopForeground(true) } catch (_: Exception) { }
                            try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
                            stopSelf()
                        }
                    }
                }
            }
            ACTION_SHOW_OVERLAY -> {
                perfMonHandoff = intent.getBooleanExtra("from_perfmon", false)
                main.post { returnPerfMonButton?.visibility = if (expanded && perfMonHandoff) View.VISIBLE else View.GONE }
                // Same visibility path as the QS tile (single source of truth), show-only.
                autoOverlayMode = false
                autoOverlayVisible = false
                if (!Settings.canDrawOverlays(this)) {
                    overlayPrefs.edit().putBoolean("manual_overlay_visible", false).apply()
                    Toast.makeText(this, "Allow display over other apps to show FPS overlay", Toast.LENGTH_LONG).show()
                    refreshFpsTile()
                    if (!gate.isActive()) worker.execute { main.post { closing = true; try { stopForeground(true) } catch (_: Exception) { }; stopSelf() } }
                } else if (isOverlayActive) {
                    updateNotification(if (gate.isActive()) "FPS overlay visible · Recording in progress" else "FPS overlay visible")
                    refreshFpsTile()
                } else {
                    if (!initialized) initializeMonitor(showManualOverlay = true)
                    else main.post { showOverlay() }
                    updateNotification(if (gate.isActive()) "FPS overlay visible · Recording in progress" else "FPS overlay visible")
                }
            }
            ACTION_DISABLE_AUTO_MONITOR -> {
                autoOverlayMode = false
                isAutoMonitorRunning = false
                autoOverlayVisible = false
                if (gate.isActive()) {
                    // Do not discard a user-started recording when automatic launch is switched off.
                    if (Settings.canDrawOverlays(this)) main.post { reloadOverlay() }
                    updateNotification("Automatic overlay disabled · Recording continues")
                } else {
                    worker.execute {
                        live = false
                        pollTask?.cancel(false)
                        FpsDaemon.releaseConsumer()
                        main.post { stopSelf() }
                    }
                }
            }
            else -> {
                // A plain service start is the explicit manual FPS overlay path unless PerfMon hosts the REC button.
                val suppressOverlay = intent?.getBooleanExtra("no_overlay", false) == true
                if (!autoOverlayMode && (!initialized || !suppressOverlay)) initializeMonitor(showManualOverlay = !suppressOverlay)
                when (intent?.action) {
                    ACTION_RECORD -> requestStartRecording()
                    ACTION_STOP_RECORD -> requestStopRecording()
                    ACTION_CLOSE, "STOP_FPS_RECORDER" -> requestClose()
                    ACTION_RELOAD_OVERLAY -> reloadOverlay()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRecording = false
        closing = true
        // If Android or another component destroys the service while a recording is active,
        // give the serialized recorder worker one bounded chance to finalize and persist it.
        // Normal close/stop paths already finish the session, so this is a guarded fallback.
        if (gate.isActive()) {
            try {
                worker.submit { finishRecording() }.get(3, TimeUnit.SECONDS)
            } catch (e: Exception) {
                android.util.Log.e("RogManager", "Active FPS recording could not be finalized during service destruction", e)
            }
        }
        if (screenReceiverRegistered) { try { unregisterReceiver(screenReceiver) } catch (_: Exception) { } }
        live = false
        isOverlayActive = false
        isAutoMonitorRunning = false
        main.removeCallbacks(collapseBubble)
        pollTask?.cancel(true)
        worker.shutdownNow()
        try { panel?.let { window?.removeView(it) } } catch (_: Exception) { }
        panel = null
        // requestClose() refreshed the tile while the overlay still counted as active; refresh again
        // now that the state is final so the tile does not stay ACTIVE after the service is gone.
        refreshFpsTile()
        closing = true; try { stopForeground(true) } catch (_: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(8703) } catch (_: Exception) { }
        Thread { FpsDaemon.releaseConsumer() }.start()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
