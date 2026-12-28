package com.kynos88.rog.fps

import android.app.Activity
import android.content.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.kynos88.rog.FpsHistory
import com.kynos88.rog.TemperatureDisplay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FpsHistoryActivity : Activity() {
    private lateinit var selector: LinearLayout
    private lateinit var report: LinearLayout
    private lateinit var selectorScroll: View
    private lateinit var reportScroll: View
    private lateinit var historyHeader: View
    private var platformBackCallback: android.window.OnBackInvokedCallback? = null
    private var records = mutableListOf<JSONObject>()
    private var selected = 0
    private var showingDetail = false
    private val receiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { reload() } }
    private val bg = Color.rgb(10,18,28)
    private val white = Color.WHITE
    private val muted = Color.rgb(188,206,196)
    private var glassBackdropBmp: Bitmap? = null
    private var glassSoftBmp: Bitmap? = null
    private var glassPaletteIdx: Int = 2
    private var showsSystemWallpaper = false
    private var glassTintPercent: Int = 8
    private var glassRefraction: Int = 68
    private var glassDepth: Int = 165
    private var glassRimLight: Int = com.kynos88.rog.GlassSettings.DEFAULT_RIM_LIGHT
    private var glassShadow: Int = com.kynos88.rog.GlassSettings.DEFAULT_SHADOW
    private var glassCornerRadiusDp: Int = com.kynos88.rog.GlassSettings.DEFAULT_CORNER_RADIUS_DP
    private var glassVibrancy: Int = 22
    private var glassOutlinePercent: Int = 100
    private var glassPerformanceMode: Boolean = false
    private var glassIosStyle: Boolean = true
    private var glassBlurRadius: Int = 4

    private fun loadGlassPrefs() {
        val prefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
        glassPaletteIdx = prefs.getInt("glass_palette", com.kynos88.rog.GlassSettings.DEFAULT_PALETTE_INDEX).coerceIn(0, com.kynos88.rog.GLASS_PALETTES.lastIndex)
        glassTintPercent = prefs.getInt("glass_liquid_tint_percent", com.kynos88.rog.GlassSettings.DEFAULT_TINT).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_TINT)
        glassCornerRadiusDp = prefs.getInt("glass_corner_radius", com.kynos88.rog.GlassSettings.DEFAULT_CORNER_RADIUS_DP).coerceIn(4, com.kynos88.rog.GlassSettings.MAX_CORNER_RADIUS_DP)
        glassRefraction = prefs.getInt("glass_liquid_refraction", com.kynos88.rog.GlassSettings.DEFAULT_REFRACTION).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_REFRACTION)
        glassDepth = prefs.getInt("glass_liquid_depth", com.kynos88.rog.GlassSettings.DEFAULT_DEPTH).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_DEPTH)
        glassRimLight = prefs.getInt("glass_liquid_rim_light", com.kynos88.rog.GlassSettings.DEFAULT_RIM_LIGHT).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_RIM_LIGHT)
        glassVibrancy = prefs.getInt("glass_liquid_vibrancy", com.kynos88.rog.GlassSettings.DEFAULT_VIBRANCY).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_VIBRANCY)
        glassShadow = prefs.getInt("glass_liquid_shadow", com.kynos88.rog.GlassSettings.DEFAULT_SHADOW).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_SHADOW)
        glassOutlinePercent = prefs.getInt("glass_outline_percent", 40).coerceIn(0, 100)
        glassPerformanceMode = false
        glassIosStyle = true
        glassBlurRadius = prefs.getInt("glass_liquid_blur_dp", com.kynos88.rog.GlassSettings.DEFAULT_BLUR_DP).coerceIn(0, com.kynos88.rog.GlassSettings.MAX_BLUR_DP)
    }

    private fun activePalette() = com.kynos88.rog.GLASS_PALETTES[glassPaletteIdx.coerceIn(0, com.kynos88.rog.GLASS_PALETTES.lastIndex)]

    private fun loadBackdropBitmaps() {
        val tw = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val th = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val backdrop = com.kynos88.rog.RogBackdrop.load(this)
        showsSystemWallpaper = backdrop.showsSystemWallpaper
        val cropped = backdrop.bitmap
        if (cropped != null) {
            glassBackdropBmp = cropped
            glassSoftBmp = try {
                val tinyW = (tw / 14).coerceAtLeast(16)
                val tinyH = (th / 14).coerceAtLeast(16)
                val tiny = Bitmap.createScaledBitmap(cropped, tinyW, tinyH, true)
                Bitmap.createScaledBitmap(tiny, tw, th, true).also { if (tiny !== it) tiny.recycle() }
            } catch (_: Exception) { cropped }
        }
    }

    private fun applyThemedWallpaperBackground(root: View) {
        val palette = activePalette()
        if (showsSystemWallpaper) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            root.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            root.background = com.kynos88.rog.RogBackdrop.themeDrawable(this, palette, glassBackdropBmp?.takeIf { !it.isRecycled })
        }
        if (android.os.Build.VERSION.SDK_INT >= 31 && !glassPerformanceMode && glassBlurRadius > 0) {
            try {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND or android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundBlurRadius(dp(glassBlurRadius))
                window.attributes = window.attributes.apply { dimAmount = 0.12f }
            } catch (_: Exception) { }
        }
    }

    private fun glassCardDrawable(radiusDp: Int = 20, selectedTint: Boolean = false): android.graphics.drawable.Drawable {
        val content = glassBackdropBmp?.takeIf { !it.isRecycled }
        val soft = glassSoftBmp?.takeIf { !it.isRecycled } ?: content
        if (android.os.Build.VERSION.SDK_INT >= 33 && !glassPerformanceMode && content != null && soft != null) {
            val metrics = resources.displayMetrics
            return com.kynos88.rog.LiquidGlassDrawable(
                content, soft, metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
                dp(if (radiusDp >= 18) glassCornerRadiusDp else radiusDp).toFloat(),
                if (selectedTint) (glassTintPercent + 14).coerceAtMost(45) else glassTintPercent,
                if (glassIosStyle) 0xFF1A1E24.toInt() else 0xFF10161E.toInt(),
                glassRefraction, glassDepth, glassRimLight, glassVibrancy, glassShadow,
                iosStyle = glassIosStyle
            )
        }
        val p = activePalette()
        val strokeAlpha = (0x66 * glassOutlinePercent / 100).coerceIn(0x18, 0x88)
        return GradientDrawable().apply {
            setColor(if (selectedTint) Color.argb(0x70, 0x24, 0x36, 0x4A) else (p.card.firstOrNull() ?: Color.argb(0x55, 0x16, 0x22, 0x30)))
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), (p.cardStroke and 0x00FFFFFF) or (strokeAlpha shl 24))
        }
    }

    private fun invalidateGlassTree(v: View) {
        v.invalidate()
        v.background?.invalidateSelf()
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) invalidateGlassTree(v.getChildAt(i))
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    private fun rounded(color: Int, radius: Int = 16): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(0x44, 0xFF, 0xFF, 0xFF))
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "FPS History Viewer"
        loadGlassPrefs()
        loadBackdropBitmaps()
        setContentView(com.kynos88.rog.R.layout.activity_fps_history)
        val root = findViewById<View>(com.kynos88.rog.R.id.fpsHistoryRoot)
        applyThemedWallpaperBackground(root)
        applySystemInsets(root)
        historyHeader = findViewById(com.kynos88.rog.R.id.fpsHistoryHeader)
        selector = findViewById(com.kynos88.rog.R.id.sessionSelector)
        report = findViewById(com.kynos88.rog.R.id.reportContainer)
        selectorScroll = findViewById(com.kynos88.rog.R.id.sessionSelectorScroll)
        reportScroll = findViewById(com.kynos88.rog.R.id.reportScroll)
        selectorScroll.isVerticalScrollBarEnabled = false
        reportScroll.isVerticalScrollBarEnabled = false
        selectorScroll.setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(selector) }
        reportScroll.setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(report) }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, IntentFilter(FpsHistory.ACTION_UPDATED), Context.RECEIVER_NOT_EXPORTED)
            platformBackCallback = android.window.OnBackInvokedCallback { handleSystemBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                platformBackCallback!!
            )
        } else registerReceiver(receiver, IntentFilter(FpsHistory.ACTION_UPDATED))
        reload()
    }

    @Suppress("DEPRECATION")
    private fun applySystemInsets(root: View) {
        val left = root.paddingLeft
        val top = root.paddingTop
        val right = root.paddingRight
        val bottom = root.paddingBottom
        root.setOnApplyWindowInsetsListener { view, insets ->
            val insetLeft: Int
            val insetTop: Int
            val insetRight: Int
            val insetBottom: Int
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars() or
                        android.view.WindowInsets.Type.displayCutout()
                )
                insetLeft = bars.left
                insetTop = bars.top
                insetRight = bars.right
                insetBottom = bars.bottom
            } else {
                insetLeft = insets.systemWindowInsetLeft
                insetTop = insets.systemWindowInsetTop
                insetRight = insets.systemWindowInsetRight
                insetBottom = insets.systemWindowInsetBottom
            }
            view.setPadding(left + insetLeft, top + insetTop, right + insetRight, bottom + insetBottom)
            insets
        }
        root.requestApplyInsets()
    }

    private fun handleSystemBack() {
        if (showingDetail) showList() else finish()
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            platformBackCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        glassBackdropBmp?.takeIf { !it.isRecycled }?.recycle()
        glassSoftBmp?.takeIf { !it.isRecycled && it !== glassBackdropBmp }?.recycle()
        glassBackdropBmp = null
        glassSoftBmp = null
        super.onDestroy()
    }

    private fun reload() {
        val oldStart = records.getOrNull(selected)?.optLong("startMs") ?: -1L
        val history = FpsHistory.load(this)
        records = (0 until history.length()).mapNotNull { history.optJSONObject(it) }.toMutableList()
        selected = records.indexOfFirst { it.optLong("startMs") == oldStart }.takeIf { it >= 0 } ?: 0
        renderSelector()
        renderReport()
        window.decorView.post { com.kynos88.rog.RogTextTheme.apply(window.decorView, this) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.post { com.kynos88.rog.RogTextTheme.apply(window.decorView, this) }
    }

    private fun renderSelector() {
        selector.removeAllViews()
        if (records.isEmpty()) {
            selector.addView(label("No FPS sessions saved yet", 15f, white, true))
            return
        }
        records.take(7).forEachIndexed { index, obj ->
            val pkg = obj.optString("pkg", "Game")
            val avg = obj.optDouble("avg", -1.0).takeIf { it.isFinite() && it > 0.0 }
                ?.let { String.format(Locale.US, "%.1f FPS", it) } ?: "— FPS"
            val time = formatDate(obj.optLong("startMs"))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = glassCardDrawable(18, selectedTint = (index == selected && showingDetail))
                isClickable = true
                setOnClickListener { selected = index; showingDetail = true; showDetail() }
                setOnLongClickListener {
                    android.app.AlertDialog.Builder(this@FpsHistoryActivity)
                        .setTitle("Delete FPS recording?")
                        .setMessage("${appName(pkg)} · $time")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ -> FpsHistory.delete(this@FpsHistoryActivity, obj.optLong("startMs")) }
                        .show().also { dialog ->
                            dialog.window?.setBackgroundDrawable(glassCardDrawable(24))
                        }
                    true
                }
            }
            val icon = ImageView(this).apply {
                try { val pm = packageManager; val f = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES; setImageDrawable(pm.getApplicationInfo(pkg, f).loadIcon(pm)) }
                catch (_: Exception) { setImageResource(com.kynos88.rog.R.mipmap.ic_launcher) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(bg, 10); clipToOutline = true
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            info.addView(label(appName(pkg), 14f, white, true))
            info.addView(label("$time  ·  ${obj.optInt("w", 0)}×${obj.optInt("h", 0)}  ·  $avg", 11f, muted, false))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            selector.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
    }

    private fun showDetail() {
        historyHeader.visibility = View.GONE
        selectorScroll.visibility = View.GONE
        reportScroll.visibility = View.VISIBLE
        reportScroll.scrollTo(0, 0)
        renderSelector()
        renderReport()
        window.decorView.post { com.kynos88.rog.RogTextTheme.apply(window.decorView, this) }
    }

    private fun showList() {
        showingDetail = false
        historyHeader.visibility = View.VISIBLE
        reportScroll.visibility = View.GONE
        selectorScroll.visibility = View.VISIBLE
        renderSelector()
        window.decorView.post { com.kynos88.rog.RogTextTheme.apply(window.decorView, this) }
    }

    @Deprecated("Use system back dispatch")
    override fun onBackPressed() = handleSystemBack()

    private fun renderReport() {
        report.removeAllViews()
        if (records.isEmpty()) {
            report.addView(label("No FPS sessions saved yet", 16f, white, true))
            return
        }
        val obj = sanitizedForDisplay(records[selected])
        report.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        val back = TextView(this).apply {
            text = "‹  Back to FPS History"
            textSize = 14f
            setTextColor(0xFFB9D8FF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(52)
            minWidth = dp(48)
            isClickable = true
            isFocusable = true
            contentDescription = "Back to FPS History"
            setPadding(dp(12), dp(8), dp(16), dp(8))
            background = glassCardDrawable(16, selectedTint = true)
            setOnClickListener { showList() }
        }
        report.addView(back)
        report.addView(buildHeader(obj))
        report.addView(buildSummary(obj), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val fps = values(obj, "fps")
        val cpu = cpuSeries(obj)
        val gpu = values(obj, "gpuFreqs").map { if (it > 0f) it else Float.NaN }
        val cpuTemp = values(obj, "cpuTemps").map { if (it >= 0f) it / 10f else Float.NaN }
        val batteryTemp = values(obj, "temps").map { if (it >= 0f) it / 10f else Float.NaN }
        report.addView(chartCard("FPS", FpsTelemetryChartView(this, FpsTelemetryChartView.Spec.Fps(fps, obj.optDouble("refreshRate", 120.0).toFloat()), obj.optLong("activeDurationMs", fps.size * 1000L)), obj), chartParams())
        if (cpu.any { series -> series.any { it.isFinite() && it > 0f } }) report.addView(chartCard("CPU Freqs (0-7)", FpsTelemetryChartView(this, FpsTelemetryChartView.Spec.Multi("CPU Freqs (0-7)", cpu, (0..7).map { "CPU $it" }, cpuColors), obj.optLong("activeDurationMs", fps.size * 1000L)), obj), chartParams())
        if (gpu.any { it.isFinite() }) report.addView(chartCard("GPU Freq", FpsTelemetryChartView(this, FpsTelemetryChartView.Spec.Single("GPU Freq", gpu, "GPU Freq", 0xFF26A69A.toInt(), "MHz"), obj.optLong("activeDurationMs", fps.size * 1000L)), obj), chartParams())
        if (cpuTemp.any { it.isFinite() }) {
            val chart = FpsTelemetryChartView(this, FpsTelemetryChartView.Spec.Threshold(
                "CPU Temp", cpuTemp, "°C", listOf("< 50°C", "50-65°C", "> 65°C"),
                listOf(0xFF4CAF50.toInt(), 0xFFFFA726.toInt(), 0xFFEF5350.toInt()), listOf(50f, 65f)
            ), obj.optLong("activeDurationMs", fps.size * 1000L))
            report.addView(chartCard("CPU Temp", chart, obj), chartParams())
        }
        if (batteryTemp.any { it.isFinite() }) {
            val chart = FpsTelemetryChartView(this, FpsTelemetryChartView.Spec.Threshold(
                "Battery Temp", batteryTemp, "°C", listOf("< 40°C", "40-44°C", "> 44°C"),
                listOf(0xFF4CAF50.toInt(), 0xFFFFA726.toInt(), 0xFFEF5350.toInt()), listOf(40f, 44f)
            ), obj.optLong("activeDurationMs", fps.size * 1000L))
            report.addView(chartCard("Battery Temp", chart, obj), chartParams())
        }
    }


    // Recompute displayed summary from active samples so legacy saved 228+ FPS bursts
    // cannot remain as a false MAX. Stored history itself is never rewritten.
    private fun sanitizedForDisplay(source: JSONObject): JSONObject {
        val out = JSONObject(source.toString())
        val refresh = source.optDouble("refreshRate", 120.0).takeIf { it.isFinite() && it >= 30.0 } ?: 60.0
        val raw = source.optString("fps").split(',').mapNotNull { it.toFloatOrNull() }
        val cleaned = raw.map { value -> if (value.isFinite() && value > 0f && value <= refresh + 5.0) value else -1f }
        val active = cleaned.filter { it > 0f }.sorted()
        if (active.isNotEmpty()) {
            fun lowMean(percent: Double): Double {
                val count = kotlin.math.ceil(percent * active.size).toInt().coerceAtLeast(1).coerceAtMost(active.size)
                return active.take(count).average().takeIf { it.isFinite() && it > 0.0 } ?: active.first().toDouble()
            }
            val avg = active.average()
            val variance = active.sumOf { (it - avg) * (it - avg) } / active.size
            out.put("fps", cleaned.joinToString(",") { if (it > 0f) String.format(Locale.US,"%.1f",it) else "-1" })
            out.put("max", active.last().toDouble()).put("min", active.first().toDouble())
            out.put("avg", avg).put("var", variance).put("std", kotlin.math.sqrt(variance))
            out.put("p5", lowMean(.05)).put("p1", lowMean(.01)).put("p01", lowMean(.001))
            out.put("p5Method", "mean_low_percent")
            out.put("filteredSpikeCount", cleaned.count { it < 0f })
        } else {
            out.put("fps", cleaned.joinToString(",") { "-1" })
            listOf("max", "min", "avg", "var", "std", "p5", "p1", "p01").forEach { out.put(it, -1.0) }
            out.put("filteredSpikeCount", raw.size)
        }
        return out
    }

    private fun chartParams() = LinearLayout.LayoutParams(-1, dp(250)).apply { topMargin = dp(12) }
    private fun chartCard(title: String, chart: View, obj: JSONObject): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14),dp(12),dp(14),dp(10)); background = glassCardDrawable(20)
        addView(label(title, 14f, white, true))
        addView(chart, LinearLayout.LayoutParams(-1,0,1f).apply { topMargin = dp(6) })
    }

    private fun buildHeader(obj: JSONObject): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = ImageView(this).apply {
            val pkg = obj.optString("pkg")
            try { val pm = packageManager; val f = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES; setImageDrawable(pm.getApplicationInfo(pkg, f).loadIcon(pm)) } catch (_: Exception) { setImageResource(com.kynos88.rog.R.mipmap.ic_launcher) }
            background = glassCardDrawable(12); clipToOutline = true; scaleType = ImageView.ScaleType.CENTER_CROP
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(44),dp(44)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10),0,dp(4),0) }
        titleCol.addView(label(appName(obj.optString("pkg")),16f,white,true))
        titleCol.addView(label(formatDate(obj.optLong("startMs")),12f,muted,false))
        row.addView(titleCol, LinearLayout.LayoutParams(0,-2,1f))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val buttons = LinearLayout(this).apply { gravity = Gravity.END }
        buttons.addView(actionIconButton(com.kynos88.rog.R.drawable.ic_fps_share, "Share") { shareReport() })
        buttons.addView(actionIconButton(com.kynos88.rog.R.drawable.ic_fps_save, "Save") { saveReport() }.apply { (layoutParams as? LinearLayout.LayoutParams)?.let { it.marginStart = dp(6) } })
        actions.addView(buttons)
        actions.addView(label("Res : ${obj.optInt("w",0)}x${obj.optInt("h",0)}",11f,muted,false))
        row.addView(actions)
        return row
    }

    private fun actionIconButton(iconRes: Int, desc: String, action: () -> Unit) = ImageView(this).apply {
        setImageResource(iconRes)
        contentDescription = desc
        scaleType = ImageView.ScaleType.CENTER
        background = glassCardDrawable(12)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
    }

    private fun actionButton(glyph: String, desc: String, action: () -> Unit) = TextView(this).apply {
        text = glyph; contentDescription = desc; textSize = 20f; gravity = Gravity.CENTER; setTextColor(white)
        background = glassCardDrawable(12); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(40),dp(36))
    }

    private fun buildSummary(obj: JSONObject): LinearLayout {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(10)); background = glassCardDrawable(20) }
        val battMax = values(obj, "temps").filter { it >= 0f }.maxOrNull()?.let { it / 10.0 }
            ?: obj.optDouble("tmax", -1.0)
        val cpuMax = values(obj, "cpuTemps").filter { it >= 0f }.maxOrNull()?.let { it / 10.0 } ?: -1.0
        val power = obj.optDouble("pavg", -1.0)
        val stdDev = obj.optDouble("std", -1.0).takeIf { it.isFinite() && it >= 0.0 }
            ?: obj.optDouble("var", -1.0).takeIf { it.isFinite() && it >= 0.0 }?.let { kotlin.math.sqrt(it) }
            ?: -1.0
        val rows = listOf(
            listOf("MAX" to metric(obj,"max","FPS"), "MIN" to metric(obj,"min","FPS"), "AVERAGE" to metric(obj,"avg","FPS"), "STD DEV" to metricValue(stdDev,"FPS")),
            buildList {
                add("5% Low" to metric(obj,"p5","FPS"))
                if (battMax >= 0.0) add("Batt" to "${metricTemperature(battMax)} MAX")
                if (power >= 0.0) add("Power" to metricValue(power,"W"))
                if (cpuMax >= 0.0) add("CPU" to "${metricTemperature(cpuMax)} MAX")
            }
        )
        rows.forEach { row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { pair ->
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(3),dp(5),dp(3),dp(5)) }
                col.addView(label(pair.first.uppercase(Locale.US),9f,muted,true))
                col.addView(label(pair.second,16f,white,true))
                line.addView(col, LinearLayout.LayoutParams(0,-2,1f))
            }
            card.addView(line)
        }
        val optional = mutableListOf<String>()
        if (obj.optDouble("p1",-1.0) > 0) optional += "1% Low ${metric(obj,"p1","FPS")}"
        if (obj.optDouble("p01",-1.0) > 0) optional += "0.1% Low ${metric(obj,"p01","FPS")}"
        if (obj.optLong("jankFrames",-1L) >= 0) optional += "Jank ${obj.optLong("jankFrames")}"
        if (obj.optLong("dropFrames",-1L) >= 0) optional += "Dropped ${obj.optLong("dropFrames")}"
        if (optional.isNotEmpty()) card.addView(label(optional.joinToString("   ·   "),10f,muted,false))
        return card
    }

    private fun metric(obj: JSONObject,key: String,unit: String) = metricValue(obj.optDouble(key,-1.0),unit)
    private fun metricValue(value: Double, unit: String): String = if (value.isFinite() && value >= 0.0) String.format(Locale.US,"%.1f %s",value,unit) else "—"
    private fun metricTemperature(celsius: Double): String = if (celsius.isFinite() && celsius >= 0.0) TemperatureDisplay.format(this, celsius) else "—"
    private fun label(text: String,size: Float,color: Int,bold: Boolean) = TextView(this).apply { this.text=text; textSize=size; setTextColor(color); if (bold) typeface=Typeface.DEFAULT_BOLD }
    private fun values(obj: JSONObject,key: String): List<Float> = obj.optString(key).split(',').mapNotNull { it.toFloatOrNull() }
    private fun cpuSeries(obj: JSONObject): List<List<Float>> {
        val rows = obj.optString("cpuFreqs").split(';')
        return (0..7).map { core -> rows.map { row ->
            val value = row.split(',').getOrNull(core)?.toFloatOrNull() ?: Float.NaN
            if (value > 0f) value / 1000f else Float.NaN
        } }
    }
    private fun appName(pkg: String): String = try { val f = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES; packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, f)).toString() } catch (_: Exception) { pkg.substringAfterLast('.') }
    private fun formatDate(ms: Long): String = if (ms > 0) SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US).format(Date(ms)) else "Waktu is unavailable"

    private fun renderReportBitmap(): Bitmap {
        val width = report.width.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - dp(28))
        report.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        report.layout(0,0,width,report.measuredHeight)
        return Bitmap.createBitmap(width.coerceAtLeast(1),report.measuredHeight.coerceAtLeast(1),Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            c.drawColor(bg)
            report.draw(c)
        }
    }
    private fun saveReport() = exportReport(false)
    private fun shareReport() = exportReport(true)
    private fun exportReport(share: Boolean) {
        var uri: Uri? = null
        try {
            val bitmap = renderReportBitmap()
            val name = "FPS_Report_${records[selected].optLong("startMs")}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME,name); put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                if (android.os.Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/ROG_MANAGER")
            }
            uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("MediaStore failed")
            contentResolver.openOutputStream(uri!!)?.use { if (!bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) error("PNG failed") } ?: error("Stream is unavailable")
            bitmap.recycle()
            if (share) {
                val intent = Intent(Intent.ACTION_SEND).apply { type="image/png"; putExtra(Intent.EXTRA_STREAM,uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                startActivity(Intent.createChooser(intent,"Bagikan laporan FPS"))
            } else Toast.makeText(this,"Report saved to Pictures/ROG_MANAGER",Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            uri?.let { try { contentResolver.delete(it,null,null) } catch (_: Exception) {} }
            Toast.makeText(this,"Failed: ${e.message}",Toast.LENGTH_LONG).show()
        }
    }

    companion object { private val cpuColors = listOf(0xFF42A5F5.toInt(),0xFFAB47BC.toInt(),0xFFFFA726.toInt(),0xFF26C6DA.toInt(),0xFFEF5350.toInt(),0xFF9CCC65.toInt(),0xFF7E57C2.toInt(),0xFFFFEE58.toInt()) }
}
