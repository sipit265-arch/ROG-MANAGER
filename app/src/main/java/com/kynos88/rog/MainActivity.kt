package com.kynos88.rog

import com.kynos88.rog.R

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Shader
import android.net.Uri
import android.app.WallpaperManager
import android.app.Dialog
import android.app.AlertDialog
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

import android.widget.NumberPicker
import android.widget.RadioGroup
import android.widget.RadioButton
import android.widget.ProgressBar
import android.service.quicksettings.TileService

// Palet tema glass. Setiap palet dipakai untuk latar, glow, kartu, dan tombol terpilih.
// Warna glow ditulis tanpa alpha; alpha 0x66 -> 0x00 dibuat di glassAppBackground.
internal class GlassPalette(
    val name: String,
    val base: IntArray,
    val glowA: Int,
    val glowB: Int,
    val card: IntArray,
    val cardStroke: Int,
    val selected: IntArray,
    val selectedStroke: Int,
    val dots: Int = 0,
    val wallpaperResId: Int = 0,
)

private object GlassBackdropMemory {
    @Volatile var key: String = ""
    @Volatile var base: Bitmap? = null
    @Volatile var shader: Bitmap? = null
    @Volatile var systemAvailable: Boolean = false
}

/** Last good telemetry handed from a destroyed Activity to its recreate() successor (Glass Studio Apply, theme rebuild). */
private object TelemetryCarryOver {
    @Volatile var at = 0L
    @Volatile var thermals: ThermalSnapshot? = null
    @Volatile var sensors: BatterySensorSnapshot? = null
    @Volatile var dashboard: DeviceDashboardSnapshot? = null
}

internal val GLASS_PALETTES = listOf(
    GlassPalette(
        name = "Cyan Swirl",
        base = intArrayOf(0x33041019, 0x22081E2E, 0x330B2A3D),
        glowA = 0x06B6D4,
        glowB = 0x38BDF8,
        card = intArrayOf(0x28FFFFFF, 0x1E06B6D4, 0x260F172A),
        cardStroke = 0x59BAE6FD,
        selected = intArrayOf(0xCC0891B2.toInt(), 0xCC0284C7.toInt()),
        selectedStroke = 0xAACFFAFE.toInt(),
        wallpaperResId = R.drawable.wp_cyan_swirl,
    ),
    GlassPalette(
        name = "Neon Drops",
        base = intArrayOf(0x33140824, 0x221E1038, 0x330C223D),
        glowA = 0xEC4900.toInt(),
        glowB = 0x38BDF8,
        card = intArrayOf(0x2AFFFFFF, 0x22EC4900, 0x283B82F6),
        cardStroke = 0x59FBCFE8,
        selected = intArrayOf(0xCCDB2777.toInt(), 0xCC2563EB.toInt()),
        selectedStroke = 0xAAFCE7F3.toInt(),
        wallpaperResId = R.drawable.wp_neon_drops,
    ),
    GlassPalette(
        name = "Water Splash",
        base = intArrayOf(0x2E0A1936, 0x221A1B4B, 0x2E072540),
        glowA = 0x3B82F6,
        glowB = 0xA855F7.toInt(),
        card = intArrayOf(0x2AFFFFFF, 0x223B82F6, 0x287C3AED),
        cardStroke = 0x59DBEAFE,
        selected = intArrayOf(0xCC2563EB.toInt(), 0xCC7C3AED.toInt()),
        selectedStroke = 0xAAE0E7FF.toInt(),
        wallpaperResId = R.drawable.wp_water_splash,
    ),
    GlassPalette(
        name = "Abstract Silk",
        base = intArrayOf(0x36141824, 0x26241E2E, 0x3610222B),
        glowA = 0xFB923C.toInt(),
        glowB = 0x38BDF8,
        card = intArrayOf(0x30101828, 0x26FB923C, 0x280284C7),
        cardStroke = 0x59FED7AA,
        selected = intArrayOf(0xCCEA580C.toInt(), 0xCC0284C7.toInt()),
        selectedStroke = 0xAAFFEDD5.toInt(),
        wallpaperResId = R.drawable.wp_abstract_silk,
    ),
    GlassPalette(
        name = "Glass Spheres",
        base = intArrayOf(0x2E0D1B3E, 0x22172C5C, 0x2E0A1633),
        glowA = 0x60A5FA,
        glowB = 0x38BDF8,
        card = intArrayOf(0x2AFFFFFF, 0x2260A5FA, 0x281D4ED8),
        cardStroke = 0x59BFDBFE,
        selected = intArrayOf(0xCC2563EB.toInt(), 0xCC0284C7.toInt()),
        selectedStroke = 0xAADBEAFE.toInt(),
        wallpaperResId = R.drawable.wp_glass_spheres,
    ),
    GlassPalette(
        name = "Frosted Cards",
        base = intArrayOf(0x2E0B0D36, 0x221D1147, 0x2E08244A),
        glowA = 0xEC4900.toInt(),
        glowB = 0x3B82F6,
        card = intArrayOf(0x2AFFFFFF, 0x22A855F7, 0x283B82F6),
        cardStroke = 0x59E9D5FF,
        selected = intArrayOf(0xCC9333EA.toInt(), 0xCC2563EB.toInt()),
        selectedStroke = 0xAAF3E8FF.toInt(),
        wallpaperResId = R.drawable.wp_frosted_cards,
    ),
    GlassPalette(
        name = "Green Leaf Drop",
        base = intArrayOf(0x2E061C0E, 0x220E331A, 0x2E144724),
        glowA = 0x22C55E,
        glowB = 0x84CC16,
        card = intArrayOf(0x2AFFFFFF, 0x2222C55E, 0x2815803D),
        cardStroke = 0x59BBF7D0,
        selected = intArrayOf(0xCC16A34A.toInt(), 0xCC65A30D.toInt()),
        selectedStroke = 0xAADCFCE7.toInt(),
        wallpaperResId = R.drawable.wp_green_leaf_drop,
    ),
    GlassPalette(
        name = "Blue Waves",
        base = intArrayOf(0x2E071938, 0x220D2B5E, 0x2E123B7D),
        glowA = 0x3B82F6,
        glowB = 0x06B6D4,
        card = intArrayOf(0x2AFFFFFF, 0x223B82F6, 0x281D4ED8),
        cardStroke = 0x5993C5FD,
        selected = intArrayOf(0xCC2563EB.toInt(), 0xCC0891B2.toInt()),
        selectedStroke = 0xAADBEAFE.toInt(),
        wallpaperResId = R.drawable.wp_blue_waves,
    ),
    GlassPalette(
        name = "System Wallpaper",
        base = intArrayOf(0x00000000, 0x00000000, 0x00000000),
        glowA = 0x00000000,
        glowB = 0x00000000,
        card = intArrayOf(0x12FFFFFF, 0x08FFFFFF, 0x06FFFFFF),
        cardStroke = 0x44FFFFFF,
        selected = intArrayOf(0x22FFFFFF, 0x12FFFFFF),
        selectedStroke = 0x66FFFFFF,
    ),
)

class MainActivity : Activity() {
    private lateinit var batteryManager: BatteryManager
    private lateinit var monitorPreferences: BatteryMonitorPreferences
    private lateinit var sessionEngine: BatterySessionEngine
    private lateinit var content: LinearLayout
    private lateinit var rootStatus: TextView
    private lateinit var moduleStatus: TextView
    private var rootRefreshSpinner: ProgressBar? = null
    private var netRefreshSpinner: ProgressBar? = null
    private val netRefreshBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var rogThermalSwitchRef: Switch? = null
    private var rogThermalStatusRef: TextView? = null
    private val thermalPollBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lastThermalPoll = 0L
    private var thermalRetried = false
    @Volatile private var lastRogData: Map<String, String>? = null
    @Volatile private var dashboardFreshAt = 0L
    @Volatile private var modeAppliedAtMs = 0L
    private var lastGpuActual: String? = null
    private var zramMissStreak = 0
    private lateinit var rogStatus: TextView
    private val rogModeButtons = linkedMapOf<String, View>()
    private lateinit var fastStatus: TextView
    private var netSwitcherStatus: TextView? = null
    private var netSwitcherShowSystemApps: Boolean = false
    private var headerVersionText: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val glassWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val glassBackdropGeneration = AtomicLong(0L)
    @Volatile private var glassBackdropBitmap: Bitmap? = null
    @Volatile private var glassShaderBackdropBitmap: Bitmap? = null
    @Volatile private var glassSystemWallpaperAvailable = false
    private var glassStudioPreviewUpdate: (() -> Unit)? = null
    private var glassStudioWallpaperPicked: (() -> Unit)? = null
    private var glassStudioBackdropLabel: TextView? = null
    private var glassStudioPendingWallpaperPath: String? = null
    private val rootBusy = AtomicBoolean(false)
    @Volatile private var activityDestroyed = false
    @Volatile private var activityResumed = false
    private val bridgeBusy = AtomicBoolean(false)
    private val netSwitcherUiBusy = AtomicBoolean(false)
    private val rootInstallBusy = AtomicBoolean(false)
    @Volatile private var rootValues: Map<String, String> = emptyMap()
    private var lastRootPoll = 0L
    // The UI is English-only; keep the legacy language preference ignored for existing installs.
    private fun en(legacyId: String, english: String): String = english
    private fun englishText(value: String): String = UiLocalization.toEnglish(this, value)

    // Pembacaan sensor (bisa memanggil su) dilakukan di worker, UI hanya membaca hasil terakhir.
    private val sensorWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val dashboardWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    // Isolated clock sampler: never waits behind the full root/dumpsys dashboard read.
    private val frequencyWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val thermalWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val thermalBusy = AtomicBoolean(false)
    @Volatile private var latestThermals: ThermalSnapshot = ThermalSnapshot()
    private val frequencyBusy = AtomicBoolean(false)
    @Volatile private var frequencyLastRefresh = 0L
    private val sensorBusy = AtomicBoolean(false)
    @Volatile private var latestSensors: BatterySensorSnapshot = BatterySensorSnapshot()
    private var lastMetricRows: List<Pair<String, String>> = emptyList()
    @Volatile private var dashboardSnapshot = DeviceDashboardSnapshot()
    private val dashboardBusy = AtomicBoolean(false)
    private val dashboardRefreshRequested = AtomicBoolean(false)
    @Volatile private var dashboardLastRefresh = 0L
    private lateinit var dashboardContent: LinearLayout
    private val dashboardCardSignatures = mutableMapOf<String, String>()
    private lateinit var cpuDetail: LinearLayout
    private lateinit var gpuDetail: LinearLayout
    private lateinit var memoryDetail: LinearLayout
    private lateinit var systemDetail: LinearLayout
    private lateinit var batteryMonitorDetail: LinearLayout
    private var memoryDetailBody: TextView? = null
    private var systemDetailBody: TextView? = null
    private var batteryMonitorDetailBody: TextView? = null
    private var cpuDetailBody: TextView? = null
    private var gpuDetailBody: TextView? = null
    private var selectedMainPage = 0
    private var toolkitDialog: Dialog? = null
    private var welcomeDialog: Dialog? = null
    // Kernel Settings (read-only) inside the Dashboard tab.
    private val kernelWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val kernelBusy = AtomicBoolean(false)
    private var kernelLastRefresh = 0L
    @Volatile private var kernelSnapshot: List<KernelSettingsSection> = emptyList()
    private var homeScrollView: ScrollView? = null
    private var homeOverviewScrollY = 0
    private var dashboardMode = 0 // 0 = overview, 1 = Kernel Settings
    private lateinit var dashboardOverview: LinearLayout
    private lateinit var dashboardHomeHeading: View
    private lateinit var kernelDetail: LinearLayout
    private var kernelSectionBodies: List<TextView> = emptyList()
    private var onBackPressedFromDashboard: (() -> Boolean)? = null
    private var permissionGate: PermissionGate? = null
    private var platformBackCallback: OnBackInvokedCallback? = null

    private fun refreshThermalSnapshotAsync() {
        if (activityDestroyed || isFinishing || !thermalBusy.compareAndSet(false, true)) return
        try {
            thermalWorker.execute {
                val snapshot = try { ThermalSnapshotReader.read() } catch (_: Exception) { ThermalSnapshot() }
                latestThermals = snapshot
                runOnUiThread {
                    if (!activityDestroyed && !isFinishing && !isDestroyed) refreshRogTemperatureStats()
                    thermalBusy.set(false)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { thermalBusy.set(false) }
    }

    private fun carryTelemetryOver() {
        TelemetryCarryOver.thermals = latestThermals
        TelemetryCarryOver.sensors = latestSensors
        TelemetryCarryOver.dashboard = dashboardSnapshot
        TelemetryCarryOver.at = System.currentTimeMillis()
    }

    /** Restore the previous Activity's last good values once, only when fresh; real readers still overwrite them. */
    private fun restoreCarriedTelemetry() {
        if (System.currentTimeMillis() - TelemetryCarryOver.at > 30_000L) return
        TelemetryCarryOver.thermals?.let { latestThermals = it }
        TelemetryCarryOver.sensors?.let { latestSensors = it }
        TelemetryCarryOver.dashboard?.let { dashboardSnapshot = it }
        TelemetryCarryOver.at = 0L
    }

    private fun refreshSensorsAsync() {
        if (activityDestroyed || isFinishing || !sensorBusy.compareAndSet(false, true)) return
        try { sensorWorker.execute {
            try {
                latestSensors = BatterySensorReader.read(this@MainActivity)
            } catch (_: Exception) {
                // Keep the last valid sensor snapshot on transient sysfs/root failures.
            } finally {
                sensorBusy.set(false)
            }
        } } catch (_: java.util.concurrent.RejectedExecutionException) { sensorBusy.set(false) }
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (activityDestroyed || isFinishing || isDestroyed) return
            // Each step is isolated and the loop is always rescheduled. One failing render
            // must not stop every later refresh (previously an exception skipped postDelayed).
            fun step(name: String, block: () -> Unit) {
                try { block() } catch (e: Exception) { android.util.Log.w("RogBattery", "refresh step failed: $name", e) }
            }
            step("sensors") { refreshSensorsAsync() }
            step("thermalSnapshot") { refreshThermalSnapshotAsync() }
            // Dashboard data feeds the Home cards and the ROG "Active performance profile" card.
            // Charge/FPS/Settings do not show it, so no root/sysfs dashboard reads there.
            if (selectedMainPage == 0 || selectedMainPage == 2) {
                step("dashboard") { renderDashboard() }
                step("dashboardRefresh") { if (System.currentTimeMillis() - dashboardLastRefresh >= 1_000L) refreshDashboardAsync() }
                step("dashboardDetails") { renderDashboardDetails() }
            }
            step("rogTemperatureStats") { refreshRogTemperatureStats() }
            step("fastChargingTelemetry") { if (rootValues.isNotEmpty()) renderFastChargingTelemetry(rootValues) }
            if (dashboardMode == 1) {
                step("kernelRefresh") { if (System.currentTimeMillis() - kernelLastRefresh >= 3_000L) refreshKernelSettingsAsync() }
                step("kernelRender") { renderKernelSettings() }
            }
            step("thermalTileSync") {
                // The QS tile changes the backend without telling this Activity; re-read quietly
                // while the ROG tab is visible so the switch follows the tile (and vice versa).
                val sw = rogThermalSwitchRef
                val st = rogThermalStatusRef
                if (sw != null && st != null && selectedMainPage == 2 && sw.isEnabled &&
                    System.currentTimeMillis() - lastThermalPoll >= 3_000L) {
                    requestThermalStatusRefresh(sw, st, quiet = true)
                }
            }
            step("rootPoll") {
                val setup = getSharedPreferences("rog_first_launch_setup", MODE_PRIVATE)
                if (setup.getBoolean("root_granted", false) && System.currentTimeMillis() - lastRootPoll >= 10_000L) refreshRootSnapshot(false)
            }
            if (!activityDestroyed && !isFinishing && !isDestroyed) handler.postDelayed(this, 1_000L)
        }
    }
    private val frequencyRefresh = object : Runnable {
        override fun run() {
            if (activityDestroyed || !activityResumed || isFinishing || isDestroyed) return
            // Live CPU/GPU frequencies are displayed on the Home and ROG tabs only.
            if (selectedMainPage == 0 || selectedMainPage == 2) refreshLiveFrequenciesAsync()
            handler.postDelayed(this, 500L)
        }
    }

    private fun findRootBinaryPath(): String {
        val candidates = listOf(
            "/data/adb/ksu/bin/su",
            "/debug_ramdisk/su",
            "/sbin/su",
            "/system/xbin/su",
            "/system/bin/su",
            "ksu",
            "su"
        )
        return candidates.firstOrNull { candidate ->
            if (!candidate.startsWith("/")) true
            else java.io.File(candidate).canExecute()
        } ?: "su"
    }

    private fun requestNotificationAndOverlayPermissions(autoViaRoot: Boolean = true) {
        if (autoViaRoot) {
            Thread {
                try {
                    val bin = findRootBinaryPath()
                    val cmd = "pm grant $packageName android.permission.POST_NOTIFICATIONS 2>/dev/null || true; " +
                        "appops set $packageName POST_NOTIFICATION allow 2>/dev/null || true; " +
                        "appops set $packageName SYSTEM_ALERT_WINDOW allow 2>/dev/null || true"
                    ProcessBuilder(bin, "-c", cmd).start().waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: Exception) {}
                runOnUiThread { promptRemainingPermissionsIfNeeded() }
            }.start()
        } else {
            promptRemainingPermissionsIfNeeded()
        }
    }

    private fun promptRemainingPermissionsIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val permName = "android.permission.POST_NOTIFICATIONS"
            val grantedNotif = checkSelfPermission(permName) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!grantedNotif) {
                requestPermissions(arrayOf(permName), 9801)
            }
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            try {
                val intent = android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {}
        }
    }


    private fun formatModeActiveStatus(rawText: String, selectedModeLabel: String? = null): String {
        val mode = selectedModeLabel?.takeIf { it.isNotBlank() } ?: "Performance"
        return "$mode mode"
    }

