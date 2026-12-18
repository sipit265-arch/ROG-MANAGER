package com.kynos88.rog

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import java.util.Locale
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Independent draggable performance overlay. FPS recording remains owned by FpsRecorderService. */
class PerfMonService : Service() {
    companion object {
        const val ACTION_START = "com.kynos88.rog.PERFMON_START"
        const val ACTION_STOP = "com.kynos88.rog.PERFMON_STOP"
        const val PREFS = "rog_perfmon"
        const val MODE_MANUAL = "manual"
        const val MODE_AUTOMATIC = "automatic"
        @Volatile var isActive = false
    }
    private val main = Handler(Looper.getMainLooper())
    // Sensor sampling and root dashboard reads run independently of the main thread.
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val dashWorker = Executors.newSingleThreadScheduledExecutor()
    private var task: ScheduledFuture<*>? = null
    private var dashTask: ScheduledFuture<*>? = null
    // True while the HUD is (or is about to be) visible. The root dashboard read only runs then.
    @Volatile private var hudWanted = false
    @Volatile private var screenOn = true
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> pauseForScreenOff()
                Intent.ACTION_SCREEN_ON -> resumeForScreenOn()
            }
        }
    }
    private fun pauseForScreenOff() {
        screenOn = false
        hudWanted = false
        task?.cancel(false); task = null
        dashTask?.cancel(false); dashTask = null
        TelemetryIpc.stopConsumer("perfmon")
        main.post { hideHudWindow() }
    }
    private fun resumeForScreenOn() {
        screenOn = true
        hudWanted = isManualMode()
        if (hudWanted && Settings.canDrawOverlays(this)) main.post { showWindow() }
        if (task == null) scheduleSampler()
        if (dashTask == null) scheduleDashboardRefresh()
    }
    @Volatile private var lastMetricsText: String = "Reading sensors…"
    @Volatile private var hudCollapsed: Boolean = false
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var content: TextView? = null
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private fun isManualMode(): Boolean = prefs.getString("display_mode", MODE_AUTOMATIC) == MODE_MANUAL
    private fun shouldDisplayWindow(gameForeground: Boolean): Boolean = isManualMode() || gameForeground
    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()

    override fun onCreate() {
        super.onCreate()
        val channel = "rog_perfmon"
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "PerfMon", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel) else Notification.Builder(this)
        startForeground(8704, notification.setContentTitle("ROG Manager PerfMon").setContentText("Performance monitoring active")
            .setSmallIcon(android.R.drawable.ic_menu_info_details).build())
        TelemetryIpc.start(this)
        registerReceiver(screenReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
        screenOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        if (screenOn) {
            // Manual mode is user-directed and must not wait for game/telemetry detection.
            hudWanted = isManualMode()
            if (hudWanted && Settings.canDrawOverlays(this)) main.post { showWindow() }
            scheduleDashboardRefresh()
            scheduleSampler()
        }
    }

    private fun scheduleDashboardRefresh() {
        dashTask?.cancel(false)
        dashTask = dashWorker.scheduleWithFixedDelay({
            // The dashboard snapshot is a root read; only pay for it while a game HUD is wanted.
            if (!hudWanted) return@scheduleWithFixedDelay
            try {
                val fresh = DeviceDashboardReader.read(applicationContext)
                dashCache = fresh
                dashCacheAt = System.currentTimeMillis()
            } catch (_: Exception) { /* keep previous snapshot until it expires */ }
        }, 0, 2000L, TimeUnit.MILLISECONDS)
    }

    /**
     * Uses the same fresh foreground telemetry stream as the FPS recorder. Only packages explicitly
     * classified by PackageManager as games may display the floating HUD; stale/background samples
     * and unknown package categories fail closed (HUD hidden).
     */
    private fun isGameForeground(): Boolean {
        val snap = TelemetryIpc.latest() ?: return false
        if (System.currentTimeMillis() - (snap.timestampMs ?: 0L) > 5_000L) return false
        if (snap.line.substringBefore("|").equals("bg", ignoreCase = true)) return false
        val pkg = snap.pkg.takeIf { it.isNotBlank() && it != "auto" && it != "-" } ?: return false
        // Apps the owner explicitly selected under FPS → Overlay settings count as games too: many
        // games never declare ApplicationInfo.CATEGORY_GAME, so the HUD would otherwise never appear.
        val selected = getSharedPreferences("rog_fps_overlay", Context.MODE_PRIVATE).getStringSet("auto_overlay_packages", emptySet()) ?: emptySet()
        if (pkg in selected) return true
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            Build.VERSION.SDK_INT < 26 || info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME
        } catch (_: Exception) { false }
    }

    private fun hideHudWindow() {
        val current = panel ?: return
        try { wm?.removeView(current) } catch (_: Exception) { }
        panel = null
        content = null
        isActive = false
    }

    private fun scheduleSampler() {
        task?.cancel(false)
        task = worker.scheduleWithFixedDelay({
            try {
                if (!screenOn) return@scheduleWithFixedDelay
                TelemetryIpc.heartbeat("perfmon")
                val gameForeground = isGameForeground()
                // Manual mode is independent of foreground/game classification. Automatic mode
                // remains game-scoped and hides the panel as soon as the game is no longer foreground.
                val shouldShow = shouldDisplayWindow(gameForeground)
                hudWanted = shouldShow
                // In automatic mode, avoid the root/sysfs metric work outside a game. Manual mode
                // continues sampling wherever the user chose to display the panel.
                val line = if (shouldShow) buildMetrics() else lastMetricsText
                if (shouldShow) lastMetricsText = line
                main.post {
                    if (shouldShow) {
                        if (panel == null && Settings.canDrawOverlays(this)) showWindow()
                        content?.text = line
                    } else {
                        hideHudWindow()
                    }
                }
            } catch (e: Exception) { android.util.Log.w("RogBattery", "PerfMon sample failed", e) }
        }, 0, prefs.getLong("interval_ms", 1000L).coerceIn(500L, 5000L), TimeUnit.MILLISECONDS)
    }

    private var peakGpuTemp: Int? = null
    private var peakBatteryTemp: Int? = null
    @Volatile private var dashCache: DeviceDashboardSnapshot? = null
    @Volatile private var dashCacheAt = 0L
    /**
     * Last root-backed dashboard snapshot, refreshed on dashWorker every 2 s. Never blocks the sampler;
     * null before the first read and after it goes stale (>10 s), so the UI shows N/A instead of old numbers.
     */
    private fun dashboardSnapshot(): DeviceDashboardSnapshot? =
        dashCache?.takeIf { System.currentTimeMillis() - dashCacheAt <= 10_000L }

    private fun buildMetrics(): String {
        val rows = mutableListOf<String>()
        val showCpu = prefs.getBoolean("show_cpus", true)
        val showGpu = prefs.getBoolean("show_gpu", true)
        val showRam = prefs.getBoolean("show_ram", true)
        // FPS and frame-time belong to the dedicated FPS Recorder, not PerfMon.
        if (showCpu) {
            val cores = DeviceDashboardReader.readLiveFrequencies().cpuMhzByIndex.toSortedMap()
            // Use the dashboard's complete CPU topology for cluster membership. The live
            // frequency map may omit a core when the kernel only exposes a max-cap mirror;
            // that must not hide its load row or remove the LITTLE/BIG/PRIME group.
            val dash = dashboardSnapshot()
            val dashCores = dash?.cpuCores.orEmpty()
            val cpuIds = (dashCores.map { it.index }.ifEmpty { cores.keys.toList() }).distinct().sorted()
            val clusterByCpu = dashCores.associate { it.index to it.cluster }
            val loads = dashCores.mapNotNull { c -> c.loadPercent?.let { c.index to it } }.toMap()
            val policyRoot = File("/sys/devices/system/cpu/cpufreq")
            val policies = policyRoot.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("policy") }
                .sortedBy { dir -> try { File(dir, "cpuinfo_max_freq").readText().trim().toLongOrNull() ?: Long.MAX_VALUE } catch (_: Exception) { Long.MAX_VALUE } }
            fun clusterFor(id: Int): String {
                val rank = policies.indexOfFirst { dir ->
                    val raw = try { File(dir, "related_cpus").readText().trim().ifBlank { File(dir, "affected_cpus").readText().trim() } } catch (_: Exception) { "" }
                    raw.split(Regex("[,\\s]+" )).any { token ->
                        val range = token.split('-', limit = 2)
                        if (range.size == 2) { val a = range[0].toIntOrNull(); val b = range[1].toIntOrNull(); a != null && b != null && id in a..b }
                        else token.toIntOrNull() == id
                    }
                }
                return when {
                    rank < 0 -> "CPU"
                    policies.size <= 1 -> "CPU"
                    policies.size == 2 -> if (rank == 0) "LITTLE" else "BIG"
                    policies.size == 3 -> listOf("LITTLE", "BIG", "PRIME")[rank]
                    else -> "CLUSTER ${rank + 1}"
                }
            }
            val byCluster = cpuIds.groupBy { id -> clusterByCpu[id]?.takeIf { it.isNotBlank() && it != "CPU" } ?: clusterFor(id) }
            rows += "CPU"
            if (prefs.getBoolean("collapse_clusters", true)) {
                byCluster.forEach { (cluster, ids) ->
                    rows += "$cluster"
                    if (prefs.getBoolean("show_current_per_core", true) || prefs.getBoolean("show_load_per_core", false)) {
                        ids.forEach { id ->
                            val frequency = if (prefs.getBoolean("show_current_per_core", true)) cores[id]?.let { "${it} MHz" } ?: "N/A" else "—"
                            val load = if (prefs.getBoolean("show_load_per_core", false)) " · Load ${loads[id]?.let { "$it%" } ?: "N/A"}" else ""
                            rows += "  CPU$id $frequency$load"
                        }
                    } else {
                        val values = ids.mapNotNull { cores[it] }
                        val average = values.takeIf { it.isNotEmpty() }?.average()?.toInt()
                        rows += "  Average: ${average?.let { "$it MHz" } ?: "N/A"}"
                    }
                }
            } else {
                cpuIds.forEach { id ->
                    val mhz = cores[id]
                    val frequency = if (prefs.getBoolean("show_current_per_core", true)) mhz?.let { "${it} MHz" } ?: "N/A" else "—"
                    val load = if (prefs.getBoolean("show_load_per_core", false)) " · Load ${loads[id]?.let { "$it%" } ?: "N/A"}" else ""
                    rows += "CPU$id $frequency$load"
                }
            }
        }
        val snap = TelemetryIpc.latest()
        if (showGpu) {
            // GPU sysfs is denied to the app UID on some enforcing ROMs. Consume the
            // already-rooted daemon telemetry snapshot instead of probing KGSL directly.
            val gpuField = snap?.fields?.get("gpu_mhz")
            val freq = gpuField?.takeIf { it.valid }?.value?.toIntOrNull()?.takeIf { it > 0 }
            rows += "GPU ${freq?.let { "$it MHz" } ?: "N/A"}"
            rows += "GPU Load ${dashboardSnapshot()?.gpuLoad?.let { "$it%" } ?: "N/A"}"
        }
        if (showRam) {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo(); am.getMemoryInfo(info)
            val total = info.totalMem / 1_048_576L; val used = (info.totalMem - info.availMem).coerceAtLeast(0L) / 1_048_576L
            rows += "RAM $used / $total MiB"
        }
        // Schema-2 telemetry publishes each sensor as a named, validated field. The legacy
        // fps_line positional columns do not contain GPU temperature; indexing them made
        // GPU temp permanently N/A and coupled sensor parsing to the FPS line format.
        fun sensorC(name: String): Int? = snap?.fields?.get(name)
            ?.takeIf { it.valid }
            ?.value?.toDoubleOrNull()
            ?.takeIf { it in 0.0..150.0 }
            ?.toInt()
        val gpuTemp = sensorC("gpu_temp")
        // CPU temperature (hottest CPU thermal zone as published by the rooted collectors).
        // Prefer the shared dashboard snapshot, then the daemon telemetry field; never invent a value.
        val cpuTemp = dashboardSnapshot()?.cpuTempC?.takeIf { it in 1.0..150.0 }?.toInt() ?: sensorC("cpu_temp")
        val batteryTemp = try {
            val sticky = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = sticky?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (raw in 50..850) raw / 10 else null
        } catch (_: Exception) { null }
        peakGpuTemp = listOfNotNull(peakGpuTemp, gpuTemp).maxOrNull()
        peakBatteryTemp = listOfNotNull(peakBatteryTemp, batteryTemp).maxOrNull()
        if (prefs.getBoolean("show_cpu_temp", true)) rows += "CPU temp (max) ${cpuTemp?.let { "${it}°C" } ?: "N/A"}"
        if (prefs.getBoolean("show_gpu_temp", true)) rows += "GPU temp ${gpuTemp?.let { "${it}°C" } ?: "N/A"}"
        if (prefs.getBoolean("show_battery_temp", false)) rows += "Battery temp ${batteryTemp?.let { "${it}°C" } ?: "N/A"}"
        val powerW = try {
            val sticky = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val mv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
            val ua = (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (mv in 2500..5500 && ua != Int.MIN_VALUE) kotlin.math.abs(mv.toDouble() * ua.toDouble()) / 1_000_000_000.0 else null
        } catch (_: Exception) { null }
        rows += "Power ${powerW?.let { String.format(Locale.US, "%.1f W", it) } ?: "N/A"}"
        val detail = rows.joinToString("\n").ifBlank { "No components selected" }
        if (prefs.getString("hud_layout", "detail") == "mini") {
            val preferred = listOf("CPU\n", "LITTLE", "BIG", "PRIME", "GPU ", "RAM ", "CPU temp", "Power ")
            return rows.filter { row -> preferred.any { row.startsWith(it) } }.distinct().joinToString("  ·  ").ifBlank { "CPU N/A  ·  GPU N/A" }
        }
        return detail
    }

    private fun showWindow() {
        if (panel != null) return
        if (!Settings.canDrawOverlays(this)) {
            android.util.Log.w("RogBattery", "PerfMon window not shown: overlay permission is missing")
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val alpha = prefs.getInt("opacity", 90).coerceIn(25, 100)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply { setColor(Color.argb(alpha * 255 / 100, 13, 27, 40)); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x9979E8DA.toInt()) }
            elevation = dp(8).toFloat()
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dragHandle = TextView(this).apply { text = "PERFMON  ⠿"; textSize = 11f; setTextColor(0xFF19E6BD.toInt()); setPadding(dp(2), dp(2), dp(8), dp(4)); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        lateinit var contentScroll: ScrollView
        var windowParams: WindowManager.LayoutParams? = null
        val configuredHeight = prefs.getInt("height_dp", 210).coerceIn(90, 500)
        val visibilityToggle = TextView(this).apply {
            text = if (hudCollapsed) "SHOW" else "HIDE"
            textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFF19E6BD.toInt())
            setPadding(dp(7), dp(4), dp(7), dp(4))
            contentDescription = "Hide or show Game HUD metrics"
            setOnClickListener {
                hudCollapsed = !hudCollapsed
                text = if (hudCollapsed) "SHOW" else "HIDE"
                contentScroll.visibility = if (hudCollapsed) View.GONE else View.VISIBLE
                (contentScroll.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.height = if (hudCollapsed) 0 else 0
                    lp.weight = if (hudCollapsed) 0f else 1f
                    contentScroll.layoutParams = lp
                }
                contentScroll.requestLayout()
                windowParams?.let { lp ->
                    lp.height = dp(if (hudCollapsed) 42 else configuredHeight)
                    try { wm?.updateViewLayout(box, lp) } catch (_: Exception) { }
                }
            }
        }
        val layoutToggle = TextView(this).apply {
            text = if (prefs.getString("hud_layout", "detail") == "mini") "DETAIL" else "MINI"
            textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFF19E6BD.toInt())
            setPadding(dp(7), dp(4), dp(7), dp(4))
            contentDescription = "Toggle Game HUD Mini or Detail layout"
            setOnClickListener {
                val next = if (prefs.getString("hud_layout", "detail") == "mini") "detail" else "mini"
                prefs.edit().putString("hud_layout", next).apply()
                text = if (next == "mini") "DETAIL" else "MINI"
                content?.text = lastMetricsText
            }
        }
        val close = TextView(this).apply {
            text = "×"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(8), 0); contentDescription = "Close PerfMon overlay"
            setOnClickListener { prefs.edit().putBoolean("enabled", false).apply(); stopSelf() }
        }
        header.addView(dragHandle); header.addView(visibilityToggle); header.addView(layoutToggle); header.addView(close); box.addView(header)
        content = TextView(this).apply { text = "Reading sensors…"; textSize = 11f; setTextColor(Color.WHITE); setLineSpacing(dp(2).toFloat(), 1f); setPadding(0, dp(3), 0, dp(3)) }
        contentScroll = ScrollView(this).apply { isFillViewport = true; visibility = if (hudCollapsed) View.GONE else View.VISIBLE; addView(content) }
        box.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, if (hudCollapsed) 0f else 1f))
        val width = prefs.getInt("width_dp", 190).coerceIn(120, 360)
        val params = WindowManager.LayoutParams(dp(width), dp(if (hudCollapsed) 42 else configuredHeight), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = prefs.getInt("x", dp(12)).coerceAtLeast(0); y = prefs.getInt("y", dp(90)).coerceAtLeast(0)
        }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        dragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = event.rawX; sy = event.rawY; ox = params.x; oy = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (ox + event.rawX - sx).toInt().coerceAtLeast(0); params.y = (oy + event.rawY - sy).toInt().coerceAtLeast(0)
                    try { wm?.updateViewLayout(box, params) } catch (_: Exception) { }; true
                }
                MotionEvent.ACTION_UP -> { prefs.edit().putInt("x", params.x).putInt("y", params.y).apply(); true }
                else -> true
            }
        }
        windowParams = params
        try {
            wm?.addView(box, params)
            panel = box
            isActive = true
            android.util.Log.i("RogBattery", "PerfMon window attached; mode=${prefs.getString("display_mode", MODE_AUTOMATIC)}")
        } catch (e: Exception) {
            panel = null; content = null; isActive = false
            android.util.Log.e("RogBattery", "PerfMon window failed to attach", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.edit().putBoolean("enabled", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START) {
            if (screenOn) {
                val manual = isManualMode()
                hudWanted = manual
                main.post {
                    // Do not tear down/re-add an already attached panel on repeated START/resume.
                    if (manual) showWindow()
                    else if (isGameForeground()) showWindow()
                }
                scheduleDashboardRefresh()
                scheduleSampler()
            }
        }
        return START_STICKY
    }
    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        task?.cancel(true); task = null; dashTask?.cancel(true); dashTask = null
        worker.shutdownNow(); dashWorker.shutdownNow()
        try { panel?.let { wm?.removeView(it) } } catch (_: Exception) { }
        panel = null; content = null; isActive = false
        TelemetryIpc.stopConsumer("perfmon")
        // Explicitly clear the foreground panel notification when PerfMon is no longer in use.
        try { stopForeground(true) } catch (_: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(8704) } catch (_: Exception) { }
        super.onDestroy()
    }
    private fun Long?.orZero(): Long = this ?: 0L
    override fun onBind(intent: Intent?) = null
}