    private fun openTelegramChannel() {
        val tgUrl = "https://t.me/Kynos88"
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("tg://resolve?domain=Kynos88")))
        } catch (_: Exception) {
            try {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(tgUrl)))
            } catch (_: Exception) {}
        }
    }

    /** First-run welcome slideshow using the existing ROG header banner (no video surface/player). */
    private fun showWelcomeVideoSetupIfNeeded(onFinished: () -> Unit) {
        val prefs = getSharedPreferences("rog_welcome_setup", MODE_PRIVATE)
        if (prefs.getBoolean("welcome_shown_881_beta05", false)) {
            onFinished()
            return
        }
        // Never stack a second welcome window on top of one that is still showing.
        if (welcomeDialog?.isShowing == true) return
        val bannerResId = resources.getIdentifier("rog_header_banner", "drawable", packageName)
        if (bannerResId == 0) {
            android.util.Log.w("RogBattery", "Welcome banner resource missing; continuing startup")
            prefs.edit().putBoolean("welcome_shown_881_beta05", true).apply()
            onFinished()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(5, 9, 18))
            clipChildren = true
            clipToPadding = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }
        // Keep one rounded drawable and only recolor it per slide; setBackgroundColor() would
        // replace it with a plain rectangle and drop the corners/outline used by clipToOutline.
        val bannerBackground = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF07111F.toInt())
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0x6656DDF5)
        }
        val bannerFrame = FrameLayout(this).apply {
            background = bannerBackground
            clipToOutline = true
        }
        // Slide 1: user's animated GIF plus the exact Qog_K artwork from the source archive.
        // Slide 2: retain the existing static welcome banner. All media uses fit-center sizing.
        val banner = ImageView(this).apply {
            setImageResource(bannerResId)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "ROG MANAGER welcome slide two"
            visibility = View.GONE
        }
        val welcomeGif = WelcomeGifView(this)
        val qogArtwork = ImageView(this).apply {
            setImageResource(R.drawable.welcome_qogk_artwork)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Qog_K infinity chip and digital mask artwork"
            adjustViewBounds = true
        }
        bannerFrame.addView(welcomeGif, FrameLayout.LayoutParams(-1, -1))
        bannerFrame.addView(banner, FrameLayout.LayoutParams(-1, -1))
        bannerFrame.addView(qogArtwork, FrameLayout.LayoutParams(dp(116), dp(116), Gravity.END or Gravity.BOTTOM).apply {
            setMargins(0, 0, dp(12), dp(12))
        })
        val welcomeTitle = TextView(this).apply {
            text = "WELCOME TO\n𝙍•𝙊•𝙂"
            setTextColor(0xFFF5FAFF.toInt())
            textSize = 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), 0xCC000000.toInt())
        }
        val welcomeMark = TextView(this).apply {
            text = "ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ"
            setTextColor(0xFF55DFF5.toInt())
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.22f
        }
        content.addView(welcomeTitle)
        content.addView(welcomeMark, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(7)
        })
        content.addView(bannerFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(14)
            bottomMargin = dp(22)
        })

        val slideDots = TextView(this).apply {
            text = "●  ○"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFF55DFF5.toInt())
            setPadding(0, dp(14), 0, dp(10))
            contentDescription = "Slide 1 of 2"
        }
        content.addView(slideDots)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xDD101B2B.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x6656DDF5)
            }
        }
        fun makeWelcomeButton(label: String, primary: Boolean = false) = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            minHeight = dp(44)
            minWidth = dp(76)
            if (primary) {
                backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF087E9A.toInt())
                setTextColor(Color.WHITE)
            }
        }
        val skipButton = makeWelcomeButton("Skip")
        val backButton = makeWelcomeButton("Back")
        val nextButton = makeWelcomeButton("Next", true)
        val continueButton = makeWelcomeButton("Continue", true)
        controls.addView(skipButton)
        val spacer = View(this)
        controls.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        controls.addView(backButton)
        controls.addView(nextButton)
        controls.addView(continueButton)
        // Controls live in the same vertical column as the title and dots. As a bottom-gravity
        // overlay on the root they covered the welcome text and the slide dots.
        content.addView(controls, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(4), 0, dp(4), dp(8))
        })

        val introDialog = Dialog(this).apply {
            setContentView(root)
            setCancelable(true)
            setCanceledOnTouchOutside(false)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(-1, -1)
                decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
            }
        }
        welcomeDialog = introDialog
        // Restore the slide after an Activity recreation (rotation) instead of restarting at slide 1.
        var slide = welcomeSlideMemory.coerceIn(0, 1)
        fun renderSlide() {
            welcomeSlideMemory = slide
            // Keep both slides fully visible; CENTER_CROP on slide 1 clipped the banner.
            banner.scaleType = ImageView.ScaleType.FIT_CENTER
            welcomeGif.visibility = if (slide == 0) View.VISIBLE else View.GONE
            qogArtwork.visibility = if (slide == 0) View.VISIBLE else View.GONE
            banner.visibility = if (slide == 1) View.VISIBLE else View.GONE
            bannerBackground.setColor(if (slide == 0) 0xFF07111F.toInt() else 0xFF030914.toInt())
            slideDots.text = if (slide == 0) "●  ○" else "○  ●"
            slideDots.contentDescription = "Slide ${slide + 1} of 2"
            backButton.visibility = if (slide == 0) View.GONE else View.VISIBLE
            nextButton.visibility = if (slide == 0) View.VISIBLE else View.GONE
            continueButton.visibility = if (slide == 1) View.VISIBLE else View.GONE
        }
        var finished = false
        val finishOnce = {
            if (!finished) {
                finished = true
                prefs.edit().putBoolean("welcome_shown_881_beta05", true).apply()
                onFinished()
            }
        }
        skipButton.setOnClickListener { introDialog.dismiss() }
        backButton.setOnClickListener { slide = 0; renderSlide() }
        nextButton.setOnClickListener { slide = 1; renderSlide() }
        continueButton.setOnClickListener { introDialog.dismiss() }
        introDialog.setOnDismissListener {
            welcomeDialog = null
            welcomeSlideMemory = 0
            finishOnce()
        }
        renderSlide()
        try {
            introDialog.show()
            introDialog.window?.setLayout(-1, -1)
            introDialog.window?.decorView?.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        } catch (e: Exception) {
            android.util.Log.e("RogBattery", "Unable to show welcome slideshow", e)
            finishOnce()
        }
    }

    private fun buildUi() {
        val muted = 0xFFB8C9BD.toInt()
        val accent = 0xFFA8F2C2.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = glassAppBackground()
        }

        // HOME banner: full-bleed image with all controls layered directly over it.
        val versionTextView = TextView(this).apply {
            text = "MODULE v…\nAPK v${installedApkVersion()}"
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.BOTTOM or Gravity.START
            setPadding(dp(14), dp(4), dp(4), dp(12))
            setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0xCC000000.toInt())
            contentDescription = "Installed module and app versions"
        }
        headerVersionText = versionTextView
        val bannerResId = resources.getIdentifier("rog_header_banner", "drawable", packageName).let {
            if (it != 0) it else resources.getIdentifier("rog_header_banner", "mipmap", packageName)
        }
        val singleHeaderCard = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(132))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x66121A26.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x55FFFFFF.toInt())
            }
            clipToOutline = true
        }
        if (bannerResId != 0) {
            singleHeaderCard.addView(android.widget.ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageResource(bannerResId)
                contentDescription = "ROG MANAGER banner"
            })
        }
        // Bottom-to-top dark gradient keeps the two bottom overlays readable.
        singleHeaderCard.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xCC050A12.toInt(), 0x66050A12, 0x00050A12)
            )
            isClickable = false
        }, FrameLayout.LayoutParams(-1, -1))

        // Theme and Telegram shortcuts are placed in Settings, not on the Home banner.
        singleHeaderCard.addView(versionTextView, FrameLayout.LayoutParams(-1, dp(54), Gravity.BOTTOM or Gravity.START))

        val pageHost = FrameLayout(this)
        val pageNames = listOf("HOME", "CHARGING", "ROG", "FPS", "SETTINGS")
        val pages = pageNames.map {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(4), dp(2), dp(24))
            }
        }
        // Home-only sticky banner: keep it outside the Home ScrollView so it never scrolls
        // away and never overlays content. Other tabs remain independent full-height scroll pages.
        pages[0].setPadding(dp(2), 0, dp(2), dp(24))
        val scrolls = pages.map { page ->
            ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                addView(page)
                visibility = View.GONE
            }
        }
        val homeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            addView(singleHeaderCard, LinearLayout.LayoutParams(-1, dp(132)))
            addView(scrolls[0], LinearLayout.LayoutParams(-1, 0, 1f))
        }
        homeScrollView = scrolls[0]
        pageHost.addView(homeContainer, FrameLayout.LayoutParams(-1, -1))
        for (i in 1 until scrolls.size) pageHost.addView(scrolls[i], FrameLayout.LayoutParams(-1, -1))
        scrolls[0].visibility = View.VISIBLE
        root.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = rogGlassBackground(28)
        }
        val navLabels = listOf("⌂\n${en("Home", "Home")}", "ϟ\n${en("Charge", "Charge")}", "◈\nROG", "▥\nFPS", "⚙\nSETTINGS")
        val navPageIndexes = intArrayOf(0, 1, 2, 3, 4)
        val navItems = mutableListOf<TextView>()
        fun navPillBackground(selected: Boolean): android.graphics.drawable.Drawable {
            val palette = activeGlassPalette()
            val fill = if (selected) scaledAlpha(palette.selected.first(), 33) else scaledAlpha(palette.card.first(), 10)
            val stroke = if (selected) scaledAlpha(palette.selectedStroke, 95) else scaledAlpha(palette.cardStroke, 28)
            return android.graphics.drawable.GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(22).toFloat()
                setStroke(dp(if (selected) 2 else 1), stroke)
            }
        }
        fun applyNavState(item: TextView, selected: Boolean, animate: Boolean) {
            val update = {
                item.setTextColor(if (selected) Color.WHITE else scaledAlpha(muted, 64))
                item.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                item.background = navPillBackground(selected)
            }
            if (animate) {
                item.animate().cancel()
                item.animate().alpha(0.82f).setDuration(75L).withEndAction {
                    update()
                    item.animate().alpha(1f).setDuration(75L).start()
                }.start()
            } else update()
        }
        fun selectPage(index: Int) {
            selectedMainPage = index
            if (index == 2) refreshNetSwitcherStatus()
            if (index == 0 || index == 2) { handler.post { requestDashboardRefresh() } }
            if (index == 0 && dashboardMode != 0 && ::dashboardOverview.isInitialized) showDashboardMode(0)
            homeContainer.visibility = if (index == 0) View.VISIBLE else View.GONE
            scrolls.forEachIndexed { i, view ->
                if (i > 0) view.visibility = if (i == index) View.VISIBLE else View.GONE
            }
            navItems.forEachIndexed { i, item -> applyNavState(item, navPageIndexes[i] == index, true) }
        }
        navLabels.forEachIndexed { index, label ->
            val item = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 11f
                setLineSpacing(0f, 0.92f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setTextColor(if (index == 0) Color.WHITE else scaledAlpha(muted, 64))
                setTypeface(null, if (index == 0) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                background = navPillBackground(index == 0)
                setOnClickListener { selectPage(navPageIndexes[index]) }
            }
            navItems.add(item)
            nav.addView(item, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(5) })

        setContentView(root)
        // Keep content below the status bar on Android 16 and older releases.
        root.setOnApplyWindowInsetsListener { view, insets ->
            val statusBarHeight = if (android.os.Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
            } else {
                val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
                if (resourceId != 0) resources.getDimensionPixelSize(resourceId) else dp(24)
            }
            view.setPadding(dp(14), statusBarHeight + dp(8), dp(14), dp(8))
            insets
        }
        root.requestApplyInsets()
        // Back from any Home detail returns to the merged Home overview.
        onBackPressedFromDashboard = {
            when {
                selectedMainPage == 0 && dashboardMode != 0 -> { showDashboardOverview(); true }
                // Root page of ANY tab (Home, Charge, ROG, FPS, Settings): Back leaves the app at once.
                // Only a Home detail card returns to the overview first (handled above).
                else -> false
            }
        }

        // HOME + DASHBOARD MERGED: FKM dashboard cards plus existing ROG-only controls.
        content = pages[0]
        content.setBackgroundColor(0x00000000)
        content.setPadding(dp(2), dp(4), dp(2), dp(88))
        dashboardContent = content
        dashboardOverview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dashboardHomeHeading = TextView(this).apply { visibility = View.GONE }
        content.addView(dashboardHomeHeading)
        content.addView(dashboardOverview)
        // FKM 7.0.48 dashboard order and card presentation. CPU/GPU open their own read-only pages.
        fkmCard(dashboardOverview, "CPU", R.drawable.fkm_ic_cpu, "dashboard_cpu", onClick = { showDashboardCpu() }, referenceStyle = true)
        fkmCard(dashboardOverview, "GPU", R.drawable.fkm_ic_gpu, "dashboard_gpu", onClick = { showDashboardGpu() }, referenceStyle = true)
        fkmCard(dashboardOverview, "MEMORY", R.drawable.fkm_ic_memory, "dashboard_memory", onClick = { showDashboardMemory() }, referenceStyle = true)
        fkmCard(dashboardOverview, "BATTERY", R.drawable.fkm_ic_battery_full, "dashboard_battery", footer = { f ->
            // FKM dashboard exposes one Battery Monitor action; monitor options live inside it.
            f.addView(fkmOutlinedButton("STATS & OPTIONS", R.drawable.fkm_ic_settings) { showBatteryMonitorDetail() })
        })
        fkmCard(dashboardOverview, "SYSTEM", R.drawable.fkm_ic_phone, "dashboard_system", onClick = { showDashboardSystem() }, referenceStyle = true)

        // Session history and reset controls live exclusively in Battery Monitor Stats & Options.

        // Root/KernelSU/engine status lives in SETTINGS → Root & Module (not on Home).

        // Detail pages are hosted inside the merged Home tab.
        kernelDetail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        kernelDetail.addView(text("‹  HOME", 12f, 0xFF19E6BD.toInt(), true).apply {
            setPadding(dp(4), dp(10), dp(4), dp(12))
            setOnClickListener { showDashboardSystem() }
        })
        kernelDetail.addView(pageHeading("Kernel Settings", "READ-ONLY  ·  NO WRITES"))
        kernelSectionBodies = KernelSettingsReader.SECTION_TITLES.map { title ->
            val card = glassCard(kernelDetail, 14)
            card.addView(text(title, 12f, 0xFF19E6BD.toInt(), true))
            val body = text("Waiting for kernel settings…", 12f, 0xFFE4E4E4.toInt())
            card.addView(body)
            body
        }
        content.addView(kernelDetail)
        cpuDetail = dashboardDetailPage("CPU") { cpuDetailBody = it }
        gpuDetail = dashboardDetailPage("GPU") { gpuDetailBody = it }
        memoryDetail = dashboardDetailPage("Memory") { memoryDetailBody = it }
        systemDetail = dashboardDetailPage("System") { systemDetailBody = it }
        batteryMonitorDetail = dashboardDetailPage("Battery Monitor") { batteryMonitorDetailBody = it }
        cpuDetail.addView(secondaryButton("CPU FREQUENCY STATISTICS") { showCpuFrequencyStatistics() })
        systemDetail.addView(secondaryButton("KERNEL SETTINGS") { showKernelSettings() })
        batteryMonitorDetail.addView(primaryButton("OPTIONS") { showOptions() })
        batteryMonitorDetail.addView(secondaryButton("SESSION HISTORY") { showBatteryHistory() })
        batteryMonitorDetail.addView(secondaryButton("RESET STATISTICS") { confirmResetBatteryStats() })
        content.addView(cpuDetail)
        content.addView(gpuDetail)
        content.addView(memoryDetail)
        content.addView(systemDetail)
        content.addView(batteryMonitorDetail)

        // CHARGING — dedicated control center, not a text dump.
        content = pages[1]
        content.addView(pageHeading(en("Charging control", "Charging control"), en("POWER DELIVERY  ·  LIMITS  ·  TELEMETRY", "POWER DELIVERY  ·  LIMITS  ·  TELEMETRY")))
        val chargingIntro = glassCard(content, 18)
        chargingIntro.addView(text(en("FAST CHARGING ENGINE", "FAST CHARGING ENGINE"), 10f, accent, true))
        fastStatus = text("Waiting for Root Engine telemetry…", 12f, 0xFFE9F8EC.toInt())
        chargingIntro.addView(fastStatus)
        content.addView(sectionTitle(en("CONTROL MODULES", "CONTROL MODULES"), en("CONFIGURE AND VERIFY", "CONFIGURE AND VERIFY")))
        buildFastChargingCards(content)

        // ROG — mode selector and feature hub.
        content = pages[2]
        content.addView(pageHeading(en("ROG performance", "ROG performance"), en("PROFILE ENGINE  ·  CPU / GPU", "PROFILE ENGINE  ·  CPU / GPU")))
        val modeCard = glassCard(content, 18)
        modeCard.addView(text(en("ACTIVE PERFORMANCE PROFILE", "ACTIVE PERFORMANCE PROFILE"), 10f, accent, true))
        rogStatus = text("Waiting for ROG backend…", 12f, 0xFFE9F8EC.toInt())
        modeCard.addView(rogStatus)
        content.addView(sectionTitle("PERFORMANCE MODES", "ONE-TAP PROFILE"))
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modes.addView(modeButton("battery", "BATTERY", "Low power") { runBridge(listOf("rog_set", "battery"), formatModeActiveStatus("Battery Mode", "Battery")) }, LinearLayout.LayoutParams(0, -2, 1f))
        modes.addView(modeButton("balance", "BALANCE", "Daily use") { runBridge(listOf("rog_set", "balance"), formatModeActiveStatus("Balance Mode", "Balance")) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(7); rightMargin = dp(7) })
        modes.addView(modeButton("gaming", "PERFORMANCE", "Max response") { runBridge(listOf("rog_set", "gaming"), formatModeActiveStatus("Performance Mode", "Performance")) }, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(modes)
        content.addView(sectionTitle("ROG TOOLKIT", "DEVICE PERSONALIZATION"))
        // ROG Toolkit cards: APP PROFILES and DEVICE FAKER.
        val appFreezerCard = glassCard(content, 16)
        appFreezerCard.addView(toolRow("APP FREEZER", en("Hibernate apps · restore when needed", "Hibernate apps · restore when needed"), en("MANAGE", "MANAGE")) {
            startActivity(Intent(this@MainActivity, AppFreezeActivity::class.java))
        })
        val appProfilesCard = glassCard(content, 16)
        appProfilesCard.addView(toolRow("APP PROFILES", en("Assign Battery / Balance / Performance per app", "Assign Battery / Balance / Performance per app"), en("MANAGE", "MANAGE")) { showAppProfiles() })
        val deviceFakerCard = glassCard(content, 16)
        deviceFakerCard.addView(toolRow("DEVICE FAKER", en("Manage device identity profiles", "Manage device identity profiles"), en("OPEN", "OPEN")) { showSpoofProfiles() })

        // Native Net Switcher is grouped under the ROG toolkit.
        content.addView(sectionTitle("NETWORK", "APP FIREWALL"))
        val netSwitcherCard = glassCard(content, 15)
        netSwitcherCard.addView(text("NET SWITCHER", 10f, accent, true))
        netSwitcherStatus = text("Checking firewall status…", 12f, 0xFFE9F8EC.toInt())
        netSwitcherCard.addView(netSwitcherStatus)
        netSwitcherCard.addView(secondaryButton("MANAGE APP NETWORK ACCESS") { showNetSwitcherManager() })
        lateinit var systemAppsButton: Button
        systemAppsButton = secondaryButton("SHOW SYSTEM APPS") {
            netSwitcherShowSystemApps = !netSwitcherShowSystemApps
            systemAppsButton.text = if (netSwitcherShowSystemApps) "HIDE SYSTEM APPS" else "SHOW SYSTEM APPS"
            showNetSwitcherManager()
        }
        netSwitcherCard.addView(systemAppsButton)
        val netRefreshRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        netRefreshRow.addView(secondaryButton("REFRESH FIREWALL STATUS") { refreshNetSwitcherStatus(manual = true) },
            LinearLayout.LayoutParams(0, -2, 1f))
        netRefreshSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        netRefreshRow.addView(netRefreshSpinner, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10) })
        netSwitcherCard.addView(netRefreshRow)

        // Thermal control belongs to the ROG tab with the other performance controls.
        content.addView(sectionTitle("THERMAL CONTROL", "REVERSIBLE USERSPACE DAEMON CONTROL"))
        val rogThermalCard = glassCard(content, 16)
        rogThermalCard.addView(text("DISABLE THERMAL", 10f, accent, true))
        val rogThermalStatus = text("Checking thermal service status…", 11f, 0xFFE9F8EC.toInt())
        rogThermalCard.addView(rogThermalStatus)
        val rogThermalRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rogThermalRow.addView(text("Disable Thermal", 13f, 0xFFF0F5FA.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        val rogThermalSwitch = Switch(this).apply { isEnabled = false }
        rogThermalRow.addView(rogThermalSwitch)
        rogThermalCard.addView(rogThermalRow)
        rogThermalSwitchRef = rogThermalSwitch
        rogThermalStatusRef = rogThermalStatus
        requestThermalStatusRefresh(rogThermalSwitch, rogThermalStatus)

        // FPS — focused recorder panel.
        content = pages[3]
        content.addView(pageHeading(en("FPS monitor", "FPS monitor"), en("FRAME-TIME OBSERVATION  ·  OVERLAY", "FRAME-TIME OBSERVATION  ·  OVERLAY")))
        val fpsCard = glassCard(content, 20)
        fpsCard.addView(text(en("FPS RECORDER", "FPS RECORDER"), 10f, accent, true))
        fpsCard.addView(text("SurfaceFlinger TimeStats", 24f, 0xFFF5FFF6.toInt(), true))
        fpsCard.addView(text(en("Measures application frame presentation, not display refresh rate. Overlay requires permission to appear above other apps.", "Measures application frame presentation, not display refresh rate. Overlay requires permission to appear above other apps."), 12f, muted))
        fpsCard.addView(secondaryButton("OVERLAY SETTINGS") {
            showFpsHudSettings()
        })
        fpsCard.addView(text(
            en("START shows live FPS. REC / STOP control recording in the bubble; X saves an active session and closes the overlay.", "START shows live FPS. REC / STOP control recording in the bubble; X saves an active session and closes the overlay."),
            12f, muted
        ))
        fpsCard.addView(secondaryButton("FPS HISTORY & CHARTS") { startActivity(Intent(this@MainActivity, com.kynos88.rog.fps.FpsHistoryActivity::class.java)) })
        fpsCard.addView(primaryButton(en("START", "START")) {
            if (!android.provider.Settings.canDrawOverlays(this@MainActivity)) {
                val i = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + packageName))
                startActivity(i)
                toast(en("Allow display over other apps, then tap Start again.", "Allow display over other apps, then tap Start again."))
            } else {
                try {
                    val i = Intent(this@MainActivity, FpsRecorderService::class.java)
                        .setAction(FpsRecorderService.ACTION_SHOW_OVERLAY)
                    if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                    toast(en("Starting FPS bubble…", "Starting FPS bubble…"))
                } catch (e: Exception) { toast(en("Failed to start: ${e.message}", "Failed to start: ${e.message}")) }
            }
        })

        // PerfMon is part of the FPS/game-monitor workflow; keep its settings on the FPS tab.
        content.addView(sectionTitle("PERFORMANCE MONITOR", "GAME HUD · FLOATING WINDOW"))
        val perfMonCard = glassCard(content, 16)
        perfMonCard.addView(text("PERFMON FLOATING WINDOW", 10f, accent, true))
        perfMonCard.addView(text("Configure the in-game Mini/Detail HUD, visibility, size, opacity and refresh interval.", 11f, muted))
        perfMonCard.addView(primaryButton("PERFMON FLOATING WINDOW SETTINGS") { showPerfMonSettings() })

        // SETTINGS — root/module refresh, personalization, links and diagnostics.
        content = pages[4]
        content.addView(pageHeading("Settings", "ROOT  ·  THEMES  ·  DIAGNOSTICS"))

        content.addView(sectionTitle("ROOT & MODULE", "KERNELSU NEXT STATUS"))
        val rootRefreshCard = glassCard(content, 16)
        rootRefreshCard.addView(text("ROOT ENGINE STATUS", 10f, accent, true))
        rootStatus = text("Root status is being checked…", 12f, 0xFFE9F8EC.toInt())
        rootRefreshCard.addView(rootStatus)
        moduleStatus = text("Modules not checked yet", 11f, muted)
        rootRefreshCard.addView(moduleStatus)
        val refreshRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        refreshRow.addView(primaryButton("REFRESH ROOT & MODULE STATUS") { refreshRootSnapshot(true) },
            LinearLayout.LayoutParams(0, -2, 1f))
        rootRefreshSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        refreshRow.addView(rootRefreshSpinner, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10) })
        rootRefreshCard.addView(refreshRow)

        content.addView(sectionTitle("THEMES & LINKS", "APPEARANCE · TELEGRAM"))
        val personalCard = glassCard(content, 16)
        personalCard.addView(text("THEMES", 10f, accent, true))
        personalCard.addView(primaryButton("OPEN THEMES") {
            try { showGlassStudio() } catch (e: Exception) { toast("Could not open Themes: ${e.message}") }
        })
        val telegramRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val tgResId = resources.getIdentifier("ic_telegram_link", "drawable", packageName)
        val telegramIcon = android.widget.ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x77182230.toInt())
                setStroke(dp(1), 0x66FFFFFF.toInt())
            }
            if (tgResId != 0) setImageResource(tgResId)
            setColorFilter(0xFFFFFFFF.toInt())
            contentDescription = "Open Telegram @Kynos88"
            setOnClickListener { openTelegramChannel() }
        }
        telegramRow.addView(telegramIcon)
        telegramRow.addView(text("Telegram @Kynos88", 12f, 0xFFF0F5FA.toInt(), true).apply {
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        telegramRow.setOnClickListener { openTelegramChannel() }
        personalCard.addView(telegramRow)

        content.addView(sectionTitle("DIAGNOSTICS", "LOCAL REPORT · NO AUTOMATIC UPLOAD"))
        val diagnosticCard = glassCard(content, 16)
        diagnosticCard.addView(text("DEBUG REPORT", 10f, accent, true))
        diagnosticCard.addView(secondaryButton("GENERATE DEBUG REPORT") { generateDebugReport() }.apply {
            minHeight = dp(46)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        val reportHistoryCard = glassCard(content, 13)
        reportHistoryCard.addView(text("DEBUG REPORT HISTORY", 10f, 0xFF19E6BD.toInt(), true))
        debugReportHistoryBody = text("No reports generated yet.", 11f, 0xFFE4E4E4.toInt())
        reportHistoryCard.addView(debugReportHistoryBody)
        reportHistoryCard.addView(secondaryButton("OPEN REPORT HISTORY") { showGeneratedDebugReports() })
        refreshDebugReportHistoryCard()

        // Remove empty placeholder cards from ROG/FPS after page construction.
        listOf(pages[2], pages[3], pages[4]).forEach { page ->
            for (index in page.childCount - 1 downTo 0) {
                val child = page.getChildAt(index)
                if (child is LinearLayout && child.childCount == 0) page.removeViewAt(index)
            }
        }
    }


    private val debugReportRequestSave = 8310
    private var pendingSaveDebugReport: File? = null
    private var debugReportHistoryBody: TextView? = null

    private fun generateDebugReport() {
        val buttonTime = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
        val progressDialog = android.app.ProgressDialog(this).apply {
            setMessage("Collecting diagnostic information…")
            setCancelable(false)
            setProgressStyle(android.app.ProgressDialog.STYLE_SPINNER)
            show()
        }
        Thread {
            val sections = linkedMapOf<String, String>()
            val statuses = linkedMapOf<String, String>()

            fun collect(name: String, command: String, timeoutMs: Long = 5000L, maxChars: Int = 24000): String {
                val output = File(cacheDir, "debug-command-${System.nanoTime()}.txt")
                return try {
                    val process = ProcessBuilder(findRootBinaryPath(), "-c", command)
                        .redirectErrorStream(true).redirectOutput(output).start()
                    if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly()
                        statuses[name] = "TIMEOUT"
                        "[Timed out after ${timeoutMs}ms]"
                    } else {
                        val text = output.takeIf { it.isFile }?.readText()?.take(maxChars).orEmpty()
                        // A section counts as complete only when the command succeeded AND returned real content.
                        statuses[name] = when {
                            process.exitValue() != 0 -> "PARTIAL (exit ${process.exitValue()})"
                            text.isBlank() -> "EMPTY"
                            else -> "OK"
                        }
                        text.ifBlank { "[No output returned]" }
                    }
                } catch (e: Exception) {
                    statuses[name] = "UNAVAILABLE"
                    "[Unavailable: ${e.javaClass.simpleName}]"
                } finally { output.delete() }
            }

            fun local(name: String, block: () -> String): String = try {
                block().also { statuses[name] = "OK" }
            } catch (e: Exception) {
                statuses[name] = "UNAVAILABLE"
                "[Unavailable: ${e.javaClass.simpleName}]"
            }

            sections["app_info.txt"] = local("App information") {
                buildString {
                    appendLine("App: ROG MANAGER")
                    appendLine("Package: $packageName")
                    appendLine("Version: ${installedApkVersion()}")
                    appendLine("Generated: $buttonTime")
                    appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine("Target SDK: ${applicationInfo.targetSdkVersion}")
                }
            }
            sections["device_info.txt"] = local("Device information") {
                buildString {
                    appendLine("Manufacturer: ${Build.MANUFACTURER}")
                    appendLine("Model: ${Build.MODEL}")
                    appendLine("Device: ${Build.DEVICE}")
                    appendLine("Product: ${Build.PRODUCT}")
                    appendLine("Hardware: ${Build.HARDWARE}")
                    appendLine("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
                    appendLine("Build ID: ${Build.ID}")
                }
            }
            sections["system_gpu_full.txt"] = local("Full kernel and GPU strings") {
                val d = dashboardSnapshot
                buildString {
                    appendLine("Kernel (/proc/version): ${d.kernelVersion ?: "unavailable"}")
                    appendLine("Kernel release: ${d.kernelRelease ?: "unavailable"}")
                    appendLine("Compiler: ${d.kernelCompiler ?: "unavailable"}")
                    appendLine("GPU model: ${d.gpuModel ?: "unavailable"}")
                    appendLine("OpenGL ES (full): ${d.gpuGles ?: "unavailable"}")
                }
            }
            sections["root_environment.txt"] = collect("Root environment",
                "id; echo --- KERNELSU ---; (ksud -V 2>/dev/null || ksud version 2>/dev/null || true); echo --- SU ---; (su -v 2>/dev/null || true); echo --- SELINUX ---; getenforce 2>/dev/null || true")
            sections["module_status.txt"] = collect("Module status",
                "f=/data/adb/modules/rog_manager/module.prop; if [ -r \"\$f\" ]; then echo --- \"\$f\"; grep -E '^(id|name|version|versionCode|author|description)=' \"\$f\"; else echo ROG_MANAGER_AIO_NOT_FOUND; fi; echo --- PAYLOAD; cat /data/adb/rog_manager/fc/service.sh 2>/dev/null | grep -m1 FC_PAYLOAD_VERSION")
            sections["service_status.txt"] = collect("Service status",
                "echo --- PROCESSES ---; ps -A | grep -Ei 'rog|fps|battery' | head -80; echo --- APP SERVICES ---; dumpsys activity services $packageName | head -140; echo --- SERVICE FILES ---; for f in /data/adb/rog_manager/logs/aio-service.log /data/adb/rog_manager/logs/bootstrap.log /data/adb/rog_manager/logs/rog-service.log /data/adb/rog_manager/logs/fc-service.log; do [ -r \"\$f\" ] && { echo --- \"\$f\"; tail -100 \"\$f\"; }; done", 7000L, 30000)
            sections["fc_runtime.txt"] = collect("Fast Charging runtime",
                "D=/data/adb/rog_manager/fc; echo --- DAEMON_IDENTITY; cat \"\$D/daemon.pid\" 2>/dev/null; ps -A -o PID,PPID,ARGS 2>/dev/null | grep '[f]c/service.sh'; echo --- PAYLOAD; grep -m1 FC_PAYLOAD_VERSION \"\$D/service.sh\" 2>/dev/null; echo --- CONFIG; cat \"\$D/config\" 2>/dev/null; echo --- HOLD; cat \"\$D/hold\" \"\$D/hold.journal\" 2>/dev/null; echo --- JOURNALS; for f in qcom_cur.journal qcom_enable.journal cap.journal fc_flags.journal smooth-values.journal smooth-permissions.journal; do echo --- \$f; cat \"\$D/\$f\" 2>/dev/null; done; echo --- LAST_TICK; cat \"\$D/last_tick\" 2>/dev/null")
            sections["root_service_logs.txt"] = collect("Root service logs",
                "R=/data/adb/rog_manager; for f in \"\$R/logs/aio-service.log\" \"\$R/logs/bootstrap.log\" \"\$R/logs/rog-service.log\" \"\$R/logs/fc-service.log\" \"\$R/fc/daemon.log\" \"\$R/fc/fastcharge.log\" /data/local/tmp/rog-manager-aio-service.log /data/local/tmp/rog-manager-fc-daemon.log /data/local/tmp/rog-manager-fc-backend.log; do echo; echo ===== \"\$f\"; if [ -r \"\$f\" ]; then tail -160 \"\$f\"; else echo '[MISSING OR NOT READABLE]'; fi; done", 14000L, 40000)
            sections["thermal_sensors.txt"] = collect("Thermal sensors",
                "for z in /sys/class/thermal/thermal_zone*; do [ -r \"\$z/type\" ] && [ -r \"\$z/temp\" ] || continue; printf '%s|' \"\$(cat \"\$z/type\" 2>/dev/null)\"; cat \"\$z/temp\" 2>/dev/null; done | head -120")
            sections["battery_status.txt"] = collect("Battery status",
                "for f in /sys/class/power_supply/battery/{capacity,status,health,temp,voltage_now,current_now,charge_counter,cycle_count}; do [ -r \"\$f\" ] && { printf '%s=' \"\${f##*/}\"; cat \"\$f\" 2>/dev/null; }; done")
            sections["build_properties.txt"] = collect("Build properties",
                "getprop | grep -Ei '\\[(ro\\.build\\.(version\\.release|version\\.sdk|display)|ro\\.product\\.(device|model)|ro\\.boot\\.hardware)' | head -40")
            sections["error_logs.txt"] = collect("Recent error logs",
                "logcat -d -t 700 -v time | grep -Ei 'RogBattery|ROG|FpsDaemon|BatteryMonitor|AndroidRuntime|FATAL EXCEPTION|avc: denied' | tail -260", 10000L, 36000)
            sections["temperature_statistics.txt"] = local("Temperature statistics") {
                buildString {
                    appendLine("CPU: ${formatThermalRange(latestThermals.cpu)}")
                    appendLine("GPU: ${formatThermalRange(latestThermals.gpu)}")
                    appendLine("Snapshot timestamp: ${latestThermals.sampledAtMs}")
                }
            }
            sections["app_preferences.txt"] = local("App preferences") {
                buildString {
                    appendLine("Battery monitor enabled: ${getSharedPreferences("battery_monitor_options_v1", MODE_PRIVATE).getBoolean("service_enabled", false)}")
                    appendLine("Temperature unit: ${getSharedPreferences("battery_monitor_options_v1", MODE_PRIVATE).getString("temperature_unit", "C")}")
                    appendLine("FPS auto overlay enabled: ${getSharedPreferences("rog_fps_overlay", MODE_PRIVATE).getBoolean("auto_enabled", false)}")
                }
            }

            fun redact(input: String): String = input
                .replace(Regex("(?i)(serial(?:no)?|imei|meid|android_id|subscriber_id|iccid)(\\s*[=:]\\s*)[^\\s,}]+"), "$1$2[REDACTED]")
                .replace(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"), "[MAC_REDACTED]")
                .replace(Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE), "[EMAIL_REDACTED]")
                .replace(Regex("\\b(?:[0-9]{1,3}\\.){3}[0-9]{1,3}\\b"), "[IP_REDACTED]")
                .replace(Regex("(?m)^(.*(?:token|password|passwd|secret|auth)[^=:\\n]*[=:]).*$", RegexOption.IGNORE_CASE), "$1 [REDACTED]")
            sections.keys.toList().forEach { key -> sections[key] = redact(sections[key].orEmpty()) }

            val summary = buildString {
                appendLine("ROG MANAGER DEBUG REPORT")
                appendLine("Generated: $buttonTime")
                appendLine("App version: ${installedApkVersion()}")
                appendLine("Collection result: ${statuses.values.count { it == "OK" }}/${statuses.size} sections complete")
                appendLine()
                appendLine("SECTION STATUS")
                statuses.forEach { (name, status) -> appendLine("$name: $status") }
                appendLine()
                appendLine("Privacy: serial/IMEI/MEID/Android ID, MAC addresses, email addresses, IPv4 addresses and credential-like values are redacted where detected.")
                appendLine("No report data is uploaded automatically.")
                appendLine("A section marked PARTIAL, EMPTY, TIMEOUT or UNAVAILABLE must not be treated as verified data.")
            }
            val reportDir = debugReportDirectory()
            val archive = File(reportDir, "ROG_DEBUG_REPORT_$buttonTime.zip")
            val zipOk = try {
                reportDir.mkdirs()
                java.util.zip.ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                    fun add(name: String, content: String) {
                        zip.putNextEntry(java.util.zip.ZipEntry(name))
                        zip.write(content.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                    add("report_summary.txt", summary)
                    sections.forEach { (name, value) -> add(name, value) }
                    add("diagnostics/collection_status.txt", statuses.entries.joinToString("\n") { "${it.key}: ${it.value}" })
                }
                archive.isFile && archive.length() > 64L
            } catch (_: Exception) { archive.delete(); false }
            if (zipOk) {
                reportDir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(10)?.forEach { it.delete() }
            }

            runOnUiThread {
                if (progressDialog.isShowing) progressDialog.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!zipOk) {
                    AlertDialog.Builder(this).setTitle("Debug report failed")
                        .setMessage("The diagnostic ZIP could not be created. Check available device storage and try again.")
                        .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                    return@runOnUiThread
                }
                refreshDebugReportHistoryCard()
                showDebugReportActions(archive, statuses.values.count { it == "OK" }, statuses.size,
                    statuses.filter { it.value != "OK" }.map { "${it.key}: ${it.value}" })
            }
        }.start()
    }

    private fun showDebugReportActions(file: File, completed: Int, total: Int, incomplete: List<String> = emptyList()) {
        AlertDialog.Builder(this)
            .setTitle("Debug report ready")
            .setMessage("${file.name}\n${formatDebugFileSize(file.length())} · $completed/$total diagnostic sections completed${if (incomplete.isEmpty()) "" else "\nNot complete: " + incomplete.joinToString("; ")}\n\nSaved in ROG MANAGER / Debug Reports / Beta 1.0. Export a copy or share the ZIP.")
            .setPositiveButton("Save") { _, _ -> saveDebugReportToDevice(file) }
            .setNeutralButton("Share") { _, _ -> shareDebugReport(file) }
            .setNegativeButton("History") { _, _ -> showGeneratedDebugReports() }
            .show().also { applyDialogTextTheme(it) }
    }

    private fun saveDebugReportToDevice(file: File) {
        try {
            pendingSaveDebugReport = file
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
                putExtra(Intent.EXTRA_TITLE, file.name)
            }
            startActivityForResult(intent, debugReportRequestSave)
        } catch (e: Exception) { toast("Unable to open storage picker: ${e.message}") }
    }

    private fun shareDebugReport(file: File) {
        try {
            val uri = android.net.Uri.parse("content://${packageName}.debugreports/${android.net.Uri.encode(file.name)}")
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "ROG MANAGER Debug Report")
                clipData = android.content.ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Share Debug Report"))
        } catch (e: Exception) { toast("Unable to share report: ${e.message}") }
    }

    private fun formatDebugFileSize(bytes: Long): String = when {
        bytes < 0L -> "Unknown size"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun debugReportDirectory(): File = File(
        getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: filesDir,
        "ROG MANAGER/Debug Reports/Beta 1.0"
    )

    private fun refreshDebugReportHistoryCard() {
        val body = debugReportHistoryBody ?: return
        val reports = debugReportDirectory().listFiles { f -> f.isFile && f.extension.equals("zip", true) }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }).orEmpty()
        if (reports.isEmpty()) {
            body.text = "No reports generated yet. Reports are stored locally on this device."
            return
        }
        val latest = reports.first()
        val date = java.text.SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(java.util.Date(latest.lastModified()))
        body.text = "${reports.size} saved report${if (reports.size == 1) "" else "s"}\nLatest: ${latest.name}\n$date · ${formatDebugFileSize(latest.length())}"
    }

    private fun showGeneratedDebugReports() {
        val dir = debugReportDirectory()
        val reports = dir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }).orEmpty()
        val dialog = Dialog(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = glassAppBackground()
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header.addView(text("REPORT HISTORY", 21f, 0xFFF5FFF6.toInt(), true))
        header.addView(text("${reports.size} archived diagnostic report(s) · newest capture first", 10f, 0xFFB8C9BD.toInt()))
        page.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        if (reports.isEmpty()) {
            page.addView(text("No reports have been generated yet. Create a Debug Report to see it here.", 12f, 0xFFE4E4E4.toInt()))
        } else {
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            reports.forEachIndexed { index, file ->
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US).format(java.util.Date(file.lastModified()))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(13), dp(12), dp(13), dp(12))
                    background = rogGlassBackground(18)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
                    addView(text("#${String.format(Locale.US, "%02d", index + 1)}  ·  ${file.name}", 12f, 0xFFF5FFF6.toInt(), true))
                    addView(text("$stamp  ·  ${formatDebugFileSize(file.length())}", 10f, 0xFFB8C9BD.toInt()))
                    addView(secondaryButton("OPEN ZIP REPORT") { openDebugReportArchive(file) }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
                    })
                    val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                    actions.addView(secondaryButton("SHARE") { shareDebugReport(file) }, LinearLayout.LayoutParams(0, -2, 1f))
                    actions.addView(secondaryButton("SAVE") { saveDebugReportToDevice(file) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
                    actions.addView(secondaryButton("DELETE") {
                        AlertDialog.Builder(this@MainActivity).setTitle("Delete report?").setMessage(file.name)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                if (file.delete()) { toast("Report deleted"); dialog.dismiss(); showGeneratedDebugReports(); refreshDebugReportHistoryCard() }
                                else toast("Unable to delete report")
                            }.show().also { applyDialogTextTheme(it) }
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
                    addView(actions)
                }
                list.addView(row)
            }
            page.addView(ScrollView(this).apply { isFillViewport = true; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        page.addView(secondaryButton("CLOSE") { dialog.dismiss() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.show()
        page.alpha = 0f
        page.translationY = dp(12).toFloat()
        page.animate().alpha(1f).translationY(0f).setDuration(170L).start()
        applyDialogTextTheme(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, -1)
            setGravity(Gravity.CENTER)
            RogTextTheme.apply(decorView, this@MainActivity)
        }
    }

    /** Opens a generated ZIP in an in-app archive browser instead of treating it as a share-only file. */
    private fun openDebugReportArchive(file: File) {
        val dialog = Dialog(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = glassAppBackground()
        }
        page.addView(text("DEBUG REPORT ARCHIVE", 19f, 0xFFF5FFF6.toInt(), true))
        page.addView(text(file.name, 10f, 0xFFB8C9BD.toInt()))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        try {
            java.util.zip.ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                page.addView(text("${entries.size} file(s) in ZIP", 10f, 0xFF19E6BD.toInt(), true).apply { setPadding(0, dp(8), 0, dp(8)) })
                entries.forEach { entry ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(11), dp(9), dp(11), dp(9))
                        background = rogGlassBackground(14)
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                        addView(text(entry.name, 11f, 0xFFE9F8EC.toInt(), true))
                        addView(text("${formatDebugFileSize(entry.size)}", 9f, 0xFFB8C9BD.toInt()))
                        if (entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("txt", "log", "json", "md", "csv")) {
                            setOnClickListener {
                                try {
                                    val content = java.util.zip.ZipFile(file).use { z ->
                                        z.getInputStream(z.getEntry(entry.name)).bufferedReader().use { it.readText().take(120000) }
                                    }
                                    val textView = TextView(this@MainActivity).apply {
                                        text = content; textSize = 10f; setTextColor(0xFFE9F8EC.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12))
                                    }
                                    AlertDialog.Builder(this@MainActivity).setTitle(entry.name)
                                        .setView(ScrollView(this@MainActivity).apply { addView(textView) })
                                        .setPositiveButton("CLOSE", null).show().also { applyDialogTextTheme(it) }
                                } catch (e: Exception) { toast("Unable to read archive entry: ${e.message}") }
                            }
                        }
                    }
                    list.addView(row)
                }
            }
        } catch (e: Exception) {
            list.addView(text("Unable to open ZIP: ${e.message}", 12f, 0xFFFF7777.toInt()))
        }
        page.addView(ScrollView(this).apply { isFillViewport = true; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(secondaryButton("SHARE ZIP") { shareDebugReport(file) })
        page.addView(secondaryButton("BACK TO HISTORY") { dialog.dismiss(); showGeneratedDebugReports() })
        dialog.setContentView(page); dialog.setCancelable(true); dialog.show()
        applyDialogTextTheme(dialog)
        dialog.window?.apply { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setLayout(-1, -1); setGravity(Gravity.CENTER) }
    }

    private fun installedApkVersion(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName?.takeIf { it.isNotBlank() } ?: "Unknown"
    } catch (_: Exception) { "Unknown" }

    private var headerRefreshAt = 0L
    private var headerRetryCount = 0
    private val headerRetry = Runnable { refreshHeaderVersions(force = true) }

    /**
     * Module/APK header. Shows the last verified module version instantly, then re-reads it through root off the
     * UI thread. A failed read (root not ready right after boot/launch) retries up to 3 times, 3 s apart, and is
     * also refreshed on every onResume, so the status no longer waits for a manual action.
     */
    private fun refreshHeaderVersions(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - headerRefreshAt < 4000L) return
        headerRefreshAt = now
        val apk = installedApkVersion()
        val cache = getSharedPreferences("rog_header_cache", MODE_PRIVATE)
        cache.getString("module_version", null)?.let { cached ->
            headerVersionText?.text = "MODULE v$cached\nAPK v$apk"
        }
        Thread {
            val module = RootShellSession.execute(
                "found=0; for f in /data/adb/modules/rog_manager/module.prop /data/adb/modules/*/module.prop; do " +
                    "[ -r \"\$f\" ] || continue; " +
                    "if grep -qi '^name=.*ROG MANAGER' \"\$f\"; then sed -n 's/^version=//p' \"\$f\" | head -n 1; found=1; break; fi; done; " +
                    "[ \"\$found\" = 1 ] || echo Unknown",
                4000L
            )?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown"
            runOnUiThread {
                if (activityDestroyed) return@runOnUiThread
                if (module != "Unknown") {
                    headerRetryCount = 0
                    cache.edit().putString("module_version", module).apply()
                    headerVersionText?.text = "MODULE v$module\nAPK v$apk"
                } else {
                    // Keep a previously verified value on screen; only show Unknown when none exists.
                    if (cache.getString("module_version", null) == null) headerVersionText?.text = "MODULE v$module\nAPK v$apk"
                    if (headerRetryCount < 3) { headerRetryCount++; handler.removeCallbacks(headerRetry); handler.postDelayed(headerRetry, 3000L) }
                }
            }
        }.start()
    }

    private fun rootManagerHint(): String = when {
        File("/data/adb/ksu").exists() || File("/data/adb/ksud").exists() -> "KernelSU / KernelSU Next or derivative"
        File("/data/adb/magisk").exists() || File("/sbin/.magisk").exists() -> "Magisk or derivative"
        File("/data/adb/ap").exists() -> "APatch or compatible su manager"
        else -> "Compatible su manager (will be detected after approval)"
    }

    private fun openInstalledRootManager(): Boolean {
        val candidates = listOf(
            "me.weishu.kernelsu",
            "me.weishu.kernelsu.next",
            "com.rifsxd.ksunext",
            "com.sukisu.ultra",
            "me.bmax.apatch",
            "com.topjohnwu.magisk"
        )
        for (packageNameCandidate in candidates) {
            try {
                val launchIntent = packageManager.getLaunchIntentForPackage(packageNameCandidate) ?: continue
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
                return true
            } catch (_: Exception) {
                // Try the next supported manager package.
            }
        }
        return false
    }

    private fun showFirstLaunchSetupIfNeeded() {
        val prefs = getSharedPreferences("rog_first_launch_setup", MODE_PRIVATE)
        if (prefs.getBoolean("complete", false)) {
            if (prefs.getBoolean("root_granted", false)) refreshHeaderVersions()
            requestNotificationPermissionIfNeeded()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("ROG MANAGER · Initial Setup")
            .setMessage("Root environment: ${rootManagerHint()}\n\nROG MANAGER needs root approval to control supported KernelSU / KernelSU Next / APatch or Magisk features. Android notification permission is requested separately. If root is denied, the app remains usable in limited mode.")
            .setCancelable(false)
            .setNegativeButton("Continue without root") { _, _ ->
                prefs.edit().putBoolean("complete", true).putBoolean("root_granted", false).apply()
                requestNotificationPermissionIfNeeded()
            }
            .setPositiveButton("Grant root & continue") { _, _ ->
                Thread {
                    var granted = false
                    var detected = "Unknown"
                    val rootOutput = File(cacheDir, "initial-root-check.txt")
                    rootOutput.delete()
                    val rootProcess = try {
                        ProcessBuilder(findRootBinaryPath(), "-c",
                            "id -u; if [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then echo KERNELSU; elif [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then echo MAGISK; elif [ -d /data/adb/ap ]; then echo APATCH; else echo SU_COMPATIBLE; fi")
                            .redirectErrorStream(true)
                            .redirectOutput(rootOutput)
                            .start()
                    } catch (_: Exception) { null }
                    runOnUiThread {
                        if (!openInstalledRootManager()) {
                            toast(if (rootProcess == null) "su unavailable and no supported Root Manager app was found" else "Root request started, but no supported Root Manager app was found")
                        } else {
                            toast("Opened Root Manager · approve the ROG MANAGER request")
                        }
                    }
                    if (rootProcess != null) {
                        try {
                            val finished = rootProcess.waitFor(30, TimeUnit.SECONDS)
                            if (!finished) rootProcess.destroyForcibly()
                            val output = try { rootOutput.takeIf { it.isFile }?.readText()?.trim().orEmpty() } catch (_: Exception) { "" }
                            granted = finished && rootProcess.exitValue() == 0 && output.lineSequence().firstOrNull()?.trim() == "0"
                            detected = output.lineSequence().lastOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown"
                        } catch (_: Exception) {
                            detected = "SU_CHECK_FAILED"
                        }
                    } else {
                        detected = "SU_UNAVAILABLE"
                    }
                    rootOutput.delete()
                    prefs.edit().putBoolean("complete", true).putBoolean("root_granted", granted).putString("root_manager", detected).apply()
                    runOnUiThread {
                        toast(if (granted) "Root access verified · $detected" else "Root not granted · limited mode")
                        requestNotificationPermissionIfNeeded()
                        if (granted) {
                            refreshHeaderVersions()
                            refreshRootSnapshot(false)
                        }
                    }
                }.start()
            }
            .show().also { applyDialogTextTheme(it) }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activityDestroyed = false
        warmLauncherApps()
        glassPaletteIndex = readGlassPaletteIndex()
        readGlassEditorSettings()
        val cachedGlassKey = glassBackdropKey()
        if (GlassBackdropMemory.key == cachedGlassKey && GlassBackdropMemory.base != null && GlassBackdropMemory.shader != null) {
            glassBackdropBitmap = GlassBackdropMemory.base
            glassShaderBackdropBitmap = GlassBackdropMemory.shader
            glassSystemWallpaperAvailable = GlassBackdropMemory.systemAvailable
        } else {
            glassBackdropBitmap = fallbackGlassBackdrop()
            glassShaderBackdropBitmap = glassBackdropBitmap
        }
        applyGlassWindowEffects()
        batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        monitorPreferences = BatteryMonitorPreferences(this)
        sessionEngine = BatterySessionEngine.getInstance(this)
        // Populate battery telemetry immediately from non-root sysfs/Android APIs before first render.
        latestSensors = try { BatterySensorReader.readFast(this) } catch (_: Exception) { BatterySensorSnapshot() }
        restoreCarriedTelemetry()
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        buildUi()
        if (GlassBackdropMemory.key != glassBackdropKey() || glassBackdropBitmap == null) {
            loadGlassBackdropAsync(glassBlurRadius, refreshActivity = true)
        }
        refreshHeaderVersions()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            platformBackCallback = OnBackInvokedCallback {
                if (permissionGate?.isShowing == true) return@OnBackInvokedCallback // mandatory gate: Back cannot dismiss it
                if (onBackPressedFromDashboard?.invoke() != true) finish()
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                platformBackCallback!!
            )
        }
        // Beta 1.0 onboarding + permission gate. Attached synchronously (before the first frame) so Home never flickers.
        permissionGate = PermissionGate(
            this,
            { findRootBinaryPath() },
            { openInstalledRootManager() },
            onRootStatusChanged = { granted ->
                lastRootPoll = 0L
                refreshRootSnapshot(false)
                if (granted) refreshHeaderVersions(force = true)
            }
        ) {
            requestNotificationPermissionIfNeeded()
            refreshHeaderVersions(force = true)
            refreshRootSnapshot(false)
        }.also { it.startIfNeeded() }
        if (permissionGate?.isShowing != true) requestNotificationPermissionIfNeeded()

        renderDashboard()
        RogTextTheme.apply(window.decorView, this)
        refreshSensorsAsync()
        // Root payload install is user-initiated only (PREPARE/REPAIR button). Opening the app
        // must never copy payload files or create boot hooks, which could overwrite AIO runtime.
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permissionGate?.onPermissionResult()

        if (requestCode == 7001) {
            // Foreground service tetap dapat berjalan meskipun izin notifikasi ditolak.
            // Pada Android 13+, notifikasinya mungkin tidak tampil di notification drawer.
            startBatteryMonitorService()
        }
    }

    // FPS recorder always uses FULL telemetry; the mode selector was removed because
    // historical charts depend on CPU/GPU/temperature samples.

    private fun showFpsHudSettings() {
        val prefs = getSharedPreferences("rog_fps_overlay", Context.MODE_PRIVATE)
        val muted = 0xFFB8C9BD.toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }

        // Automatic overlay is configured here, inside FPS > Overlay Settings.
        val autoHeading = TextView(this).apply {
            text = "AUTOMATIC FPS OVERLAY"
            textSize = 11f
            setTextColor(0xFF19E6BD.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(6))
        }
        body.addView(autoHeading)
        val autoOverlaySwitch = Switch(this).apply {
            text = "Show overlay for selected apps"
            setTextColor(0xFFEAEAEA.toInt())
            textSize = 14f
            isChecked = prefs.getBoolean("auto_overlay_enabled", false)
        }
        body.addView(autoOverlaySwitch)
        val selectedApps = prefs.getStringSet("auto_overlay_packages", emptySet())
            ?.toMutableSet() ?: linkedSetOf()
        val launchableApps = try { launcherApps() } catch (_: Exception) { emptyList() }
        val appPickerButton = secondaryButton("SELECT APPS (${selectedApps.size})") { }
        fun refreshAppPickerLabel() {
            appPickerButton.text = "SELECT APPS (${selectedApps.size})"
        }
        appPickerButton.setOnClickListener {
            val picker = Dialog(this)
            val shell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                // Stacked modal over the FPS settings dialog: needs an almost opaque surface, otherwise the
                // dialog underneath shows through the list.
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat(); setColor(0xF2101820.toInt()); setStroke(dp(1), 0x6679E8DA)
                }
            }
            shell.addView(text("SELECT OVERLAY APPS", 18f, 0xFFF5FFF6.toInt(), true))
            val searchApps = EditText(this).apply {
                hint = "Search installed apps or package name…"
                setSingleLine(true); textSize = 13f
                setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
                setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(14)
            }
            shell.addView(searchApps, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10); bottomMargin = dp(8) })
            val listBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val rows = mutableListOf<Pair<View, String>>()
            launchableApps.forEach { (pkg, label) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    tag = (label + " " + pkg).lowercase(Locale.ROOT)
                    val icon = try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }
                    if (icon != null) addView(ImageView(this@MainActivity).apply {
                        setImageDrawable(icon); layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)); scaleType = ImageView.ScaleType.FIT_CENTER
                    })
                    val title = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, dp(6), 0)
                        addView(text(label, 12f, 0xFFE9F8EC.toInt(), true))
                        addView(text(pkg, 9f, 0xFFB8C9BD.toInt()))
                    }
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(CheckBox(this@MainActivity).apply { isChecked = selectedApps.contains(pkg); tag = pkg
                        setOnCheckedChangeListener { _, checked -> if (checked) selectedApps.add(pkg) else selectedApps.remove(pkg) }
                    })
                }
                rows.add(row to (label + " " + pkg).lowercase(Locale.ROOT)); listBody.addView(row)
            }
            searchApps.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    rows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }
                }
            })
            shell.addView(ScrollView(this).apply { isFillViewport = true; addView(listBody) }, LinearLayout.LayoutParams(-1, 0, 1f))
            shell.addView(primaryButton("DONE (${selectedApps.size} selected)") {
                refreshAppPickerLabel(); picker.dismiss()
            }.apply { setOnClickListener { refreshAppPickerLabel(); picker.dismiss() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            picker.setContentView(shell); picker.setCancelable(true); picker.show()
            applyDialogTextTheme(picker)
            picker.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.85f)
                setLayout(-1, (resources.displayMetrics.heightPixels * 0.86f).toInt())
                setGravity(Gravity.CENTER)
            }
        }
        body.addView(appPickerButton)
        val autoHint = TextView(this).apply {
            text = "The overlay appears only while a selected app is in the foreground. Manual FPS recording remains available when this option is off."
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(3), 0, dp(10))
        }
        body.addView(autoHint)

        // 1. Overlay size
        val sizeHeading = TextView(this).apply {
            text = "OVERLAY SIZE"
            textSize = 11f
            setTextColor(0xFF19E6BD.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(6))
        }
        body.addView(sizeHeading)
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        val sizeEntries = listOf("small" to "Small", "medium" to "Medium", "large" to "Large")
        var chosenSize = prefs.getString("size", "medium") ?: "medium"
        val sizeButtons = ArrayList<TextView>(3)
        fun refreshSizeButtons() {
            sizeButtons.forEach { tv ->
                val selected = tv.tag == chosenSize
                tv.setTextColor(if (selected) 0xFF19E6BD.toInt() else 0xFFEAEAEA.toInt())
                tv.setTypeface(tv.typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        }
        sizeEntries.forEach { (key, label) ->
            val btn = TextView(this).apply {
                text = if (key == chosenSize) "● $label" else "○ $label"
                tag = key
                setTextColor(0xFFEAEAEA.toInt())
                textSize = 13f
                setPadding(dp(4), dp(4), dp(14), dp(4))
                isClickable = true
            }
            sizeButtons += btn
            sizeRow.addView(btn)
        }
        sizeButtons.forEach { btn ->
            btn.setOnClickListener {
                chosenSize = (btn.tag as? String) ?: "medium"
                sizeButtons.forEach { item ->
                    val itemKey = item.tag as? String
                    val itemLabel = sizeEntries.firstOrNull { it.first == itemKey }?.second ?: ""
                    item.text = if (itemKey == chosenSize) "● $itemLabel" else "○ $itemLabel"
                }
                refreshSizeButtons()
            }
        }
        refreshSizeButtons()
        body.addView(sizeRow)

        // 2. Overlay opacity
        val opacityLabel = TextView(this).apply {
            setTextColor(0xFFEAEAEA.toInt())
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
        }
        val opacitySeek = SeekBar(this).apply {
            max = 65
            progress = (prefs.getInt("opacity", 92) - 35).coerceIn(0, 65)
        }
        fun updateOpacityLabel() {
            opacityLabel.text = "Overlay opacity: ${35 + opacitySeek.progress}%"
        }
        opacitySeek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateOpacityLabel()
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        updateOpacityLabel()
        body.addView(opacityLabel)
        body.addView(opacitySeek)

        // PerfMon owns all HUD metric presentation. FPS Recorder settings only control
        // automatic recorder behavior; recording remains independent from the PerfMon window.
        val scroll = ScrollView(this).apply { addView(body) }
        AlertDialog.Builder(this)
            .setTitle("OVERLAY SETTINGS")
            .setView(scroll)
            .setNegativeButton(en("Cancel", "Cancel"), null)
            .setPositiveButton("Save") { _, _ ->
                val editor = prefs.edit()
                // chosenSize updated directly by selector above
                editor.putString("size", chosenSize)
                editor.putInt("opacity", (35 + opacitySeek.progress).coerceIn(35, 100))
                val autoEnabled = autoOverlaySwitch.isChecked && selectedApps.isNotEmpty()
                val autoWasEnabled = prefs.getBoolean("auto_overlay_enabled", false)
                editor.putBoolean("auto_overlay_enabled", autoEnabled)
                editor.putStringSet("auto_overlay_packages", selectedApps.toSet())
                editor.apply()
                if (autoEnabled) {
                    if (!android.provider.Settings.canDrawOverlays(this)) {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + packageName)))
                    } else {
                        try {
                            val intent = Intent(this, FpsRecorderService::class.java)
                                .setAction(FpsRecorderService.ACTION_AUTO_MONITOR)
                            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                        } catch (e: Exception) { toast("Automatic overlay could not start: ${e.message}") }
                    }
                } else {
                    if (autoOverlaySwitch.isChecked && selectedApps.isEmpty()) {
                        toast("Select at least one app for automatic overlay")
                    }
                    if (autoWasEnabled) {
                        try { startService(Intent(this, FpsRecorderService::class.java).setAction(FpsRecorderService.ACTION_DISABLE_AUTO_MONITOR)) } catch (_: Exception) { }
                    }
                }
                if (FpsRecorderService.isOverlayActive) {
                    try {
                        startService(Intent(this, FpsRecorderService::class.java).setAction(FpsRecorderService.ACTION_RELOAD_OVERLAY))
                    } catch (_: Exception) { }
                }
                toast("Overlay settings saved")
            }
            .show().also { applyDialogTextTheme(it) }
    }

    private fun startBatteryMonitorService() {
        if (!monitorPreferences.serviceEnabled) return
        try {
            val intent = Intent(this, BatteryMonitorService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            android.util.Log.e("RogBattery", "Failed to start BatteryMonitorService", e)
            toast(en("Background monitoring failed to start: ${e.message}", "Background monitoring failed to start: ${e.message}"))
        }
    }

    private fun stopBatteryMonitorService() {
        try {
            stopService(Intent(this, BatteryMonitorService::class.java))
        } catch (e: Exception) {
            android.util.Log.e("RogBattery", "Failed to stop BatteryMonitorService", e)
            toast("Failed to stop monitoring: ${e.message}")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.post { RogTextTheme.apply(window.decorView, this) }
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        permissionGate?.onResume()
        refreshHeaderVersions()
        rogThermalSwitchRef?.let { sw -> rogThermalStatusRef?.let { st -> if (sw.isEnabled) requestThermalStatusRefresh(sw, st, quiet = true) } }
        // QS may have changed the authoritative backend mode while this Activity was paused.
        // Re-read immediately on return instead of waiting for the periodic 10-second poll.
        if (getSharedPreferences("rog_first_launch_setup", MODE_PRIVATE).getBoolean("root_granted", false)) {
            refreshRootSnapshot(false)
        }
        val perfPrefs = getSharedPreferences(PerfMonService.PREFS, MODE_PRIVATE)
        if (perfPrefs.getBoolean("enabled", false) && android.provider.Settings.canDrawOverlays(this) && !PerfMonService.isActive) {
            try {
                val intent = Intent(this, PerfMonService::class.java).setAction(PerfMonService.ACTION_START)
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            } catch (e: Exception) { android.util.Log.w("RogBattery", "PerfMon resume start skipped", e) }
        }
        window.decorView.post { RogTextTheme.apply(window.decorView, this) }
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(frequencyRefresh)
        handler.post(refresh)
        handler.post(frequencyRefresh)
        val fpsPrefs = getSharedPreferences("rog_fps_overlay", MODE_PRIVATE)
        val autoApps = fpsPrefs.getStringSet("auto_overlay_packages", emptySet()) ?: emptySet()
        if (fpsPrefs.getBoolean("auto_overlay_enabled", false) && autoApps.isNotEmpty() &&
            android.provider.Settings.canDrawOverlays(this) && !FpsRecorderService.isAutoMonitorRunning) {
            try {
                val intent = Intent(this, FpsRecorderService::class.java)
                    .setAction(FpsRecorderService.ACTION_AUTO_MONITOR)
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            } catch (e: Exception) {
                android.util.Log.w("RogBattery", "Automatic FPS overlay restart skipped", e)
            }
        }
    }

    override fun onPause() {
        activityResumed = false
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(frequencyRefresh)
        super.onPause()
    }

    override fun onBackPressed() {
        if (permissionGate?.isShowing == true) return
        if (onBackPressedFromDashboard?.invoke() == true) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        // Mark first: late root/UI callbacks must not touch a destroyed Activity or its executors.
        activityDestroyed = true
        handler.removeCallbacks(headerRetry)
        // Detach the welcome window without running its dismiss listener: the user did not finish it,
        // so it must neither be marked as shown nor chain the first-launch setup from a dead Activity.
        welcomeDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            try { dialog.dismiss() } catch (_: Exception) { }
        }
        welcomeDialog = null
        // FpsRecorderService owns the daemon lifecycle; leaving/recreating this Activity
        // must not terminate an active overlay or recording session.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            platformBackCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(frequencyRefresh)
        sensorWorker.shutdownNow()
        dashboardWorker.shutdownNow()
        frequencyWorker.shutdownNow()
        thermalWorker.shutdownNow()
        kernelWorker.shutdownNow()
        glassWorker.shutdown()
        super.onDestroy()
    }

    // Home dashboard sub-pages: overview, kernel settings, CPU, GPU, Memory, System, Battery Monitor.
    private fun showDashboardMode(mode: Int) {
        val sv = homeScrollView
        val previous = dashboardMode
        // Remember where the overview was scrolled to before a detail page replaces it,
        // and put the user back there on return (the shorter detail view clamps scrollY to 0).
        if (previous == 0 && mode != 0) homeOverviewScrollY = sv?.scrollY ?: 0
        dashboardMode = mode
        dashboardHomeHeading.visibility = if (mode == 0) View.VISIBLE else View.GONE
        dashboardOverview.visibility = if (mode == 0) View.VISIBLE else View.GONE
        kernelDetail.visibility = if (mode == 1) View.VISIBLE else View.GONE
        cpuDetail.visibility = if (mode == 2) View.VISIBLE else View.GONE
        gpuDetail.visibility = if (mode == 3) View.VISIBLE else View.GONE
        memoryDetail.visibility = if (mode == 4) View.VISIBLE else View.GONE
        systemDetail.visibility = if (mode == 5) View.VISIBLE else View.GONE
        batteryMonitorDetail.visibility = if (mode == 6) View.VISIBLE else View.GONE
        if (mode == 1) refreshKernelSettingsAsync()
        renderDashboardDetails()
        if (sv != null && previous != mode) {
            if (mode == 0) {
                val target = homeOverviewScrollY
                sv.post { sv.scrollTo(0, target) }
            } else {
                sv.post { sv.scrollTo(0, 0) }
            }
        }
    }

    private fun showDashboardOverview() = showDashboardMode(0)

    private fun showKernelSettings() = showDashboardMode(1)
    private fun showDashboardMemory() = showDashboardMode(4)
    private fun showDashboardSystem() = showDashboardMode(5)
    private fun showBatteryMonitorDetail() = showDashboardMode(6)

    private fun showDashboardCpu() = showDashboardMode(2)

    private fun showDashboardGpu() = showDashboardMode(3)

    private fun gpuAvailable(): Boolean {
        val d = dashboardSnapshot
        return d.gpuLoad != null || d.gpuMhz != null || d.gpuMaxMhz != null
    }

    private fun renderDashboardDetails() {
        if (dashboardMode == 2) cpuDetailBody?.let { setIfChanged(it, cpuDetailText()) }
        if (dashboardMode == 3) gpuDetailBody?.let { setIfChanged(it, gpuDetailText()) }
        if (dashboardMode == 4) memoryDetailBody?.let { setIfChanged(it, memoryDetailText()) }
        if (dashboardMode == 5) systemDetailBody?.let { setIfChanged(it, systemDetailText()) }
        if (dashboardMode == 6) batteryMonitorDetailBody?.let { setIfChanged(it, batteryMonitorDetailText()) }
    }

    private fun memoryDetailText(): String {
        val d = dashboardSnapshot
        val rows = mutableListOf<String>()
        val total = d.ramTotalMb
        val used = d.ramUsedMb
        fun gib(mib: Long): String = String.format(Locale.US, "%.1f GiB", mib / 1024.0)
        if (total != null && used != null && total > 0L) {
            val safeUsed = used.coerceIn(0L, total)
            val free = (total - safeUsed).coerceAtLeast(0L)
            rows += "RAM"
            rows += "Total: ${gib(total)}"
            val usedPercent = kotlin.math.round(safeUsed * 100.0 / total).toInt().coerceIn(0, 100)
            val freePercent = 100 - usedPercent
            rows += "Free: ${gib(free)} ($freePercent%)"
            rows += "Used: ${gib(safeUsed)} ($usedPercent%)"
        } else rows += "RAM information is temporarily unavailable."
        val zTotal = d.zramTotalMb
        val zUsed = d.zramUsedMb
        if (zTotal != null || zUsed != null) {
            rows += ""
            rows += "ZRAM"
            rows += "Total: ${zTotal?.takeIf { it > 0L }?.let { gib(it) } ?: "Unavailable"}"
            rows += "Used: ${zUsed?.let { value ->
                val percent = zTotal?.takeIf { it > 0L }?.let { (value.coerceAtMost(it) * 100 / it) }
                "${gib(value)}${percent?.let { " ($it%)" } ?: ""}"
            } ?: "Unavailable"}"
        }
        return rows.joinToString("\n")
    }

    private fun systemDetailText(): String {
        val d = dashboardSnapshot
        return listOfNotNull(
            d.loadAverage?.let { "Loadavg: $it" },
            entropyLabel(d.entropy),
            d.uptime.takeIf { it != "—" }?.let { "Uptime: $it" },
            "Deep sleep: ${deepSleepDetail()}",
            d.wireguardVersion?.let { "WireGuard version: $it" },
            DisplayText.kernelSummary(d.kernelVersion, d.kernelRelease)?.let { "Kernel: $it" },
            d.architecture?.let { "Architecture: $it" }
        ).joinToString("\n").ifBlank { "System information is temporarily unavailable." }
    }

    private fun batteryMonitorDetailText(): String {
        val stats = BatteryMonitorMetrics(this).currentSnapshot()
        val session = sessionEngine.currentSnapshot()
        return listOf(
            "SCREEN ON",
            "Time: ${stats.screenOn} (${stats.screenOnPercent})",
            "Usage: ${stats.lostOnPercent}%",
            "Active drain: ${stats.activeDrain}",
            "",
            "SCREEN OFF",
            "Time: ${stats.screenOff} (${stats.screenOffPercent})",
            "Usage: ${stats.lostOffPercent}%",
            "Deep sleep: ${stats.deepSleep} (${stats.deepSleepPercent})",
            "Idle awake: ${stats.awake} (${stats.awakePercent})",
            "Idle drain: ${stats.idleDrain}",
            "",
            "CURRENT SESSION",
            "Duration: ${session.duration}",
            "Consumption: ${session.consumed}",
            "Screen-on: ${session.screenOn}",
            "Start level: ${session.startLevel}"
        ).joinToString("\n")
    }

    private fun confirmResetBatteryStats() {
        AlertDialog.Builder(this).setTitle("Reset battery statistics?")
            .setMessage("Active session and monitor statistics will reset. Completed session history will be retained.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset") { _, _ ->
                sessionEngine.reset()
                BatteryMonitorMetrics(this).reset()
                lastMetricRows = emptyList()
                renderDashboard()
                renderDashboardDetails()
                toast("Battery statistics reset")
            }.show().also { applyDialogTextTheme(it) }
    }

    private fun showCpuFrequencyStatistics() {
        val clusters = CpuFrequencyStatsReader.readAll()
        val statsPrefs = getSharedPreferences("rog_cpu_frequency_stats", Context.MODE_PRIVATE)
        val showRare = statsPrefs.getBoolean("show_rarely_used", true)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        root.addView(text("Deep sleep: ${BatteryMonitorMetrics.deepSleepLabel(this)}", 12f, 0xFFB8C9BD.toInt()))
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(list) }
        root.addView(tabs)
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(390)))
        val showRareCheck = CheckBox(this).apply {
            text = "Show rarely used frequencies (<1%)"; isChecked = showRare; setTextColor(0xFFEAEAEA.toInt())
        }
        root.addView(showRareCheck)
        if (clusters.isEmpty()) {
            list.addView(text("CPU frequency residency is unavailable. This kernel may not expose cpufreq stats/time_in_state.", 13f, 0xFFE4E4E4.toInt()))
        } else {
            var selected = 0
            fun renderCluster(index: Int) {
                selected = index.coerceIn(0, clusters.lastIndex)
                list.removeAllViews()
                val cluster = clusters[selected]
                list.addView(text("${cluster.name}  ·  CPUs ${cluster.cpus}", 13f, 0xFF19E6BD.toInt(), true))
                val entries = cluster.entries.filter { showRareCheck.isChecked || it.percent >= 1.0 }
                if (entries.isEmpty()) list.addView(text("No frequencies meet the current visibility filter.", 12f, 0xFFE4E4E4.toInt()))
                entries.forEach { entry ->
                    val duration = when {
                        entry.durationMs >= 3_600_000L -> String.format(Locale.US, "%.2f h", entry.durationMs / 3_600_000.0)
                        entry.durationMs >= 60_000L -> String.format(Locale.US, "%.1f min", entry.durationMs / 60_000.0)
                        else -> String.format(Locale.US, "%.1f s", entry.durationMs / 1000.0)
                    }
                    val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
                    row.addView(text("${entry.khz / 1000} MHz   $duration   ${String.format(Locale.US, "%.1f", entry.percent)}%", 12f, 0xFFE4E4E4.toInt()))
                    row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 1000; progress = (entry.percent * 10).toInt().coerceIn(0, 1000)
                    }, LinearLayout.LayoutParams(-1, dp(5)))
                    list.addView(row)
                }
            }
            clusters.forEachIndexed { index, cluster ->
                tabs.addView(secondaryButton(cluster.name) { renderCluster(index) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) leftMargin = dp(5) })
            }
            renderCluster(0)
            showRareCheck.setOnCheckedChangeListener { _, _ -> renderCluster(selected) }
        }
        AlertDialog.Builder(this).setTitle("CPU FREQUENCY STATISTICS").setView(root)
            .setPositiveButton("Refresh") { _, _ -> statsPrefs.edit().putBoolean("show_rarely_used", showRareCheck.isChecked).apply(); showCpuFrequencyStatistics() }
            .setNeutralButton("Reset stats") { _, _ ->
                AlertDialog.Builder(this).setTitle("Reset CPU frequency statistics?")
                    .setMessage("This resets kernel time-in-state counters only. CPU frequency limits and governors are not changed.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset") { _, _ ->
                        toast("Resetting CPU frequency statistics…")
                        Thread {
                            val reset = CpuFrequencyStatsReader.resetAll()
                            runOnUiThread { toast(if (reset) "CPU frequency statistics reset" else "Kernel reset interface is unavailable"); showCpuFrequencyStatistics() }
                        }.start()
                    }.show().also { applyDialogTextTheme(it) }
            }
            .setNegativeButton("Close", null).show().also { applyDialogTextTheme(it) }
    }

    private fun perfMonPrefInt(prefs: android.content.SharedPreferences, key: String, default: Int): Int {
        val raw = prefs.all[key]
        return when (raw) {
            is Int -> raw
            is Long -> raw.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            is Float -> raw.toInt()
            is Double -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            else -> default
        }
    }

    private fun showPerfMonSettings() {
        val prefs = getSharedPreferences(PerfMonService.PREFS, Context.MODE_PRIVATE)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val enabled = CheckBox(this).apply { text = "Enable / Start PerfMon Floating Window"; isChecked = PerfMonService.isActive || prefs.getBoolean("enabled", false); setTextColor(0xFFEAEAEA.toInt()) }
        body.addView(enabled)
        body.addView(text("Display Mode", 13f, 0xFF19E6BD.toInt(), true))
        val modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val manualMode = RadioButton(this).apply { id = View.generateViewId(); text = "Manual — show anywhere (launcher and apps)"; setTextColor(0xFFEAEAEA.toInt()) }
        val automaticMode = RadioButton(this).apply { id = View.generateViewId(); text = "Automatic — show only while a game is foreground"; setTextColor(0xFFEAEAEA.toInt()) }
        modeGroup.addView(manualMode); modeGroup.addView(automaticMode)
        if (prefs.getString("display_mode", PerfMonService.MODE_AUTOMATIC) == PerfMonService.MODE_MANUAL) modeGroup.check(manualMode.id) else modeGroup.check(automaticMode.id)
        body.addView(modeGroup)
        fun slider(title: String, key: String, min: Int, max: Int, default: Int): SeekBar {
            val stored = perfMonPrefInt(prefs, key, default).coerceIn(min, max)
            val label = text("$title: $stored", 12f, 0xFFEAEAEA.toInt())
            body.addView(label)
            val seek = SeekBar(this).apply { this.max = max - min; progress = stored - min }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { label.text = "$title: ${min + progress}" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            body.addView(seek); return seek
        }
        val interval = slider("Refresh interval (ms)", "interval_ms", 500, 5000, 1000)
        val opacity = slider("Opacity (%)", "opacity", 25, 100, 90)
        body.addView(text("Overlay panel size (not text size): controls the outer PerfMon window dimensions. Width changes the panel left-to-right; height changes its top-to-bottom size.", 10f, 0xFFB8C9BD.toInt()))
        val width = slider("Panel width (dp)", "width_dp", 120, 360, 190)
        val height = slider("Panel height (dp)", "height_dp", 90, 500, 210)
        body.addView(text("Component Visibility", 13f, 0xFF19E6BD.toInt(), true))
        val checks = linkedMapOf<String, CheckBox>()
        listOf(
            "show_cpus" to "CPUs", "collapse_clusters" to "Collapse into Clusters",
            "show_current_per_core" to "Current Frequency per-core", "show_load_per_core" to "Load per-core",
            "show_gpu" to "GPU", "show_ram" to "RAM",
            "show_cpu_temp" to "CPU temperature (max)",
            "show_gpu_temp" to "GPU temperature",
            "show_battery_temp" to "Battery temperature"
        ).forEach { (key, label) ->
            val check = CheckBox(this).apply { text = label; isChecked = prefs.getBoolean(key, key != "show_load_per_core"); setTextColor(0xFFEAEAEA.toInt()) }
            checks[key] = check; body.addView(check)
        }
        AlertDialog.Builder(this).setTitle("PERFMON FLOATING WINDOW").setView(ScrollView(this).apply { addView(body) })
            .setNeutralButton("Restore Defaults") { _, _ ->
                prefs.edit().clear().apply()
                stopService(Intent(this, PerfMonService::class.java))
                showPerfMonSettings()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val selectedMode = if (modeGroup.checkedRadioButtonId == manualMode.id) PerfMonService.MODE_MANUAL else PerfMonService.MODE_AUTOMATIC
                val editor = prefs.edit().putBoolean("enabled", enabled.isChecked)
                    .putString("display_mode", selectedMode)
                    .putString("orientation", "vertical")
                    .putBoolean("show_fps", false).putBoolean("show_frame_time", false).putBoolean("show_cpu_temp", false)
                    .putBoolean("show_peak_temps", false)
                    .putLong("interval_ms", (500 + interval.progress).toLong().coerceIn(500L, 5000L))
                    .putInt("opacity", 25 + opacity.progress).putInt("width_dp", 120 + width.progress).putInt("height_dp", 90 + height.progress)
                checks.forEach { (key, check) -> editor.putBoolean(key, check.isChecked) }; editor.apply()
                try {
                    val intent = Intent(this, PerfMonService::class.java).setAction(if (enabled.isChecked) PerfMonService.ACTION_START else PerfMonService.ACTION_STOP)
                    if (enabled.isChecked) {
                        if (!android.provider.Settings.canDrawOverlays(this)) startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + packageName)))
                        else if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                    } else { stopService(Intent(this, PerfMonService::class.java)) }
                } catch (e: Exception) { toast("PerfMon update failed: ${e.message}") }
                toast("PerfMon settings saved")
            }.show().also { applyDialogTextTheme(it) }
    }

    private fun cpuDetailText(): String {
        val body = listOf(cpuCoreLines()).filter { it.isNotBlank() }.joinToString("\n\n")
        return body.ifBlank { "CPU telemetry unavailable on this device" } + "\n\nRead-only. CPU frequency and governor are not changed here."
    }

    private fun gpuDetailText(): String {
        val d = dashboardSnapshot
        val rows = listOfNotNull(
            d.gpuLoad?.let { "Usage: $it%" },
            d.gpuMhz?.let { "Current freq: $it MHz" },
            d.gpuMaxMhz?.let { "Max freq: $it MHz" },
            d.gpuGovernor.takeIf { it.isNotBlank() && it != "—" }?.let { "Governor: $it" },
            d.gpuModel?.takeIf { it.isNotBlank() }?.let { "Model: $it" },
            d.gpuGles?.takeIf { it.isNotBlank() }?.let { "OpenGL ES (full): $it" }
        )
        return if (rows.isEmpty()) "GPU telemetry unavailable on this device" else rows.joinToString("\n")
    }

    private fun dashboardDetailPage(title: String, onBody: (TextView) -> Unit): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        page.addView(text("‹  HOME", 12f, 0xFF19E6BD.toInt(), true).apply {
            setPadding(dp(4), dp(10), dp(4), dp(12))
            setOnClickListener { showDashboardOverview() }
        })
        page.addView(pageHeading(title, "READ-ONLY  ·  NO WRITES"))
        val card = glassCard(page, 14)
        val body = text("Waiting for telemetry…", 12f, 0xFFE4E4E4.toInt())
        card.addView(body)
        onBody(body)
        return page
    }

    private fun refreshKernelSettingsAsync() {
        if (activityDestroyed || isFinishing || isDestroyed || !kernelBusy.compareAndSet(false, true)) return
        kernelLastRefresh = System.currentTimeMillis()
        try { kernelWorker.execute {
            try { kernelSnapshot = KernelSettingsReader.read() }
            catch (_: Exception) { }
            finally { kernelBusy.set(false) }
        } } catch (_: java.util.concurrent.RejectedExecutionException) { kernelBusy.set(false) }
    }

    private fun renderKernelSettings() {
        if (kernelSectionBodies.isEmpty()) return
        kernelSectionBodies.forEachIndexed { i, tv ->
            val value = kernelSnapshot.getOrNull(i)?.lines?.joinToString("\n") ?: "Waiting for kernel settings…"
            if (tv.text.toString() != value) tv.text = value
        }
    }

    // Periodic refresh: throttled to 1 s, and skipped while a read is already running (P5),
    // so periodic ticks never queue extra reads. Forced refreshes use requestDashboardRefresh() directly.
    private fun refreshDashboardAsync() {
        if (System.currentTimeMillis() - dashboardLastRefresh < 1_000L) return
        if (dashboardBusy.get()) return
        requestDashboardRefresh()
    }

    // Forced refresh (after a mode apply or a root snapshot). Never dropped: a request that arrives
    // while a read is running sets a flag, and the running worker performs one more read.
    private fun requestDashboardRefresh() {
        if (activityDestroyed || isFinishing || isDestroyed) return
        dashboardRefreshRequested.set(true)
        startDashboardWorkerIfIdle()
    }

    // At most one dashboard read runs at a time, all on dashboardWorker.
    // Lost-wakeup safe: the worker clears busy, then re-checks the flag and restarts if a request came in.
    private fun startDashboardWorkerIfIdle() {
        if (activityDestroyed || isFinishing || isDestroyed || !dashboardBusy.compareAndSet(false, true)) return
        try { dashboardWorker.execute {
            try {
                while (dashboardRefreshRequested.getAndSet(false)) {
                    val readStartedAt = System.currentTimeMillis()
                    dashboardLastRefresh = readStartedAt
                    val previous = dashboardSnapshot
                    var fresh = try { DeviceDashboardReader.read(applicationContext) } catch (_: Exception) { DeviceDashboardSnapshot() }
                    // A single failed ZRAM read (denied/empty /proc/swaps) must not flip the Home card to
                    // "Unavailable": keep the last good values until a read really reports none repeatedly.
                    if (fresh.zramTotalMb == null && previous.zramTotalMb != null && ++zramMissStreak < 5) {
                        fresh = fresh.copy(zramUsedMb = previous.zramUsedMb, zramTotalMb = previous.zramTotalMb, zramRamMb = previous.zramRamMb)
                    } else if (fresh.zramTotalMb != null) zramMissStreak = 0
                    dashboardSnapshot = fresh
                    dashboardFreshAt = readStartedAt
                    // A mode change is waiting for live values to confirm it: redraw the profile card now.
                    if (modeAppliedAtMs != 0L && readStartedAt >= modeAppliedAtMs) {
                        runOnUiThread { lastRogData?.let { if (!activityDestroyed) renderRog(it) }; modeAppliedAtMs = 0L }
                    }
                }
            } finally {
                dashboardBusy.set(false)
                if (!activityDestroyed && !isFinishing && !isDestroyed && dashboardRefreshRequested.get()) startDashboardWorkerIfIdle()
            }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {
            dashboardBusy.set(false)
            dashboardRefreshRequested.set(false)
        }
    }

    // One Deep sleep value for the System card and the notification (see BatteryMonitorMetrics.deepSleepLabel).
    private fun deepSleepLabel(): String = BatteryMonitorMetrics.deepSleepLabel(this)


    // Clock telemetry is sampled independently from expensive dashboard/root reads.
    private fun refreshLiveFrequenciesAsync() {
        if (activityDestroyed || isFinishing || isDestroyed || !frequencyBusy.compareAndSet(false, true)) return
        frequencyLastRefresh = System.currentTimeMillis()
        try {
            frequencyWorker.execute {
                val live = try { DeviceDashboardReader.readLiveFrequencies() }
                    catch (_: Exception) { DashboardLiveFrequencies(emptyMap(), null) }
                runOnUiThread {
                    try {
                        if (!activityDestroyed && !isFinishing && !isDestroyed) {
                            val old = dashboardSnapshot
                            val updatedCores = old.cpuCores.map { core ->
                                core.copy(mhz = live.cpuMhzByIndex[core.index])
                            }
                            dashboardSnapshot = old.copy(
                                cpuCores = if (updatedCores.isNotEmpty()) updatedCores else old.cpuCores
                            )
                            // Signatures make this update touch only CPU/GPU cards whose values changed.
                            renderDashboard()
                            renderDashboardDetails()
                        }
                    } finally { frequencyBusy.set(false) }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { frequencyBusy.set(false) }
    }

    private fun renderDashboard() {
        if (!::dashboardContent.isInitialized) return
        val d = dashboardSnapshot
        // FKM row order and wording. A row is shown only when its value was read from the device.
        val cpuRows = mutableListOf<FkmRow>()
        // CPU load is already shown once in the card header ("CPU  NN%"); no duplicate "System load" row here.
        val clusters = d.cpuCores.groupBy { it.cluster }.values.toList()
        // Values follow the live sysfs state: cur = scaling_cur_freq, max = scaling_max_freq (active
        // cap, changed when the ROG mode is applied), hardware = cpuinfo_max_freq (informational only).
        clusters.forEachIndexed { i, cores ->
            val prefix = when {
                clusters.size == 1 -> ""
                i == 0 -> "Little "
                i == 1 -> "Big "
                i == 2 -> "Prime "
                else -> return@forEachIndexed
            }
            cores.firstOrNull { it.maxMhz != null }?.maxMhz?.let { cpuRows += FkmRow("${prefix}Max freq: $it MHz") }
        }
        // Hardware max (info) digabung satu baris untuk semua cluster, bukan satu baris per cluster.
        val hwParts = clusters.mapIndexedNotNull { i, cores ->
            val hw = cores.firstOrNull { it.hwMaxMhz != null }?.hwMaxMhz ?: return@mapIndexedNotNull null
            val label = when {
                clusters.size == 1 -> null
                i == 0 -> "Little"
                i == 1 -> "Big"
                i == 2 -> "Prime"
                else -> null
            }
            if (label == null) "$hw MHz" else "$label $hw MHz"
        }
        if (hwParts.isNotEmpty()) cpuRows += FkmRow("Hardware Max (info): ${hwParts.joinToString(" · ")}")
        d.cpuCores.firstOrNull { it.governor.isNotBlank() && it.governor != "—" }?.let { cpuRows += FkmRow("Governor: ${it.governor}") }

        val gpuRows = mutableListOf<FkmRow>()
        d.gpuLoad?.let { gpuRows += FkmRow("Usage: $it%") }
        d.gpuMhz?.let { gpuRows += FkmRow("Current freq: $it MHz") }
        d.gpuMaxMhz?.let { gpuRows += FkmRow("Max freq: $it MHz") }
        // Same source as FKM: Vendor, Renderer and Version from the GL strings, Model is the full SurfaceFlinger GLES line.
        d.gpuGles?.let { gles ->
            val parts = gles.split(", ", limit = 3)
            if (parts.size == 3) {
                gpuRows += FkmRow("Vendor: ${parts[0]}")
                gpuRows += FkmRow("Renderer: ${parts[1]}")
                gpuRows += FkmRow("Version: ${parts[2]}")
            }
        }

        val memRows = mutableListOf<FkmRow>(FkmRow("RAM", bold = true))
        val total = d.ramTotalMb?.toLong()
        val used = d.ramUsedMb?.toLong()
        if (total != null) memRows += FkmRow("Total: $total MiB")
        if (total != null && used != null && total > 0L) {
            val free = (total - used).coerceAtLeast(0L)
            val usedPercent = kotlin.math.round(used.coerceIn(0L, total) * 100.0 / total).toInt().coerceIn(0, 100)
            val freePercent = 100 - usedPercent
            memRows += FkmRow("Free: $free MiB ($freePercent%)")
            memRows += FkmRow("Used: $used MiB ($usedPercent%)")
        }
        val zTotal = d.zramTotalMb?.toLong()
        val zUsed = d.zramUsedMb?.toLong()
        // Total and Used always stay visible; a missing value is shown as Unavailable instead of hiding the card.
        memRows += FkmRow("ZRAM", bold = true, gapTop = true)
        val zramDisabled = zTotal == 0L && zUsed == 0L
        memRows += FkmRow("Total: ${when { zramDisabled -> "0 MiB (Disabled)"; zTotal != null -> "$zTotal MiB"; else -> "Unavailable" }}")
        memRows += FkmRow("Used: ${when { zramDisabled -> "0 MiB (Disabled)"; zUsed != null -> if (zTotal != null && zTotal > 0L) "$zUsed MiB (${zUsed * 100 / zTotal}%)" else "$zUsed MiB"; else -> "Unavailable" }}")

        // FKM 7.0.48 Dashboard battery card: capacity, percentage, status, health, temperature.
        // Values come from the device snapshot / Android battery sticky intent; no synthetic fields.
        val sensors = latestSensors
        val batRows = mutableListOf<FkmRow>()
        // Prefer measured sysfs capacity; BatterySensorReader retains the last valid value on transient failures.
        val capacityFresh = sensors.chargeFullUah?.takeIf { it in 1L..20_000_000L }
        val capacityText = capacityFresh?.let { String.format(Locale.US, "%.0f mAh", it / 1000.0) } ?: "—"
        val fgEstimatedText = BatterySensorReader.stableFgEstimateMah(sensors)?.let { String.format(Locale.US, "%.0f mAh", it) } ?: "—"
        val designCapacityText = sensors.designMah?.let { String.format(Locale.US, "%.0f mAh", it) } ?: "—"
        val voltageText = sensors.voltageNowUv?.div(1000L)?.let { "$it mV" } ?: "—"
        val currentText = sensors.currentNowUa?.let { String.format(Locale.US, "%+.0f mA", it / 1000.0) } ?: "—"
        val powerText = if (sensors.currentNowUa != null && sensors.voltageNowUv != null) {
            val watts = kotlin.math.abs(sensors.currentNowUa.toDouble()) * sensors.voltageNowUv.toDouble() / 1_000_000_000_000.0
            String.format(Locale.US, "%.2f W", watts)
        } else "—"
        // Keep rendering snapshot-only: do not query BatteryManager from the UI thread.
        // Fallback to the Android sticky battery intent (already used for status/health): a missing sysfs
        // field never shows "—" while Android still reports a valid level or temperature.
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val stickyLevel = sticky?.let {
            val raw = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (raw >= 0 && scale > 0) raw * 100 / scale else -1
        } ?: -1
        val stickyTempC = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it in 1..800 }?.div(10.0)
        val batteryLevel = sensors.level ?: stickyLevel
        val levelText = batteryLevel.takeIf { it in 0..100 }?.let { "$it%" } ?: "—"
        val temperatureText = (sensors.batteryTempC ?: stickyTempC)?.let { formatTemperature(it) } ?: "—"
        // Label dan format mengikuti FKM 7.0.48 (strings: "Capacity", "Charge level", "Status", "Health: estimated", "Temperature").
        val sensorsNow = latestSensors
        val measuredHealthPct = sensorsNow.healthPercent
        val estimatedHealthPct = if (measuredHealthPct == null && sensorsNow.chargeFullUah?.let { it > 0L } != true) {
            val fg = BatterySensorReader.stableFgEstimateMah(sensorsNow)
            val design = sensorsNow.designMah
            if (fg != null && design != null && design > 0.0) fg * 100.0 / design else null
        } else null
        val healthText = when {
            measuredHealthPct != null && measuredHealthPct > 100.0 ->
                "100% (${englishText(batteryHealth())}) · fuel gauge reports ${String.format(Locale.US, "%.1f", measuredHealthPct)}%"
            measuredHealthPct != null -> "${String.format(Locale.US, "%.1f", measuredHealthPct)}% (${englishText(batteryHealth())})"
            estimatedHealthPct != null -> "estimated ${String.format(Locale.US, "%.1f", estimatedHealthPct)}% (${englishText(batteryHealth())})"
            else -> englishText(batteryHealth())
        }
        val tempRounded = (sensorsNow.batteryTempC ?: stickyTempC)?.let { formatTemperature(it) } ?: "—"
        batRows += FkmRow("Capacity: $capacityText")
        batRows += FkmRow("FG estimated capacity: $fgEstimatedText")
        batRows += FkmRow("Design capacity: $designCapacityText")
        batRows += FkmRow("Charge level: $levelText")
        batRows += FkmRow("Status: ${sensorsNow.status ?: englishText(batteryStatus())}")
        batRows += FkmRow("Current: $currentText")
        batRows += FkmRow("Voltage: $voltageText")
        batRows += FkmRow("Power: $powerText")
        batRows += FkmRow("Health: $healthText")
        batRows += FkmRow("Temperature: $tempRounded")

        val sysRows = mutableListOf<FkmRow>()
        d.loadAverage?.let { sysRows += FkmRow("Loadavg: $it") }
        entropyLabel(d.entropy)?.let { sysRows += FkmRow(it) }
        if (d.uptime != "—") sysRows += FkmRow("Uptime: ${d.uptime}")
        sysRows += FkmRow("Deep sleep: ${deepSleepDetail()}")
        d.wireguardVersion?.let { sysRows += FkmRow("Wireguard version: $it") }
        // FKM menampilkan satu baris kernel dari /proc/version. Baris rilis, build, dan compiler dihapus (duplikasi).
        DisplayText.kernelSummary(d.kernelVersion, d.kernelRelease)?.let { sysRows += FkmRow("Kernel: $it") }

        // Update only the card whose displayed data changed. CPU frequency changes no
        // longer force all five dashboard cards to be torn down and rebuilt each second.
        val cpuLoad = d.cpuCores.mapNotNull { it.loadPercent }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        (dashboardContent.findViewWithTag<TextView>("dashboard_cpu_header"))?.text = "CPU${cpuLoad?.let { "  $it%" } ?: ""}"
        (dashboardContent.findViewWithTag<TextView>("dashboard_gpu_header"))?.text = "GPU${d.gpuLoad?.let { "  $it%" } ?: ""}"
        fillFkmRows("dashboard_cpu", cpuRows, { fkmCpuGrid(d.cpuCores) }, d.cpuCores.joinToString(",") { "${it.index}:${it.mhz}:${it.online}" } + "|" + cpuLoad)
        fillFkmRows("dashboard_gpu", emptyList(), { fkmGpuPanel(d) }, listOf(d.gpuMhz, d.gpuMinMhz, d.gpuMaxMhz, d.gpuLoad, d.gpuModel, d.gpuGles).joinToString("|"))
        fillFkmRows("dashboard_memory", emptyList(), { fkmMemoryPanel(d) }, listOf(d.ramUsedMb, d.ramTotalMb, d.zramUsedMb, d.zramTotalMb).joinToString("|"))
        fillFkmRows("dashboard_battery", batRows, null)
        fillFkmRows("dashboard_system", sysRows, null)
        window.decorView.post { RogTextTheme.apply(window.decorView, this) }
    }

    /**
     * Update a dashboard card's existing view tree when its shape is unchanged.
     * A one-second telemetry refresh must not detach/recreate every row in a card.
     * Returns false only when the existing and desired trees have different shapes.
     */
    private fun syncDashboardView(existing: View, desired: View): Boolean {
        if (existing.javaClass != desired.javaClass) return false
        when {
            existing is TextView && desired is TextView -> {
                if (existing.text.toString() != desired.text.toString()) existing.text = desired.text
                return true
            }
            existing is ProgressBar && desired is ProgressBar -> {
                if (existing.max != desired.max) existing.max = desired.max
                if (existing.progress != desired.progress) existing.progress = desired.progress
                return true
            }
            existing is android.view.ViewGroup && desired is android.view.ViewGroup -> {
                if (existing.childCount != desired.childCount) return false
                for (index in 0 until existing.childCount) {
                    if (!syncDashboardView(existing.getChildAt(index), desired.getChildAt(index))) return false
                }
                return true
            }
            else -> return true
        }
    }

    private fun fillFkmRows(tag: String, rows: List<FkmRow>, gridFactory: (() -> LinearLayout)?, extraSignature: String = "") {
        val box = dashboardContent.findViewWithTag<LinearLayout>(tag) ?: return
        val signature = rows.joinToString("\u0000") { "${it.text}:${it.bold}:${it.gapTop}" } + "\u0001" + extraSignature
        if (dashboardCardSignatures[tag] == signature) return
        // Build the desired state off-tree. If the structure is stable (the normal telemetry
        // path), update TextViews/ProgressBars in place and keep the attached hierarchy intact.
        val views = mutableListOf<View>()
        gridFactory?.invoke()?.let { views += it }
        rows.forEach { views += fkmRowView(it) }
        if (rows.isEmpty() && gridFactory == null) views += fkmRowView(FkmRow("Waiting for telemetry…"))
        val sameShape = box.childCount == views.size && views.indices.all { index ->
            syncDashboardView(box.getChildAt(index), views[index])
        }
        if (!sameShape) {
            // Structural changes (for example, a different CPU core count) are rare; only
            // those changes rebuild the card. Ordinary value refreshes never detach its rows.
            box.removeAllViews()
            views.forEach { box.addView(it) }
        }
        dashboardCardSignatures[tag] = signature
    }

    // FKM: "Entropy: avail/pool (xx,xx% available)" dengan format angka locale Indonesia.
    private fun entropyLabel(raw: String?): String? {
        val parts = raw?.trim()?.split("/") ?: return null
        if (parts.size != 2) return null
        val avail = parts[0].trim().toIntOrNull() ?: return null
        val pool = parts[1].trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val pct = avail * 100.0 / pool
        return "Entropy: $avail/$pool (${String.format(Locale.forLanguageTag("id-ID"), "%.2f", pct)}% available)"
    }

    // "Deep sleep: 31m 2s (8%)": CPU suspended time since boot (exact: elapsedRealtime - uptimeMillis) as a share of
    // elapsed realtime. Not derived from the app's own sampler, so it is correct right after install and after process death.
    private fun deepSleepDetail(): String {
        val ms = BatteryMonitorMetrics.deepSleepSinceBootMs()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val pct = if (elapsed > 0L) (ms * 100L / elapsed).coerceIn(0L, 100L) else 0L
        return "${fkmDurationText(ms / 1000L)} ($pct%)"
    }

    private fun readKernelVersion(): String? = try {
        java.io.File("/proc/version").readText().trim().takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    private class FkmRow(val text: String, val bold: Boolean = false, val gapTop: Boolean = false)

    // FKM card: header tab on the top edge, dark card with accent stroke, rows inside.
    private fun fkmCard(
        parent: LinearLayout,
        title: String,
        icon: Int,
        tag: String,
        onClick: (() -> Unit)? = null,
        footer: ((LinearLayout) -> Unit)? = null,
        referenceStyle: Boolean = false
    ): LinearLayout {
        val frame = FrameLayout(this)
        parent.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val card = FrameLayout(this).apply {
            background = rogGlassBackground(16)
            elevation = dp(3).toFloat()
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x3379E8DA), null, null)
                setOnClickListener { onClick() }
            }
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (referenceStyle) dp(16) else 0, if (referenceStyle) dp(14) else dp(24), if (referenceStyle) dp(16) else 0, if (footer != null) dp(8) else dp(16))
        }
        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            this.tag = tag
        }
        if (referenceStyle) {
            val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(9)) }
            val iconTile = FrameLayout(this).apply {
                background = glassSelectedBackground(12)
                addView(ImageView(this@MainActivity).apply {
                    val drawable = this@MainActivity.getDrawable(icon)?.mutate()
                    drawable?.setTint(0xFFA8F2C2.toInt())
                    setImageDrawable(drawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            headerRow.addView(iconTile, LinearLayout.LayoutParams(dp(42), dp(42)))
            val titleText = TextView(this).apply {
                text = title; this.tag = "${tag}_header"; textSize = 16f
                setTextColor(0xFFF5F5F5.toInt()); setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(12), 0, 0, 0)
            }
            headerRow.addView(titleText, LinearLayout.LayoutParams(0, -2, 1f))
            headerRow.addView(TextView(this).apply {
                text = "›"; textSize = 28f; gravity = Gravity.CENTER
                setTextColor(0xBFFFFFFF.toInt())
            }, LinearLayout.LayoutParams(dp(24), dp(42)))
            body.addView(headerRow)
            body.addView(rows, LinearLayout.LayoutParams(-1, -2))
            if (footer != null) {
                val foot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                body.addView(foot, LinearLayout.LayoutParams(-1, -2))
                footer(foot)
            }
            card.addView(body, FrameLayout.LayoutParams(-1, -2))
            frame.addView(card, FrameLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); leftMargin = dp(8); rightMargin = dp(8) })
            return rows
        }
        body.addView(rows, LinearLayout.LayoutParams(-1, -2))
        if (footer != null) {
            val foot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(foot, LinearLayout.LayoutParams(-1, -2))
            footer(foot)
        }
        card.addView(body, FrameLayout.LayoutParams(-1, -2))
        frame.addView(card, FrameLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); leftMargin = dp(8); rightMargin = dp(8) })
        val header = TextView(this).apply {
            text = title
            this.tag = "${tag}_header"
            textSize = 14f
            setTextColor(0xFFE9FFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            val iconDrawable = this@MainActivity.getDrawable(icon)?.mutate()
            iconDrawable?.setTint(0xFFE9FFFF.toInt())
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconDrawable, null, null, null)
            compoundDrawablePadding = dp(8)
            setPadding(dp(8), dp(6), dp(12), dp(6))
            background = glassSelectedBackground(10)
            // Harus di atas kartu (elevation kartu 3dp). Dengan 2dp, kartu menutupi judul.
            elevation = dp(8).toFloat()
        }
        frame.addView(header, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { leftMargin = dp(24) })
        header.bringToFront()
        return rows
    }

    private fun fkmRowView(row: FkmRow): TextView = TextView(this).apply {
        val label = android.text.SpannableStringBuilder(row.text)
        val boldEnd = if (row.bold) row.text.length else row.text.indexOf(':').let { if (it >= 0) it + 1 else 0 }
        if (boldEnd > 0) label.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, boldEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text = label
        textSize = 14f
        setTextColor(0xFFFFFFFF.toInt())
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(24)
        setPadding(dp(16), 0, dp(16), 0)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { if (row.gapTop) topMargin = dp(8) }
    }

    // FKM-style CPU detail: individual CPU0..CPU7 cells (four columns), then one
    // compact line per cluster. This preserves per-core visibility without repeating rows.
    private fun fkmCpuGrid(cores: List<DashboardCpuCore>): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
        }
        val sorted = cores.sortedBy { it.index }
        sorted.chunked(4).forEach { group ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEach { core ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(2), dp(5), dp(2), dp(5))
                }
                cell.addView(TextView(this).apply {
                    text = "CPU ${core.index}"; textSize = 12f
                    setTextColor(0xBFFFFFFF.toInt()); gravity = Gravity.CENTER
                })
                val frequency = when {
                    core.online == false -> "OFFLINE"
                    core.mhz != null -> "${core.mhz} MHz"
                    else -> "—"
                }
                cell.addView(TextView(this).apply {
                    text = frequency; textSize = 14f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
                })
                cell.addView(TextView(this).apply {
                    text = core.loadPercent?.let { "$it%" } ?: "—"
                    textSize = 11f; setTextColor(0xDFFFFFFF.toInt()); gravity = Gravity.CENTER
                })
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            repeat((4 - group.size).coerceAtLeast(0)) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            root.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        val summary = sorted.filter { it.online != false }.groupBy { it.cluster }
        val summaryText = summary.entries.joinToString("  ·  ") { (cluster, members) ->
            val name = when (cluster.uppercase(Locale.ROOT)) {
                "LITTLE" -> "Little"; "BIG" -> "Big"; "PRIME" -> "Prime"
                else -> cluster.replace("CLUSTER ", "Cluster ")
            }
            val values = members.sortedBy { it.index }.mapIndexed { index, core ->
                val mhz = core.mhz?.toString() ?: "—"
                val ordinal = when (name) {
                    "Little" -> "Little ${index + 1}"
                    "Big" -> "Big ${index + 1}"
                    "Prime" -> "Prime ${index + 1}"
                    else -> "CPU ${core.index}"
                }
                "$ordinal $mhz"
            }
            values.joinToString("  ")
        }
        if (summaryText.isNotBlank()) root.addView(TextView(this).apply {
            text = summaryText + " MHz"
            textSize = 12f; setTextColor(0xDFFFFFFF.toInt())
            gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(4))
        }, LinearLayout.LayoutParams(-1, -2))
        return root
    }

    private fun fkmGpuPanel(d: DeviceDashboardSnapshot): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(14)) }
        val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun metric(label: String, value: String) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(3), dp(6), dp(8)) }
            col.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(0xBFFFFFFF.toInt()) })
            col.addView(TextView(this).apply { text = value; textSize = 17f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()) })
            metrics.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        metric("Current", d.gpuMhz?.let { "$it MHz" } ?: "—")
        metric("Min freq", d.gpuMinMhz?.let { "$it MHz" } ?: "—")
        metric("Max freq", d.gpuMaxMhz?.let { "$it MHz" } ?: "—")
        panel.addView(metrics)
        val identity = d.gpuModel?.takeIf { it.isNotBlank() } ?: d.gpuGles?.takeIf { it.isNotBlank() } ?: "Qualcomm Adreno GPU"
        panel.addView(TextView(this).apply { text = identity; textSize = 14f; setTextColor(0xFFFFFFFF.toInt()); setPadding(0, dp(4), 0, dp(3)) })
        // Short driver summary on the card; the full GL strings are in the GPU detail page and debug report.
        DisplayText.gpuDriverSummary(d.gpuGles)?.takeIf { it != identity }?.let { summary ->
            panel.addView(TextView(this).apply { text = summary; textSize = 12f; setTextColor(0xBFFFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        return panel
    }

    private fun fkmMemoryPanel(d: DeviceDashboardSnapshot): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), dp(8), dp(16), dp(16)) }
        fun memoryColumn(title: String, usedMb: Long?, totalMb: Long?) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, dp(10), 0) }
            col.addView(TextView(this).apply { text = title; textSize = 13f; setTextColor(0xFFFFFFFF.toInt()) })
            val total = totalMb?.takeIf { it > 0L }
            val used = usedMb?.takeIf { it >= 0L }
            val percent = if (total != null && used != null) (used.coerceAtMost(total) * 100.0 / total).toInt().coerceIn(0,100) else null
            val usedText = if (used != null && total != null) String.format(Locale.US, "%.1f / %.1f GiB (%d%%)", used / 1024.0, total / 1024.0, percent ?: 0) else "Unavailable"
            col.addView(TextView(this).apply { text = usedText; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); setPadding(0, dp(3), 0, dp(8)) })
            val track = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = percent ?: 0
                progressTintList = android.content.res.ColorStateList.valueOf(0xFFA8F2C2.toInt())
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33444444)
            }
            col.addView(track, LinearLayout.LayoutParams(-1, dp(7)))
            panel.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        memoryColumn("RAM", d.ramUsedMb, d.ramTotalMb)
        memoryColumn("ZRAM", d.zramUsedMb, d.zramTotalMb)
        return panel
    }

    private fun fkmOutlinedButton(label: String, icon: Int, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        setTextColor(0xFF79E8DA.toInt())
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0xFF79E8DA.toInt())
        }
        val iconDrawable = this@MainActivity.getDrawable(icon)?.mutate()
        iconDrawable?.setTint(0xFF79E8DA.toInt())
        setCompoundDrawablesRelativeWithIntrinsicBounds(iconDrawable, null, null, null)
        compoundDrawablePadding = dp(8)
        isClickable = true
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16); topMargin = dp(8) }
    }

    // CPU detail = one summary line per cluster (Little / Big / Prime). Per-core rows and the "System load" line were
    // removed: load is already in the card header, and uptime / Deep sleep live only in the System card.
    private fun cpuCoreLines(): String {
        val d = dashboardSnapshot
        val lines = mutableListOf<String>()
        d.cpuCores.groupBy { it.cluster }.forEach { (cluster, cores) ->
            if (lines.isNotEmpty()) lines += ""
            lines += cluster.ifBlank { "CLUSTER" }
            val online = cores.filter { it.online != false }
            val parts = mutableListOf<String>()
            online.mapNotNull { it.mhz }.maxOrNull()?.let { parts += "cur $it MHz" }
            online.mapNotNull { it.loadPercent }.takeIf { it.isNotEmpty() }?.let { parts += "load ${it.average().toInt()}%" }
            online.firstOrNull { it.governor.isNotBlank() && it.governor != "—" }?.let { parts += "gov ${it.governor}" }
            val capMin = cores.firstNotNullOfOrNull { it.minMhz }
            val capMax = cores.firstNotNullOfOrNull { it.maxMhz }
            if (capMin != null && capMax != null) parts += "min $capMin · max $capMax MHz (active cap)"
            cores.firstNotNullOfOrNull { it.hwMaxMhz }?.let { parts += "hw max $it MHz" }
            lines += if (online.isEmpty()) "Offline" else parts.joinToString("  ·  ").ifBlank { "—" }
        }
        return lines.joinToString("\n")
    }

    private fun setIfChanged(tv: TextView, value: String) {
        if (tv.text.toString() != value) tv.text = value
    }

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), 0x558FA8FF.toInt())
        }

    // Glass Studio settings inspired by PLEnhanced's glass editor.
    // Blur is applied to the editor dialog's backdrop where Android supports window blur;
    // app cards use lightweight translucent surfaces to keep scrolling responsive.
    private var glassPaletteIndex = 0
    private var glassTintPercent = 100
    private var glassBlurRadius = 0
    private var glassLiquidTintPercent = 10
    private var glassRefractionPercent = 100
    private var glassDepthPercent = 100
    private var glassDispersionPercent = 100
    private var glassVibrancyPercent = 0
    private var glassOutlinePercent = 100
    private var glassShadowDp = 2
    private var glassPerformanceMode = true
    private var glassBackdropMode = "system"
    private var glassCustomWallpaperPath = ""
    // Frosted = soft matte translucency; Liquid = AGSL lens refraction when supported.
    private var glassLiquidStyle = true
    private var glassSolidStyle = false
    private var glassWindowBlurActive = false

    private fun readGlassEditorSettings() {
        val prefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
        glassTintPercent = prefs.getInt("glass_tint_percent", 100).coerceIn(20, 100)
        glassBlurRadius = prefs.getInt("glass_liquid_blur_dp", 0).coerceIn(0, 30)
        glassLiquidTintPercent = prefs.getInt("glass_liquid_tint_percent", 10).coerceIn(0, 100)
        glassRefractionPercent = prefs.getInt("glass_liquid_refraction", 100).coerceIn(0, 200)
        glassDepthPercent = prefs.getInt("glass_liquid_depth", 100).coerceIn(0, 200)
        glassDispersionPercent = prefs.getInt("glass_liquid_dispersion", 100).coerceIn(0, 200)
        glassVibrancyPercent = prefs.getInt("glass_liquid_vibrancy", 0).coerceIn(0, 100)
        glassOutlinePercent = prefs.getInt("glass_outline_percent", 100).coerceIn(0, 100)
        glassShadowDp = prefs.getInt("glass_shadow_dp", 7).coerceIn(0, 16)
        glassPerformanceMode = prefs.getBoolean("glass_performance_mode", true)
        glassBackdropMode = prefs.getString("backdrop_mode", "system")?.takeIf { it == "custom" } ?: "system"
        glassCustomWallpaperPath = prefs.getString("backdrop_custom_path", "").orEmpty()
        glassLiquidStyle = prefs.getBoolean("glass_liquid_style", true)
        glassSolidStyle = prefs.getBoolean("glass_solid_style", false)
    }

    private fun applyGlassWindowEffects() {
        glassWindowBlurActive = false
        try {
            if (glassBackdropMode == "system") {
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            }
        } catch (_: Exception) { }
        if (android.os.Build.VERSION.SDK_INT < 31) return
        try {
            val blurEnabled = !glassPerformanceMode && glassBlurRadius > 0
            if (blurEnabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundBlurRadius(dp(glassBlurRadius))
                window.attributes = window.attributes.apply { dimAmount = 0.12f }
                glassWindowBlurActive = true
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundBlurRadius(0)
            }
        } catch (_: Exception) {
            try {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundBlurRadius(0)
            } catch (_: Exception) { }
            glassWindowBlurActive = false
        }
    }

    private fun fallbackGlassBackdrop(): Bitmap {
        val w = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val h = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(0xFF152B3A.toInt(), 0xFF26304A.toInt(), 0xFF49345B.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return bitmap
    }

    private fun centerCropBitmap(source: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        val scale = maxOf(targetWidth.toFloat() / source.width, targetHeight.toFloat() / source.height)
        val scaledWidth = (source.width * scale).toInt().coerceAtLeast(targetWidth)
        val scaledHeight = (source.height * scale).toInt().coerceAtLeast(targetHeight)
        val scaled = Bitmap.createScaledBitmap(source, scaledWidth, scaledHeight, true)
        val left = ((scaledWidth - targetWidth) / 2).coerceAtLeast(0)
        val top = ((scaledHeight - targetHeight) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(scaled, left, top, targetWidth, targetHeight)
        if (scaled !== source && scaled !== cropped) scaled.recycle()
        return cropped
    }

    private fun decodeWallpaperStream(input: InputStream): Bitmap? {
        val bytes = input.readBytes()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val metrics = resources.displayMetrics
        val targetW = metrics.widthPixels.coerceAtLeast(1)
        val targetH = metrics.heightPixels.coerceAtLeast(1)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val cropped = centerCropBitmap(decoded, targetW, targetH)
        if (decoded !== cropped) decoded.recycle()
        return cropped
    }

    /** Separable sliding-window box blur; always called on glassWorker, never the UI thread. */
    private fun blurGlassBitmap(source: Bitmap, radiusPx: Int): Bitmap {
        val radius = radiusPx.coerceIn(0, 72)
        if (radius == 0) return source
        val w = source.width; val h = source.height
        val input = IntArray(w * h)
        source.getPixels(input, 0, w, 0, 0, w, h)
        val temp = IntArray(input.size)
        val output = IntArray(input.size)
        fun blurPass(src: IntArray, dst: IntArray, horizontal: Boolean) {
            val major = if (horizontal) h else w
            val minor = if (horizontal) w else h
            for (line in 0 until major) {
                var a = 0L; var r = 0L; var g = 0L; var b = 0L
                val window = radius * 2 + 1
                for (k in -radius..radius) {
                    val pos = k.coerceIn(0, minor - 1)
                    val index = if (horizontal) line * w + pos else pos * w + line
                    val c = src[index]
                    a += (c ushr 24) and 255; r += (c ushr 16) and 255; g += (c ushr 8) and 255; b += c and 255
                }
                for (pos in 0 until minor) {
                    val index = if (horizontal) line * w + pos else pos * w + line
                    dst[index] = ((a / window).toInt() shl 24) or ((r / window).toInt() shl 16) or ((g / window).toInt() shl 8) or (b / window).toInt()
                    val removePos = (pos - radius).coerceIn(0, minor - 1)
                    val addPos = (pos + radius + 1).coerceIn(0, minor - 1)
                    val old = src[if (horizontal) line * w + removePos else removePos * w + line]
                    val add = src[if (horizontal) line * w + addPos else addPos * w + line]
                    a += ((add ushr 24) and 255) - ((old ushr 24) and 255)
                    r += ((add ushr 16) and 255) - ((old ushr 16) and 255)
                    g += ((add ushr 8) and 255) - ((old ushr 8) and 255)
                    b += (add and 255) - (old and 255)
                }
            }
        }
        blurPass(input, temp, true)
        blurPass(temp, output, false)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(output, 0, w, 0, 0, w, h) }
    }

    private fun glassBackdropKey(): String {
        val modeKey = if (glassBackdropMode == "custom") "custom:$glassCustomWallpaperPath" else "system"
        return "$modeKey:${glassBlurRadius.coerceIn(0, 30)}:${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}"
    }

    /**
     * Adaptive contrast for bright custom wallpapers: sample the mean luminance and, when the image is light,
     * lay a black scrim whose strength grows with brightness (0 below 0.45, capped at 55%) so white UI text stays readable.
     * Dark and mid-tone images are returned untouched.
     */
    private fun applyAdaptiveScrim(src: Bitmap): Bitmap {
        return try {
            val step = (maxOf(src.width, src.height) / 48).coerceAtLeast(1)
            var sum = 0.0; var n = 0
            var y = 0
            while (y < src.height) {
                var x = 0
                while (x < src.width) {
                    val c = src.getPixel(x, y)
                    sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
                    n++; x += step
                }
                y += step
            }
            val lum = if (n > 0) sum / n else 0.0
            if (lum <= 0.45) return src
            val alpha = ((lum - 0.45) * 1.6).coerceIn(0.0, 0.55)
            val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
            Canvas(out).drawColor(Color.argb((alpha * 255).toInt(), 0, 0, 0))
            if (out !== src) src.recycle()
            out
        } catch (_: Exception) { src }
    }

    private fun loadGlassBackdropAsync(blurDp: Int, completion: (() -> Unit)? = null, refreshActivity: Boolean = false) {
        val generation = glassBackdropGeneration.incrementAndGet()
        val mode = glassBackdropMode
        val customPath = glassCustomWallpaperPath
        val key = "${if (mode == "custom") "custom:$customPath" else "system"}:${blurDp.coerceIn(0, 30)}:${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}"
        glassWorker.execute {
            if (generation != glassBackdropGeneration.get()) return@execute
            var bitmap: Bitmap? = null
            var systemAvailable = false
            try {
                val metrics = resources.displayMetrics
                val tw = metrics.widthPixels.coerceAtLeast(1); val th = metrics.heightPixels.coerceAtLeast(1)
                if (mode == "custom" && customPath.isNotBlank() && File(customPath).isFile) {
                    File(customPath).inputStream().use { bitmap = decodeWallpaperStream(it) }
                    bitmap = bitmap?.let { applyAdaptiveScrim(it) }
                } else {
                    try {
                        val drawable = WallpaperManager.getInstance(this).peekDrawable()
                        if (drawable != null) {
                            val rawW = drawable.intrinsicWidth.takeIf { it > 0 } ?: tw
                            val rawH = drawable.intrinsicHeight.takeIf { it > 0 } ?: th
                            val raw = Bitmap.createBitmap(rawW.coerceAtMost(tw * 2), rawH.coerceAtMost(th * 2), Bitmap.Config.ARGB_8888)
                            val c = Canvas(raw)
                            drawable.setBounds(0, 0, raw.width, raw.height)
                            drawable.draw(c)
                            bitmap = centerCropBitmap(raw, tw, th)
                            if (bitmap !== raw) raw.recycle()
                            systemAvailable = true
                        }
                    } catch (_: Exception) { }
                }
                if (bitmap == null) bitmap = fallbackGlassBackdrop()
                val base = bitmap!!
                val radiusPx = (blurDp.coerceIn(0, 30) * resources.displayMetrics.density).toInt()
                val blurred = blurGlassBitmap(base, radiusPx)
                if (generation == glassBackdropGeneration.get()) {
                    runOnUiThread {
                        if (glassBackdropBitmap !== base) glassBackdropBitmap?.takeIf { it !== glassShaderBackdropBitmap }?.recycle()
                        glassBackdropBitmap = base
                        glassShaderBackdropBitmap?.takeIf { it !== base }?.recycle()
                        glassShaderBackdropBitmap = blurred
                        glassSystemWallpaperAvailable = systemAvailable && mode == "system"
                        try {
                            if (mode == "system" && !systemAvailable) window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                            else if (mode == "system") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                        } catch (_: Exception) { }
                        GlassBackdropMemory.key = key
                        GlassBackdropMemory.base = base
                        GlassBackdropMemory.shader = blurred
                        GlassBackdropMemory.systemAvailable = glassSystemWallpaperAvailable
                        val root = findViewById<View>(android.R.id.content)?.let { (it as? android.view.ViewGroup)?.getChildAt(0) }
                        root?.background = glassAppBackground()
                        glassStudioPreviewUpdate?.invoke()
                        completion?.invoke()
                        if (refreshActivity && glassStudioPreviewUpdate == null && !isFinishing && !isDestroyed) { carryTelemetryOver(); recreate() }
                    }
                } else {
                    if (base !== glassBackdropBitmap) base.recycle()
                    if (blurred !== base) blurred.recycle()
                }
            } catch (e: Exception) {
                android.util.Log.w("RogGlass", "Backdrop load failed", e)
            }
        }
    }

    private fun persistCustomWallpaper(uri: Uri) {
        // Keep the imported image staged until the user presses Apply. Cancel must not
        // overwrite the currently committed wallpaper or its preferences.
        val target = File(filesDir, "glass_custom_wallpaper.preview.jpg")
        glassWorker.execute {
            var decoded: Bitmap? = null
            try {
                decoded = contentResolver.openInputStream(uri)?.use { decodeWallpaperStream(it) }
                    ?: throw IllegalStateException("Unable to decode selected image")
                val temp = File(filesDir, "glass_custom_wallpaper.preview.tmp")
                temp.outputStream().use { out ->
                    if (!decoded!!.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw IllegalStateException("JPEG encode failed")
                    out.flush()
                }
                decoded!!.recycle(); decoded = null
                if (!temp.renameTo(target)) throw IllegalStateException("Unable to commit wallpaper preview")
                runOnUiThread {
                    glassStudioPendingWallpaperPath?.takeIf { it != target.absolutePath }?.let { File(it).delete() }
                    glassStudioPendingWallpaperPath = target.absolutePath
                    glassBackdropMode = "custom"
                    glassCustomWallpaperPath = target.absolutePath
                    glassStudioWallpaperPicked?.invoke()
                    glassStudioPreviewUpdate?.invoke()
                    loadGlassBackdropAsync(glassBlurRadius, completion = { toast("Custom wallpaper preview ready · Apply to save") })
                }
            } catch (e: Exception) {
                decoded?.recycle()
                runOnUiThread { toast("Wallpaper import failed: ${e.message}") }
            }
        }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 8301 && resultCode == RESULT_OK) {
            data?.data?.let(::persistCustomWallpaper)
        } else if (requestCode == debugReportRequestSave && resultCode == RESULT_OK) {
            val uri = data?.data
            val source = pendingSaveDebugReport
            pendingSaveDebugReport = null
            if (uri != null && source != null && source.isFile) {
                Thread {
                    val result = try {
                        contentResolver.openOutputStream(uri, "w")?.use { out -> source.inputStream().buffered().use { input -> input.copyTo(out) } }
                            ?: throw IllegalStateException("Storage provider did not open an output stream")
                        null
                    } catch (e: Exception) { e }
                    runOnUiThread { toast(if (result == null) "Debug report saved" else "Save failed: ${result.message}") }
                }.start()
            }
        }
    }

    private fun activeGlassPalette(): GlassPalette = GLASS_PALETTES[glassPaletteIndex.coerceIn(0, GLASS_PALETTES.size - 1)]

    private fun readGlassPaletteIndex(): Int = try {
        getSharedPreferences("rog_ui", MODE_PRIVATE).getInt("glass_palette", 0)
    } catch (_: Exception) { 0 }

    // Opens the local Glass Studio; applying settings recreates the Activity safely.
    private fun glassThemeChip(): TextView = TextView(this).apply {
        text = "GLASS ▾"
        textSize = 11f
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minWidth = dp(96)
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(dp(12), 0, dp(12), 0)
        background = glassSelectedBackground(12)
        translationY = dp(6).toFloat()
        setOnClickListener { showGlassStudio() }
    }

    private fun showGlassStudio() {
        val themePrefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
        var textColorEnabled = themePrefs.getBoolean("theme_text_color_enabled", false)
        var textColor = themePrefs.getInt("theme_text_color", Color.WHITE)
        var palette = glassPaletteIndex
        var tint = glassLiquidTintPercent
        var blur = glassBlurRadius
        var refraction = glassRefractionPercent
        var depth = glassDepthPercent
        var dispersion = glassDispersionPercent
        var vibrancy = glassVibrancyPercent
        var outline = glassOutlinePercent
        var shadow = glassShadowDp
        var performance = glassPerformanceMode
        var liquidStyle = glassLiquidStyle
        var solidStyle = glassSolidStyle
        var backdropMode = glassBackdropMode
        val originalBackdropMode = glassBackdropMode
        val originalCustomWallpaperPath = glassCustomWallpaperPath
        var clearCustomWallpaperOnApply = false
        var studioChangesCommitted = false

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(8)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        root.addView(text("GLASS STUDIO", 18f, 0xFFF5FFF6.toInt(), true))
        root.addView(text("SURFACE: LIQUID GLASS · OPTICAL MATERIAL", 10f, 0xFFB8C9BD.toInt()))
        root.addView(text("AGSL lens refraction on Android 13+. Performance mode and older Android use translucent glass fallback.", 9f, 0xFF9CB7A3.toInt()))

        val previewHost = FrameLayout(this).apply {
            clipToOutline = true
            background = rounded(0xFF17202C.toInt(), 22)
        }
        val previewWallpaper = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(glassBackdropBitmap)
        }
        previewHost.addView(previewWallpaper, FrameLayout.LayoutParams(-1, -1))
        val preview = TextView(this).apply {
            text = "LIVE PREVIEW\nROG MANAGER · ${if (solidStyle) "Solid" else if (liquidStyle) "Liquid Glass" else "Frosted Glass"}"
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(22), dp(18), dp(22))
            elevation = dp(shadow).toFloat()
        }
        previewHost.addView(preview, FrameLayout.LayoutParams(-1, dp(92), Gravity.CENTER).apply {
            leftMargin = dp(26); rightMargin = dp(26)
        })
        val miniGlass = TextView(this).apply {
            text = "◈"
            gravity = Gravity.CENTER
            textSize = 18f
            setTextColor(Color.WHITE)
            elevation = dp(shadow + 2).toFloat()
        }
        previewHost.addView(miniGlass, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8); rightMargin = dp(8)
        })
        root.addView(previewHost, LinearLayout.LayoutParams(-1, dp(144)).apply { topMargin = dp(14); bottomMargin = dp(12) })

        fun updatePreview() {
            backdropMode = glassBackdropMode
            glassStudioBackdropLabel?.text = "BACKDROP: ${if (backdropMode == "custom") "Custom Image" else "System Wallpaper"}"
            preview.text = "LIVE PREVIEW\nROG MANAGER · ${if (solidStyle) "Solid" else if (liquidStyle) "Liquid Glass" else "Frosted Glass"}"
            val bp = GLASS_PALETTES[palette.coerceIn(0, GLASS_PALETTES.lastIndex)]
            val previewBmp = when {
                backdropMode == "custom" && glassBackdropBitmap != null -> glassBackdropBitmap
                bp.wallpaperResId != 0 -> decodeBundledWallpaper(bp.wallpaperResId)
                else -> glassBackdropBitmap
            }
            previewWallpaper.setImageBitmap(previewBmp)
            if (android.os.Build.VERSION.SDK_INT >= 31 && blur > 0 && !performance) {
                previewWallpaper.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(blur).toFloat(), dp(blur).toFloat(), Shader.TileMode.CLAMP))
            } else if (android.os.Build.VERSION.SDK_INT >= 31) {
                previewWallpaper.setRenderEffect(null)
            }
            preview.background = if (liquidStyle && !solidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !performance) {
                liquidGlassDrawable(24, tint, refraction, depth, dispersion, vibrancy)
            } else glassPreviewDrawable(palette, tint, outline, 24, liquidStyle, solidStyle)
            miniGlass.background = if (liquidStyle && !solidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !performance) {
                liquidGlassDrawable(22, tint, refraction, depth, dispersion, vibrancy)
            } else glassPreviewDrawable(palette, tint, outline, 22, liquidStyle, solidStyle)
            preview.elevation = dp(shadow).toFloat()
        }
        glassStudioPreviewUpdate = { updatePreview() }
        updatePreview()

        val backdropLabel = text("BACKDROP: ${if (backdropMode == "custom") "Custom Image" else "System Wallpaper"}", 11f, 0xFFE9F8EC.toInt(), true)
        glassStudioBackdropLabel = backdropLabel
        root.addView(backdropLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val backdropActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val chooseWallpaper = secondaryButton("Choose Wallpaper") { }
        chooseWallpaper.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
                startActivityForResult(Intent.createChooser(intent, "Choose wallpaper"), 8301)
            } catch (e: Exception) { toast("Image picker unavailable: ${e.message}") }
        }
        backdropActions.addView(chooseWallpaper, LinearLayout.LayoutParams(0, -2, 1f))
        val resetWallpaper = secondaryButton("Clear (Wallpaper)") { }
        resetWallpaper.setOnClickListener {
            glassStudioPendingWallpaperPath?.let { File(it).delete() }
            glassStudioPendingWallpaperPath = null
            backdropMode = "system"
            glassBackdropMode = "system"
            glassCustomWallpaperPath = ""
            clearCustomWallpaperOnApply = true
            backdropLabel.text = "BACKDROP: System Wallpaper"
            loadGlassBackdropAsync(blur, completion = { updatePreview() })
        }
        backdropActions.addView(resetWallpaper, LinearLayout.LayoutParams(dp(150), -2).apply { leftMargin = dp(8) })
        root.addView(backdropActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val paletteButton = secondaryButton("PALETTE: ${GLASS_PALETTES[palette].name}") { }
        paletteButton.setOnClickListener {
            palette = (palette + 1) % GLASS_PALETTES.size
            paletteButton.text = "PALETTE: ${GLASS_PALETTES[palette].name}"
            updatePreview()
        }
        glassStudioWallpaperPicked = {
            palette = 0
            paletteButton.text = "PALETTE: ${GLASS_PALETTES[palette].name}"
            updatePreview()
        }
        root.addView(paletteButton)

        root.addView(text("TEXT COLORS", 13f, 0xFFE9F8EC.toInt(), true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val textColorPreview = text("ROG MANAGER · Main text preview · Secondary text preview", 12f, if (textColorEnabled) textColor else 0xFFE9F8EC.toInt())
        root.addView(textColorPreview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val textColorButton = secondaryButton(
            if (textColorEnabled) "TEXT COLOR: ${RogTextTheme.hex(textColor)}" else "TEXT COLOR: ORIGINAL THEME"
        ) { }
        fun refreshTextColorPreview() {
            textColorPreview.setTextColor(if (textColorEnabled) textColor else 0xFFE9F8EC.toInt())
            textColorButton.text = if (textColorEnabled) "TEXT COLOR: ${RogTextTheme.hex(textColor)}" else "TEXT COLOR: ORIGINAL THEME"
            preview.setTextColor(if (textColorEnabled) textColor else Color.WHITE)
        }
        textColorButton.setOnClickListener {
            val colorRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(6), dp(12), dp(6)) }
            val colorScroll = ScrollView(this).apply { isFillViewport = true; addView(colorRows) }
            val colorDialog = AlertDialog.Builder(this)
                .setTitle("Choose text color · ${RogTextTheme.presets.size} colors")
                .setView(colorScroll)
                .setNegativeButton("Original theme", null)
                .setNeutralButton("Custom HEX", null)
                .create()
            colorDialog.setOnShowListener {
                colorDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    textColorEnabled = false; refreshTextColorPreview(); colorDialog.dismiss()
                }
                colorDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    colorDialog.dismiss()
                    val input = EditText(this).apply {
                        hint = "#RRGGBB"; setSingleLine(true)
                        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                        setText(RogTextTheme.hex(textColor))
                    }
                    AlertDialog.Builder(this).setTitle("Custom text color").setView(input)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Preview") { _, _ ->
                            val raw = input.text.toString().trim()
                            try {
                                val parsed = Color.parseColor(if (raw.startsWith("#")) raw else "#$raw")
                                if (Color.alpha(parsed) != 255) throw IllegalArgumentException("Opaque RGB only")
                                textColor = parsed; textColorEnabled = true; refreshTextColorPreview()
                            } catch (_: Exception) { toast("Invalid HEX color. Use #RRGGBB") }
                        }.show().also { applyDialogTextTheme(it) }
                }
            }
            val originalRow = TextView(this).apply {
                text = "Original theme  ·  default"; textSize = 13f; setTextColor(0xFFE9F8EC.toInt())
                setPadding(dp(10), dp(12), dp(10), dp(12)); setOnClickListener {
                    textColorEnabled = false; refreshTextColorPreview(); colorDialog.dismiss()
                }
            }
            colorRows.addView(originalRow)
            RogTextTheme.presets.forEach { preset ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    val swatch = View(this@MainActivity).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                            setColor(preset.color); cornerRadius = dp(6).toFloat(); setStroke(dp(1), 0x88FFFFFF.toInt())
                        }
                    }
                    addView(swatch, LinearLayout.LayoutParams(dp(34), dp(28)))
                    addView(TextView(this@MainActivity).apply {
                        text = "${preset.name}   ${RogTextTheme.hex(preset.color)}"
                        textSize = 12f; setTextColor(0xFFE9F8EC.toInt()); setPadding(dp(12), 0, 0, 0)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    setOnClickListener { textColorEnabled = true; textColor = preset.color; refreshTextColorPreview(); colorDialog.dismiss() }
                }
                colorRows.addView(row)
            }
            colorDialog.show()
            applyDialogTextTheme(colorDialog)
            colorDialog.window?.setLayout(-1, (resources.displayMetrics.heightPixels * 0.78f).toInt())
            /* Custom HEX is handled by the neutral action above. */
            return@setOnClickListener
        }
        root.addView(textColorButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        val resetTextColor = secondaryButton("RESET TEXT COLOR") { }
        resetTextColor.setOnClickListener { textColorEnabled = false; refreshTextColorPreview() }
        root.addView(resetTextColor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        fun surfaceLabel(): String = when { solidStyle -> "SURFACE: SOLID"; liquidStyle -> "SURFACE: LIQUID GLASS"; else -> "SURFACE: FROSTED GLASS" }
        val styleButton = secondaryButton(surfaceLabel()) { }
        styleButton.setOnClickListener {
            when {
                liquidStyle -> { liquidStyle = false; solidStyle = false }
                !solidStyle -> { liquidStyle = false; solidStyle = true }
                else -> { liquidStyle = true; solidStyle = false }
            }
            styleButton.text = surfaceLabel()
            updatePreview()
        }
        root.addView(styleButton)

        var updateBackdropBlur: (() -> Unit)? = null
        fun addSetting(label: String, max: Int, initial: Int, suffix: String, defaultValue: Int, changed: (Int) -> Unit) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val value = text("$label: $initial$suffix", 11f, 0xFFE9F8EC.toInt(), true)
            line.addView(value, LinearLayout.LayoutParams(0, -2, 1f))
            val reset = TextView(this).apply {
                text = "↻"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xFFE9F8EC.toInt())
                setPadding(dp(12), dp(2), dp(4), dp(2)); isClickable = true; isFocusable = true
            }
            line.addView(reset, LinearLayout.LayoutParams(dp(42), dp(32)))
            root.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            val bar = SeekBar(this).apply {
                this.max = max; progress = initial
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        value.text = "$label: $progress$suffix"
                        changed(progress)
                        updatePreview()
                        if (label == "Blur") loadGlassBackdropAsync(blur, completion = { updatePreview() })
                        updateBackdropBlur?.invoke()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            root.addView(bar)
            reset.setOnClickListener { bar.progress = defaultValue }
        }

        if (liquidStyle) {
            addSetting("Blur", 30, blur, " dp", 0) { blur = it }
            addSetting("Tint", 100, tint, "%", 10) { tint = it }
            addSetting("Refraction", 200, refraction, "%", 100) { refraction = it }
            addSetting("Depth", 200, depth, "%", 100) { depth = it }
            addSetting("Dispersion", 200, dispersion, "%", 100) { dispersion = it }
            addSetting("Vibrancy", 100, vibrancy, "%", 0) { vibrancy = it }
        } else {
            addSetting("Tint opacity", 100, glassTintPercent, "%", 100) { glassTintPercent = it.coerceIn(20, 100) }
            addSetting("Backdrop blur", 30, blur, " dp", 0) { blur = it }
            addSetting("Outline", 100, outline, "%", 100) { outline = it }
            addSetting("Shadow", 16, shadow, " dp", 2) { shadow = it }
        }
        val perfSwitch = Switch(this).apply {
            text = "Performance mode (disable live blur / AGSL)"; isChecked = performance
            setTextColor(0xFFE9F8EC.toInt())
            setOnCheckedChangeListener { _, checked -> performance = checked; updatePreview(); updateBackdropBlur?.invoke() }
        }
        root.addView(perfSwitch, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        val dialog = AlertDialog.Builder(this).setView(scroll).setNegativeButton("Cancel", null).setPositiveButton("Apply", null).create()
        dialog.setOnDismissListener {
            glassStudioPreviewUpdate = null
            glassStudioWallpaperPicked = null
            glassStudioBackdropLabel = null
            if (!studioChangesCommitted) {
                glassStudioPendingWallpaperPath?.let { File(it).delete() }
                glassStudioPendingWallpaperPath = null
                glassBackdropMode = originalBackdropMode
                glassCustomWallpaperPath = originalCustomWallpaperPath
                loadGlassBackdropAsync(glassBlurRadius)
            }
        }
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(0xCC10182B.toInt()))
            updateBackdropBlur = {
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    try {
                        val radius = if (performance) 0 else blur
                        if (radius > 0) {
                            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            dialog.window?.setBackgroundBlurRadius(dp(radius))
                        } else {
                            dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            dialog.window?.setBackgroundBlurRadius(0)
                        }
                    } catch (_: Exception) { }
                }
            }
            updateBackdropBlur?.invoke()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                glassPaletteIndex = palette
                glassLiquidTintPercent = tint
                glassBlurRadius = blur
                glassRefractionPercent = refraction
                glassDepthPercent = depth
                glassDispersionPercent = dispersion
                glassVibrancyPercent = vibrancy
                glassOutlinePercent = outline
                glassShadowDp = shadow
                glassPerformanceMode = performance
                glassLiquidStyle = liquidStyle
                glassSolidStyle = solidStyle
                val backdropPrefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
                val pendingWallpaper = glassStudioPendingWallpaperPath?.let(::File)
                if (pendingWallpaper != null && pendingWallpaper.isFile) {
                    val committedWallpaper = File(filesDir, "glass_custom_wallpaper.jpg")
                    val commitTemp = File(filesDir, "glass_custom_wallpaper.commit.tmp")
                    try {
                        pendingWallpaper.inputStream().use { input ->
                            commitTemp.outputStream().use { output -> input.copyTo(output); output.flush() }
                        }
                        // Atomic replacement on the same filesystem; existing wallpaper remains
                        // intact if copying fails before rename.
                        android.system.Os.rename(commitTemp.absolutePath, committedWallpaper.absolutePath)
                    } catch (e: Exception) {
                        commitTemp.delete()
                        toast("Wallpaper commit failed: ${e.message}")
                        return@setOnClickListener
                    }
                    glassCustomWallpaperPath = committedWallpaper.absolutePath
                    backdropMode = "custom"
                    pendingWallpaper.delete()
                    glassStudioPendingWallpaperPath = null
                } else if (clearCustomWallpaperOnApply) {
                    glassCustomWallpaperPath = ""
                    backdropMode = "system"
                } else {
                    backdropMode = originalBackdropMode
                    glassCustomWallpaperPath = originalCustomWallpaperPath
                }
                glassBackdropMode = backdropMode
                val prefsSaved = backdropPrefs.edit()
                    .putInt("glass_palette", palette)
                    .putInt("glass_liquid_tint_percent", tint)
                    .putInt("glass_liquid_blur_dp", blur)
                    .putInt("glass_liquid_refraction", refraction)
                    .putInt("glass_liquid_depth", depth)
                    .putInt("glass_liquid_dispersion", dispersion)
                    .putInt("glass_liquid_vibrancy", vibrancy)
                    .putInt("glass_tint_percent", glassTintPercent)
                    .putInt("glass_blur_radius", blur)
                    .putInt("glass_outline_percent", outline)
                    .putInt("glass_shadow_dp", shadow)
                    .putBoolean("glass_performance_mode", performance)
                    .putBoolean("glass_liquid_style", glassLiquidStyle)
                    .putBoolean("glass_solid_style", glassSolidStyle)
                    .putString("backdrop_mode", backdropMode)
                    .putString("backdrop_custom_path", glassCustomWallpaperPath)
                    .putBoolean("theme_text_color_enabled", textColorEnabled)
                    .putInt("theme_text_color", textColor)
                    .commit()
                if (!prefsSaved) {
                    toast("Unable to save Glass Studio settings")
                    return@setOnClickListener
                }
                if (clearCustomWallpaperOnApply) File(filesDir, "glass_custom_wallpaper.jpg").delete()
                studioChangesCommitted = true
                dialog.dismiss()
                carryTelemetryOver() // Apply must not blank CPU/GPU/temperature/RAM values
                recreate()
            }
        }
        dialog.show()
        applyDialogTextTheme(dialog)
    }

    private fun liquidGlassDrawable(radiusDp: Int, tint: Int, refraction: Int, depth: Int, dispersion: Int, vibrancy: Int): android.graphics.drawable.Drawable {
        val bitmap = glassShaderBackdropBitmap ?: glassBackdropBitmap ?: fallbackGlassBackdrop()
        val metrics = resources.displayMetrics
        return LiquidGlassDrawable(
            bitmap, metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
            dp(radiusDp).toFloat(), tint, Color.WHITE, refraction, depth, dispersion, vibrancy
        )
    }

    private fun glassPreviewDrawable(paletteIndex: Int, tint: Int, outline: Int, radius: Int, liquid: Boolean = glassLiquidStyle, solid: Boolean = glassSolidStyle): android.graphics.drawable.Drawable {
        if (liquid && !solid && android.os.Build.VERSION.SDK_INT >= 33 && !glassPerformanceMode) {
            return liquidGlassDrawable(radius, glassLiquidTintPercent, glassRefractionPercent, glassDepthPercent, glassDispersionPercent, glassVibrancyPercent)
        }
        val p = GLASS_PALETTES[paletteIndex.coerceIn(0, GLASS_PALETTES.lastIndex)]
        return glassSurfaceDrawable(p.card, p.cardStroke, radius, tint, outline, liquid, solid)
    }

    private fun paletteButtonLabel(preview: TextView, palette: Int, tint: Int, outline: Int, shadow: Int, liquid: Boolean, solid: Boolean = glassSolidStyle) {
        preview.background = glassPreviewDrawable(palette, tint, outline, 24, liquid, solid)
        preview.elevation = dp(shadow).toFloat()
    }

    private fun scaledAlpha(color: Int, percent: Int): Int {
        val alpha = (Color.alpha(color) * percent.coerceIn(0, 100) / 100)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    // Rich layered glass material. Cards use static gradients/rims (not per-frame bitmap blur)
    // so scrolling remains responsive; Android window blur is reserved for supported dialogs.
    private fun glassSurfaceDrawable(
        colors: IntArray, stroke: Int, radius: Int, tint: Int, outline: Int, liquid: Boolean,
        solid: Boolean = glassSolidStyle
    ): android.graphics.drawable.Drawable {
        fun surfaceColor(color: Int): Int {
            if (solid) return color or 0xFF000000.toInt()
            val minimumAlpha = if (liquid) 108 else 132
            val alpha = (maxOf(Color.alpha(color), minimumAlpha) * tint.coerceIn(20, 100) / 100).coerceIn(0, 255)
            return (color and 0x00FFFFFF) or (alpha shl 24)
        }
        val base = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            colors.map(::surfaceColor).toIntArray()
        ).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), scaledAlpha(stroke, outline))
        }
        val depth = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
            if (solid) intArrayOf(0x00000000, 0x00000000) else intArrayOf(0x38040B18, 0x00040B18)
        ).apply { cornerRadius = dp(radius).toFloat() }
        val sheen = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            when {
                solid -> intArrayOf(0x00000000, 0x00000000, 0x00000000)
                liquid -> intArrayOf(0x78FFFFFF, 0x30FFFFFF, 0x08FFFFFF, 0x00FFFFFF)
                else -> intArrayOf(0x62FFFFFF, 0x26FFFFFF, 0x12FFFFFF, 0x06FFFFFF)
            }
        ).apply { cornerRadius = dp(radius).toFloat() }
        val rim = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), if (solid) scaledAlpha(stroke, outline) else if (liquid) scaledAlpha(0xDFFFFFFF.toInt(), outline) else scaledAlpha(0xA6FFFFFF.toInt(), outline))
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(base, depth, sheen, rim))
    }

    private fun rogGlassBackground(radius: Int = 22): android.graphics.drawable.Drawable =
        if (glassLiquidStyle && !glassSolidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !glassPerformanceMode && glassShaderBackdropBitmap != null) {
            liquidGlassDrawable(radius, glassLiquidTintPercent, glassRefractionPercent, glassDepthPercent, glassDispersionPercent, glassVibrancyPercent)
        } else glassSurfaceDrawable(
            activeGlassPalette().card, activeGlassPalette().cardStroke, radius,
            glassTintPercent, glassOutlinePercent, glassLiquidStyle, glassSolidStyle
        )

    // Static blue-purple backdrop: one base gradient plus two soft radial glows. Drawn once, no blur, no animation.
    private fun decodeBundledWallpaper(resId: Int): Bitmap? = try {
        val metrics = resources.displayMetrics
        val tw = metrics.widthPixels.coerceAtLeast(1)
        val th = metrics.heightPixels.coerceAtLeast(1)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resId, opts)
        var sample = 1
        while (opts.outWidth / (sample * 2) >= tw && opts.outHeight / (sample * 2) >= th) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val raw = BitmapFactory.decodeResource(resources, resId, decodeOpts) ?: return null
        val cropped = centerCropBitmap(raw, tw, th)
        if (raw !== cropped) raw.recycle()
        cropped
    } catch (_: Exception) { null }

    private fun glassAppBackground(): android.graphics.drawable.Drawable {
        val palette = activeGlassPalette()
        if (glassBackdropMode == "system" && glassSystemWallpaperAvailable && palette.wallpaperResId == 0 && palette.name == "System Wallpaper") {
            return ColorDrawable(Color.TRANSPARENT)
        }
        val layers = mutableListOf<android.graphics.drawable.Drawable>()
        var hasImageBase = false
        if (glassBackdropMode == "custom" && glassBackdropBitmap != null) {
            layers += BitmapDrawable(resources, glassBackdropBitmap).apply { gravity = Gravity.FILL }
            hasImageBase = true
        } else if (palette.wallpaperResId != 0) {
            decodeBundledWallpaper(palette.wallpaperResId)?.let { bmp ->
                layers += BitmapDrawable(resources, bmp).apply { gravity = Gravity.FILL }
                hasImageBase = true
            }
        } else if (glassBackdropMode == "system") {
            layers += BitmapDrawable(resources, glassBackdropBitmap ?: fallbackGlassBackdrop()).apply { gravity = Gravity.FILL }
            hasImageBase = true
        }
        val blurBackdrop = glassWindowBlurActive
        val overlayPercent = if (hasImageBase) 36 else if (blurBackdrop) 84 else 100
        val baseColors = palette.base.map { scaledAlpha(it, overlayPercent) }.toIntArray()
        layers += android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            baseColors
        )
        val blueGlow = android.graphics.drawable.GradientDrawable().apply {
            gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.12f, 0.08f)
            gradientRadius = dp(380).toFloat()
            colors = intArrayOf(0x66000000 or palette.glowA, palette.glowA)
        }
        val purpleGlow = android.graphics.drawable.GradientDrawable().apply {
            gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.92f, 0.88f)
            gradientRadius = dp(420).toFloat()
            colors = intArrayOf(0x66000000 or palette.glowB, palette.glowB)
        }
        layers += blueGlow
        layers += purpleGlow
        if (palette.dots != 0) {
            layers += android.graphics.drawable.BitmapDrawable(resources, dotTile(palette.dots)).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
            }
        }
        return android.graphics.drawable.LayerDrawable(layers.toTypedArray())
    }

    // Satu ubin titik kecil, dibuat sekali. Diulang oleh BitmapDrawable tanpa perhitungan per frame.
    private fun dotTile(color: Int): android.graphics.Bitmap {
        val size = dp(18)
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawCircle(size / 2f, size / 2f, dp(2).toFloat(), paint)
        return bitmap
    }

    private fun glassSelectedBackground(radius: Int = 22): android.graphics.drawable.Drawable =
        if (glassLiquidStyle && !glassSolidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !glassPerformanceMode && glassShaderBackdropBitmap != null) {
            liquidGlassDrawable(radius, glassLiquidTintPercent, glassRefractionPercent, glassDepthPercent, glassDispersionPercent, glassVibrancyPercent)
        } else glassSurfaceDrawable(
            activeGlassPalette().selected, activeGlassPalette().selectedStroke, radius,
            glassTintPercent, glassOutlinePercent, glassLiquidStyle, glassSolidStyle
        )

    private fun glassCard(parent: LinearLayout, radius: Int = 16): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rogGlassBackground(maxOf(radius, 22))
        elevation = dp((glassShadowDp + 3).coerceAtMost(20)).toFloat()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        parent.addView(this)
    }

    private fun pageHeading(title: String, subtitle: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(8), dp(4), dp(15))
        addView(text(title, 24f, 0xFFF5FFF6.toInt(), true))
        addView(text(subtitle, 9f, 0xFF9CB7A3.toInt(), true))
    }

    private fun sectionTitle(title: String, subtitle: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(3), dp(12), dp(3), dp(9))
        addView(text(title, 11f, 0xFFE9F8EC.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(subtitle, 8f, 0xFF9CB7A3.toInt(), true))
    }

    private fun primaryButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = englishText(label)
        isAllCaps = false
        textSize = 11f
        setTextColor(0xFFFFFFFF.toInt())
        background = glassSelectedBackground(14)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) }
    }

    private fun secondaryButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = englishText(label)
        isAllCaps = false
        textSize = 10f
        setTextColor(0xFFE4F2E7.toInt())
        background = rogGlassBackground(18)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7) }
    }

    private fun modeButton(mode: String, title: String, desc: String, action: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(8), dp(4), dp(8))
        minimumHeight = dp(94)
        tag = mode
        background = rogGlassBackground(20)
        addView(text(title, 10f, 0xFFA8F2C2.toInt(), true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        addView(text(desc, 8f, 0xFFB8C9BD.toInt()).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        rogModeButtons[mode] = this
        setOnClickListener { action() }
    }

    private fun applyRogModeSelection(activeMode: String?) {
        rogModeButtons.forEach { (mode, view) ->
            val active = mode == activeMode
            view.background = if (active) glassSelectedBackground(20) else rogGlassBackground(20)
            view.elevation = if (active) dp(4).toFloat() else 0f
            (view as? LinearLayout)?.let { layout ->
                (layout.getChildAt(0) as? TextView)?.apply {
                    val displayLabel = when (mode) {
                        "battery" -> "BATTERY"
                        "balance" -> "BALANCE"
                        "gaming" -> "PERFORMANCE"
                        else -> mode.uppercase(Locale.ROOT)
                    }
                    text = if (active) "✓ $displayLabel" else displayLabel
                    setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFA8F2C2.toInt())
                }
                (layout.getChildAt(1) as? TextView)?.setTextColor(if (active) 0xFFE9F8EC.toInt() else 0xFFB8C9BD.toInt())
            }
        }
    }

    private fun toolRow(title: String, detail: String, actionLabel: String, action: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            val col = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 12f, 0xFFE9F8EC.toInt(), true))
                addView(text(detail, 10f, 0xFFB8C9BD.toInt()))
            }
            addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            addView(secondaryButton(actionLabel, action).apply { layoutParams = LinearLayout.LayoutParams(dp(82), dp(38)) })
        }

    private fun dividerLine(): View = View(this).apply {
        setBackgroundColor(0x303D4B5A)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(5); bottomMargin = dp(5) }
    }


    private fun showOptions() {
        val prefs = monitorPreferences
        var optionsDialog: AlertDialog? = null
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(12))
        }

        fun toggle(label: String, checked: Boolean): Switch {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rogGlassBackground(18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = englishText(label)
                    textSize = 13f
                    setTextColor(0xFFE8EEE3.toInt())
                })
            }
            val control = Switch(this).apply {
                isChecked = checked
                contentDescription = englishText(label)
                thumbTintList = android.content.res.ColorStateList.valueOf(0xFFA8F2C2.toInt())
                trackTintList = android.content.res.ColorStateList.valueOf(0x8042E6C2.toInt())
            }
            card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(control, LinearLayout.LayoutParams(-2, -2))
            layout.addView(card)
            return control
        }

        fun numberDialog(
            title: String,
            current: Int,
            minimum: Int,
            maximum: Int,
            selected: (Int) -> Unit
        ) {
            val picker = NumberPicker(this).apply {
                minValue = minimum
                maxValue = maximum
                value = current.coerceIn(minimum, maximum)
                wrapSelectorWheel = false
            }
            AlertDialog.Builder(this)
                .setTitle(englishText(title))
                .setView(picker)
                .setNegativeButton(en("Cancel", "Cancel"), null)
                .setPositiveButton("Save") { _, _ -> selected(picker.value) }
                .show().also { applyDialogTextTheme(it) }
        }

        val service = toggle("Battery Monitor Service", prefs.serviceEnabled)
        layout.addView(TextView(this).apply {
            text = en(
                "Optional background monitoring. OFF by default to reduce idle battery use; enable it only if you need session history and battery notifications.",
                "Optional background monitoring. OFF by default to reduce idle battery use; enable it only if you need session history and battery notifications."
            )
            textSize = 12f
            setTextColor(0xFFB8C9BD.toInt())
            setPadding(0, dp(4), 0, dp(10))
        })
        val percentage = toggle(
            en("Show battery percentage in notification", "Show battery percentage in notification"),
            prefs.showNotificationPercentage
        )
        val electrical = toggle(
            en("Show charging current and power", "Show charging current and power"),
            prefs.showChargingElectrical
        )

        layout.addView(section(en("MONITORING & AUTOMATIC RESET", "MONITORING & AUTOMATIC RESET")))

        val resetThreshold = toggle(
            en("Reset statistics at battery threshold", "Reset statistics at battery threshold"),
            prefs.resetAtThreshold
        )
        var thresholdValue = prefs.resetThreshold
        lateinit var thresholdButton: Button
        thresholdButton = secondaryButton("${en("Reset threshold", "Reset threshold")}: $thresholdValue%") {
            numberDialog(en("Battery reset threshold", "Battery reset threshold"), thresholdValue, 50, 100) {
                thresholdValue = it
                thresholdButton.text = "${en("Reset threshold", "Reset threshold")}: $thresholdValue%"
            }
        }
        layout.addView(thresholdButton)

        val resetPlug = toggle(
            en("Reset statistics when plugged in", "Reset statistics when plugged in"),
            prefs.resetOnPlugIn
        )
        val resetBoot = toggle(
            en("Reset statistics on reboot", "Reset statistics on reboot"),
            prefs.resetOnReboot
        )
        val idleWarning = toggle(
            en("Warn when idle drain exceeds threshold", "Warn when idle drain exceeds threshold"),
            prefs.idleDrainWarning
        )

        var idleValue = prefs.idleDrainThreshold
        lateinit var idleButton: Button
        idleButton = secondaryButton("${en("Idle drain threshold", "Idle drain threshold")}: $idleValue%") {
            numberDialog(en("Idle drain threshold", "Idle drain threshold"), idleValue, 1, 30) {
                idleValue = it
                idleButton.text = "${en("Idle drain threshold", "Idle drain threshold")}: $idleValue%"
            }
        }
        layout.addView(idleButton)

        layout.addView(section(en("DISPLAY & TEMPERATURE", "DISPLAY & TEMPERATURE")))
        var unit = prefs.temperatureUnit
        val temperature = Button(this).apply {
            isAllCaps = false
            background = rogGlassBackground(18)
            setTextColor(0xFFE4F2F7.toInt())
            text = en("Temperature unit: ", "Temperature unit: ") +
                if (unit == "F") "Fahrenheit (°F)" else "Celsius (°C)"
            setOnClickListener {
                unit = if (unit == "C") "F" else "C"
                text = en("Temperature unit: ", "Temperature unit: ") +
                    if (unit == "F") "Fahrenheit (°F)" else "Celsius (°C)"
            }
        }
        layout.addView(temperature)

        layout.addView(
            TextView(this).apply {
                text = en("Idle drain is calculated from battery percentage loss while the screen is off and the device is discharging. Alerts require at least 10 minutes of observation. Current and power are battery-side estimates, not direct charger output.", "Idle drain is calculated from battery percentage loss while the screen is off and the device is discharging. Alerts require at least 10 minutes of observation. Current and power are battery-side estimates, not direct charger output.")
                textSize = 12f
                setTextColor(0xFFB8C9BD.toInt())
                setPadding(0, dp(12), 0, dp(4))
            }
        )

        val optionsScroll = ScrollView(this).apply { isFillViewport = true; addView(layout) }
        optionsDialog = AlertDialog.Builder(this)
            .setTitle(en("BATTERY MONITOR OPTIONS", "BATTERY MONITOR OPTIONS"))
            .setView(optionsScroll)
            .setNegativeButton(en("Cancel", "Cancel"), null)
            .setPositiveButton("Save") { _, _ ->
                val wasEnabled = prefs.serviceEnabled

                prefs.serviceEnabled = service.isChecked
                prefs.showNotificationPercentage = percentage.isChecked
                prefs.showChargingElectrical = electrical.isChecked
                prefs.temperatureUnit = unit

                prefs.resetAtThreshold = resetThreshold.isChecked
                prefs.resetThreshold = thresholdValue
                prefs.resetOnPlugIn = resetPlug.isChecked
                prefs.resetOnReboot = resetBoot.isChecked
                prefs.idleDrainWarning = idleWarning.isChecked
                prefs.idleDrainThreshold = idleValue

                when {
                    wasEnabled && !prefs.serviceEnabled -> {
                        stopBatteryMonitorService()
                        toast(en("Battery Monitor Service stopped", "Battery Monitor Service stopped"))
                    }
                    !wasEnabled && prefs.serviceEnabled -> {
                        requestNotificationPermissionIfNeeded()
                        toast(en("Battery Monitor Service started", "Battery Monitor Service started"))
                    }
                    prefs.serviceEnabled -> startBatteryMonitorService()
                }
                renderDashboard()
            }
            .show().also { applyDialogTextTheme(it) }
    }

    private fun showBatteryHistory() {
        AlertDialog.Builder(this)
            .setTitle("Battery Session History")
            .setMessage(englishText(sessionEngine.historyText()))
            .setPositiveButton("Close", null)
            .show().also { applyDialogTextTheme(it) }
    }

    private fun formatTemperature(celsius: Double): String {
        return if (monitorPreferences.temperatureUnit == "F") {
            String.format(Locale.US, "%.1f °F", celsius * 9.0 / 5.0 + 32.0)
        } else {
            String.format(Locale.US, "%.1f °C", celsius)
        }
    }

    private fun formatMicroAh(raw: String?): String {
        val value = raw?.toLongOrNull()?.takeIf { it in 1_000_000L..12_000_000L } ?: return "N/A"
        return String.format(Locale.US, "%.0f mAh", value / 1000.0)
    }


    // Satu sumber label status charging: ChargeSpeedClassifier (sama dengan notifikasi).
    private fun batteryStatus(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val raw = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val label = ChargeSpeedClassifier.fromAndroidStatus(raw).text
        val plugged = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return if (plugged && (label == "Charging" || label == "Not charging") && readChargeLimitActiveForUi()) {
            "Not charging · Charge limit active"
        } else label
    }

    // Cached by BatteryMonitorService on its worker; never execute root polling on the UI thread.
    private fun readChargeLimitActiveForUi(): Boolean =
        getSharedPreferences("rog_charge_state", MODE_PRIVATE).getBoolean("active", false)

    private fun batteryHealth(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }
    }

    private fun startRootInstall(showToast: Boolean) {
        if (!rootInstallBusy.compareAndSet(false, true)) return
        rootStatus.text = en("Preparing standalone Root Engine… the legacy module remains preserved during validation.", "Preparing standalone Root Engine… the legacy module remains preserved during validation.")
        if (showToast) toast(en("Preparing Root Engine…", "Preparing Root Engine…"))
        Thread {
            val result = RootEngineInstaller(this).installIfNeeded()
            runOnUiThread {
                rootInstallBusy.set(false)
                rootStatus.text = if (result.success) {
                    en("Root payload v0.4 ready · legacy module remains enabled · boot cutover is deferred until testing.", "Root payload v0.4 ready · legacy module remains enabled · boot cutover is deferred until testing.")
                } else {
                    en("Root Engine is not installed: ${result.output.take(220)}", "Root Engine is not installed: ${result.output.take(220)}")
                }
                if (showToast) toast(if (result.success) en("Root Engine is ready", "Root Engine is ready") else en("Root Engine setup failed", "Root Engine setup failed"))
                if (result.success) refreshRootSnapshot(true)
            }
        }.start()
    }

    private fun refreshRootSnapshot(showProgress: Boolean) {
        if (activityDestroyed || isFinishing || isDestroyed || !rootBusy.compareAndSet(false, true)) return
        lastRootPoll = System.currentTimeMillis()
        if (showProgress) {
            rootRefreshSpinner?.visibility = View.VISIBLE
            moduleStatus.text = "Checking ROG backend and Fast Charging backend…"
            rootStatus.text = en("Checking internal Root Engine…", "Checking internal Root Engine…")
        }
        Thread {
            val result = try {
                val outputFile = File(cacheDir, "root-snapshot.txt")
                val process = ProcessBuilder("su", "-c", ROOT_SNAPSHOT_SCRIPT)
                    .redirectErrorStream(true).redirectOutput(outputFile).start()
                if (!process.waitFor(12, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    throw IllegalStateException("Root command timeout")
                }
                val output = outputFile.takeIf { it.isFile }?.readText().orEmpty()
                if (process.exitValue() != 0) {
                    throw IllegalStateException(output.trim().ifBlank { "su exit ${process.exitValue()}" })
                }
                output.lineSequence().mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
                }.toMap()
            } catch (e: Exception) {
                mapOf("error" to (e.message ?: "Root check failed"))
            }
            rootValues = result
            runOnUiThread {
                rootRefreshSpinner?.visibility = View.GONE
                if (activityDestroyed || isFinishing || isDestroyed) { rootBusy.set(false); return@runOnUiThread }
                val uid = result["uid"]
                val engineReady = result["engine"] == "ready"
                rootStatus.text = englishText(when {
                    result.containsKey("error") ->
                        en("Root check failed: ${result["error"]}", "Root check failed: ${result["error"]}")
                    uid == "0" && engineReady ->
                        en("Root active · UID 0 · ${result["context"] ?: "SELinux context unavailable"}\nInternal Root Engine: ready", "Root active · UID 0 · ${result["context"] ?: "SELinux context unavailable"}\nInternal Root Engine: ready")
                    uid == "0" ->
                        en("Root active · UID 0 · Root Engine incomplete", "Root active · UID 0 · Root Engine incomplete")
                    else ->
                        en("Root not confirmed · UID ${uid ?: "?"}", "Root not confirmed · UID ${uid ?: "?"}")
                })
                moduleStatus.text = englishText(en("Internal ROG backend: ${result["rog_backend"] ?: "not found"}\nInternal Fast Charging backend: ${result["fc_backend"] ?: "not found"}", "Internal ROG backend: ${result["rog_backend"] ?: "not found"}\nInternal Fast Charging backend: ${result["fc_backend"] ?: "not found"}"))
                renderFastCharging(result)
                lastRogData = result
                renderRog(result)
                renderDashboard()
                rootBusy.set(false)
                requestDashboardRefresh()
            }
        }.start()
    }

    // ---- Fast Charging: kartu kontrol. Switch = pilihan pengguna; status = hasil baca ulang dari hardware ----
    private val fcStatus = HashMap<String, TextView>()
    private val fcInputs = HashMap<String, EditText>()
    private val fcSwitches = HashMap<String, Switch>()
    private val fcCapChips = HashMap<Int, TextView>()
    private var fcCapChoice = 0 // 0 = Otomatis (kernel)
    private var fcCapKernelText: TextView? = null
    private var fcFormLoaded = false
    private var fcSyncingControls = false
    private var fcPendingClimitEnable = false

    private fun fcCard(page: LinearLayout): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = rogGlassBackground(16)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        page.addView(card)
        return card
    }

    private fun fcSwitchRow(card: LinearLayout, key: String, title: String, desc: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, 13f, 0xFFF0F5FA.toInt(), true))
        col.addView(text(desc, 10f, 0xFFB8C9BD.toInt()))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = Switch(this)
        fcSwitches[key] = sw
        sw.setOnCheckedChangeListener { _, checked ->
            if (fcSyncingControls) return@setOnCheckedChangeListener
            when (key) {
                "cur" -> runBridge(listOf("fc_charge", if (checked) "on" else "off"), "FastCharging") {
                    refreshRootSnapshot(false)
                    FastChargingTileService.requestRefresh(this)
                }
                "climit" -> if (!checked) {
                    runBridge(listOf("fc_climit", "0:${fcInputs["stop"]?.text?.toString()?.toIntOrNull() ?: 89}:${fcInputs["resume"]?.text?.toString()?.toIntOrNull() ?: 70}"), "Charge Limit") {
                        refreshRootSnapshot(false)
                    }
                } else {
                    fcPendingClimitEnable = true
                    fcStatus["climit"]?.text = "Not applied · press APPLY to enable Charge Limit"
                }
            }
        }
        row.addView(sw)
        card.addView(row)
    }

    private fun fcInputRow(card: LinearLayout, key: String, label: String, unit: String) {
        card.addView(text(label, 12f, 0xFFADB7A6.toInt()).apply { setPadding(0, dp(8), 0, 0) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(3))
            setSelectAllOnFocus(true)
            setSingleLine(true)
            setTextColor(0xFFE9F8EC.toInt())
            setHintTextColor(0xFF8193A6.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rogGlassBackground(10)
        }
        fcInputs[key] = input
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text(unit, 13f, 0xFFB8C9BD.toInt()).apply { setPadding(dp(8), 0, 0, 0) })
        card.addView(row)
    }

    private fun fcStatusLine(card: LinearLayout, key: String) {
        val tv = text("Status: waiting for data", 11f, 0xFFA8F2C2.toInt()).apply { setPadding(0, dp(8), 0, 0) }
        fcStatus[key] = tv
        card.addView(tv)
    }

    private fun fcButtons(card: LinearLayout, onCancel: () -> Unit, onApply: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        row.addView(secondaryButton("CANCEL", onCancel).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) }
        })
        row.addView(primaryButton("APPLY", onApply).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(6); topMargin = 0 }
        })
        card.addView(row)
    }

    private fun buildFastChargingCards(page: LinearLayout) {
        fcCard(page).also { c ->
            // Row 1: label left, ON/OFF toggle right. Row 2: RESET / ROM DEFAULT. No manual current presets.
            fcSwitchRow(c, "cur", "FastCharging", "ROG current-ceiling profile")
            c.addView(secondaryButton("RESET / ROM DEFAULT") {
                AlertDialog.Builder(this)
                    .setTitle("Reset Fastcharging?")
                    .setMessage("Restore the ROM/kernel values recorded before ROG took over FastCharging. Charge Limit, capacity statistics and session history will not be changed.")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("RESET") { _, _ ->
                        runBridge(listOf("fc_reset"), "Fastcharging reset") {
                            fcSyncingControls = true
                            fcSwitches["cur"]?.isChecked = false
                            fcSyncingControls = false
                            refreshRootSnapshot(false)
                        }
                    }.show().also { applyDialogTextTheme(it) }
            }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) } })
            fcStatusLine(c, "cur")
        }
        fcCard(page).also { c ->
            fcSwitchRow(c, "climit", "Charge Limit", "Stop and resume battery charging")
            fcInputRow(c, "stop", "Stop at (%) · 51–100", "%")
            fcInputRow(c, "resume", "Resume at (%) · 50 to below Stop", "%")
            fcStatusLine(c, "climit")
            fcButtons(c, { fcFillForm(rootValues) }, { fcApplyClimit() })
        }
        fcCard(page).also { c ->
            c.addView(text("Configured battery capacity (mAh) · used for statistics only; does not modify hardware", 12f, 0xFFE9F8EC.toInt()).apply { setPadding(0, dp(8), 0, 0) })
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
            listOf(0 to "Auto", 5160 to "5160", 5220 to "5220", 6000 to "6000").forEach { (value, label) ->
                val tv = text(label, 13f, 0xFFE9F8EC.toInt()).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    setOnClickListener { fcPickCapacity(value) }
                }
                fcCapChips[value] = tv
                chips.addView(tv, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
            }
            c.addView(chips)
            fcCapKernelText = text("Kernel: reading…", 11f, 0xFFDCE8DF.toInt()).apply { setPadding(0, dp(4), 0, 0) }
            c.addView(fcCapKernelText)
            fcStatusLine(c, "cap")
            fcButtons(c, { fcFillForm(rootValues) }, { fcApplyCapacity() })
        }
    }

    private fun fcFillForm(data: Map<String, String>) {
        fcPendingClimitEnable = false
        fcSyncingControls = true
        fcSwitches["cur"]?.isChecked = data["bridge_fc_cur_on"] == "1"
        fcSwitches["climit"]?.isChecked = data["bridge_fc_limit_on"] == "1"
        fcInputs["stop"]?.setText(data["bridge_fc_limit_stop"]?.takeIf { it.toIntOrNull() != null } ?: "80")
        fcInputs["resume"]?.setText(data["bridge_fc_limit_resume"]?.takeIf { it.toIntOrNull() != null } ?: "70")
        val savedCap = data["bridge_fc_capacity"]?.toIntOrNull()
        fcPickCapacity(if (savedCap == 5160 || savedCap == 5220 || savedCap == 6000) savedCap else 0)
        fcCapKernelText?.text = englishText("Kernel: ") + (data["full_uah"]?.toLongOrNull()?.let { "${it / 1000} mAh" } ?: "N/A")
        fcSyncingControls = false
    }

    private fun fcPickCapacity(mah: Int) {
        fcCapChoice = mah
        fcCapChips.forEach { (value, tv) ->
            val selected = value == mah
            tv.background = if (selected) glassSelectedBackground(10) else rogGlassBackground(10)
            tv.setTextColor(if (selected) 0xFFA8F2C2.toInt() else 0xFFE9F8EC.toInt())
        }
    }

    private fun fcApplyClimit() {
        val on = fcSwitches["climit"]?.isChecked == true
        val stop = fcInputs["stop"]?.text?.toString()?.toIntOrNull()
        val res = fcInputs["resume"]?.text?.toString()?.toIntOrNull()
        if (stop == null || stop !in 51..100) {
            toast("Stop threshold must be 51–100%")
            return
        }
        if (res == null || res !in 50..(stop - 1)) {
            toast("Resume threshold must be 50% and lower than Stop ($stop%)")
            return
        }
        fcPendingClimitEnable = false
        runBridge(listOf("fc_climit", "${if (on) 1 else 0}:$stop:$res"), "Charge Limit")
    }

    private fun fcApplyCapacity() {
        val arg = if (fcCapChoice == 0) "auto" else "$fcCapChoice"
        monitorPreferences.capacityOverrideMah = fcCapChoice
        runBridge(listOf("fc_capacity", arg), "Statistics Capacity")
    }

    private fun fcApplied(data: Map<String, String>): Map<String, String> =
        (data["bridge_fc_applied"] ?: "").split("|").mapNotNull { p ->
            val i = p.indexOf('=')
            if (i <= 0) null else p.substring(0, i) to p.substring(i + 1)
        }.toMap()

    private fun renderFcCards(data: Map<String, String>) {
        if (data["fc_backend"] != "ready") {
            fcStatus.values.forEach { it.text = englishText("Status: UNSUPPORTED · Fast Charging backend is not ready") }
            return
        }
        if (!fcFormLoaded) {
            fcFillForm(data)
            fcFormLoaded = true
        }
        val ap = fcApplied(data)
        if (!bridgeBusy.get()) {
            fcSyncingControls = true
            fcSwitches["cur"]?.isChecked = data["bridge_fc_cur_on"] == "1"
            if (!fcPendingClimitEnable) fcSwitches["climit"]?.isChecked = data["bridge_fc_limit_on"] == "1"
            if (!fcPendingClimitEnable) {
                val savedStop = data["bridge_fc_limit_stop"]?.takeIf { it.toIntOrNull() != null }
                val savedResume = data["bridge_fc_limit_resume"]?.takeIf { it.toIntOrNull() != null }
                if (fcInputs["stop"]?.hasFocus() != true && savedStop != null && fcInputs["stop"]?.text?.toString() != savedStop) fcInputs["stop"]?.setText(savedStop)
                if (fcInputs["resume"]?.hasFocus() != true && savedResume != null && fcInputs["resume"]?.text?.toString() != savedResume) fcInputs["resume"]?.setText(savedResume)
            }
            fcSyncingControls = false
        }

        // Status per fitur dari backend (applied). Konfigurasi tersimpan bukan bukti hardware berhasil.
        val appMa = ap["applied_mA"]?.toIntOrNull()?.takeIf { it > 0 }
        val curTxt = when (ap["cur_state"]) {
            "DISABLED" -> "Status: OFF · ROM/kernel controls charging current"
            "APPLIED" -> "Status: ACTIVE · FCC ceiling verified; ROM/kernel thermal protection remains active"
            "ARMED" -> "Status: ARMED · the ROM currently imposes no restriction below the target; ROG re-asserts if it does"
            "REASSERTING" -> "Status: RE-ASSERTING · the ROM changed an owned node; ROG restores it on the next tick"
            "UNSUPPORTED" -> "Status: UNSUPPORTED · no validated FCC node on this device"
            "FAILED" -> "Status: FAILED · write rejected or not confirmed by read-back; rolled back"
            else -> "Status: NOT VERIFIED · no backend read-back yet"
        }
        val backendText = when (ap["cap_backend"]) {
            "none", null, "" -> "no active FCC write"
            else -> "ROM current-cap node: ${ap["cap_backend"]?.substringAfterLast('/')}"
        }
        val ceilText = appMa?.let { " · ceiling $it mA" } ?: ""
        fcStatus["cur"]?.text = englishText("$curTxt\nBackend: $backendText$ceilText · owned nodes ${ap["ult_owned_nodes"] ?: "0"}")

        // Charge Limit operates independently from Requested Current.
        val stop = data["bridge_fc_limit_stop"] ?: "?"
        val res = data["bridge_fc_limit_resume"] ?: "?"
        val climitTxt = when (ap["climit_state"]) {
            "DISABLED" -> "Status: DISABLED · saved values $stop% / $res%"
            "DAEMON_STOPPED" -> "Status: DAEMON_STOPPED · FC service is not running; Charge Limit is not monitored"
            "RESTORE_FAILED" -> "Status: RESTORE_FAILED · node restore failed; backup retained (see log)"
            "UNSUPPORTED" -> "Status: UNSUPPORTED · device rejected hold (node is not writable)"
            "FAILED" -> "Status: FAILED · hold was attempted but current did not stop"
            "INVALID" -> "Status: INVALID · Stop/Resume values are invalid"
            "ACTIVE" -> "Status: ACTIVE · held at $stop % (read back from node)"
            "APPLYING" -> "Status: APPLYING · waiting for hold read-back"
            "IDLE" -> "Status: IDLE · waiting for $stop%; current level ${data["fc_percent"] ?: "N/A"}%"
            else -> "Status: waiting for backend data"
        }
        val reasonsTxt = (ap["hold_reasons"] ?: "").ifBlank { "-" }
        fcStatus["climit"]?.text = englishText("$climitTxt\nHold reasons: $reasonsTxt · daemon tick ${ap["tick_age"] ?: "N/A"} s ago")

        // Kapasitas: hanya statistik, tidak mengubah hardware
        val capAuto = data["bridge_fc_capacity"] == "auto"
        fcStatus["cap"]?.text = englishText(if (capAuto) {
            "Configured: auto (kernel detection) · statistics only"
        } else {
            "Configured: ${data["bridge_fc_capacity"] ?: "N/A"} mAh · statistics only"
        })
    }

    private fun renderFastCharging(data: Map<String, String>) {
        renderFcCards(data)
        renderFastChargingTelemetry(data)
    }

    // Electrical telemetry is refreshed every UI tick from the exact same latestSensors
    // object as the Battery card; backend configuration/status is not re-read for this row.
    private fun renderFastChargingTelemetry(data: Map<String, String>) {
        if (!::fastStatus.isInitialized) return
        fastStatus.text = englishText(if (data["fc_backend"] != "ready") {
            "Internal Fast Charging backend is not ready"
        } else {
            // Semua nilai measured berasal dari snapshot sensor yang sama; tidak membaca BatteryManager
            // secara sinkron di UI thread dan tidak memakai fc_temp_c dari proses backend terpisah.
            val sensors = latestSensors
            val charging = sensors.status ?: batteryStatus()
            val currentUa = sensors.currentNowUa
            val voltageMv = sensors.voltageNowUv?.div(1000L)?.toInt() ?: 0
            val validVoltage = voltageMv in 2500..5000
            // Nilai ditampilkan sebagai besaran. Arah diambil dari status baterai, bukan dari tanda arus.
            // Signed like Home → BATTERY: "-" = discharging, "+" = charging.
            val current = currentUa?.takeIf { it != 0L }?.let {
                String.format(Locale.US, "%+.0f mA", it.toDouble() / 1000.0)
            } ?: "N/A"
            val voltage = if (validVoltage) "$voltageMv mV" else "N/A"
            // W = mA × V / 1000, dengan V dalam volt. Setara |µA| × mV / 1e9.
            val watts = if (currentUa != null && currentUa != 0L && validVoltage) {
                String.format(
                    Locale.US,
                    "%.2f W",
                    abs(currentUa.toDouble()) / 1000.0 * (voltageMv / 1000.0) / 1000.0
                )
            } else "N/A"
            val temp = sensors.batteryTempC?.let { formatTemperature(it) } ?: "N/A"
            // Baris "Measured" = pembacaan sensor. Baris "Configured" = nilai setting tersimpan, bukan hasil ukur.
            val fcOn = data["bridge_fc_cur_on"] == "1"
            val clOn = data["bridge_fc_limit_on"] == "1"
            val stop = data["bridge_fc_limit_stop"] ?: "?"
            val resume = data["bridge_fc_limit_resume"] ?: "?"
            val applied = fcApplied(data)
            val fcState = when (applied["cur_state"]) { "APPLIED" -> "AIO nodes read back"; "ARMED" -> "armed, ROM unrestricted"; "DISABLED" -> "kernel controls current"; else -> "${applied["cur_state"] ?: "not confirmed"}" }
            "NOW  $charging · $current · $voltage · $watts · $temp\n" +
                "FASTCHARGING  ${if (fcOn) "ON · $fcState" else "OFF · kernel controls current"}\n" +
                "CHARGE LIMIT  ${if (clOn) "ON · holds at $stop%, resumes at $resume%" else "OFF · saved $stop% → resume $resume%"}"
        })
    }

    private fun formatThermalRange(range: ThermalRange?): String {
        if (range == null) return "MIN — · AVG — · MAX —"
        return "MIN ${formatTemperature(range.minC)} · " +
            "AVG ${formatTemperature(range.avgC)} · MAX ${formatTemperature(range.maxC)}"
    }

    private fun refreshRogTemperatureStats() {
        if (!::rogStatus.isInitialized || rogStatus.text.isNullOrBlank()) return
        val current = rogStatus.text.toString()
        if (!current.contains("\nCPU MIN ") && !current.contains("\nGPU MIN ") && !current.contains("CPU Temp ·") && !current.contains("GPU Temp ·")) return
        val sensors = latestSensors
        val battery = sensors.batteryTempC?.let { formatTemperature(it) } ?: "—"
        // One immutable snapshot for current value AND min/avg/max: latestThermals is replaced by another
        // thread, so reading it per line could show CURRENT above MAX from two different samples.
        val th = latestThermals
        val cpu = th.cpu?.nowC?.let { formatTemperature(it) } ?: "—"
        val gpu = th.gpu?.nowC?.let { formatTemperature(it) } ?: "—"
        val updated = current.lineSequence().map { line ->
            when {
                line.startsWith("Battery ") && line.contains("CPU ") && line.contains("GPU ") -> "Battery $battery  ·  CPU $cpu  ·  GPU $gpu"
                line.startsWith("CPU MIN ") || line.startsWith("CPU Temp ·") -> "CPU ${formatThermalRange(th.cpu)}"
                line.startsWith("GPU MIN ") || line.startsWith("GPU Temp ·") -> "GPU ${formatThermalRange(th.gpu)}"
                else -> line
            }
        }.joinToString("\n")
        if (updated != current) rogStatus.text = updated
    }

    private fun renderRog(data: Map<String, String>) {
        if (data["rog_backend"] != "ready") {
            applyRogModeSelection(null)
            rogStatus.text = englishText("Internal ROG backend is not ready")
            return
        }
        val activeMode = (data["rog_mode"] ?: "").trim().lowercase(Locale.ROOT)
            .takeIf { it in setOf("battery", "balance", "gaming") }
        val target = when (activeMode) {
            "battery" -> "Battery"
            "balance" -> "Balance"
            "gaming" -> "Performance"
            else -> "Not committed"
        }
        val lastApply = data["apply_last"]?.trim().orEmpty()
        val applyResult = ModeApplyDetail.parse(lastApply, data["apply_detail"].orEmpty(), modeApplying)
        // "Applied · verified" is only shown once CPU/GPU values were re-read AFTER the change (max 8 s wait),
        // otherwise the card would pair a new profile with the previous profile's frequencies.
        val verifyingLive = modeAppliedAtMs != 0L && dashboardFreshAt < modeAppliedAtMs &&
            System.currentTimeMillis() - modeAppliedAtMs < 8_000L
        val applyText = if (verifyingLive && applyResult.kind == ModeApplyKind.APPLIED) "Applying…\n  • reading live CPU/GPU values" else applyResult.text()
        applyRogModeSelection(activeMode)
        val dash = dashboardSnapshot
        // One cluster per line (LITTLE / BIG / PRIME) so a label never wraps away from its value.
        val cpuActual = dash.cpuCores.groupBy { it.cluster }.entries.joinToString("\n      ") { (cluster, cores) ->
            val cur = cores.firstOrNull { it.mhz != null }?.mhz?.toString() ?: "—"
            val max = cores.firstOrNull { it.maxMhz != null }?.maxMhz?.toString() ?: "—"
            "$cluster\u00A0$cur/$max\u00A0MHz"
        }.ifBlank { "Unavailable" }
        // A failed/empty GPU sysfs read during a mode transition keeps the last good line instead of "--/-- MHz · ".
        val gpuActual = if (dash.gpuMhz != null && dash.gpuMaxMhz != null) {
            "${dash.gpuMhz}/${dash.gpuMaxMhz}\u00A0MHz" + dash.gpuGovernor.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        } else lastGpuActual ?: "reading…"
        if (dash.gpuMhz != null && dash.gpuMaxMhz != null) lastGpuActual = gpuActual
        val sensorSnapshot = latestSensors
        val thermals = latestThermals
        val temp = "Battery ${sensorSnapshot.batteryTempC?.let { formatTemperature(it) } ?: "—"}  ·  " +
            "CPU ${thermals.cpu?.nowC?.let { formatTemperature(it) } ?: "—"}  ·  " +
            "GPU ${thermals.gpu?.nowC?.let { formatTemperature(it) } ?: "—"}"
        rogStatus.text = englishText(
            "Profile: $target\n" +
            "Apply: $applyText\n" +
            "CPU: $cpuActual\n" +
            "GPU: $gpuActual\n" +
            "$temp\n" +
            "CPU ${formatThermalRange(thermals.cpu)}\n" +
            "GPU ${formatThermalRange(thermals.gpu)}\n" +
            "GPU governor remains dynamic."
        )
    }

    private fun moduleLine(label: String, state: String?, version: String?): String {
        return when (state) {
            "installed" -> "$label: detected${version?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
            "disabled" -> "$label: installed but disabled"
            else -> "$label: not found"
        }
    }

    private data class NetSwitcherApp(
        val uid: Int,
        val packageName: String,
        val label: String,
        val installed: Boolean = true,
        val icon: android.graphics.drawable.Drawable? = null,
    )
    private data class NetSwitcherSnapshot(
        val summary: String,
        val blocked: Map<Int, String>,
        val ipv4: String,
        val ipv6: String,
    )

    /**
     * The first status read happens while other first-open root probes also start `su`.
     * A failure to START the process (never a timeout or a script verdict) is retried with backoff;
     * every attempt is written to the debug log with the real exception, while the UI only gets a
     * short reason code. Fail-closed: if every attempt fails the status stays UNKNOWN.
     */
    private fun readNetSwitcherStatus(): NetSwitcherSnapshot {
        val backoffMs = longArrayOf(0L, 800L, 2000L)
        var last = readNetSwitcherStatusOnce()
        for (i in 1 until backoffMs.size) {
            if (!last.summary.startsWith("UNKNOWN|su_start_failed") && !last.summary.startsWith("UNKNOWN|status_io_failed")) break
            try { Thread.sleep(backoffMs[i]) } catch (_: InterruptedException) { return last }
            last = readNetSwitcherStatusOnce()
            android.util.Log.i("ROG", "net_status retry=$i result=${last.summary.substringBefore('=')}")
        }
        return last
    }

    private fun readNetSwitcherStatusOnce(): NetSwitcherSnapshot {
        var outputFile: File? = null
        fun unknown(code: String) = NetSwitcherSnapshot("UNKNOWN|$code", emptyMap(), "IPv4: unavailable", "IPv6: unavailable")
        val tmpFile = try {
            File.createTempFile("net-switcher-status-", ".txt", cacheDir)
        } catch (e: java.io.IOException) {
            android.util.Log.w("ROG", "net_status temp file failed: ${e.javaClass.name}: ${e.message}", e)
            return unknown("status_io_failed")
        }
        outputFile = tmpFile
        return try {
            val process = try {
                ProcessBuilder("su", "-c", backendCommand(listOf("net_status")))
                    .redirectErrorStream(true).redirectOutput(tmpFile).start()
            } catch (e: java.io.IOException) {
                android.util.Log.w("ROG", "net_status su start failed: ${e.javaClass.name}: ${e.message}", e)
                return unknown("su_start_failed")
            }
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                android.util.Log.w("ROG", "net_status root command timed out (10s)")
                return unknown("root_command_timeout")
            }
            val output = tmpFile.takeIf { it.isFile }?.readText().orEmpty()
            val entries = linkedMapOf<Int, String>()
            output.lineSequence().filter { it.startsWith("APP|") }.forEach { line ->
                val fields = line.split('|')
                val uid = fields.getOrNull(1)?.toIntOrNull()
                val pkg = fields.getOrNull(2)
                if (uid != null && !pkg.isNullOrBlank()) entries[uid] = pkg
            }
            val summary = output.lineSequence().firstOrNull {
                it.startsWith("OK|state=") || it.startsWith("DRIFT|state=") || it.startsWith("UNKNOWN|state=") || it.startsWith("ERR|")
            } ?: run {
                android.util.Log.w("ROG", "net_status output unrecognized exit=${process.exitValue()} head=${output.take(300)}")
                "UNKNOWN|status_output_unrecognized"
            }
            val ipv4 = output.lineSequence().firstOrNull { it.contains("|ipv4|") }
                ?.replace('|', ' ') ?: "IPv4: unavailable"
            val ipv6 = output.lineSequence().firstOrNull { it.contains("|ipv6|") }
                ?.replace('|', ' ') ?: "IPv6: unavailable"
            NetSwitcherSnapshot(summary, entries, ipv4, ipv6)
        } catch (t: Throwable) {
            android.util.Log.w("ROG", "net_status failed: ${t.javaClass.name}: ${t.message}", t)
            unknown(if (t is java.io.IOException) "status_io_failed" else "status_read_failed")
        } finally {
            outputFile?.delete()
        }
    }

    private fun refreshNetSwitcherStatus(allowDeferredRecheck: Boolean = true, manual: Boolean = false) {
        if (activityDestroyed || isFinishing) return
        if (!netRefreshBusy.compareAndSet(false, true)) {
            if (manual) toast("Firewall status check already running…")
            return
        }
        if (manual) {
            netRefreshSpinner?.visibility = View.VISIBLE
            netSwitcherStatus?.text = "Checking firewall status…"
        }
        Thread {
            val snapshot = try { readNetSwitcherStatus() } catch (e: Exception) {
                NetSwitcherSnapshot("UNKNOWN|status_io_failed", emptyMap(), "IPv4: unavailable", "IPv6: unavailable")
            }
            val summary = snapshot.summary
            val display = when {
                summary.startsWith("OK|") && (summary.contains("xtables_wait4=0") || summary.contains("xtables_wait6=0")) ->
                    "Firewall read-only · ${snapshot.blocked.size} blocked · lock-wait unavailable"
                summary.startsWith("OK|") ->
                    "Firewall active · ${snapshot.blocked.size} app(s) blocked · IPv4/IPv6 verified"
                summary.startsWith("DRIFT|") && (summary.contains("xtables_wait4=0") || summary.contains("xtables_wait6=0")) ->
                    "Firewall warning · read-only · lock-wait unavailable"
                summary.startsWith("DRIFT|") ->
                    "Firewall warning · ${snapshot.blocked.size} saved app(s) · rules need review"
                else ->
                    "Firewall status unknown · ${netStatusReason(summary)}"
            }
            runOnUiThread {
                netRefreshBusy.set(false)
                netRefreshSpinner?.visibility = View.GONE
                if (!activityDestroyed && !isFinishing) {
                    netSwitcherStatus?.text = display
                    if (manual) toast("Firewall status refreshed")
                }
            }
            // One bounded self-heal: if the root shell could not even be started, look again once
            // after the first-open root probes have settled. Never loops, never claims "verified".
            if (allowDeferredRecheck && (summary.startsWith("UNKNOWN|su_start_failed") || summary.startsWith("UNKNOWN|status_io_failed"))) {
                runOnUiThread { handler.postDelayed({ refreshNetSwitcherStatus(false) }, 6000L) }
            }
        }.start()
    }

    /** Short, user-safe reason; the exception detail goes to the debug log only. */
    private fun netStatusReason(summary: String): String = when {
        summary.contains("su_start_failed") -> "Root shell could not be started (will re-check)"
        summary.contains("status_io_failed") -> "Status file could not be read (will re-check)"
        summary.contains("root_command_timeout") -> "Root command timed out"
        summary.contains("status_output_unrecognized") -> "Backend returned no recognizable status"
        summary.startsWith("ERR|") -> "Backend reported an error"
        else -> "Status unavailable"
    }

    private fun showNetSwitcherRows(
        apps: List<NetSwitcherApp>,
        blocked: Map<Int, String>,
        summary: String,
        onSelect: (String) -> Unit
    ) {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        val search = EditText(this).apply {
            hint = "Search apps…"; setSingleLine(true); textSize = 13f
            setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
            setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(12)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = false; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.58f).toInt()))
        val rows = mutableListOf<Pair<View, String>>()
        var appListDialog: AlertDialog? = null
        fun selectApp(key: String) { appListDialog?.dismiss(); onSelect(key) }
        apps.forEach { app ->
            val owner = blocked[app.uid]
            val isOwnerBlocked = owner == app.packageName
            val isSharedBlocked = owner != null && owner != app.packageName
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(7), dp(5), dp(7))
                background = rogGlassBackground(12)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            val icon = ImageView(this).apply {
                val drawable = try { app.icon?.constantState?.newDrawable(resources)?.mutate() } catch (_: Exception) { null }
                setImageDrawable(drawable ?: getDrawable(android.R.drawable.sym_def_app_icon))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)))
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, dp(5), 0) }
            names.addView(TextView(this).apply { text = app.label; textSize = 13f; setTextColor(0xFFF5FFF6.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            names.contentDescription = "${app.label} · ${app.packageName}"
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            val state = when {
                isOwnerBlocked || isSharedBlocked -> "BLOCKED"
                summary.startsWith("DRIFT|") -> "VERIFY"
                summary.startsWith("UNKNOWN|") -> "UNKNOWN"
                else -> "BLOCK"
            }
            val action = TextView(this).apply {
                text = state; textSize = 9f; setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER; setTextColor(if (isOwnerBlocked) 0xFFFFD7E2.toInt() else 0xFFFFFFFF.toInt())
                setPadding(dp(8), dp(9), dp(8), dp(9)); background = rounded(if (isOwnerBlocked) 0xFF6C3548.toInt() else 0xFF315A54.toInt(), 10)
                isEnabled = !isSharedBlocked
                setOnClickListener { selectApp("${app.uid}|${app.packageName}") }
            }
            row.addView(action, LinearLayout.LayoutParams(-2, dp(36)))
            if (isOwnerBlocked) {
                val remove = TextView(this).apply {
                    text = "×"; textSize = 22f; setTypeface(null, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER; setTextColor(0xFFFF5252.toInt())
                    contentDescription = "Remove blocked app rule"
                    setPadding(dp(8), 0, dp(8), 0)
                    setOnClickListener { selectApp("${app.uid}|${app.packageName}") }
                }
                row.addView(remove, LinearLayout.LayoutParams(dp(38), dp(38)))
            }
            row.setOnClickListener { selectApp("${app.uid}|${app.packageName}") }
            rows += row to "${app.label} ${app.packageName}".lowercase(Locale.ROOT)
            list.addView(row)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                rows.forEach { (view, key) -> view.visibility = if (q.isEmpty() || key.contains(q)) View.VISIBLE else View.GONE }
            }
        })
        appListDialog = AlertDialog.Builder(this).setTitle("App network access").setView(root)
            .setNegativeButton("CLOSE", null).create()
        appListDialog?.show()
        appListDialog?.let { applyDialogTextTheme(it) }
    }

    private fun showNetSwitcherManager() {
        if (bridgeBusy.get()) { toast("Another root command is running"); return }
        if (!netSwitcherUiBusy.compareAndSet(false, true)) { toast("Net Switcher is already checking firewall status"); return }
        val loadingBody = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            addView(ProgressBar(this@MainActivity), LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(text("Checking IPv4/IPv6 firewall status…", 13f, 0xFFE9F8EC.toInt()).apply {
                setPadding(dp(14), 0, 0, 0)
            })
        }
        val loadingDialog = AlertDialog.Builder(this).setTitle("Net Switcher")
            .setView(loadingBody).setCancelable(false).create()
        loadingDialog.show()
        applyDialogTextTheme(loadingDialog)
        Thread {
            val snapshot = readNetSwitcherStatus()
            val summary = snapshot.summary
            val blocked = snapshot.blocked
            val installedApps = try {
                @Suppress("DEPRECATION")
                packageManager.getInstalledApplications(0)
                    .asSequence()
                    .filter { info ->
                        info.uid >= 10000 && info.packageName != packageName &&
                            (netSwitcherShowSystemApps || (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 &&
                                (info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                    }
                    .map { info ->
                        val label = try { packageManager.getApplicationLabel(info).toString() } catch (_: Exception) { info.packageName }
                        val icon = try { packageManager.getApplicationIcon(info) } catch (_: Exception) { null }
                        NetSwitcherApp(info.uid, info.packageName, label, installed = true, icon = icon)
                    }
                    .toList()
            } catch (_: Exception) { emptyList() }
            // Keep every installed package, including packages sharing a Linux UID.
            // Also retain persisted owners that are no longer installed so their firewall
            // rules can be explicitly removed instead of becoming orphaned forever.
            val installedKeys = installedApps.map { "${it.uid}|${it.packageName}" }.toSet()
            val staleSavedApps = blocked.mapNotNull { (uid, pkg) ->
                val key = "$uid|$pkg"
                if (uid >= 10000 && key !in installedKeys) {
                    NetSwitcherApp(uid, pkg, "$pkg (not installed)", installed = false)
                } else null
            }
            val apps = (installedApps + staleSavedApps)
                .distinctBy { "${it.uid}|${it.packageName}" }
                .sortedWith(
                    compareByDescending<NetSwitcherApp> { app -> blocked[app.uid] == app.packageName }
                        .thenBy { it.label.lowercase(Locale.ROOT) }
                        .thenBy { it.packageName.lowercase(Locale.ROOT) }
                )
            runOnUiThread {
                try { loadingDialog.dismiss() } catch (_: Exception) { }
                netSwitcherUiBusy.set(false)
                if (activityDestroyed || isFinishing) return@runOnUiThread
                val firewallUnknown = summary.startsWith("UNKNOWN|")
                if (!summary.startsWith("OK|") && !summary.startsWith("DRIFT|") && !firewallUnknown) {
                    AlertDialog.Builder(this)
                        .setTitle("Net Switcher unavailable")
                        .setMessage("${summary.substringAfter('|')}\n${snapshot.ipv4}\n${snapshot.ipv6}\n\nFirewall state is unknown. Check root access, iptables compatibility, and installed payload before changing rules.")
                        .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                    return@runOnUiThread
                }
                if (summary.contains("xtables_wait4=0") || summary.contains("xtables_wait6=0")) {
                    AlertDialog.Builder(this)
                        .setTitle("Net Switcher read-only")
                        .setMessage("The installed iptables/ip6tables pair does not support xtables lock waiting. Current rules can be inspected, but block/unblock/restore/cleanup are disabled to avoid racing Android netd.")
                        .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                    return@runOnUiThread
                }
                if (apps.isEmpty()) {
                    AlertDialog.Builder(this).setTitle("Net Switcher")
                        .setMessage("No eligible installed application UIDs were found.")
                        .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                    return@runOnUiThread
                }
                val appByKey = apps.associateBy { "${it.uid}|${it.packageName}" }
                showNetSwitcherRows(apps, blocked, summary) { selectedKey ->
                    val app = appByKey[selectedKey] ?: return@showNetSwitcherRows
                    val savedOwner = blocked[app.uid]
                    val isSavedBlocked = savedOwner == app.packageName
                    val drift = summary.startsWith("DRIFT|")
                    val message = "${app.packageName}\nUID ${app.uid}\n\nThis changes the app's OUTPUT firewall rules for both IPv4 and IPv6. Other packages sharing this UID are affected too."
                    fun runNetAction(action: String) {
                        runBridge(listOf(action, app.uid.toString(), app.packageName), "Net Switcher") {
                            refreshNetSwitcherStatus()
                            showNetSwitcherManager()
                        }
                    }
                    if (firewallUnknown) {
                        if (isSavedBlocked) {
                            AlertDialog.Builder(this)
                                .setTitle("Firewall status unknown")
                                .setMessage("${app.packageName} is recorded as blocked (UID ${app.uid}), but live IPv4/IPv6 rules could not be verified. You can request removal of only this saved ROG rule. Other firewall rules will not be flushed. Verify the app's network access afterward.")
                                .setPositiveButton("UNBLOCK SAVED RULE") { _, _ -> runNetAction("net_unblock") }
                                .setNegativeButton("CANCEL", null)
                                .show().also { applyDialogTextTheme(it) }
                        } else {
                            AlertDialog.Builder(this)
                                .setTitle("Firewall status unknown")
                                .setMessage("Live firewall rules could not be verified. Blocking is disabled until the status parser can confirm the current rules.")
                                .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                        }
                        return@showNetSwitcherRows
                    }
                    if (savedOwner != null && savedOwner != app.packageName) {
                        AlertDialog.Builder(this)
                            .setTitle("Shared UID is already blocked")
                            .setMessage("${app.packageName} shares UID ${app.uid} with the saved firewall owner $savedOwner. The UID-level rule blocks all packages sharing it. Select the saved owner to unblock it; no action is offered here to avoid changing another package's rule.")
                            .setPositiveButton("OK", null).show().also { applyDialogTextTheme(it) }
                        return@showNetSwitcherRows
                    }
                    if (!app.installed && isSavedBlocked) {
                        AlertDialog.Builder(this)
                            .setTitle("Remove stale firewall entry")
                            .setMessage("${app.packageName} is no longer installed, but its UID ${app.uid} is still recorded. Remove the saved rule for both IPv4 and IPv6?")
                            .setPositiveButton("UNBLOCK / CLEAN RULE") { _, _ -> runNetAction("net_unblock") }
                            .setNegativeButton("CANCEL", null)
                            .show().also { applyDialogTextTheme(it) }
                        return@showNetSwitcherRows
                    }
                    val actionDialog = AlertDialog.Builder(this)
                        .setTitle(if (drift) "Verify ${app.label}" else "${app.label} network access")
                        .setMessage(if (drift) "Firewall state is DRIFT. Choose an explicit repair or cleanup action.\n\n$message" else message)
                    if (drift) {
                        actionDialog
                            .setPositiveButton(if (isSavedBlocked) "REPAIR BLOCK" else "BLOCK") { _, _ -> runNetAction("net_block") }
                            .setNegativeButton(if (isSavedBlocked) "UNBLOCK" else "CLEAR ORPHAN") { _, _ -> runNetAction("net_unblock") }
                            .setNeutralButton("CANCEL", null)
                    } else if (isSavedBlocked) {
                        actionDialog.setPositiveButton("UNBLOCK") { _, _ -> runNetAction("net_unblock") }
                            .setNegativeButton("CANCEL", null)
                    } else {
                        actionDialog.setPositiveButton("BLOCK") { _, _ -> runNetAction("net_block") }
                            .setNegativeButton("CANCEL", null)
                    }
                    actionDialog.show().also { applyDialogTextTheme(it) }
                }
            }
        }.start()
    }

    private fun thermalStatusSummary(raw: String): String {
        if (raw.startsWith("Failed:")) return "Thermal status unavailable · root/backend check required"
        val values = raw.lineSequence().mapNotNull { line ->
            val i = line.indexOf('='); if (i > 0) line.substring(0, i) to line.substring(i + 1) else null
        }.toMap()
        val zoneSummary = "Zones ${values["thermal_zones_total"] ?: "?"} · protected ${values["thermal_zones_protected"] ?: "?"} · candidates ${values["thermal_zones_candidates_readonly"] ?: "?"} (read-only)"
        return "mi_thermald: ${values["mi_thermald"] ?: "unknown"} · vendor.thermal-engine: ${values["vendor_thermal_engine"] ?: "unknown"} · Thermal HAL: ${values["vendor_thermal_hal"] ?: "unknown"}\n$zoneSummary"
    }

    private fun requestThermalStatusRefresh(toggle: Switch, statusView: TextView, quiet: Boolean = false) {
        if (quiet) {
            if (!thermalPollBusy.compareAndSet(false, true)) return
        } else {
            toggle.isEnabled = false
        }
        lastThermalPoll = System.currentTimeMillis()
        Thread {
            val raw = try { bridgeRead(listOf("rog_thermal_status")) } catch (e: Exception) { "" }
            runOnUiThread {
                if (quiet) thermalPollBusy.set(false)
                if (activityDestroyed || isFinishing || isDestroyed) return@runOnUiThread
                // A user toggle started while the quiet read was in flight owns the switch now.
                if (quiet && !toggle.isEnabled) return@runOnUiThread
                val state = raw.lineSequence().firstOrNull { it.startsWith("state=") }?.substringAfter('=')
                toggle.setOnCheckedChangeListener(null)
                toggle.isChecked = state == "on" || state == "partial"
                toggle.setOnCheckedChangeListener { _, checked ->
                    if (!toggle.isEnabled) return@setOnCheckedChangeListener
                    toggle.isEnabled = false
                    runBridge(listOf("rog_thermal_set", if (checked) "on" else "off"), "Disable Thermal") {
                        ThermalDisableTileService.requestRefresh(this)
                        requestThermalStatusRefresh(toggle, statusView)
                    }
                }
                toggle.isEnabled = state == "on" || state == "off" || state == "partial"
                statusView.text = if (state == null) {
                    // One line only. thermalStatusSummary() already says "unavailable" for a failed read.
                    "Thermal status unavailable · root/backend check required (" + raw.trim().removePrefix("Failed:").trim().lineSequence().firstOrNull().orEmpty().take(80).ifBlank { "no response" } + ")"
                } else thermalStatusSummary(raw)
                if (state == "partial") statusView.text = "Partial state detected · OFF remains available to restore the saved original services.\n" + statusView.text
                if (state == null && !thermalRetried) {
                    // Transient read failures (root shell busy, first call after boot) must not leave the card stuck.
                    thermalRetried = true
                    handler.postDelayed({ if (!activityDestroyed && !isFinishing) requestThermalStatusRefresh(toggle, statusView) }, 2_000L)
                } else if (state != null) thermalRetried = false
            }
        }.start()
    }

    private fun backendCommand(args: List<String>): String {
        if (args.isEmpty()) throw IllegalArgumentException("Empty action")

        val route = when (args[0]) {
            "rog_set" -> {
                require(args.size == 2) { "Invalid mode format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "set", args.drop(1))
            }
            "rog_thermal_status" -> {
                require(args.size == 1) { "Invalid thermal status arguments" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "thermal_status", emptyList())
            }
            "rog_thermal_set" -> {
                require(args.size == 2 && args[1] in setOf("on", "off")) { "Invalid thermal state" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "thermal_set", args.drop(1))
            }
            "rog_profile_list" -> {
                require(args.size == 1) { "Invalid profile_list arguments" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "profile_list", emptyList())
            }
            "rog_profile_cfg" -> {
                require(args.size == 3) { "Invalid profile_cfg format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "profile_cfg", args.drop(1))
            }
            "rog_profile_set" -> {
                require(args.size == 3) { "Invalid profile_set format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "profile_set", args.drop(1))
            }
            "rog_profile_del" -> {
                require(args.size == 2) { "Invalid profile_del format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "profile_del", args.drop(1))
            }
            "rog_spoof_list" -> {
                require(args.size == 1) { "Invalid spoof_list arguments" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "spoof_list", emptyList())
            }
            "rog_spoof_add" -> {
                require(args.size == 3) { "Invalid spoof_add format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "spoof_add", args.drop(1))
            }
            "rog_spoof_del" -> {
                require(args.size == 2) { "Invalid spoof_del format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "spoof_del", args.drop(1))
            }
            "rog_spoof_restart" -> {
                require(args.size == 2) { "Invalid force-stop format" }
                Triple("/data/adb/rog_manager/rog/backend.sh", "spoof_restart", args.drop(1))
            }
            "net_status" -> {
                require(args.size == 1) { "Invalid Net Switcher status arguments" }
                Triple("/data/adb/rog_manager/rog/net_switcher.sh", "status", emptyList())
            }
            "net_block" -> {
                require(args.size == 3) { "Invalid Net Switcher block arguments" }
                Triple("/data/adb/rog_manager/rog/net_switcher.sh", "block", args.drop(1))
            }
            "net_unblock" -> {
                require(args.size == 3) { "Invalid Net Switcher unblock arguments" }
                Triple("/data/adb/rog_manager/rog/net_switcher.sh", "unblock", args.drop(1))
            }
            "net_restore" -> {
                require(args.size == 1) { "Invalid Net Switcher restore arguments" }
                Triple("/data/adb/rog_manager/rog/net_switcher.sh", "restore", emptyList())
            }
            "fc_capacity" -> {
                require(args.size == 2) { "Invalid capacity format" }
                Triple("/data/adb/rog_manager/fc/backend.sh", "capacity", args.drop(1))
            }
            "fc_charge" -> {
                require(args.size == 2) { "Invalid charge format" }
                Triple("/data/adb/rog_manager/fc/backend.sh", "charge", args.drop(1))
            }
            "fc_reset" -> {
                require(args.size == 1) { "Invalid Fastcharging reset format" }
                Triple("/data/adb/rog_manager/fc/backend.sh", "reset_fastcharge", emptyList())
            }
            "fc_climit" -> {
                require(args.size == 2) { "Invalid climit format" }
                Triple("/data/adb/rog_manager/fc/backend.sh", "climit", args.drop(1))
            }
            "fc_export" -> {
                require(args.size == 1) { "Invalid export format" }
                Triple("/data/adb/rog_manager/fc/backend.sh", "export", args.drop(1))
            }
            else -> throw IllegalArgumentException("Action not allowed: ${args[0]}")
        }

        val command = (listOf("sh", route.first, route.second) + route.third)
            .joinToString(" ") { shellQuote(it) }
        return command
    }

    @Volatile private var modeApplying = false
    private fun rogStatusRefreshFromCache() { /* renderRog reads modeApplying on the next dashboard refresh */ requestDashboardRefresh() }

    /**
     * Mode result text for the dialog. Full success requires an explicit "OK|applied|" preset result;
     * a committed current_mode or exit code 0 alone is shown as partial/unconfirmed, never as success.
     */
    private fun finishRogSet(args: List<String>, output: String, exit: Int): String {
        val mode = when (args.getOrNull(1)?.lowercase(Locale.ROOT)) { "battery" -> "Battery"; "balance" -> "Balance"; else -> "Performance" }
        val lines = output.lines().map { it.trim() }
        val last = lines.firstOrNull { it.startsWith("APPLY|") }?.removePrefix("APPLY|").orEmpty()
        val detail = lines.firstOrNull { it.startsWith("APPLY_DETAIL|") }?.removePrefix("APPLY_DETAIL|").orEmpty()
        val committed = lines.any { it.startsWith("OK|") }
        val failedLine = lines.firstOrNull { it.startsWith("ERR|") }
        val r = if (committed) ModeApplyDetail.parse(last, detail)
                else ModeApplyDetail.parse(failedLine ?: "ERR|mode_apply_failed", detail + " " + output)
        return when {
            committed && r.kind == ModeApplyKind.APPLIED -> "$mode mode applied successfully."
            committed && r.kind == ModeApplyKind.PARTIAL -> "$mode mode applied partially.\n" + r.details.joinToString("\n") { "• $it" } +
                "\n\nThe mode is active, but the components above were not applied."
            committed -> "$mode mode committed, but the apply result could not be confirmed.\n(see debug log)"
            else -> "$mode mode was NOT applied.\n" + r.details.joinToString("\n") { "• $it" }.ifBlank { "• " + ActionResultFormatter.sanitize(englishText(output)).ifBlank { "backend error (see debug log)" } }
        }
    }

    private fun appLabelOrPackage(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    } catch (_: Exception) { pkg }

    private fun formatActionResult(args: List<String>, raw: String): String {
        // Full raw output stays in logcat for diagnosis; the dialog only gets the sanitized message.
        android.util.Log.i("ROG", "action=${args.firstOrNull()} raw=${raw.replace('\n', '⏎').take(600)}")
        val action = args.firstOrNull().orEmpty()
        if (raw.startsWith("ERR|") || raw.contains("\nERR|")) {
            val msg = ActionResultFormatter.sanitize(englishText(raw.lineSequence().filter { it.trim().startsWith("ERR|") }.joinToString("\n")))
            return "Failed: ${msg.ifBlank { "the backend rejected the request (see debug log)" }}"
        }
        raw.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OK|force_stopped|") }?.let { line ->
            val pkg = line.substringAfter("OK|force_stopped|").substringBefore("__ROG").trim()
            return "${if (pkg.isBlank()) "App" else appLabelOrPackage(pkg)} has been force stopped."
        }
        if (action.startsWith("net_")) {
            ActionResultFormatter.netAction(action, raw, ::appLabelOrPackage)?.let { return it }
        }
        if (action == "fc_climit") {
            Regex("Charge Limit enabled: stop at (\\d+)%, resume at (\\d+)%", RegexOption.IGNORE_CASE)
                .find(raw)?.let { return "Charge Limit enabled: stop at ${it.groupValues[1]}%, resume at ${it.groupValues[2]}%." }
            if (raw.contains("Charge Limit disabled", true)) return "Charge Limit disabled."
        }
        if (action == "fc_capacity") {
            Regex("Capacity set to (\\d+) mAh", RegexOption.IGNORE_CASE).find(raw)?.let {
                return "Statistics capacity set to ${it.groupValues[1]} mAh."
            }
            if (raw.contains("automatic", true)) return "Statistics capacity set to automatic kernel detection."
        }
        if (action == "fc_reset") {
            if (raw.contains("Fastcharging reset", true)) return "Fastcharging reset to ROM/kernel control. Charge Limit and statistics were preserved."
        }
        if (action == "fc_charge") {
            ActionResultFormatter.fastChargeOn(raw)?.let { return it }
            if (raw.contains("FastCharging OFF", true)) return "FastCharging OFF; ROM/kernel controls charging current."
        }
        if (action == "rog_set" && raw.startsWith("OK|")) {
            val mode = when (args.getOrNull(1)?.lowercase(Locale.ROOT)) {
                "battery" -> "Battery"
                "balance" -> "Balance"
                "gaming" -> "Performance"
                else -> "Performance"
            }
            return "$mode mode applied successfully."
        }
        val clean = ActionResultFormatter.sanitize(englishText(raw))
        if (raw.startsWith("OK|")) return clean.ifBlank { "Applied successfully." }
        return clean.ifBlank { "Command completed." }
    }

    private fun requestRogModeTileRefresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, RogModeTileService::class.java)
                )
            } catch (e: Exception) {
                android.util.Log.w("RogBattery", "ROG mode QS refresh request failed", e)
            }
        }
    }

    private fun runBridge(args: List<String>, title: String, onComplete: (() -> Unit)? = null) {
        if (!bridgeBusy.compareAndSet(false, true)) {
            toast("Another command is already running")
            return
        }
        toast("Applying $title…")
        if (args.firstOrNull() == "rog_set") { modeApplying = true; runOnUiThread { rogStatusRefreshFromCache() } }
        Thread {
            val result = try {
                val outputFile = File.createTempFile("rb-cmd-", ".txt", cacheDir)
                val process = ProcessBuilder("su", "-c", backendCommand(args))
                    .redirectErrorStream(true).redirectOutput(outputFile).start()
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    throw IllegalStateException("Command timed out")
                }
                val output = outputFile.takeIf { it.isFile }?.readText().orEmpty().also { outputFile.delete() }
                if (args.firstOrNull() == "rog_set") {
                    android.util.Log.i("ROG", "rog_set exit=${process.exitValue()} raw=${output.trim().replace('\n', '⏎').take(900)}")
                    finishRogSet(args, output, process.exitValue())
                } else {
                // UNSUPPORTED = perangkat menolak jalur kontrol. Itu hasil diagnosis, bukan kefailedan aplikasi.
                val unsupported = output.contains("(UNSUPPORTED)")
                if (!unsupported && (process.exitValue() != 0 || output.contains("ERR|"))) {
                    android.util.Log.w("ROG", "action=${args.firstOrNull()} failed exit=${process.exitValue()} raw=${output.trim().replace('\n', '⏎').take(600)}")
                    throw IllegalStateException(ActionResultFormatter.sanitize(englishText(output.trim())).ifBlank { "Command failed (see debug log)" })
                }
                if (unsupported) {
                    "Unsupported on this device: " + ActionResultFormatter.sanitize(englishText(output.trim().substringAfter("ERR|").substringBefore("(UNSUPPORTED)").trim())).ifBlank { "Control path rejected" } +
                        "\n\nConfiguration was saved but not applied to hardware."
                } else {
                    formatActionResult(args, output.trim())
                }
                }
            } catch (e: Exception) {
                "Failed: ${englishText(e.message ?: "unknown error")}"
            }
            runOnUiThread {
                bridgeBusy.set(false)
                if (args.firstOrNull() == "rog_set") { modeApplying = false; modeAppliedAtMs = System.currentTimeMillis() }
                if (args.firstOrNull() == "rog_set" && (result.contains("mode applied", ignoreCase = true) || result.contains("applied partially", ignoreCase = true))) {
                    requestRogModeTileRefresh()
                }
                AlertDialog.Builder(this)
                    .setTitle(englishText(if (result.startsWith("Unsupported on this device")) "$title · unsupported" else title))
                    .setMessage(englishText(result))
                    .setPositiveButton(en("OK", "OK"), null)
                    // Dismiss (OK, back, or tap outside) always completes the action; otherwise a Disable
                    // Thermal switch could stay disabled and stale when the dialog was closed by tapping outside.
                    .setOnDismissListener { onComplete?.invoke() }
                    .show().also { applyDialogTextTheme(it) }
                // After a mode change, re-read the active caps and apply result from sysfs.
                // refreshRootSnapshot can be skipped while a poll is in flight, so refresh the dashboard directly too.
                refreshRootSnapshot(false)
                requestDashboardRefresh()
            }
        }.start()
    }

    /**
     * Silent variant of [runBridge] for small settings: no modal result dialog and no sheet rebuild.
     * The caller updates its own views in place; [onResult] always runs on the UI thread.
     */
    private fun runBridgeQuiet(args: List<String>, onResult: (ok: Boolean, message: String) -> Unit) {
        if (!bridgeBusy.compareAndSet(false, true)) {
            toast("Another command is already running")
            onResult(false, "busy")
            return
        }
        Thread {
            var ok = false
            var message = ""
            try {
                val outputFile = File.createTempFile("rb-quiet-", ".txt", cacheDir)
                val process = ProcessBuilder("su", "-c", backendCommand(args))
                    .redirectErrorStream(true).redirectOutput(outputFile).start()
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    message = "Command timed out"
                } else {
                    val quietText = outputFile.takeIf { it.isFile }?.readText().orEmpty().also { outputFile.delete() }
                    ok = process.exitValue() == 0 && !quietText.contains("ERR|")
                    message = ActionResultFormatter.sanitize(englishText(quietText.trim())).ifBlank { if (ok) "Saved" else "Command failed" }
                }
            } catch (e: Exception) {
                message = englishText(e.message ?: "unknown error")
            }
            runOnUiThread {
                bridgeBusy.set(false)
                if (!activityDestroyed && !isFinishing) onResult(ok, message)
            }
        }.start()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun showInputDialog(title: String, prompts: List<String>, onSubmit: (List<String>) -> Unit) {
        val fields = mutableListOf<EditText>()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }
        prompts.forEach { prompt ->
            val field = EditText(this).apply {
                hint = prompt.substringBefore(':')
                setSingleLine(true)
                inputType = if (prompt.contains("package", true) || prompt.contains("identitas", true)) {
                    InputType.TYPE_CLASS_TEXT
                } else {
                    InputType.TYPE_CLASS_NUMBER
                }
                setText(englishText(prompt.substringAfter(": ", "").takeIf { it.isNotBlank() }.orEmpty()))
            }
            fields.add(field)
            layout.addView(field)
        }
        AlertDialog.Builder(this).setTitle(englishText(title)).setView(layout)
            .setNegativeButton(en("Cancel", "Cancel"), null)
            .setPositiveButton(en("Apply", "Apply"), null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val values = fields.map { it.text.toString().trim() }
                        if (values.any { it.isBlank() }) {
                            toast(en("All fields are required", "All fields are required"))
                        } else {
                            dialog.dismiss()
                            onSubmit(values)
                        }
                    }
                }
                dialog.show()
                applyDialogTextTheme(dialog)
            }
    }

    private fun showAppProfiles() {
        Thread {
            val output = bridgeRead(listOf("rog_profile_list"))
            runOnUiThread {
                if (output.startsWith("Failed:")) {
                    showMessage(en("App Profile", "App Profile"), output)
                    return@runOnUiThread
                }
                val entries = output.lineSequence().filter { it.startsWith("app=") }
                    .map { it.removePrefix("app=").split("|") }
                    // packageName is the unique identity: one row per package, never duplicates.
                    .filter { it.size >= 2 }.distinctBy { it[0] }.toList()
                val body = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                }
                val profileSearch = EditText(this).apply {
                    hint = "Search installed apps or existing identities…"; setSingleLine(true); textSize = 12f
                    setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
                    setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(14)
                }
                body.addView(profileSearch, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(9) })
                val profileRows = mutableListOf<Pair<View, String>>()
                entries.forEach { item ->
                    val pkg = item[0]
                    val mode = item[1]
                    val label = appLabel(pkg)
                    val card = toolkitAppCard(pkg, label, "${en("Mode", "Mode")}: ${profileModeLabel(mode).uppercase(Locale.ROOT)}") {
                        showProfileActions(pkg, mode)
                    }
                    profileRows.add(card to "$label $pkg".lowercase(Locale.ROOT))
                    body.addView(card)
                }
                // Installed apps that match the query but have no profile yet; tapping one adds a profile for it.
                val profiledPackages = entries.map { it[0] }.toSet()
                val installedApps by lazy { launcherApps() }
                val installedMatches = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                body.addView(installedMatches)
                profileSearch.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        profileRows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }
                        installedMatches.removeAllViews()
                        if (q.length >= 2) {
                            installedApps.filter { (pkg, label) ->
                                pkg !in profiledPackages &&
                                    (label.lowercase(Locale.ROOT).contains(q) || pkg.lowercase(Locale.ROOT).contains(q))
                            }.take(12).forEach { (pkg, label) ->
                                installedMatches.addView(toolkitAppCard(pkg, label, en("No profile yet · tap to add", "No profile yet · tap to add")) {
                                    showModeChoice(en("Mode for $label", "Mode for $label")) { mode ->
                                        runBridge(listOf("rog_profile_set", pkg, mode), "App Profile") { showAppProfiles() }
                                    }
                                })
                            }
                        }
                    }
                })
                body.addView(secondaryButton(en("＋ Add application", "＋ Add application")) { addAppProfileFlow() })
                body.addView(secondaryButton(en("⚙ Profile settings", "⚙ Profile settings")) { showProfileConfig() })
                showToolkitSheet(en("App Profiles", "App Profiles"), body)
            }
        }.start()
    }

    private fun showProfileActions(pkg: String, currentMode: String) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        body.addView(text(pkg, 10f, 0xFFB8C9BD.toInt()))
        listOf("battery" to "BATTERY", "balance" to "BALANCE", "gaming" to "PERFORMANCE").forEach { (mode, label) ->
            body.addView(secondaryButton("${if (currentMode.equals(mode, true)) "✓  " else ""}$label") {
                runBridge(listOf("rog_profile_set", pkg, mode), "App Profile") { showAppProfiles() }
            })
        }
        body.addView(secondaryButton("Remove profile") {
            AlertDialog.Builder(this).setTitle("Remove profile?")
                .setMessage(pkg).setNegativeButton(en("Cancel", "Cancel"), null)
                .setPositiveButton("Remove") { _, _ -> runBridge(listOf("rog_profile_del", pkg), "App Profile") { showAppProfiles() } }.show().also { applyDialogTextTheme(it) }
        })
        showToolkitSheet(appLabel(pkg), body, onBack = { showAppProfiles() })
    }

    private fun toolkitAppCard(pkg: String, title: String, subtitle: String, installed: Boolean = true, action: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rogGlassBackground(20)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
            val icon = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                scaleType = ImageView.ScaleType.FIT_CENTER
                // Real app icon when the package is installed and visible; otherwise a neutral placeholder.
                // Never this app's own icon: that would show the wrong identity.
                val appIcon = if (installed) try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null } else null
                setImageDrawable(appIcon ?: getDrawable(android.R.drawable.sym_def_app_icon))
            }
            addView(icon)
            val labels = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(text(title, 13f, 0xFFF2F7FC.toInt(), true))
                addView(text(subtitle, 10f, 0xFFB8C9BD.toInt()))
                addView(text(pkg, 8f, 0xFF9CB7A3.toInt()))
            }
            addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("›", 24f, 0xFFA8F2C2.toInt(), true))
            isClickable = true
            setOnClickListener { action() }
        }

    private fun applyDialogTextTheme(dialog: Dialog) {
        dialog.window?.decorView?.post {
            dialog.window?.decorView?.let { RogTextTheme.apply(it, this) }
        }
    }

    private fun showToolkitSheet(title: String, body: View, onBack: (() -> Unit)? = null) {
        // Keep the current sheet alive while a replacement/parent is being prepared.
        // The new dialog is shown first; only then is the previous dialog dismissed.
        // This prevents a transient render of the dashboard/Home between child and parent.
        val previous = toolkitDialog
        val dialog = Dialog(this)
        toolkitDialog = dialog
        var backCallback: OnBackInvokedCallback? = null
        // CLOSE and system Back always close this sheet and never rebuild a parent.
        // Navigation to the parent list is an explicit, separate button (onBack != null).
        fun closeSheet() { try { dialog.dismiss() } catch (_: Exception) { } }
        dialog.setOnDismissListener {
            backCallback?.let { callback ->
                try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) } catch (_: Exception) { }
            }
            if (toolkitDialog === dialog) toolkitDialog = null
        }
        // Back is handled here rather than cancelling/dismissing the child first.
        // If the parent is loaded asynchronously, the child remains visible until its
        // replacement calls showToolkitSheet(), which then swaps the windows atomically.
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                closeSheet()
                true
            } else false
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF02B465A.toInt(), 0xF0182B3E.toInt())
            ).apply {
                setCornerRadii(floatArrayOf(dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), 0f, 0f, 0f, 0f))
                setStroke(dp(1), 0x558FA8FF.toInt())
            }
        }
        val handle = View(this).apply {
            background = rounded(0x77FFFFFF, 50)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(5)).apply { gravity = Gravity.CENTER; bottomMargin = dp(14) }
        }
        sheet.addView(handle)
        sheet.addView(text(englishText(title), 20f, 0xFFF5FFF6.toInt(), true).apply { setPadding(dp(2), 0, dp(2), dp(10)) })
        val maxScrollHeight = (resources.displayMetrics.heightPixels - dp(120)).coerceAtLeast(dp(320))
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHeight = View.MeasureSpec.makeMeasureSpec(maxScrollHeight, View.MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHeight)
            }
        }.apply { isFillViewport = true; clipToPadding = false; addView(body) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        if (onBack != null) {
            sheet.addView(secondaryButton("BACK TO LIST") { onBack.invoke() })
        }
        sheet.addView(secondaryButton("CLOSE") { closeSheet() })
        dialog.setContentView(sheet)
        // Disable the platform enter animation before show(); setting it afterwards can
        // miss the first frame and briefly expose the Activity underneath during swaps.
        dialog.window?.setWindowAnimations(0)
        dialog.show()
        sheet.alpha = 0f
        sheet.translationY = dp(18).toFloat()
        sheet.animate().alpha(1f).translationY(0f).setDuration(190L).start()
        applyDialogTextTheme(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
            val params = attributes
            params.gravity = Gravity.BOTTOM
            params.dimAmount = 0.82f
            attributes = params
            if (Build.VERSION.SDK_INT >= 33) {
                backCallback = OnBackInvokedCallback { closeSheet() }
                try { onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback!!) } catch (_: Exception) { }
            }
        }
        if (previous != null && previous !== dialog && previous.isShowing) {
            try { previous.dismiss() } catch (_: Exception) { }
        }
    }

    private fun showProfileConfig() {
        Thread {
            val output = bridgeRead(listOf("rog_profile_list"))
            runOnUiThread {
                if (output.startsWith("Failed:")) {
                    showMessage("App Profile Settings", output)
                    return@runOnUiThread
                }
                val kv = output.lineSequence().filter { it.contains("=") && !it.startsWith("app=") }
                    .associate { it.substringBefore("=") to it.substringAfter("=") }
                val on = kv["on"] == "1"
                val toastOn = kv["toast"] == "1"
                val defaultMode = kv["default"] ?: "off"
                val restoreMode = kv["restore"] ?: kv["sys"] ?: "balance"
                val body = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                class SettingRow(val card: View, val detail: TextView, val sw: Switch?)
                fun settingCard(title: String, detail: String, checked: Boolean? = null, onClick: ((SettingRow) -> Unit)? = null): SettingRow {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(14), dp(13), dp(14), dp(13))
                        background = rogGlassBackground(18)
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                    }
                    val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    labels.addView(text(title, 12f, 0xFFE9F8EC.toInt(), true))
                    val detailView = text(detail, 9f, 0xFFB8C9BD.toInt())
                    labels.addView(detailView)
                    card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                    var sw: Switch? = null
                    if (checked != null) {
                        sw = Switch(this).apply { isChecked = checked; isClickable = false }
                        card.addView(sw)
                    } else card.addView(text("›", 23f, 0xFFA8F2C2.toInt(), true))
                    val row = SettingRow(card, detailView, sw)
                    card.setOnClickListener { onClick?.invoke(row) }
                    return row
                }
                // Each change is applied in place: no result dialog, no second root read, and the
                // sheet is not rebuilt or switched back to the App Profiles list.
                fun saveSetting(row: SettingRow, key: String, value: String, apply: () -> Unit, revert: () -> Unit) {
                    row.card.isEnabled = false
                    row.card.alpha = 0.6f
                    apply()
                    runBridgeQuiet(listOf("rog_profile_cfg", key, value)) { ok, message ->
                        row.card.isEnabled = true
                        row.card.alpha = 1f
                        if (ok) toast("Saved") else { revert(); toast("Not saved: $message") }
                    }
                }
                var onState = on
                var toastState = toastOn
                var defaultState = defaultMode
                var restoreState = restoreMode
                body.addView(settingCard("Automatic profiles", "Apply profiles based on foreground app", onState) { row ->
                    val next = !onState
                    saveSetting(row, "ON", if (next) "1" else "0",
                        apply = { onState = next; row.sw?.isChecked = next },
                        revert = { onState = !next; row.sw?.isChecked = !next })
                }.card)
                body.addView(settingCard("Default app mode", profileModeLabel(defaultState).uppercase(Locale.ROOT)) { row ->
                    pickProfileMode("Default app mode", listOf("off", "battery", "balance", "gaming"), defaultState) { m ->
                        val before = defaultState
                        saveSetting(row, "DEFAULT", m,
                            apply = { defaultState = m; row.detail.text = profileModeLabel(m).uppercase(Locale.ROOT) },
                            revert = { defaultState = before; row.detail.text = profileModeLabel(before).uppercase(Locale.ROOT) })
                    }
                }.card)
                body.addView(settingCard("Mode change toast", "Show a toast when a profile changes", toastState) { row ->
                    val next = !toastState
                    saveSetting(row, "TOAST", if (next) "1" else "0",
                        apply = { toastState = next; row.sw?.isChecked = next },
                        revert = { toastState = !next; row.sw?.isChecked = !next })
                }.card)
                body.addView(settingCard("Restore mode", profileModeLabel(restoreState).uppercase(Locale.ROOT)) { row ->
                    pickProfileMode("Mode when app exits", listOf("battery", "balance", "gaming"), restoreState) { m ->
                        val before = restoreState
                        saveSetting(row, "RESTORE", m,
                            apply = { restoreState = m; row.detail.text = profileModeLabel(m).uppercase(Locale.ROOT) },
                            revert = { restoreState = before; row.detail.text = profileModeLabel(before).uppercase(Locale.ROOT) })
                    }
                }.card)
                showToolkitSheet("App Profile Settings", body, onBack = { showAppProfiles() })
            }
        }.start()
    }

    /** UI label for a stored profile mode. The persisted config value stays "gaming" (backward compatible); the UI says Performance. */
    private fun profileModeLabel(mode: String): String = when (mode.lowercase(Locale.ROOT)) {
        "gaming", "performance" -> "Performance"
        "battery" -> "Battery"
        "balance" -> "Balance"
        "off" -> "Off"
        else -> mode.replaceFirstChar { c -> c.uppercase() }
    }

    private fun pickProfileMode(title: String, modes: List<String>, current: String, onPick: (String) -> Unit) {
        val idx = modes.indexOf(current).coerceAtLeast(0)
        val names = modes.map { profileModeLabel(it) }.toTypedArray()
        AlertDialog.Builder(this).setTitle(englishText(title))
            .setSingleChoiceItems(names, idx) { d, which ->
                d.dismiss()
                onPick(modes[which])
            }
            .setNegativeButton(en("Cancel", "Cancel"), null).show().also { applyDialogTextTheme(it) }
    }

    private fun showModeChoice(title: String, onPick: (String) -> Unit) {
        showChoiceList(title, listOf(
            Pair("battery", en("Battery saver", "Battery saver")),
            Pair("balance", en("Balanced", "Balanced")),
            Pair("gaming", en("Performance", "Performance"))
        ), onPick)
    }

    private fun spoofProfiles(): List<Pair<String, String>> = spoofProfilesUnsorted().sortedWith(compareBy<Pair<String, String>, String>(naturalLabelComparator) { it.second })

    private val naturalLabelComparator = Comparator<String> { a, b ->
        // Case-insensitive, digit runs compared as numbers: "Find X7" < "Find X9", "S23" < "S25".
        val ra = Regex("(\\d+|\\D+)").findAll(a.lowercase(Locale.ROOT)).map { it.value }.toList()
        val rb = Regex("(\\d+|\\D+)").findAll(b.lowercase(Locale.ROOT)).map { it.value }.toList()
        var k = 0; var out = 0
        while (k < ra.size && k < rb.size && out == 0) {
            val x = ra[k]; val y = rb[k]
            out = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger().compareTo(y.toBigInteger())) else x.compareTo(y)
            k++
        }
        if (out != 0) out else ra.size - rb.size
    }

    private fun spoofProfilesUnsorted(): List<Pair<String, String>> = listOf(
        "rm11" to "RedMagic 11 Pro",
        "rm10" to "RedMagic 10 Pro",
        "rm9" to "RedMagic 9 Pro",
        "rog8" to "ROG Phone 8",
        "mi15u" to "Xiaomi 15 Ultra",
        "mi14u" to "Xiaomi 14 Ultra",
        "s26u" to "Samsung Galaxy S26 Ultra",
        "s25u" to "Samsung Galaxy S25 Ultra",
        "s24u" to "Samsung Galaxy S24 Ultra",
        "op15" to "OnePlus 15",
        "iq15" to "iQOO 15",
        "rog8p" to "ROG Phone 8 Pro",
        "rog9" to "ROG Phone 9",
        "rog9p" to "ROG Phone 9 Pro",
        "mi18pm" to "Xiaomi 18 Pro Max 5G",
        "pocoF9u" to "POCO F9 Ultra 5G",
        "pocoF8u" to "POCO F8 Ultra",
        "pocoF7u" to "POCO F7 Ultra",
        "pocoX8pm" to "POCO X8 Pro Max",
        "mi17u" to "Xiaomi 17 Ultra",
        "mi17pm" to "Xiaomi 17 Pro Max",
        "redmi80u" to "REDMI K80 Ultra",
        "redmi90" to "REDMI K90",
        "redmi90pm" to "REDMI K90 Pro Max",
        "s23u" to "Galaxy S23 Ultra",
        "op13" to "OnePlus 13",
        "op12" to "OnePlus 12",
        "oppox7u" to "OPPO Find X7 Ultra",
        "oppox8u" to "OPPO Find X8 Ultra",
        "oppox9p" to "OPPO Find X9 Pro",
        "oppox9u" to "OPPO Find X9 Ultra",
        "vivo200u" to "vivo X200 Ultra",
        "vivo300p" to "vivo X300 Pro",
        "vivo300u" to "vivo X300 Ultra",
        "iq15t" to "iQOO 15T",
        "iq15u" to "iQOO 15 Ultra",
        "honor8p" to "Honor Magic 8 Pro 5G",
        "honorPower" to "Honor Power",
        "honorWin" to "Honor Win",
        "huawei70p" to "HUAWEI Mate 70 Pro",
        "huawei70rs" to "HUAWEI Mate 70 RS Ultimate Design",
        "pura80u" to "HUAWEI Pura 80 Ultra",
        "iph18pm" to "iPhone 18 Pro Max",
        "iph17pm" to "iPhone 17 Pro Max",
        "iph16pm" to "iPhone 16 Pro Max"
    )

    private fun pickSpoofProfile(pkg: String) {
        showChoiceList(en("Choose device · ${appLabel(pkg)}", "Choose device · ${appLabel(pkg)}"), spoofProfiles()) { id ->
            runBridge(listOf("rog_spoof_add", pkg, id), "Device Faker") { showSpoofProfiles() }
        }
    }

    private fun addSpoofFlow() {
        showChoiceList(en("Choose an app for Device Faker", "Choose an app for Device Faker"), launcherApps()) { pkg -> pickSpoofProfile(pkg) }
    }

    private fun addAppProfileFlow() {
        showChoiceList(en("Choose an app for profile", "Choose an app for profile"), launcherApps()) { pkg ->
            showModeChoice(en("Mode for ${appLabel(pkg)}", "Mode for ${appLabel(pkg)}")) { mode ->
                runBridge(listOf("rog_profile_set", pkg, mode), "App Profile") {
                    showAppProfiles()
                }
            }
        }
    }

    /** Apps with a launcher icon, as (package, label). Needs the <queries> entry in the manifest. */
    private fun launcherApps(): List<Pair<String, String>> =
        launcherAppsCache ?: computeLauncherApps().also { launcherAppsCache = it }

    // Loading every launcher label is slow (hundreds of ms on a large app list). It is warmed on a worker thread at
    // startup and cached, so dialogs that need it no longer block the main thread (Choreographer "Skipped N frames").
    @Volatile private var launcherAppsCache: List<Pair<String, String>>? = null
    private fun warmLauncherApps() {
        Thread {
            try { if (launcherAppsCache == null) launcherAppsCache = computeLauncherApps() } catch (_: Exception) { }
        }.apply { name = "rog-launcher-apps"; isDaemon = true; start() }
    }
    private fun computeLauncherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, 0)
            .map { Pair(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase(Locale.ROOT) }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    /** ROG-style searchable app picker with an explicit Save action. */
    private fun showChoiceList(title: String, items: List<Pair<String, String>>, onSave: (String) -> Unit) {
        if (items.isEmpty()) {
            showMessage(title, "No selectable applications found")
            return
        }
        var selected = -1
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF02B465A.toInt(), 0xF0182B3E.toInt())
            ).apply {
                setCornerRadii(floatArrayOf(dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), dp(30).toFloat(), 0f, 0f, 0f, 0f))
                setStroke(dp(1), 0x558FA8FF.toInt())
            }
        }
        sheet.addView(View(this).apply {
            background = rounded(0x77FFFFFF, 50)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(5)).apply { gravity = Gravity.CENTER; bottomMargin = dp(14) }
        })
        sheet.addView(text(englishText(title), 20f, 0xFFF5FFF6.toInt(), true).apply { setPadding(dp(2), 0, dp(2), dp(10)) })
        val search = EditText(this).apply {
            hint = en("Search apps or package name…", "Search apps or package name…")
            setSingleLine(true)
            textSize = 13f
            setTextColor(0xFFF5FFF6.toInt())
            setHintTextColor(0xFF9CB7A3.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rogGlassBackground(16)
        }
        sheet.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(8))
        }
        val cards = mutableListOf<LinearLayout>()
        items.forEachIndexed { index, item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(12), dp(13), dp(12))
                background = rogGlassBackground(18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
                tag = (item.second + " " + item.first).lowercase(Locale.ROOT)
                // Net Switcher rows use a composite UID|package key. Resolve the real
                // installed package from that key so the picker shows the app icon just
                // like the + Add App Profile picker (which uses package-only keys).
                val iconPackage = item.first.substringAfter('|', item.first)
                val appIcon = try { packageManager.getApplicationIcon(iconPackage) } catch (_: Exception) { null }
                if (appIcon != null) addView(ImageView(this@MainActivity).apply {
                    setImageDrawable(appIcon); scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                })
                val labels = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(if (appIcon != null) dp(11) else 0, 0, dp(8), 0)
                    addView(text(item.second, 12f, 0xFFE9F8EC.toInt(), true))
                    addView(text(item.first, 9f, 0xFFB8C9BD.toInt()))
                }
                addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text("✓", 17f, 0xFFA8F2C2.toInt(), true).apply { visibility = View.GONE; tag = "selected" })
                setOnClickListener {
                    selected = index
                    cards.forEachIndexed { i, row ->
                        row.background = if (i == selected) glassSelectedBackground(18) else rogGlassBackground(18)
                        row.getChildAt(row.childCount - 1).visibility = if (i == selected) View.VISIBLE else View.GONE
                    }
                }
            }
            cards.add(card)
            body.addView(card)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val query = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                cards.forEach { row -> row.visibility = if ((row.tag as? String).orEmpty().contains(query)) View.VISIBLE else View.GONE }
            }
        })
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(body) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        val cancel = secondaryButton(en("Cancel", "Cancel")) { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) }
        }
        val save = primaryButton("Save") {
            if (selected !in items.indices) {
                toast(en("Select an item first", "Select an item first"))
            } else {
                val value = items[selected].first
                dialog.dismiss()
                onSave(value)
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) } }
        footer.addView(cancel)
        footer.addView(save)
        sheet.addView(footer)
        dialog.setContentView(sheet)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        applyDialogTextTheme(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, (this@MainActivity.resources.displayMetrics.heightPixels * 0.88f).toInt())
            val params = attributes
            params.gravity = Gravity.BOTTOM
            params.dimAmount = 0.82f
            attributes = params
        }
    }

    private data class SpoofRow(val pkg: String, val model: String, val status: String, val installed: Boolean)

    /**
     * Parses rog_spoof_list output. The package name is the identity: a package that appears more than
     * once collapses to its first row, so one registration can never show up twice.
     */
    private fun parseSpoofRows(output: String): List<SpoofRow> {
        val seen = HashSet<String>()
        val rows = ArrayList<SpoofRow>()
        output.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith("appcustom=") -> {
                    val p = line.removePrefix("appcustom=").split("|")
                    val pkg = p.getOrElse(0) { "" }
                    if (pkg.isBlank() || !seen.add(pkg)) return@forEach
                    val model = listOf(p.getOrElse(1) { "" }, p.getOrElse(3) { "" }).filter { it.isNotBlank() }.joinToString(" ")
                    val installed = p.getOrElse(6) { "1" } == "1"
                    rows.add(SpoofRow(pkg, model, en("CUSTOM IDENTITY", "CUSTOM IDENTITY"), installed))
                }
                line.startsWith("appprofile=") -> {
                    // pkg|id|manufacturer|model|marketname|config_active|installed|profile_ok
                    val p = line.removePrefix("appprofile=").split("|")
                    val pkg = p.getOrElse(0) { "" }
                    val profileId = p.getOrElse(1) { "" }
                    if (pkg.isBlank() || !seen.add(pkg)) return@forEach
                    val installed = p.getOrElse(6) { "1" } == "1"
                    val profileOk = p.getOrElse(7) { "1" } == "1"
                    val active = p.getOrElse(5) { "0" } == "1"
                    val model = p.getOrElse(4) { "" }.ifBlank { spoofProfiles().firstOrNull { it.first == profileId }?.second ?: profileId }
                    val status = when {
                        !installed -> en("NOT INSTALLED", "NOT INSTALLED")
                        !profileOk -> en("UNKNOWN PROFILE", "UNKNOWN PROFILE")
                        active -> en("IDENTITY ACTIVE", "IDENTITY ACTIVE")
                        else -> en("NOT ACTIVE", "NOT ACTIVE")
                    }
                    rows.add(SpoofRow(pkg, model, status, installed))
                }
            }
        }
        return rows
    }

    private fun showSpoofProfiles() {
        Thread {
            val output = bridgeRead(listOf("rog_spoof_list"))
            runOnUiThread {
                if (output.startsWith("Failed:")) {
                    showMessage("Device Faker", output)
                    return@runOnUiThread
                }
                val rows = parseSpoofRows(output)
                val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
                body.addView(secondaryButton(en("⟳  Refresh list", "⟳  Refresh list")) { showSpoofProfiles() })
                val fakerSearch = EditText(this).apply {
                    hint = "Search installed apps or package name…"; setSingleLine(true); textSize = 12f
                    setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
                    setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(14)
                }
                body.addView(fakerSearch, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8); bottomMargin = dp(9) })
                val emptyRegisteredNotice = text("No identities registered yet. Search installed apps below to add one.", 11f, 0xFFB8C9BD.toInt()).apply {
                    visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
                }
                body.addView(emptyRegisteredNotice)
                val fakerRows = mutableListOf<Pair<View, String>>()
                val registeredPackages = rows.map { it.pkg }.toSet()
                val installedCatalog = launcherApps().filter { it.first !in registeredPackages }
                val searchResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val noMatches = text("No matching installed apps or Device Faker identities.", 11f, 0xFFB8C9BD.toInt()).apply { visibility = View.GONE }
                rows.forEach { row ->
                    val label = appLabel(row.pkg)
                    val card = toolkitAppCard(row.pkg, label, "${row.model}  ·  ${row.status}", row.installed) {
                        showSpoofRowActions(row)
                    }
                    val searchKey = "$label ${row.pkg} ${row.model} ${row.status}".lowercase(Locale.ROOT)
                    fakerRows.add(card to searchKey)
                    body.addView(card)
                }
                body.addView(searchResults)
                body.addView(noMatches)
                fakerSearch.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        emptyRegisteredNotice.visibility = if (q.isEmpty() && rows.isEmpty()) View.VISIBLE else View.GONE
                        var visible = 0
                        fakerRows.forEach { (row, key) ->
                            val match = q.isEmpty() || key.contains(q)
                            row.visibility = if (match) View.VISIBLE else View.GONE
                            if (match) visible++
                        }
                        searchResults.removeAllViews()
                        val matches = if (q.isEmpty()) emptyList() else installedCatalog.filter { (pkg, label) ->
                            label.lowercase(Locale.ROOT).contains(q) || pkg.lowercase(Locale.ROOT).contains(q)
                        }.take(30)
                        matches.forEach { (pkg, label) ->
                            searchResults.addView(toolkitAppCard(pkg, label, "NOT CONFIGURED · Tap to add identity", true) {
                                pickSpoofProfile(pkg)
                            })
                        }
                        visible += matches.size
                        noMatches.visibility = if (q.isNotEmpty() && visible == 0) View.VISIBLE else View.GONE
                    }
                })
                body.addView(secondaryButton(en("＋ Add app identity", "＋ Add app identity")) { addSpoofFlow() })
                showToolkitSheet("Device Faker", body)
            }
        }.start()
    }

    private fun showSpoofRowActions(row: SpoofRow) {
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        actions.addView(secondaryButton(en("Change device model", "Change device model")) { pickSpoofProfile(row.pkg) })
        if (row.installed) {
            actions.addView(secondaryButton(en("⏹ Force Stop app", "⏹ Force Stop app")) { confirmSpoofForceStop(row.pkg) })
        } else {
            actions.addView(text(en("The app is not installed, so Force Stop is unavailable. The Device Faker registration is kept.", "The app is not installed, so Force Stop is unavailable. The Device Faker registration is kept."), 11f, 0xFFB8C9BD.toInt()))
        }
        actions.addView(secondaryButton("Remove identity") {
            AlertDialog.Builder(this).setTitle("Remove identity?")
                .setMessage(row.pkg).setNegativeButton(en("Cancel", "Cancel"), null)
                .setPositiveButton("Remove") { _, _ -> runBridge(listOf("rog_spoof_del", row.pkg), "Device Faker") { showSpoofProfiles() } }.show().also { applyDialogTextTheme(it) }
        })
        showToolkitSheet(appLabel(row.pkg), actions, onBack = { showSpoofProfiles() })
    }

    private fun confirmSpoofForceStop(pkg: String) {
        val name = appLabel(pkg)
        AlertDialog.Builder(this)
            .setTitle(en("Force Stop $name?", "Force Stop $name?"))
            .setMessage("$name\n$pkg\n\n" + en("Only this app will be stopped. The registration, spoofing config and app data are not removed.", "Only this app will be stopped. The registration, spoofing config and app data are not removed."))
            .setNegativeButton(en("Cancel", "Cancel"), null)
            .setPositiveButton(en("Force Stop", "Force Stop")) { _, _ ->
                runBridge(listOf("rog_spoof_restart", pkg), "Force Stop · $name") { showSpoofProfiles() }
            }.show().also { applyDialogTextTheme(it) }
    }

    private fun bridgeRead(args: List<String>): String {
        return try {
            val outputFile = File.createTempFile("rb-read-", ".txt", cacheDir)
            val process = ProcessBuilder("su", "-c", backendCommand(args))
                .redirectErrorStream(true).redirectOutput(outputFile).start()
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                "Failed: timeout"
            } else {
                val output = outputFile.takeIf { it.isFile }?.readText().orEmpty().also { outputFile.delete() }
                if (process.exitValue() != 0 || output.contains("ERR|")) {
                    "Failed: ${output.trim()}"
                } else output
            }
        } catch (e: Exception) {
            "Failed: ${e.message}"
        }
    }

    private fun showMessage(title: String, message: String) {
        val dialog = AlertDialog.Builder(this).setTitle(englishText(title)).setMessage(englishText(message))
            .setPositiveButton(en("OK", "OK"), null).create()
        dialog.show()
        applyDialogTextTheme(dialog)
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = englishText(label)
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, englishText(message), android.widget.Toast.LENGTH_SHORT).show()
    }

    private val ROOT_SNAPSHOT_SCRIPT = """
        echo "uid=${'$'}(id -u)"
        echo "context=${'$'}(id -Z 2>/dev/null | head -n 1)"

        read_first() {
            for f in "${'$'}@"; do
                if [ -r "${'$'}f" ]; then
                    v=${'$'}(cat "${'$'}f" 2>/dev/null)
                    case "${'$'}v" in
                        ''|*[!0-9]*) ;;
                        *)
                            if [ "${'$'}v" -gt 0 ] 2>/dev/null; then
                                echo "${'$'}v"
                                return
                            fi
                            ;;
                    esac
                fi
            done
            echo 0
        }

        echo "design_uah=${'$'}(read_first /sys/class/power_supply/battery/charge_full_design /sys/class/power_supply/bms/charge_full_design)"
        echo "full_uah=${'$'}(read_first /sys/class/power_supply/battery/charge_full /sys/class/power_supply/bms/charge_full)"
        echo "cycle_count=${'$'}(read_first /sys/class/power_supply/battery/cycle_count /sys/class/power_supply/bms/cycle_count)"

        ROG=/data/adb/rog_manager/rog/backend.sh
        ROG_DIR=/data/adb/rog_manager/rog
        ROG_DATA=/data/adb/rog_manager/rog/config
        FC=/data/adb/rog_manager/fc/backend.sh
        ROG_OK=0
        FC_OK=0

        # The ROG backend is NOT invoked here. Every backend call runs game_ensure_data at top level,
        # which can write current_mode back to balance. Readiness is therefore a static, read-only check:
        # the files exist and parse with sh -n (parsing does not execute them).
        if [ -f "${'$'}ROG" ] && [ -f "${'$'}ROG_DIR/mode.sh" ] && sh -n "${'$'}ROG" 2>/dev/null && sh -n "${'$'}ROG_DIR/mode.sh" 2>/dev/null; then
            ROG_OK=1
            echo "rog_backend=ready"
        elif [ -f "${'$'}ROG" ]; then
            echo "rog_backend=failed"
        else
            echo "rog_backend=missing"
        fi

        # Committed target mode, read raw. No default is substituted: missing or invalid is reported as invalid.
        TARGET_RAW=${'$'}(tr -d '\r\n ' < "${'$'}ROG_DATA/current_mode" 2>/dev/null)
        case "${'$'}TARGET_RAW" in
            gaming|balance|battery) echo "rog_mode=${'$'}TARGET_RAW" ;;
            *) echo "rog_mode=invalid" ;;
        esac

        # Result of the last mode apply (written by mode.sh). Shown separately from the target mode.
        if [ -r "${'$'}ROG_DATA/tuning/last_apply.log" ]; then
            echo "apply_last=${'$'}(tr '\n' ' ' < "${'$'}ROG_DATA/tuning/last_apply.log" 2>/dev/null | cut -c1-400)"
        fi
        if [ -r "${'$'}ROG_DATA/tuning/last_apply_detail.log" ]; then
            echo "apply_detail=${'$'}(tail -c 900 "${'$'}ROG_DATA/tuning/last_apply_detail.log" 2>/dev/null | tr '\n' ' ')"
        fi
        if [ -r "${'$'}ROG_DATA/manual/last_apply_mode.log" ]; then
            echo "apply_manual=${'$'}(tr '\n' ' ' < "${'$'}ROG_DATA/manual/last_apply_mode.log" 2>/dev/null | cut -c1-400)"
        fi

        if [ -f "${'$'}FC" ]; then
            FC_LINE=${'$'}(sh "${'$'}FC" status 2>/dev/null); FC_RC=${'$'}?
            if [ "${'$'}FC_RC" = 0 ] && [ -n "${'$'}FC_LINE" ]; then
                FC_OK=1
                echo "fc_backend=ready"
            else
                echo "fc_backend=failed"
            fi
            printf '%s\n' "${'$'}FC_LINE" | while IFS='|' read -r cap st cur volt temp typ x7 x8 daemon root full active t0 l0 t1 l1 avg mx now x20 x21 x22 x23 x24 x25 x26 x27 cycles rest; do
                echo "fc_percent=${'$'}{cap:-0}"
                echo "fc_status=${'$'}{st:-Unknown}"
                echo "fc_current_ma=${'$'}{cur:-0}"
                echo "fc_voltage_mv=${'$'}{volt:-0}"
                echo "fc_temp_c=${'$'}{temp:-N/A}"
                echo "fc_type=${'$'}{typ:--}"
                echo "fc_full_capacity=${'$'}{full:-0}"
                echo "fc_session_active=${'$'}{active:-0}"
                echo "fc_avg_ma=${'$'}{avg:-0}"
                echo "fc_max_ma=${'$'}{mx:-0}"
                echo "fc_cycles=${'$'}{cycles:-0}"
                echo "fc_daemon=${'$'}{daemon:-0}"
            done

            fc_cfg() {
                v=${'$'}(sed -n "s/^${'$'}1=//p" /data/adb/rog_manager/fc/config 2>/dev/null | tail -n 1)
                [ -n "${'$'}v" ] && printf '%s' "${'$'}v" || printf '%s' "${'$'}2"
            }

            echo "bridge_fc_capacity=${'$'}(fc_cfg capacity 6000)"
            echo "bridge_fc_limit=${'$'}(fc_cfg limit 4500)"
            echo "bridge_fc_cur_on=${'$'}(fc_cfg cur_on 0)"
            echo "bridge_fc_applied=${'$'}(sh "${'$'}FC" applied 2>/dev/null)"
            echo "bridge_fc_limit_on=${'$'}(fc_cfg limit_on 0)"
            echo "bridge_fc_limit_stop=${'$'}(fc_cfg limit_stop 80)"
            echo "bridge_fc_limit_resume=${'$'}(fc_cfg limit_resume 70)"
            echo "bridge_fc_thermal_on=${'$'}(fc_cfg thermal_on 0)"
            echo "bridge_fc_thermal_max=${'$'}(fc_cfg thermal_max 40)"
            echo "bridge_fc_thermal_ma=${'$'}(fc_cfg thermal_ma 2000)"
            echo "bridge_fc_smart_on=${'$'}(fc_cfg smart_on 0)"
        else
            echo "fc_backend=missing"
        fi

        if [ "${'$'}ROG_OK" = 1 ] && [ "${'$'}FC_OK" = 1 ]; then
            echo "engine=ready"
        else
            echo "engine=partial"
        fi
    """.trimIndent()

    private fun metricTile(label: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = rogGlassBackground(13)
        addView(text(label.uppercase(Locale.US), 8f, 0xFF8193A6.toInt(), true))
        addView(text(value, 14f, 0xFFE9F8EC.toInt(), true).apply { setPadding(0, dp(5), 0, 0) })
    }

    private fun section(label: String) = text(label, 11f, 0xFFA8F2C2.toInt(), true).apply {
        setPadding(0, dp(18), 0, dp(8))
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = englishText(value)
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun spacer(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        /** Welcome slide index kept across Activity recreation (rotation); reset when the welcome is dismissed. */
        private var welcomeSlideMemory = 0
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val permission = android.Manifest.permission.POST_NOTIFICATIONS

            if (checkSelfPermission(permission) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(permission), 7001)
                return
            }
        }

        // Android 8–12 atau izin Android 13+ sudah diberikan.
        startBatteryMonitorService()
    }
}
