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
import android.view.ViewGroup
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
        name = "default wp",
        base = intArrayOf(0x2E061C0E, 0x220E331A, 0x2E144724),
        glowA = 0x22C55E,
        glowB = 0x84CC16,
        card = intArrayOf(0x28FFFFFF, 0x1E22C55E, 0x2615803D),
        cardStroke = 0x59BBF7D0,
        selected = intArrayOf(0xCC16A34A.toInt(), 0xCC65A30D.toInt()),
        selectedStroke = 0xAADCFCE7.toInt(),
        wallpaperResId = R.drawable.wp_3,
    ),
    GlassPalette(
        name = "wp 1",
        base = intArrayOf(0x2E1F1606, 0x222B1E08, 0x2E140E04),
        glowA = 0xF59E0B,
        glowB = 0xFB923C,
        card = intArrayOf(0x28FFFFFF, 0x1EF59E0B, 0x26181208),
        cardStroke = 0x59FDE68A,
        selected = intArrayOf(0xCCD97706.toInt(), 0xCCEA580C.toInt()),
        selectedStroke = 0xAAFEF3C7.toInt(),
        wallpaperResId = R.drawable.wp_1,
    ),
    GlassPalette(
        name = "wp 2",
        base = intArrayOf(0x2E0A1936, 0x221A1B4B, 0x2E072540),
        glowA = 0x38BDF8,
        glowB = 0xF59E0B,
        card = intArrayOf(0x28FFFFFF, 0x1E38BDF8, 0x260F172A),
        cardStroke = 0x59BAE6FD,
        selected = intArrayOf(0xCC0284C7.toInt(), 0xCC2563EB.toInt()),
        selectedStroke = 0xAAE0F2FE.toInt(),
        wallpaperResId = R.drawable.wp_2,
    ),
    GlassPalette(
        name = "wp 3",
        base = intArrayOf(0x2E1A0808, 0x22260A0A, 0x2E120606),
        glowA = 0xEF4444,
        glowB = 0xF97316,
        card = intArrayOf(0x28FFFFFF, 0x1EEF4444, 0x26140A0A),
        cardStroke = 0x59FCA5A5,
        selected = intArrayOf(0xCCDC2626.toInt(), 0xCCB91C1C.toInt()),
        selectedStroke = 0xAAFECACA.toInt(),
        wallpaperResId = R.drawable.wp_default,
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
    private var rootRefreshSpinner: LiquidGlassLoadingView? = null
    private var netRefreshSpinner: LiquidGlassLoadingView? = null
    private val netRefreshBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var rogThermalSwitchRef: LiquidGlassToggle? = null
    private var rogThermalStatusRef: TextView? = null
    private val thermalPollBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lastThermalPoll = 0L
    @Volatile private var lastThermalRaw = ""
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
    private var lastFcTileState: String? = null
    private var pendingRestoredPage = 0
    private var toolkitDialog: Dialog? = null
    private var welcomeDialog: Dialog? = null
    // Kernel Settings (read-only) inside the Dashboard tab.
    private val kernelWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val kernelBusy = AtomicBoolean(false)
    private var kernelLastRefresh = 0L
    @Volatile private var kernelSnapshot: List<KernelSettingsSection> = emptyList()
    private var homeScrollView: ScrollView? = null
    private var homeHeaderCard: View? = null
    private var homeOverviewScrollY = 0
    private var dashboardMode = 0 // 0 = overview, 1 = Kernel Settings
    private lateinit var dashboardOverview: LinearLayout
    private lateinit var dashboardHomeHeading: View
    private lateinit var kernelDetail: LinearLayout
    private var kernelSectionBodies: List<LinearLayout> = emptyList()
    private val kernelSectionSignatures = mutableMapOf<Int, String>()
    private val netIconWorker = java.util.concurrent.Executors.newFixedThreadPool(2) { r -> Thread(r, "rog-net-icon").apply { isDaemon = true } }
    private var onBackPressedFromDashboard: (() -> Boolean)? = null
    private var permissionGate: PermissionGate? = null
    private var platformBackCallback: OnBackInvokedCallback? = null

    private fun refreshThermalSnapshotAsync() {
        if (activityDestroyed || isFinishing || !thermalBusy.compareAndSet(false, true)) return
        try {
            thermalWorker.execute {
                val snapshot = try { ThermalDisplaySnapshotStore.read(this@MainActivity) } catch (_: Exception) { null }
                latestThermals = snapshot?.thermal ?: ThermalSnapshot()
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
    private fun saveDashboardCache(d: DeviceDashboardSnapshot) {
        val prefs = getSharedPreferences("rog_dashboard_cache", Context.MODE_PRIVATE).edit()
        d.gpuMhz?.takeIf { it > 0 }?.let { prefs.putInt("gpu_mhz", it) }
        d.gpuMinMhz?.takeIf { it > 0 }?.let { prefs.putInt("gpu_min_mhz", it) }
        d.gpuMaxMhz?.takeIf { it > 0 }?.let { prefs.putInt("gpu_max_mhz", it) }
        if (d.gpuGovernor.isNotBlank() && d.gpuGovernor != "—") prefs.putString("gpu_gov", d.gpuGovernor)
        d.gpuModel?.takeIf { it.isNotBlank() }?.let { prefs.putString("gpu_model", it) }
        d.ramUsedMb?.takeIf { it >= 0L }?.let { prefs.putLong("ram_used_mb", it) }
        d.ramTotalMb?.takeIf { it > 0L }?.let { prefs.putLong("ram_total_mb", it) }
        d.zramUsedMb?.takeIf { it >= 0L }?.let { prefs.putLong("zram_used_mb", it) }
        d.zramTotalMb?.takeIf { it > 0L }?.let { prefs.putLong("zram_total_mb", it) }
        d.loadAverage?.takeIf { it.isNotBlank() }?.let {
            lastSystemLoadAvg = it
            prefs.putString("sys_load_avg", it)
        }
        d.entropy?.takeIf { it.isNotBlank() }?.let {
            lastSystemEntropy = it
            prefs.putString("sys_entropy", it)
        }
        d.wireguardVersion?.takeIf { it.isNotBlank() }?.let {
            lastSystemWireguard = it
            prefs.putString("sys_wireguard", it)
        }
        d.kernelVersion?.takeIf { it.isNotBlank() }?.let {
            lastSystemKernel = it
            prefs.putString("sys_kernel_ver", it)
        }
        if (d.cpuCores.isNotEmpty()) {
            val encoded = d.cpuCores.joinToString(";") { c ->
                "${c.index},${c.mhz ?: -1},${c.minMhz ?: -1},${c.maxMhz ?: -1},${c.online ?: true},${c.loadPercent ?: -1},${c.governor},${c.cluster}"
            }
            prefs.putString("cpu_cores", encoded)
        }
        prefs.apply()
    }

    private fun loadDashboardCache(): DeviceDashboardSnapshot? {
        val prefs = getSharedPreferences("rog_dashboard_cache", Context.MODE_PRIVATE)
        val gpuMhz = prefs.getInt("gpu_mhz", 0).takeIf { it > 0 }
        val gpuMin = prefs.getInt("gpu_min_mhz", 0).takeIf { it > 0 }
        val gpuMax = prefs.getInt("gpu_max_mhz", 0).takeIf { it > 0 }
        val gpuGov = prefs.getString("gpu_gov", null) ?: "—"
        val gpuModel = prefs.getString("gpu_model", null)
        val ramUsed = prefs.getLong("ram_used_mb", -1L).takeIf { it >= 0L }
        val ramTotal = prefs.getLong("ram_total_mb", -1L).takeIf { it > 0L }
        val zramUsed = prefs.getLong("zram_used_mb", -1L).takeIf { it >= 0L }
        val zramTotal = prefs.getLong("zram_total_mb", -1L).takeIf { it > 0L }
        val sysLoadAvg = prefs.getString("sys_load_avg", null)?.takeIf { it.isNotBlank() }
        val sysEntropy = prefs.getString("sys_entropy", null)?.takeIf { it.isNotBlank() }
        val sysWireguard = prefs.getString("sys_wireguard", null)?.takeIf { it.isNotBlank() }
        val sysKernel = prefs.getString("sys_kernel_ver", null)?.takeIf { it.isNotBlank() }
        if (sysLoadAvg != null) lastSystemLoadAvg = sysLoadAvg
        if (sysEntropy != null) lastSystemEntropy = sysEntropy
        if (sysWireguard != null) lastSystemWireguard = sysWireguard
        if (sysKernel != null) lastSystemKernel = sysKernel
        val coresRaw = prefs.getString("cpu_cores", null).orEmpty()
        val cores = if (coresRaw.isNotBlank()) coresRaw.split(";").mapNotNull { row ->
            val p = row.split(",")
            if (p.size < 7) return@mapNotNull null
            DashboardCpuCore(
                index = p[0].toIntOrNull() ?: return@mapNotNull null,
                cluster = p.getOrNull(7) ?: "LITTLE",
                mhz = p[1].toIntOrNull()?.takeIf { it > 0 },
                loadPercent = p[5].toIntOrNull()?.takeIf { it >= 0 },
                governor = p[6],
                minMhz = p[2].toIntOrNull()?.takeIf { it > 0 },
                maxMhz = p[3].toIntOrNull()?.takeIf { it > 0 },
                online = p[4].toBooleanStrictOrNull() ?: true
            )
        } else emptyList()
        if (gpuMhz == null && gpuMin == null && gpuMax == null && ramTotal == null && cores.isEmpty()) return null
        return DeviceDashboardSnapshot(
            gpuMhz = gpuMhz, gpuMinMhz = gpuMin, gpuMaxMhz = gpuMax,
            gpuGovernor = gpuGov, gpuModel = gpuModel, cpuCores = cores,
            ramUsedMb = ramUsed, ramTotalMb = ramTotal,
            zramUsedMb = zramUsed, zramTotalMb = zramTotal,
            loadAverage = sysLoadAvg, entropy = sysEntropy,
            wireguardVersion = sysWireguard, kernelVersion = sysKernel
        )
    }

    private fun restoreCarriedTelemetry() {
        val carried = if (System.currentTimeMillis() - TelemetryCarryOver.at <= 30_000L) {
            TelemetryCarryOver.thermals?.let { latestThermals = it }
            TelemetryCarryOver.sensors?.let { latestSensors = it }
            TelemetryCarryOver.dashboard?.also { dashboardSnapshot = it }
            TelemetryCarryOver.at = 0L
            TelemetryCarryOver.dashboard != null
        } else false
        if (!carried) {
            loadDashboardCache()?.let { dashboardSnapshot = it }
        }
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
                try { block() } catch (e: Exception) { android.util.Log.w("RogManager", "refresh step failed: $name", e) }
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
        val tgUrl = "https://t.me/+5ApEqK8FfKtjOGY9"
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(tgUrl)))
        } catch (_: Exception) {}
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
            android.util.Log.w("RogManager", "Welcome banner resource missing; continuing startup")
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
                background = LiquidGlassUi.pillButtonBackground(dp(16).toFloat(), dp(1), isPositive = true)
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
            android.util.Log.e("RogManager", "Unable to show welcome slideshow", e)
            finishOnce()
        }
    }

    private fun buildUi() {
        val muted = 0xFFB8C9BD.toInt()
        val accent = LiquidGlassUi.activeAccentColor
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = glassAppBackground()
        }

        // HOME banner: full-bleed image with all controls layered directly over it.
        val versionTextView = TextView(this).apply {
            text = installedApkVersion()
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
        val bannerOuterRadius = glassCornerRadiusDp.coerceIn(12, 40)
        val bannerInnerRadius = (bannerOuterRadius - 4).coerceAtLeast(8)
        val singleHeaderCard = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(132)).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rogGlassBackground(bannerOuterRadius)
            elevation = dp((glassShadowDp + 3).coerceAtMost(20)).toFloat()
            clipToOutline = true
        }
        val bannerInnerFrame = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF0A121E.toInt())
                cornerRadius = dp(bannerInnerRadius).toFloat()
            }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, dp(bannerInnerRadius).toFloat())
                }
            }
            clipToOutline = true
        }
        if (bannerResId != 0) {
            bannerInnerFrame.addView(android.widget.ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageResource(bannerResId)
                contentDescription = "ROG MANAGER banner"
            })
        }
        // Bottom-to-top dark gradient keeps the two bottom overlays readable.
        bannerInnerFrame.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xCC050A12.toInt(), 0x66050A12, 0x00050A12)
            )
            isClickable = false
        }, FrameLayout.LayoutParams(-1, -1))

        // Theme and Telegram shortcuts are placed in Settings, not on the Home banner.
        bannerInnerFrame.addView(versionTextView, FrameLayout.LayoutParams(-1, dp(54), Gravity.BOTTOM or Gravity.START))
        singleHeaderCard.addView(bannerInnerFrame, FrameLayout.LayoutParams(-1, -1))
        homeHeaderCard = singleHeaderCard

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
            ScrollView(this).apply { isVerticalScrollBarEnabled = false;
                isFillViewport = true
                clipToPadding = false
                addView(page)
                setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(page) }
                visibility = View.GONE
            }
        }
        val homeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            addView(singleHeaderCard, LinearLayout.LayoutParams(-1, dp(132)).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
                topMargin = dp(4)
            })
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
        val navSpecs = listOf(
            R.drawable.ic_nav_home to "HOME",
            R.drawable.ic_nav_charger to "CHARGER",
            R.drawable.ic_nav_rog to "R.O.G",
            R.drawable.ic_nav_fps to "FPS",
            R.drawable.ic_nav_settings to "SETTINGS"
        )
        val navPageIndexes = intArrayOf(0, 1, 2, 3, 4)
        val navItems = mutableListOf<Triple<LinearLayout, ImageView, TextView>>()
        fun navPillBackground(selected: Boolean): android.graphics.drawable.Drawable {
            if (!selected) return ColorDrawable(Color.TRANSPARENT)
            val fill = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x36FFFFFF, 0x1EFFFFFF)
            ).apply { cornerRadius = dp(26).toFloat() }
            val rim = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), 0x42FFFFFF)
            }
            return android.graphics.drawable.LayerDrawable(arrayOf(fill, rim))
        }
        fun applyNavState(entry: Triple<LinearLayout, ImageView, TextView>, iconRes: Int, selected: Boolean, animate: Boolean) {
            val (box, icon, labelView) = entry
            val update = {
                val fg = if (selected) Color.WHITE else scaledAlpha(muted, 72)
                labelView.setTextColor(fg)
                labelView.setTypeface(null, android.graphics.Typeface.BOLD)
                if (iconRes == R.drawable.ic_nav_rog) {
                    icon.clearColorFilter()
                    icon.alpha = if (selected) 1f else 0.72f
                } else {
                    icon.setColorFilter(fg, android.graphics.PorterDuff.Mode.SRC_IN)
                    icon.alpha = if (selected) 1f else 0.85f
                }
                box.background = navPillBackground(selected)
            }
            if (animate) {
                box.animate().cancel()
                box.animate().alpha(0.82f).setDuration(75L).withEndAction {
                    update()
                    box.animate().alpha(1f).setDuration(75L).start()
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
            navItems.forEachIndexed { i, entry -> applyNavState(entry, navSpecs[i].first, navPageIndexes[i] == index, true) }
        }
        navSpecs.forEachIndexed { index, (iconRes, label) ->
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val size = dp(if (iconRes == R.drawable.ic_nav_rog) 24 else 21)
                layoutParams = LinearLayout.LayoutParams(size, size).apply { bottomMargin = dp(2) }
            }
            val labelView = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 9.5f
                isSingleLine = true
                letterSpacing = 0.03f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(6), dp(2), dp(6))
                setOnClickListener { selectPage(navPageIndexes[index]) }
                addView(icon)
                addView(labelView, LinearLayout.LayoutParams(-1, -2))
            }
            val entry = Triple(box, icon, labelView)
            applyNavState(entry, iconRes, index == 0, false)
            navItems.add(entry)
            nav.addView(box, LinearLayout.LayoutParams(0, dp(58), 1f))
        }
        val restoredPage = pendingRestoredPage.coerceIn(0, navPageIndexes.lastIndex)
        pendingRestoredPage = 0
        if (restoredPage != 0) {
            selectedMainPage = restoredPage
            homeContainer.visibility = View.GONE
            scrolls.forEachIndexed { i, view ->
                if (i > 0) view.visibility = if (i == restoredPage) View.VISIBLE else View.GONE
            }
            navItems.forEachIndexed { i, entry -> applyNavState(entry, navSpecs[i].first, navPageIndexes[i] == restoredPage, false) }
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

        // HOME + DASHBOARD MERGED: ROG dashboard cards plus existing ROG-only controls.
        content = pages[0]
        content.setBackgroundColor(0x00000000)
        content.setPadding(dp(2), dp(2), dp(2), dp(88))
        dashboardContent = content
        dashboardOverview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dashboardHomeHeading = TextView(this).apply { visibility = View.GONE }
        content.addView(dashboardHomeHeading)
        content.addView(dashboardOverview)
        // ROG dashboard order and card presentation. CPU/GPU open their own read-only pages.
        rogDashboardCard(dashboardOverview, "CPU", R.drawable.rog_ic_cpu, "dashboard_cpu", onClick = { showDashboardCpu() }, referenceStyle = true, topMarginDp = 6)
        rogDashboardCard(dashboardOverview, "GPU", R.drawable.rog_ic_gpu, "dashboard_gpu", onClick = { showDashboardGpu() }, referenceStyle = true)
        rogDashboardCard(dashboardOverview, "MEMORY", R.drawable.rog_ic_memory, "dashboard_memory", onClick = { showDashboardMemory() }, referenceStyle = true)
        rogDashboardCard(dashboardOverview, "BATTERY", R.drawable.rog_ic_battery_full, "dashboard_battery", referenceStyle = true, showChevron = false, footer = { f ->
            // ROG dashboard exposes one Battery Monitor action; monitor options live inside it.
            f.addView(rogGlassActionButton("STATS & OPTIONS", R.drawable.rog_ic_settings) { showBatteryMonitorDetail() })
        })
        rogDashboardCard(dashboardOverview, "SYSTEM", R.drawable.rog_ic_phone, "dashboard_system", onClick = { showKernelSettings() }, referenceStyle = true)

        // Session history and reset controls live exclusively in Battery Monitor Stats & Options.

        // Root/KernelSU/engine status lives in SETTINGS → Root & Module (not on Home).

        // Detail pages are hosted inside the merged Home tab.
        kernelDetail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        kernelDetail.addView(text("‹  HOME", 12f, LiquidGlassUi.activeAccentColor, true).apply {
            setPadding(dp(4), dp(10), dp(4), dp(12))
            setOnClickListener { showDashboardOverview() }
        })
        kernelDetail.addView(pageHeading("Kernel Settings", "TELEMETRY & SOUND CONTROL"))
        kernelSectionBodies = KernelSettingsReader.SECTION_TITLES.map { title ->
            val card = glassCard(kernelDetail, 14)
            card.addView(text(title, 12f, LiquidGlassUi.activeAccentColor, true))
            if (title == "SOUND CONTROL") {
                val scRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val scSpin = accentSpinner(LiquidGlassUi.activeAccentColor)
                scRow.addView(secondaryButton("CONFIGURE SOUND CONTROL") { showSoundControlDialog(scSpin) }, LinearLayout.LayoutParams(0, -2, 1f))
                scRow.addView(scSpin, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(8) })
                card.addView(scRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
            }
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(text("Waiting for kernel settings…", 12f, 0xFFE4E4E4.toInt()))
            }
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
        cpuDetail.addView(secondaryButton("CORE CONTROL") { showCoreControlDialog() })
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

        // Disable Thermal placed at bottom of CHARGER tab for unified charging + thermal visibility.
        content.addView(sectionTitle("THERMAL CONTROL", "REVERSIBLE USERSPACE DAEMON CONTROL"))
        val rogThermalCard = glassCard(content, 16)
        rogThermalCard.addView(text("DISABLE THERMAL", 10f, accent, true))
        val rogThermalRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rogThermalRow.addView(text("Disable Thermal", 13f, 0xFFF0F5FA.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        val rogThermalSwitch = LiquidGlassToggle(this).apply { isEnabled = false }
        rogThermalRow.addView(rogThermalSwitch)
        rogThermalCard.addView(rogThermalRow)
        val rogThermalStatus = text("Checking thermal service status…", 11f, 0xFFE9F8EC.toInt()).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        rogThermalCard.addView(rogThermalStatus)
        rogThermalSwitchRef = rogThermalSwitch
        rogThermalStatusRef = rogThermalStatus
        requestThermalStatusRefresh(rogThermalSwitch, rogThermalStatus)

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
        appProfilesCard.addView(toolRow("APP PROFILES", en("Assign Battery / Balance / Performance per app", "Assign Battery / Balance / Performance per app"), en("MANAGE", "MANAGE"), spinnerOut = { appProfilesSpinner = it }) { showAppProfiles() })
        val deviceFakerCard = glassCard(content, 16)
        deviceFakerCard.addView(toolRow("DEVICE FAKER", en("Manage device identity profiles", "Manage device identity profiles"), en("OPEN", "OPEN"), spinnerOut = { deviceFakerSpinner = it }) { showSpoofProfiles() })

        // Native Net Switcher is grouped under the ROG toolkit.
        content.addView(sectionTitle("NETWORK", "APP FIREWALL"))
        val netSwitcherCard = glassCard(content, 15)
        netSwitcherCard.addView(text("NET SWITCHER", 10f, accent, true))
        val netManageRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        netManageRow.addView(secondaryButton("MANAGE APP NETWORK ACCESS") { showNetSwitcherManager() },
            LinearLayout.LayoutParams(0, -2, 1f))
        netManageSpinner = accentSpinner(accent)
        netManageRow.addView(netManageSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(10) })
        netSwitcherCard.addView(netManageRow)
        val netRefreshRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        netRefreshRow.addView(secondaryButton("REFRESH FIREWALL STATUS") { refreshNetSwitcherStatus(manual = true) },
            LinearLayout.LayoutParams(0, -2, 1f))
        netRefreshSpinner = accentSpinner(accent)
        netRefreshRow.addView(netRefreshSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(10) })
        netSwitcherCard.addView(netRefreshRow)
        val cachedNetDisplay = getSharedPreferences("rog_net_switcher_cache", Context.MODE_PRIVATE)
            .getString("last_status_display", null)?.takeIf { it.isNotBlank() }
        netSwitcherStatus = text(cachedNetDisplay ?: "Checking firewall status…", 12f, 0xFFE9F8EC.toInt()).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        netSwitcherCard.addView(netSwitcherStatus)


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
                if (PerfMonService.isActive) {
                    toast(en("ROG _ HUD is already active. Use ● REC inside it.", "ROG _ HUD is already active. Use ● REC inside it."))
                } else {
                    try {
                        val i = Intent(this@MainActivity, FpsRecorderService::class.java)
                            .setAction(FpsRecorderService.ACTION_SHOW_OVERLAY)
                        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                        toast(en("Starting FPS bubble…", "Starting FPS bubble…"))
                    } catch (e: Exception) { toast(en("Failed to start: ${e.message}", "Failed to start: ${e.message}")) }
                }
            }
        })

        // PerfMon is part of the FPS/game-monitor workflow; keep its settings on the FPS tab.
        content.addView(sectionTitle("PERFORMANCE MONITOR", "ROG _ HUD · FLOATING WINDOW"))
        val perfMonCard = glassCard(content, 16)
        perfMonCard.addView(text("PERFMON FLOATING WINDOW", 10f, accent, true))
        perfMonCard.addView(text("Configure the in-game Mini/Detail HUD, visibility, size, opacity and refresh interval.", 11f, muted))
        perfMonCard.addView(primaryButton("PERFMON FLOATING WINDOW SETTINGS") { showPerfMonSettings() })

        // SETTINGS — root/module refresh, personalization, links and diagnostics.
        content = pages[4]
        content.addView(pageHeading("Settings", "ROOT  ·  THEMES  ·  DIAGNOSTICS"))

        // 1. THEMES & LINKS (top)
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
            contentDescription = "Open Telegram"
            setOnClickListener { openTelegramChannel() }
        }
        telegramRow.addView(telegramIcon)
        telegramRow.setOnClickListener { openTelegramChannel() }
        personalCard.addView(telegramRow)

        // 2. STANDALONE ENGINE
        val engineCard = glassCard(content, 16)
        engineCard.addView(text("STANDALONE ENGINE", 10f, accent, true))
        val enableEngineRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        enableEngineRow.addView(secondaryButton("ENABLE STANDALONE ENGINE") { activateStandaloneEngine() }.apply {
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        engineActionSpinner = accentSpinner(accent)
        enableEngineRow.addView(engineActionSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(10) })
        engineCard.addView(enableEngineRow)
        engineCard.addView(text("Enabling standalone automatically installs the ROG MANAGER Zygisk Bridge module.", 11f, 0xFFD6E2DA.toInt()).apply { setPadding(0, dp(6), 0, 0) })
        val restoreEngineRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        restoreEngineRow.addView(secondaryButton("RESTORE & DETACH ENGINE") { confirmRestoreAndDetachEngine() }.apply {
            minHeight = dp(46)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(0xFFFFB4B4.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        restoreEngineSpinner = accentSpinner(0xFFFFB4B4.toInt())
        restoreEngineRow.addView(restoreEngineSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(10) })
        engineCard.addView(restoreEngineRow)
        engineCard.addView(text(
            "Important: Tap RESTORE & DETACH ENGINE before uninstalling ROG MANAGER so frozen apps, Fast Charging, and kernel settings return to normal.",
            11f,
            0xFFFFD8A8.toInt()
        ).apply {
            setPadding(dp(4), dp(8), dp(4), dp(2))
        })

        // 3. ROOT & MODULE
        content.addView(sectionTitle("ROOT & MODULE", "KERNELSU NEXT STATUS"))
        val rootRefreshCard = glassCard(content, 16)
        rootRefreshCard.addView(text("ROOT ENGINE STATUS", 10f, accent, true))
        val refreshRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        refreshRow.addView(primaryButton("REFRESH ROOT & MODULE STATUS") { refreshRootSnapshot(true) },
            LinearLayout.LayoutParams(0, -2, 1f))
        rootRefreshSpinner = accentSpinner(accent)
        refreshRow.addView(rootRefreshSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(10) })
        rootRefreshCard.addView(refreshRow)
        rootStatus = text("Root status is being checked…", 12f, 0xFFE9F8EC.toInt()).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        rootRefreshCard.addView(rootStatus)
        moduleStatus = text("Modules not checked yet", 11f, muted).apply {
            setPadding(dp(2), dp(2), dp(2), 0)
        }
        rootRefreshCard.addView(moduleStatus)

        // 4. DIAGNOSTICS (single merged card: actions on top, history label & summary below)
        content.addView(sectionTitle("DIAGNOSTICS", "LOCAL REPORT · NO AUTOMATIC UPLOAD"))
        val diagnosticCard = glassCard(content, 16)
        diagnosticCard.addView(text("DEBUG REPORT", 10f, accent, true))
        val diagBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        val genReportWrap = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        genReportWrap.addView(secondaryButton("GENERATE DEBUG REPORT") { generateDebugReport() }.apply {
            minHeight = dp(46)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        debugReportSpinner = accentSpinner(accent)
        genReportWrap.addView(debugReportSpinner, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginStart = dp(6) })
        diagBtns.addView(genReportWrap, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        diagBtns.addView(secondaryButton("OPEN REPORT HISTORY") { showGeneratedDebugReports() }.apply {
            minHeight = dp(46)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        diagnosticCard.addView(diagBtns)
        diagnosticCard.addView(text("DEBUG REPORT HISTORY", 10f, LiquidGlassUi.activeAccentColor, true))
        debugReportHistoryBody = text("No reports generated yet.", 11f, 0xFFE4E4E4.toInt())
        diagnosticCard.addView(debugReportHistoryBody)
        refreshDebugReportHistoryCard()

        // 5. BACKUP & RESTORE (bottom of SETTINGS, portable JSON without cache/runtime state)
        content.addView(sectionTitle("BACKUP & RESTORE", "PORTABLE JSON"))
        val backupCard = glassCard(content, 16)
        val backupStatusText = text("Last backup: ${SettingsBackupManager.getLastBackupLabel(this)}", 11f, 0xFFE4E4E4.toInt())
        backupCard.addView(backupStatusText, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        fun makeBackupActionBtn(iconRes: Int, labelText: String, onClick: () -> Unit): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = rogGlassBackground(22)
                elevation = dp(GlassSettings.elevationDp(glassShadowPercent)).toFloat()
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
                })
                addView(TextView(context).apply {
                    text = labelText
                    textSize = 11.5f
                    isAllCaps = true
                    setTextColor(Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                })
                setOnClickListener { onClick() }
            }
        }
        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backupRow.addView(makeBackupActionBtn(R.drawable.ic_backup_export, "BACKUP") {
            try {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, SettingsBackupManager.defaultFileName())
                }
                startActivityForResult(intent, 8321)
            } catch (e: Exception) { toast("Backup picker unavailable: ${e.message}") }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        backupRow.addView(makeBackupActionBtn(R.drawable.ic_backup_import, "RESTORE") {
            try {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
                }
                startActivityForResult(intent, 8322)
            } catch (e: Exception) { toast("Restore picker unavailable: ${e.message}") }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        backupCard.addView(backupRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        backupCard.addView(text("Themes, Charging, Profiles, FPS, PerfMon & Freezer groups", 10.5f, 0xCCEEF5EE.toInt()))
        backupStatusLabelRef = backupStatusText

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
    private var backupStatusLabelRef: TextView? = null

    private fun showLiquidProgressDialog(message: String): AlertDialog {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            addView(LiquidGlassLoadingView(this@MainActivity, showLabel = true), LinearLayout.LayoutParams(dp(188), dp(64)))
            addView(text(englishText(message), 13f, 0xFFF2F7FB.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, 0)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val dlg = AlertDialog.Builder(this).setView(body).setCancelable(false).create()
        dlg.show()
        styleThemedAlertDialog(dlg, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C)
        return dlg
    }

    private fun activateStandaloneEngine() {
        engineActionSpinner?.visibility = View.VISIBLE
        val progress = showLiquidProgressDialog("Setting up standalone engine…")
        Thread {
            val result = try {
                RootEngineInstaller(this).installIfNeeded()
            } catch (t: Throwable) {
                RootEngineInstaller.Result(false, "ERR|${t.message ?: t.javaClass.simpleName}")
            }
            runOnUiThread {
                engineActionSpinner?.visibility = View.GONE
                try { progress.dismiss() } catch (_: Exception) { }
                if (isFinishing || isDestroyed) return@runOnUiThread
                val needsReboot = result.output.contains("reboot_required=1")
                if (result.success && needsReboot) {
                    AlertDialog.Builder(this)
                        .setTitle("Standalone Engine Active")
                        .setMessage("The core engine is active. A minimal Zygisk bridge was created for per-app Device Faker.\n\nChoose Normal Reboot (recommended, most stable) or Restart Zygote (fast, closes all open apps).")
                        .setPositiveButton("Normal Reboot") { _, _ ->
                            Thread { runCatching { Runtime.getRuntime().exec(arrayOf("su", "-c", "svc power reboot")) } }.start()
                        }
                        .setNeutralButton("Restart Zygote (Fast)") { _, _ ->
                            Thread { runCatching { Runtime.getRuntime().exec(arrayOf("su", "-c", "setprop ctl.restart zygote")) } }.start()
                        }
                        .setNegativeButton("Later", null)
                        .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                } else {
                    val friendlyMsg = if (result.output.contains("|") && (result.success || result.output.startsWith("INSTALLED|"))) {
                        val kv = result.output.removePrefix("INSTALLED|").replace("INSTALLED ", "").split("|")
                            .mapNotNull { part ->
                                val idx = part.indexOf('=')
                                if (idx > 0) part.substring(0, idx).trim() to part.substring(idx + 1).trim() else null
                            }.toMap()
                        buildString {
                            kv["version"]?.let { append("Engine version: ").append(it).append("\n") }
                            kv["backup"]?.let { append("Backup: ").append(if (it == "existing") "Existing" else it.replaceFirstChar(Char::uppercase)).append("\n") }
                            kv["boot_service"]?.let { append("Boot service: ").append(if (it == "activated") "Active" else it.replaceFirstChar(Char::uppercase)).append("\n") }
                            kv["zygisk_bridge"]?.let { append("Zygisk bridge: ").append(if (it == "present") "Installed" else it.replaceFirstChar(Char::uppercase)).append("\n") }
                            kv["legacy_modules"]?.let { append("Legacy modules: ").append(it.replace('_', ' ').replaceFirstChar(Char::uppercase)).append("\n") }
                            kv["reboot_required"]?.let { append("Reboot required: ").append(if (it == "1") "Yes" else "No") }
                        }.trim().ifBlank { "Standalone engine is ready." }
                    } else if (!result.success) {
                        result.output.removePrefix("ERR|").replace('|', ' ').trim().ifBlank { "Failed to install standalone engine." }
                    } else {
                        result.output.ifBlank { "Standalone engine is ready." }
                    }
                    val dlgMsgView = text("", 13.5f, 0xFFF2F7F4.toInt()).apply {
                        setPadding(dp(22), dp(8), dp(22), dp(4))
                        setLineSpacing(dp(2).toFloat(), 1.12f)
                        text = formatAlignedKv(this, friendlyMsg)
                    }
                    AlertDialog.Builder(this)
                        .setTitle(if (result.success) "Standalone Engine Active" else "Activation Canceled")
                        .setView(dlgMsgView)
                        .setPositiveButton("OK", null)
                        .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                }
            }
        }.start()
    }

    private fun confirmRestoreAndDetachEngine() {
        AlertDialog.Builder(this)
            .setTitle("Restore & Detach Engine?")
            .setMessage("This will re-enable apps frozen by ROG, reset Fast Charging limits, restore kernel defaults, stop daemons, and remove ROG boot hooks and Zygisk bridge.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> runRestoreAndDetachEngine() }
            .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
    }

    private fun runRestoreAndDetachEngine() {
        restoreEngineSpinner?.visibility = View.VISIBLE
        val progress = showLiquidProgressDialog("Restoring system & detaching engine…")
        Thread {
            val outFile = java.io.File.createTempFile("rog-cleanup-", ".log", cacheDir)
            val pair = try {
                val p = ProcessBuilder("su", "-c", "sh /data/adb/rog_manager/standalone-cleanup.sh")
                    .redirectErrorStream(true)
                    .redirectOutput(outFile)
                    .start()
                if (!p.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    124 to "CLEANUP_TIMEOUT"
                } else {
                    p.exitValue() to outFile.takeIf { it.isFile }?.readText()?.trim().orEmpty()
                }
            } catch (t: Throwable) {
                -1 to "ERR|${t.message ?: t.javaClass.simpleName}"
            } finally {
                outFile.delete()
            }
            val ok = pair.first == 0 && pair.second.contains("CLEANUP_OK")
            runOnUiThread {
                restoreEngineSpinner?.visibility = View.GONE
                try { progress.dismiss() } catch (_: Exception) { }
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle(if (ok) "Done — Safe to Uninstall" else "Restore Incomplete")
                    .setMessage(
                        if (ok) "All ROG root changes have been restored and the engine has been detached. It is now safe to uninstall the app."
                        else "Some restore steps did not finish. Do not uninstall the app yet.\n\n${pair.second.take(320)}"
                    )
                    .setPositiveButton("OK", null)
                    .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
            }
        }.start()
    }

    private fun generateDebugReport() {
        debugReportSpinner?.visibility = View.VISIBLE
        val buttonTime = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
        val progressDialog = showLiquidProgressDialog("Collecting diagnostic information…")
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
                        val partial = output.takeIf { it.isFile }?.readText()?.take(maxChars).orEmpty()
                        if (partial.isNotBlank()) {
                            statuses[name] = "PARTIAL (timeout after ${timeoutMs}ms)"
                            partial + "\n[Timed out after ${timeoutMs}ms; partial data preserved]"
                        } else {
                            statuses[name] = "TIMEOUT"
                            "[Timed out after ${timeoutMs}ms]"
                        }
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
                "f=/data/adb/modules/rog_manager/module.prop; if [ -r \"\$f\" ]; then echo --- \"\$f\"; grep -E '^(id|name|version|versionCode|author|description)=' \"\$f\"; else echo ROG_MANAGER_AIO_NOT_FOUND; fi; z=/data/adb/modules/rog_manager_zygisk/module.prop; if [ -r \"\$z\" ]; then echo --- \"\$z\"; grep -E '^(id|name|version|versionCode|owner|description)=' \"\$z\"; else echo ROG_MANAGER_ZYGISK_NOT_FOUND; fi; s=/data/adb/service.d/rogbattery.sh; if [ -e \"\$s\" ]; then echo --- SERVICE_D; ls -l \"\$s\"; else echo SERVICE_D_MISSING; fi; echo --- PAYLOAD; cat /data/adb/rog_manager/fc/service.sh 2>/dev/null | grep -m1 FC_PAYLOAD_VERSION")
            sections["service_status.txt"] = collect("Service status",
                "echo --- PROCESSES ---; ps -A | grep -Ei 'rog|fps|battery' | head -80; echo --- APP SERVICES ---; dumpsys activity services $packageName | head -140; echo --- SERVICE FILES ---; for f in /data/adb/rog_manager/logs/aio-service.log /data/adb/rog_manager/logs/bootstrap.log /data/adb/rog_manager/logs/rog-service.log /data/adb/rog_manager/logs/fc-service.log; do [ -r \"\$f\" ] && { echo --- \"\$f\"; tail -100 \"\$f\"; }; done", 7000L, 30000)
            sections["fc_runtime.txt"] = collect("Fast Charging runtime",
                "D=/data/adb/rog_manager/fc; echo --- DAEMON_IDENTITY; cat \"\$D/daemon.pid\" 2>/dev/null; ps -A -o PID,PPID,ARGS 2>/dev/null | grep '[f]c/service.sh'; echo --- PAYLOAD; grep -m1 FC_PAYLOAD_VERSION \"\$D/service.sh\" 2>/dev/null; echo --- CONFIG; cat \"\$D/config\" 2>/dev/null; echo --- HOLD; cat \"\$D/hold\" \"\$D/hold.journal\" 2>/dev/null; echo --- JOURNALS; for f in qcom_cur.journal qcom_enable.journal cap.journal fc_flags.journal smooth-values.journal smooth-permissions.journal; do echo --- \$f; cat \"\$D/\$f\" 2>/dev/null; done; echo --- LAST_TICK; cat \"\$D/last_tick\" 2>/dev/null")
            sections["root_service_logs.txt"] = collect("Root service logs",
                "{ R=/data/adb/rog_manager; for f in \"\$R/logs/aio-service.log\" \"\$R/logs/bootstrap.log\" \"\$R/logs/rog-service.log\" \"\$R/logs/fc-service.log\" \"\$R/fc/daemon.log\" \"\$R/fc/fastcharge.log\" \"\$R/rog/config/io-scheduler.log\" \"\$R/rog/config/mode-timing.log\"; do echo; echo ===== \"\$f\"; if [ -r \"\$f\" ]; then tail -n 65 \"\$f\"; else echo '[MISSING OR NOT READABLE]'; fi; done; } | tail -c 40000", 14000L, 42000)
            sections["spoof_status.txt"] = collect("Device Faker status",
                "R=/data/adb/rog_manager/rog; echo --- DEVICE_FAKER_CONF; ls -la \"\$R/config\" 2>/dev/null; echo --- SPOOF_APPS; cat \"\$R/config/spoof_apps\" 2>/dev/null || echo missing; echo --- ZYGISK_MODULE; ls -la /data/adb/modules/rog_manager_zygisk 2>/dev/null; echo --- PAYLOAD_VER; cat /data/adb/rog_manager/.payload-version 2>/dev/null || echo missing")
            sections["app_visibility.txt"] = collect("Installed app visibility and process namespaces",
                "for p in org.frknkrc44.hma_oss com.mobile.legends com.kynos88.rog flar2.devcheck; do echo --- PACKAGE=\$p; pm path \"\$p\" 2>&1; dumpsys package \"\$p\" 2>/dev/null | grep -m2 -E 'versionName=|versionCode='; for pid in \"\$(pidof \"\$p\" 2>/dev/null)\"; do [ -r /proc/\$pid/status ] || continue; echo PID=\$pid; grep -E '^(Name|Uid):' /proc/\$pid/status; readlink /proc/\$pid/ns/mnt; grep -E ' /proc/cpuinfo | /sys/devices/soc0/(machine|soc_id|family) ' /proc/\$pid/mountinfo 2>/dev/null; done; done", 8000L, 18000)
            sections["mode_capabilities.txt"] = collect("Mode capability and readback snapshot",
                "R=/data/adb/rog_manager/rog; echo --- CURRENT_MODE; cat \"\$R/config/current_mode\" 2>/dev/null; echo --- CPU_POLICY_READBACK; for p in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"\$p\" ] || continue; echo POLICY=\${p##*/}; for n in related_cpus scaling_min_freq scaling_max_freq scaling_cur_freq scaling_governor scaling_available_frequencies scaling_available_governors; do [ -r \"\$p/\$n\" ] && { printf '%s=' \"\$n\"; cat \"\$p/\$n\"; }; done; done; echo --- MODE_PREVIEW; for m in battery balance gaming; do echo MODE=\$m; sh \"\$R/preset.sh\" detect \"\$m\" 2>&1; done", 12000L, 30000)
            sections["thermal_sensors.txt"] = collect("Thermal sensors",
                "TO=\"$(command -v timeout 2>/dev/null || true)\"; for z in /sys/class/thermal/thermal_zone*; do [ -r \"\$z/type\" ] || continue; echo --- \"\${z##*/}\"; for n in type temp mode policy; do [ -r \"\$z/\$n\" ] || continue; if [ -n \"\$TO\" ]; then v=\"$(timeout 1 head -n 1 \"\$z/\$n\" 2>/dev/null || echo '[TIMEOUT_OR_ERR]')\"; else IFS= read -r v < \"\$z/\$n\" 2>/dev/null || v='[READ_ERR]'; fi; printf '%s=%s\n' \"\$n\" \"\$v\"; done; done; echo --- DT_THERMAL_SENSOR_MAP; for f in /sys/firmware/devicetree/base/soc/thermal-zones/*/thermal-sensors; do [ -r \"\$f\" ] && { echo DT_NODE=\${f%/thermal-sensors}; if [ -n \"\$TO\" ]; then timeout 1 od -An -tx1 \"\$f\" 2>/dev/null || echo '[TIMEOUT_OR_ERR]'; else od -An -tx1 \"\$f\" 2>/dev/null; fi; }; done", 12000L, 24000)
            sections["battery_status.txt"] = collect("Battery status",
                "for f in /sys/class/power_supply/battery/{capacity,status,health,temp,voltage_now,current_now,charge_counter,cycle_count}; do [ -r \"\$f\" ] && { printf '%s=' \"\${f##*/}\"; cat \"\$f\" 2>/dev/null; }; done")
            sections["build_properties.txt"] = collect("Build properties",
                "getprop | grep -Ei '\\[(ro\\.build\\.(version\\.release|version\\.sdk|display)|ro\\.product\\.(device|model)|ro\\.boot\\.hardware)' | head -40")
            sections["error_logs.txt"] = collect("Recent error logs",
                "logcat -d -t 700 -v time | grep -Ei 'RogManager|ROG|FpsDaemon|BatteryMonitor|AndroidRuntime|FATAL EXCEPTION|avc: denied' | tail -260", 10000L, 36000)
            val reportThermals = ThermalSnapshotReader.read()
            sections["temperature_statistics.txt"] = local("Temperature statistics") {
                buildString {
                    appendLine("CPU: ${reportThermals.cpu?.nowC?.let { formatTemperature(it) } ?: "—"}")
                    appendLine("CPU_VALID_SENSOR_COUNT: ${reportThermals.cpu?.sensorCount ?: 0}")
                    appendLine("GPU: ${reportThermals.gpu?.nowC?.let { formatTemperature(it) } ?: "—"}")
                    appendLine("GPU_VALID_SENSOR_COUNT: ${reportThermals.gpu?.sensorCount ?: 0}")
                    appendLine("Snapshot timestamp: ${reportThermals.sampledAtMs}")
                    appendLine("VALIDATION: ${if (reportThermals.cpu != null && reportThermals.gpu != null) "PASS" else "PARTIAL_SENSOR_GROUP_UNAVAILABLE"}")
                }
            }
            if (reportThermals.cpu == null || reportThermals.gpu == null) {
                statuses["Temperature statistics"] = "PARTIAL (CPU or GPU sensor group unavailable)"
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
                debugReportSpinner?.visibility = View.GONE
                if (progressDialog.isShowing) progressDialog.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!zipOk) {
                    AlertDialog.Builder(this).setTitle("Debug report failed")
                        .setMessage("The diagnostic ZIP could not be created. Check available device storage and try again.")
                        .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
            .setMessage("${file.name}\n${formatDebugFileSize(file.length())} · $completed/$total diagnostic sections completed${if (incomplete.isEmpty()) "" else "\nNot complete: " + incomplete.joinToString("; ")}\n\nSaved in ROG MANAGER / Debug Reports / Release 1.0. Export a copy or share the ZIP.")
            .setPositiveButton("Save") { _, _ -> saveDebugReportToDevice(file) }
            .setNeutralButton("Share") { _, _ -> shareDebugReport(file) }
            .setNegativeButton("History") { _, _ -> showGeneratedDebugReports() }
            .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
        "ROG MANAGER/Debug Reports/Release 1.0"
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
                            }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
                    addView(actions)
                }
                list.addView(row)
            }
            page.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(list) } }, LinearLayout.LayoutParams(-1, 0, 1f))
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
                page.addView(text("${entries.size} file(s) in ZIP", 10f, LiquidGlassUi.activeAccentColor, true).apply { setPadding(0, dp(8), 0, dp(8)) })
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
                                        .setPositiveButton("CLOSE", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
        page.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(list) } }, LinearLayout.LayoutParams(-1, 0, 1f))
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
            headerVersionText?.text = apk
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
                    headerVersionText?.text = apk
                } else {
                    // Keep a previously verified value on screen; only show Unknown when none exists.
                    if (cache.getString("module_version", null) == null) headerVersionText?.text = apk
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
            .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingRestoredPage = savedInstanceState?.getInt("selected_main_page", 0) ?: 0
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
            val syncLoaded = loadGlassBackdropSync(glassBlurRadius)
            glassBackdropBitmap = syncLoaded.first
            glassShaderBackdropBitmap = syncLoaded.second
            glassSystemWallpaperAvailable = syncLoaded.third
            GlassBackdropMemory.key = cachedGlassKey
            GlassBackdropMemory.base = syncLoaded.first
            GlassBackdropMemory.shader = syncLoaded.second
            GlassBackdropMemory.systemAvailable = syncLoaded.third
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
            setTextColor(LiquidGlassUi.activeAccentColor)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(6))
        }
        body.addView(autoHeading)
        val autoOverlaySwitch = LiquidGlassToggle(this).apply {
            setCheckedImmediate(prefs.getBoolean("auto_overlay_enabled", false))
        }
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rogGlassBackground(glassCornerRadiusDp)
            addView(text("Show overlay for selected apps", 14f, 0xFFEAEAEA.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
            addView(autoOverlaySwitch)
            setOnClickListener { autoOverlaySwitch.toggle() }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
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
                applyThemedSheetBackdrop(this, radiusDp = 22, allCorners = true, scrimAlpha = 0x58)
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
            var doneBtnRef: TextView? = null
            val noMatchApps = text("No matching apps", 12f, 0xFFB8C9BD.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(24)); visibility = View.GONE }
            launchableApps.forEach { (pkg, label) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = rogGlassBackground(18)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
                    tag = (label + " " + pkg).lowercase(Locale.ROOT)
                    val icon = AppListCache.getIcon(this@MainActivity, pkg)
                    if (icon != null) addView(ImageView(this@MainActivity).apply {
                        setImageDrawable(icon); layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)); scaleType = ImageView.ScaleType.FIT_CENTER
                    })
                    val title = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, dp(6), 0)
                        addView(text(label, 12f, 0xFFE9F8EC.toInt(), true))
                        addView(text(pkg, 9f, 0xFFB8C9BD.toInt()))
                    }
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                    val appToggle = LiquidGlassToggle(this@MainActivity).apply {
                        setCheckedImmediate(selectedApps.contains(pkg)); tag = pkg
                        setOnCheckedChangeListener { _, checked -> if (checked) selectedApps.add(pkg) else selectedApps.remove(pkg); doneBtnRef?.text = "DONE (${selectedApps.size} selected)" }
                    }
                    addView(appToggle)
                    setOnClickListener { appToggle.toggle() }
                }
                rows.add(row to (label + " " + pkg).lowercase(Locale.ROOT)); listBody.addView(row)
            }
            searchApps.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    rows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }
                    noMatchApps.visibility = if (rows.none { it.first.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
                }
            })
            listBody.addView(noMatchApps)
            shell.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(listBody); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(listBody) } }, LinearLayout.LayoutParams(-1, 0, 1f))
            val doneBtn = primaryButton("DONE (${selectedApps.size} selected)") {
                refreshAppPickerLabel(); picker.dismiss()
            }
            doneBtnRef = doneBtn
            shell.addView(doneBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            picker.setContentView(shell); picker.setCancelable(true); picker.show()
            applyDialogTextTheme(picker)
            picker.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.85f)
                setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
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
            setTextColor(LiquidGlassUi.activeAccentColor)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(6))
        }
        val sizeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rogGlassBackground(glassCornerRadiusDp)
        }
        sizeCard.addView(sizeHeading)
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
                tv.setTextColor(if (selected) LiquidGlassUi.activeAccentColor else 0xFFEAEAEA.toInt())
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
        sizeCard.addView(sizeRow)
        body.addView(sizeCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // 2. Overlay opacity
        val opacityLabel = TextView(this).apply {
            setTextColor(0xFFEAEAEA.toInt())
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
        }
        val opacitySeek = SeekBar(this).apply {
            max = 65
            progress = (prefs.getInt("opacity", 92) - 35).coerceIn(0, 65)
            LiquidGlassUi.styleSeekBar(this, LiquidGlassUi.activeAccentColor, LiquidGlassUi.activeStrokeColor)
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
        val opacityCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = rogGlassBackground(glassCornerRadiusDp)
            addView(opacityLabel)
            addView(opacitySeek)
        }
        body.addView(opacityCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // PerfMon owns all HUD metric presentation. FPS Recorder settings only control
        // automatic recorder behavior; recording remains independent from the PerfMon window.
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(body) } }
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
            .show().also { styleThemedAlertDialog(it, fullHeight = true, scrimAlpha = 0x52) }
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
            android.util.Log.e("RogManager", "Failed to start BatteryMonitorService", e)
            toast(en("Background monitoring failed to start: ${e.message}", "Background monitoring failed to start: ${e.message}"))
        }
    }

    private fun stopBatteryMonitorService() {
        try {
            stopService(Intent(this, BatteryMonitorService::class.java))
        } catch (e: Exception) {
            android.util.Log.e("RogManager", "Failed to stop BatteryMonitorService", e)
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
            } catch (e: Exception) { android.util.Log.w("RogManager", "PerfMon resume start skipped", e) }
        }
        if (glassBackdropMode == "system" && GlassBackdropMemory.key != glassBackdropKey()) {
            loadGlassBackdropAsync(glassBlurRadius, refreshActivity = true)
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
                android.util.Log.w("RogManager", "Automatic FPS overlay restart skipped", e)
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_main_page", selectedMainPage)
        super.onSaveInstanceState(outState)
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
        netIconWorker.shutdownNow()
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
        homeHeaderCard?.visibility = if (mode == 0) View.VISIBLE else View.GONE
        dashboardHomeHeading.visibility = View.GONE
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

    private fun showSoundControlDialog(spinner: View? = null) {
        spinner?.visibility = View.VISIBLE
        Thread {
            val base = "/sys/kernel/sound_control"
            val probeCmd = """
                if [ -d $base ]; then
                  echo "DIR=1"
                  for f in headphone_gain speaker_gain mic_gain earpiece_gain; do
                    if [ -e "$base/§f" ]; then
                      w=0
                      [ -w "$base/§f" ] && w=1
                      echo "NODE|§f|§w|§(cat "$base/§f" 2>/dev/null | head -n 1)"
                    fi
                  done
                else
                  echo "DIR=0"
                fi
            """.trimIndent().replace('§', '$')
            val out = try {
                val p = ProcessBuilder(findRootBinaryPath(), "-c", probeCmd).redirectErrorStream(true).start()
                if (!p.waitFor(4, TimeUnit.SECONDS)) { p.destroyForcibly(); "DIR=0" }
                else p.inputStream.bufferedReader().use { it.readText() }
            } catch (_: Exception) { "DIR=0" }

            data class ScNode(val name: String, val writable: Boolean, val raw: String)
            val hasDir = out.lineSequence().any { it.trim() == "DIR=1" }
            val nodes = out.lineSequence()
                .filter { it.startsWith("NODE|") }
                .mapNotNull { line ->
                    val parts = line.split("|", limit = 4)
                    if (parts.size >= 4) ScNode(parts[1], parts[2] == "1", parts[3].trim()) else null
                }
                .toList()

            runOnUiThread {
                spinner?.visibility = View.GONE
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!hasDir || nodes.isEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("SOUND CONTROL")
                        .setMessage("Sound Control is not supported on this kernel. No /sys/kernel/sound_control nodes found (headphone_gain, speaker_gain, mic_gain, earpiece_gain).")
                        .setPositiveButton("OK", null)
                        .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                    return@runOnUiThread
                }

                val minGain = -20
                val maxGain = 20
                fun clampGain(v: Int): Int = v.coerceIn(minGain, maxGain)
                fun writeNode(name: String, value: String, onDone: (String?) -> Unit) {
                    Thread {
                        SoundControlHelper.saveNode(this@MainActivity, name, value)
                        val cmd = "echo '$value' > $base/$name 2>/dev/null && cat $base/$name 2>/dev/null | head -n 1"
                        val readBack = try {
                            val p = ProcessBuilder(findRootBinaryPath(), "-c", cmd).redirectErrorStream(true).start()
                            if (!p.waitFor(4, TimeUnit.SECONDS)) { p.destroyForcibly(); null }
                            else if (p.exitValue() == 0) p.inputStream.bufferedReader().use { it.readText().trim() } else null
                        } catch (_: Exception) { null }
                        runOnUiThread { onDone(readBack) }
                    }.start()
                }

                val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(12)) }
                val bootRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                }
                val bootToggle = LiquidGlassToggle(this).apply {
                    setCheckedImmediate(SoundControlHelper.isSetOnBoot(this@MainActivity))
                }
                val bootSub = text(
                    if (nodes.any { it.writable }) "Restore saved gains automatically on reboot" else "Saved — skipped on boot (not supported by current kernel)",
                    10f, 0xFFB8C9BD.toInt()
                )
                bootToggle.setOnCheckedChangeListener { _, checked ->
                    SoundControlHelper.setOnBoot(this@MainActivity, checked)
                    toast(if (checked) "Sound Control will restore on boot" else "Sound Control set on boot disabled")
                }
                bootRow.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text("Set on boot", 12.5f, 0xFFF5FFF6.toInt(), true))
                    addView(bootSub)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                bootRow.addView(bootToggle)
                bootRow.setOnClickListener { bootToggle.toggle() }
                body.addView(bootRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(body) } }
                val resetActions = mutableListOf<() -> Unit>()

                fun addGainSlider(card: LinearLayout, title: String, initial: Int, enabled: Boolean, onChange: (Int) -> Unit): SeekBar {
                    val lbl = text("$title: ${if (initial > 0) "+$initial" else "$initial"} dB", 12f, 0xFFF5FFF6.toInt(), true)
                    card.addView(lbl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    val bar = SeekBar(this).apply {
                        max = maxGain - minGain
                        progress = clampGain(initial) - minGain
                        isEnabled = enabled
                        LiquidGlassUi.styleSeekBar(this, LiquidGlassUi.activeAccentColor, LiquidGlassUi.activeStrokeColor)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                val v = p + minGain
                                lbl.text = "$title: ${if (v > 0) "+$v" else "$v"} dB"
                                if (fromUser) onChange(v)
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) {}
                        })
                    }
                    card.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(4) })
                    return bar
                }

                nodes.forEach { node ->
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                    }
                    val labelTitle = node.name.replace('_', ' ').uppercase(Locale.ROOT)
                    card.addView(text(labelTitle + if (!node.writable) " (READ-ONLY)" else "", 11f, LiquidGlassUi.activeAccentColor, true))
                    val statusTv = text("Current: ${node.raw.ifBlank { "—" }}", 11f, 0xFFD4E6DA.toInt())
                    card.addView(statusTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

                    if (node.name == "headphone_gain") {
                        val nums = node.raw.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                        var leftVal = clampGain(nums.getOrElse(0) { 0 })
                        var rightVal = clampGain(nums.getOrElse(1) { leftVal })
                        var linked = (leftVal == rightVal)
                        lateinit var leftBar: SeekBar
                        lateinit var rightBar: SeekBar
                        val linkToggle = LiquidGlassToggle(this).apply {
                            setCheckedImmediate(linked)
                            setOnCheckedChangeListener { _, checked -> linked = checked }
                        }
                        card.addView(LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(6), 0, dp(2))
                            addView(text("Link Left & Right", 12f, 0xFFE9F8EC.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
                            addView(linkToggle)
                            setOnClickListener { linkToggle.toggle() }
                        })
                        fun applyPair(l: Int, r: Int) {
                            writeNode(node.name, "$l $r") { rb ->
                                statusTv.text = if (rb != null) "Current: $rb (verified)" else "Write failed / rejected by kernel"
                            }
                        }
                        leftBar = addGainSlider(card, "Left", leftVal, node.writable) { v ->
                            leftVal = v
                            if (linked) { rightVal = v; rightBar.progress = v - minGain }
                            applyPair(leftVal, rightVal)
                        }
                        rightBar = addGainSlider(card, "Right", rightVal, node.writable) { v ->
                            rightVal = v
                            if (linked) { leftVal = v; leftBar.progress = v - minGain }
                            applyPair(leftVal, rightVal)
                        }
                        if (node.writable) {
                            resetActions += {
                                leftVal = 0; rightVal = 0
                                leftBar.progress = -minGain
                                rightBar.progress = -minGain
                                applyPair(0, 0)
                            }
                        }
                    } else {
                        val initVal = clampGain(node.raw.split(Regex("\\s+")).firstOrNull()?.toIntOrNull() ?: 0)
                        val bar = addGainSlider(card, "Gain", initVal, node.writable) { v ->
                            writeNode(node.name, "$v") { rb ->
                                statusTv.text = if (rb != null) "Current: $rb (verified)" else "Write failed / rejected by kernel"
                            }
                        }
                        if (node.writable) {
                            resetActions += {
                                bar.progress = -minGain
                                writeNode(node.name, "0") { rb ->
                                    statusTv.text = if (rb != null) "Current: $rb (verified)" else "Write failed / rejected by kernel"
                                }
                            }
                        }
                    }
                    body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                }

                body.addView(text("Safe range clamped to $minGain .. +$maxGain dB. Changes apply live via /sys/kernel/sound_control and are read back to verify.", 10.5f, 0xFFB8C9BD.toInt()).apply {
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                })

                AlertDialog.Builder(this)
                    .setTitle("SOUND CONTROL")
                    .setView(scroll)
                    .setNeutralButton("Reset (0)") { _, _ -> resetActions.forEach { it() }; toast("Sound control reset to 0 dB") }
                    .setNegativeButton("Close", null)
                    .show()
                    .also { styleThemedAlertDialog(it, fullHeight = true, scrimAlpha = 0x52) }
            }
        }.start()
    }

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
            (d.kernelVersion?.trim()?.takeIf { it.isNotEmpty() } ?: DisplayText.kernelSummary(d.kernelVersion, d.kernelRelease))?.let { "Kernel: $it" },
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
            }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
    }

    private fun invalidateGlassTree(v: View) {
        val bg = v.background
        val isGlass = bg is LiquidGlassDrawable || (bg is android.graphics.drawable.LayerDrawable && (0 until bg.numberOfLayers).any { bg.getDrawable(it) is LiquidGlassDrawable })
        if (isGlass) v.invalidate()
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val ch = v.getChildAt(i)
                if (ch.visibility == View.VISIBLE) invalidateGlassTree(ch)
            }
        }
    }

    private fun showCpuFrequencyStatistics() {
        val clusters = CpuFrequencyStatsReader.readAll(this)
        val sinceState = CpuFrequencyStatsReader.sinceState(this)
        val statsPrefs = getSharedPreferences("rog_cpu_frequency_stats", Context.MODE_PRIVATE)
        val showRare = statsPrefs.getBoolean("show_rarely_used", true)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
        if (sinceState.isReset) {
            root.addView(text(sinceState.resetLabel, 11.5f, 0xFFD7E8DE.toInt(), true),
                LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(4); bottomMargin = dp(4) })
        }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false;
            isFillViewport = true
            addView(list)
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(list) }
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(8) })
        val listCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40)),
                android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(glassCornerRadiusDp.coerceIn(12, 40)).toFloat()
                    setColor(0x34081018)
                }
            ))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(listCard, LinearLayout.LayoutParams(-1, 0, 1f))
        val showRareCheck = LiquidGlassToggle(this).apply {
            setCheckedImmediate(showRare)
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
            addView(text("Show rarely used frequencies (<1%)", 12f, 0xFFF2F7F4.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
            addView(showRareCheck)
            setOnClickListener { showRareCheck.toggle() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        if (clusters.isEmpty()) {
            list.addView(text("CPU frequency residency is unavailable. This kernel may not expose cpufreq stats/time_in_state.", 13f, 0xFFE4E4E4.toInt()))
        } else {
            var selected = 0
            val tabButtons = mutableListOf<Button>()
            fun styleClusterTabs() {
                val palette = activeGlassPalette()
                tabButtons.forEachIndexed { idx, btn ->
                    val active = idx == selected
                    btn.background = if (active) {
                        glassSelectedBackground(18)
                    } else {
                        rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                    }
                    btn.setTextColor(if (active) Color.WHITE else 0xFFD4E2D9.toInt())
                    btn.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                    btn.alpha = if (active) 1f else 0.78f
                }
            }
            fun renderCluster(index: Int) {
                selected = index.coerceIn(0, clusters.lastIndex)
                styleClusterTabs()
                list.removeAllViews()
                val cluster = clusters[selected]
                val themeAccent = LiquidGlassUi.activeAccentColor
                val barAccent = Color.rgb(Color.red(themeAccent), Color.green(themeAccent), Color.blue(themeAccent))
                val barFill = Color.argb(0x64, Color.red(barAccent), Color.green(barAccent), Color.blue(barAccent))
                fun formatRogDuration(ms: Long): String {
                    val totalSec = (ms / 1000L).coerceAtLeast(0L)
                    val h = totalSec / 3600L
                    val m = (totalSec % 3600L) / 60L
                    val s = totalSec % 60L
                    return when {
                        h > 0L -> "${h}h ${m}m ${s}s"
                        m > 0L -> "${m}m ${s}s"
                        else -> "${s}s"
                    }
                }
                fun formatRogPct(pct: Double): String =
                    if (pct >= 10.0 || pct == 0.0) String.format(Locale.US, "%.0f%%", pct)
                    else String.format(Locale.US, "%.1f%%", pct)
                fun addRogStatRow(labelText: String, timeText: String, pct: Double) {
                    val strokeColor = LiquidGlassUi.activeStrokeColor
                    val rowFrame = FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(-1, dp(36)).apply { bottomMargin = dp(4) }
                        background = android.graphics.drawable.LayerDrawable(arrayOf(
                            android.graphics.drawable.GradientDrawable(
                                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                                intArrayOf(0x360C141E, 0x26080E16)
                            ).apply {
                                cornerRadius = dp(10).toFloat()
                                setStroke(dp(1), 0x38FFFFFF)
                            }
                        ))
                    }
                    val fillView = View(this).apply {
                        background = android.graphics.drawable.LayerDrawable(arrayOf(
                            android.graphics.drawable.GradientDrawable(
                                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                                intArrayOf(
                                    Color.argb(0x4E, Color.red(barAccent), Color.green(barAccent), Color.blue(barAccent)),
                                    barFill
                                )
                            ).apply {
                                cornerRadius = dp(8).toFloat()
                                setStroke(dp(1), Color.argb(0x88, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor)))
                            },
                            android.graphics.drawable.GradientDrawable(
                                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                                intArrayOf(0x36FFFFFF, 0x06FFFFFF, 0x00000000)
                            ).apply { cornerRadius = dp(8).toFloat() }
                        ))
                    }
                    rowFrame.addView(fillView, FrameLayout.LayoutParams(0, -1))
                    rowFrame.post {
                        val w = (rowFrame.width * (pct / 100.0)).toInt().coerceIn(0, rowFrame.width)
                        fillView.layoutParams = FrameLayout.LayoutParams(w, -1)
                    }
                    val textRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), 0, dp(10), 0)
                    }
                    textRow.addView(text(labelText, 13f, 0xFFF2F7F4.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
                    textRow.addView(text(timeText, 12f, 0xFFF2F7F4.toInt(), true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
                    textRow.addView(text(formatRogPct(pct), 12f, 0xFFF2F7F4.toInt(), true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(44), -2))
                    rowFrame.addView(textRow, FrameLayout.LayoutParams(-1, -1))
                    list.addView(rowFrame)
                }
                val hdrColor = Color.rgb(
                    (Color.red(barAccent) * 0.45f + 255 * 0.55f).toInt().coerceIn(0, 255),
                    (Color.green(barAccent) * 0.45f + 255 * 0.55f).toInt().coerceIn(0, 255),
                    (Color.blue(barAccent) * 0.45f + 255 * 0.55f).toInt().coerceIn(0, 255)
                )
                list.addView(text("${cluster.name}  ·  CPUs ${cluster.cpus}", 13f, hdrColor, true).apply {
                    setPadding(0, dp(2), 0, dp(6))
                    setShadowLayer(4f, 0f, 1.5f, 0xCC000000.toInt())
                })
                val deepMs = CpuFrequencyStatsReader.sinceState(this@MainActivity).deepSleepMs
                val clusterTotalMs = cluster.entries.sumOf { it.durationMs }.coerceAtLeast(0L) + deepMs
                val deepPct = if (clusterTotalMs > 0L) (deepMs * 100.0 / clusterTotalMs).coerceIn(0.0, 100.0) else 0.0
                addRogStatRow("Deep sleep", formatRogDuration(deepMs), deepPct)
                val entries = cluster.entries.filter { showRareCheck.isChecked || it.percent >= 1.0 }
                if (entries.isEmpty()) list.addView(text("No frequencies meet the current visibility filter.", 12f, 0xFFE4E4E4.toInt()))
                entries.forEach { entry ->
                    val pct = if (clusterTotalMs > 0L) (entry.durationMs * 100.0 / clusterTotalMs).coerceIn(0.0, 100.0) else entry.percent
                    addRogStatRow("${entry.khz / 1000} MHz", formatRogDuration(entry.durationMs), pct)
                }
            }
            clusters.forEachIndexed { index, cluster ->
                val tabBtn = secondaryButton(cluster.name) { renderCluster(index) }.apply {
                    minHeight = dp(38)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                tabButtons += tabBtn
                tabs.addView(tabBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) leftMargin = dp(6) })
            }
            renderCluster(0)
            showRareCheck.setOnCheckedChangeListener { _, _ -> renderCluster(selected) }
        }
        lateinit var statsDialog: AlertDialog
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(secondaryButton("Reset stats") {
                AlertDialog.Builder(this@MainActivity).setTitle("Reset CPU frequency statistics?")
                    .setMessage("Save a private baseline for this page only. System counters, Dashboard Deep Sleep and BatteryMonitorService are not reset.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset") { _, _ ->
                        val saved = CpuFrequencyStatsReader.saveResetBaseline(this@MainActivity)
                        toast(if (saved) "Statistics baseline saved" else "Unable to read CPU frequency counters")
                        if (saved) {
                            statsDialog.dismiss()
                            showCpuFrequencyStatistics()
                        }
                    }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
            }, LinearLayout.LayoutParams(-2, -2))
            if (sinceState.isReset) {
                addView(secondaryButton("Since boot") {
                    CpuFrequencyStatsReader.clearResetBaseline(this@MainActivity)
                    statsDialog.dismiss()
                    showCpuFrequencyStatistics()
                }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
            }
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(secondaryButton("Close") { statsDialog.dismiss() }, LinearLayout.LayoutParams(-2, -2))
            addView(secondaryButton("Refresh") {
                statsPrefs.edit().putBoolean("show_rarely_used", showRareCheck.isChecked).apply()
                statsDialog.dismiss()
                showCpuFrequencyStatistics()
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        }
        root.addView(bottomBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        statsDialog = AlertDialog.Builder(this).setTitle("CPU FREQUENCY STATISTICS").setView(root)
            .show().also { styleThemedAlertDialog(it, fullHeight = true, scrimAlpha = 0x52) }
    }

    private fun showCoreControlDialog() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        val bootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        val bootToggle = LiquidGlassToggle(this).apply {
            setCheckedImmediate(CoreControlHelper.isSetOnBoot(this@MainActivity))
        }
        bootToggle.setOnCheckedChangeListener { _, checked ->
            Thread {
                CoreControlHelper.setOnBoot(this@MainActivity, checked)
                runOnUiThread {
                    toast(if (checked) "Core Control will restore on boot" else "Set on boot disabled")
                }
            }.start()
        }
        bootRow.addView(text("Set on boot", 16f, 0xFFF5FFF6.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        bootRow.addView(bootToggle)
        bootRow.setOnClickListener { bootToggle.toggle() }
        root.addView(bootRow)

        val infoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(14))
        }
        infoRow.addView(text("ⓘ", 18f, LiquidGlassUi.activeAccentColor, true), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        infoRow.addView(
            text("Disabling cores is a quick and dirty way to save power, though performance will be impacted", 12f, 0xFFD4E2D9.toInt()),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        root.addView(infoRow)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false;
            isFillViewport = true
            addView(grid)
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(grid) }
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun renderCores(states: List<CoreControlHelper.CoreState>) {
            grid.removeAllViews()
            val accent = LiquidGlassUi.activeAccentColor
            val muted = 0xFF6B777D.toInt()
            var row: LinearLayout? = null
            states.forEachIndexed { idx, core ->
                if (idx % 2 == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
                    }
                    grid.addView(row)
                }
                val isOnline = core.online
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(24), dp(12), dp(24))
                    val r = glassCornerRadiusDp.coerceIn(12, 40)
                    background = rogGlassBackground(r)
                    alpha = if (isOnline) 1f else 0.72f
                    addView(text("CPU ${core.index}", 16f, if (isOnline) 0xFFF5FFF6.toInt() else muted, true).apply { gravity = Gravity.CENTER })
                    addView(text(if (isOnline) "ONLINE" else "OFFLINE", 15f, if (isOnline) accent else muted, true).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(4), 0, dp(4))
                    })
                    addView(text(core.cluster, 11f, if (isOnline) 0xFFD4E2D9.toInt() else muted, true).apply { gravity = Gravity.CENTER })
                    setOnClickListener {
                        if (core.index == 0) {
                            toast("CPU 0 is required by the kernel and stays online")
                            return@setOnClickListener
                        }
                        val desired = !core.online
                        toast("Switching CPU ${core.index} ${if (desired) "ONLINE" else "OFFLINE"}…")
                        Thread {
                            val verified = CoreControlHelper.setCoreOnline(this@MainActivity, core.index, desired)
                            val updated = CoreControlHelper.readAll()
                            runOnUiThread {
                                if (verified == null) {
                                    toast("Kernel rejected CPU ${core.index} toggle")
                                } else {
                                    toast("CPU ${core.index}: ${if (verified) "ONLINE" else "OFFLINE"}")
                                }
                                renderCores(updated)
                            }
                        }.start()
                    }
                }
                row?.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx % 2 == 1) leftMargin = dp(12)
                })
            }
            if (states.size % 2 == 1) {
                row?.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(12) })
            }
        }

        renderCores(CoreControlHelper.readAll())
        AlertDialog.Builder(this)
            .setTitle("CORE CONTROL")
            .setView(root)
            .setPositiveButton("Refresh") { _, _ -> showCoreControlDialog() }
            .setNegativeButton("Close", null)
            .show()
            .also { styleThemedAlertDialog(it, fullHeight = true, scrimAlpha = 0x56) }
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
        fun perfToggleRow(labelText: String, initial: Boolean): LiquidGlassToggle {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(9), dp(13), dp(9))
                background = rogGlassBackground(16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
            }
            val tv = text(labelText, 12.5f, 0xFFF2F7FC.toInt())
            val tg = LiquidGlassToggle(this).apply { setCheckedImmediate(initial) }
            r.addView(tv, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
            r.addView(tg)
            r.setOnClickListener { if (tg.isEnabled) tg.toggle() }
            body.addView(r)
            return tg
        }
        val enabled = perfToggleRow("Enable / Start PerfMon Floating Window", PerfMonService.isActive || prefs.getBoolean("enabled", false))
        body.addView(text("Display Mode", 13f, LiquidGlassUi.activeAccentColor, true))
        val modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val manualMode = RadioButton(this).apply { id = View.generateViewId(); text = "Manual — show anywhere (launcher and apps)"; setTextColor(0xFFEAEAEA.toInt()); LiquidGlassUi.styleCompoundButton(this) }
        val automaticMode = RadioButton(this).apply { id = View.generateViewId(); text = "Automatic — show only while a game is foreground"; setTextColor(0xFFEAEAEA.toInt()); LiquidGlassUi.styleCompoundButton(this) }
        modeGroup.addView(manualMode); modeGroup.addView(automaticMode)
        if (prefs.getString("display_mode", PerfMonService.MODE_AUTOMATIC) == PerfMonService.MODE_MANUAL) modeGroup.check(manualMode.id) else modeGroup.check(automaticMode.id)
        val modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rogGlassBackground(16)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) }
        }
        modeCard.addView(modeGroup)
        body.addView(modeCard)
        val perfSelectedApps = (prefs.getStringSet("perfmon_auto_packages", emptySet()) ?: emptySet()).toMutableSet()
        lateinit var perfAppPickerBtn: TextView
        fun refreshPerfPickerLabel() {
            perfAppPickerBtn.text = "SELECT APPS (${perfSelectedApps.size})"
        }
        perfAppPickerBtn = secondaryButton("SELECT APPS (${perfSelectedApps.size})") {
            val picker = Dialog(this)
            val shell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                applyThemedSheetBackdrop(this, radiusDp = 20, allCorners = true, scrimAlpha = 0x58)
            }
            shell.addView(text("SELECT ROG _ HUD APPS", 15f, LiquidGlassUi.activeAccentColor, true))
            val searchEt = EditText(this).apply {
                hint = "Search installed apps or package name…"
                setHintTextColor(0xFF9EB0A3.toInt())
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = rogGlassBackground(10)
            }
            shell.addView(searchEt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
            val listBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val pRows = mutableListOf<Pair<View, String>>()
            val noMatch = text("No matching apps", 12f, 0xFFB8C9BD.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(24)); visibility = View.GONE }
            var doneRef: TextView? = null
            val allApps = try {
                AppListCache.launcherPairs(this@MainActivity)
            } catch (_: Exception) { emptyList() }
            allApps.forEach { (pkg, label) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = rogGlassBackground(18)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
                    val icon = AppListCache.getIcon(this@MainActivity, pkg)
                    if (icon != null) addView(ImageView(this@MainActivity).apply {
                        setImageDrawable(icon); layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)); scaleType = ImageView.ScaleType.FIT_CENTER
                    })
                    val title = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, dp(6), 0)
                        addView(text(label, 12f, 0xFFE9F8EC.toInt(), true))
                        addView(text(pkg, 9f, 0xFFB8C9BD.toInt()))
                    }
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                    val hudToggle = LiquidGlassToggle(this@MainActivity).apply {
                        setCheckedImmediate(perfSelectedApps.contains(pkg))
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) perfSelectedApps.add(pkg) else perfSelectedApps.remove(pkg)
                            doneRef?.text = "DONE (${perfSelectedApps.size} selected)"
                        }
                    }
                    addView(hudToggle)
                    setOnClickListener { hudToggle.toggle() }
                }
                pRows.add(row to (label + " " + pkg).lowercase(Locale.ROOT)); listBody.addView(row)
            }
            listBody.addView(noMatch)
            searchEt.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(cs: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(cs: CharSequence?, st: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(ed: android.text.Editable?) {
                    val q = ed?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    var visCount = 0
                    pRows.forEach { (r, k) -> val v = k.contains(q); r.visibility = if (v) View.VISIBLE else View.GONE; if (v) visCount++ }
                    noMatch.visibility = if (visCount == 0) View.VISIBLE else View.GONE
                }
            })
            shell.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(listBody); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(listBody) } }, LinearLayout.LayoutParams(-1, 0, 1f))
            val dBtn = primaryButton("DONE (${perfSelectedApps.size} selected)") {
                prefs.edit().putStringSet("perfmon_auto_packages", HashSet(perfSelectedApps)).apply()
                refreshPerfPickerLabel()
                picker.dismiss()
            }
            doneRef = dBtn
            shell.addView(dBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            picker.setContentView(shell); picker.setCancelable(true); picker.show()
            applyDialogTextTheme(picker)
            picker.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.85f)
                setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
                setGravity(Gravity.CENTER)
            }
        }
        body.addView(perfAppPickerBtn, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6); bottomMargin = dp(6) })
        body.addView(text("When Automatic is selected, ROG _ HUD appears automatically for chosen apps (or detected games if none are selected).", 10f, 0xFFB8C9BD.toInt()))
        fun slider(title: String, key: String, min: Int, max: Int, default: Int): SeekBar {
            val stored = perfMonPrefInt(prefs, key, default).coerceIn(min, max)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(9), dp(13), dp(7))
                background = rogGlassBackground(16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(7) }
            }
            val label = text("$title: $stored", 12f, 0xFFEAEAEA.toInt())
            card.addView(label)
            val seek = SeekBar(this).apply {
                this.max = max - min; progress = stored - min
                LiquidGlassUi.styleSeekBar(this, LiquidGlassUi.activeAccentColor, LiquidGlassUi.activeStrokeColor)
            }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { label.text = "$title: ${min + progress}" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            card.addView(seek)
            body.addView(card)
            return seek
        }
        val opacity = slider("Opacity (%)", "opacity", 25, 100, 90)
        body.addView(text("Saved panel size hints for legacy/compact layouts. ROG _ HUD automatically sizes its cards to keep gauges readable.", 10f, 0xFFB8C9BD.toInt()))
        val width = slider("Panel width (dp)", "width_dp", 120, 360, 190)
        val height = slider("Panel height (dp)", "height_dp", 90, 500, 210)
        body.addView(text("Component Visibility", 13f, LiquidGlassUi.activeAccentColor, true))
        val metricLabels = linkedMapOf(
            "cpu_temp" to "CPU temperature",
            "gpu_temp" to "GPU temperature",
            "battery_temp" to "Battery temperature",
            "gpu_clock" to "GPU clock",
            "ram" to "RAM",
            "battery_power" to "Battery power"
        )
        val checks = linkedMapOf<String, LiquidGlassToggle>()
        listOf(
            "show_cpus" to "CPUs", "collapse_clusters" to "Collapse into Clusters",
            "show_current_per_core" to "Current Frequency per-core", "show_load_per_core" to "Load per-core",
            "show_gpu" to "GPU", "show_ram" to "RAM",
            "show_cpu_temp" to "CPU temperature",
            "show_gpu_temp" to "GPU temperature",
            "show_battery_temp" to "Battery temperature",
            "show_battery_power" to "Battery power"
        ).forEach { (key, label) ->
            val tg = perfToggleRow(label, prefs.getBoolean(key, key != "show_load_per_core"))
            checks[key] = tg
        }
        body.addView(text("PerfMon Window — MINI Mode (up to 3 extra metrics)", 13f, LiquidGlassUi.activeAccentColor, true).apply { setPadding(0, dp(8), 0, dp(2)) })
        val miniChecks = linkedMapOf<String, LiquidGlassToggle>()
        metricLabels.forEach { (key, label) ->
            miniChecks[key] = perfToggleRow(label, prefs.getStringSet("mini_metrics", setOf("cpu_temp", "gpu_clock", "ram"))?.contains(key) == true)
        }
        body.addView(text("DETAIL mode uses all enabled components above without a graph.", 11f, 0xFFB8C9BD.toInt()))
        body.addView(text("PerfMon Window — HIDE / FPS RECORD Mode (up to 3 extra metrics)", 13f, LiquidGlassUi.activeAccentColor, true).apply { setPadding(0, dp(8), 0, dp(2)) })
        val hideChecks = linkedMapOf<String, LiquidGlassToggle>()
        metricLabels.forEach { (key, label) ->
            hideChecks[key] = perfToggleRow(label, prefs.getStringSet("hide_metrics", setOf("cpu_temp", "gpu_clock"))?.contains(key) == true)
        }
        fun enforceThree(group: Map<String, LiquidGlassToggle>) {
            fun refresh() {
                val count = group.values.count { it.isChecked }
                group.values.forEach { box -> box.isEnabled = box.isChecked || count < 3; box.invalidate() }
            }
            group.values.forEach { box -> box.setOnCheckedChangeListener { _, _ -> refresh() } }
            refresh()
        }
        enforceThree(miniChecks)
        enforceThree(hideChecks)
        val pmDialog = AlertDialog.Builder(this).setTitle("PERFMON FLOATING WINDOW").setView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(body) } })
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
                    .putBoolean("show_fps", false).putBoolean("show_frame_time", false)
                    .putBoolean("show_peak_temps", false)
                    .putInt("opacity", 25 + opacity.progress).putInt("width_dp", 120 + width.progress).putInt("height_dp", 90 + height.progress)
                checks.forEach { (key, check) -> editor.putBoolean(key, check.isChecked) }
                val miniSelected = miniChecks.filterValues { it.isChecked }.keys
                val hideSelected = hideChecks.filterValues { it.isChecked }.keys
                if (miniSelected.size > 3 || hideSelected.size > 3) {
                    toast("MINI and HIDE allow up to 3 metrics each")
                    return@setPositiveButton
                }
                editor.putStringSet("mini_metrics", miniSelected)
                    .putStringSet("hide_metrics", hideSelected)
                editor.apply()
                try {
                    val intent = Intent(this, PerfMonService::class.java).setAction(if (enabled.isChecked) PerfMonService.ACTION_START else PerfMonService.ACTION_STOP)
                    if (enabled.isChecked) {
                        if (!android.provider.Settings.canDrawOverlays(this)) startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + packageName)))
                        else if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                    } else { stopService(Intent(this, PerfMonService::class.java)) }
                } catch (e: Exception) { toast("PerfMon update failed: ${e.message}") }
                toast("PerfMon settings saved")
            }.create().also { d ->
                d.show()
                styleThemedAlertDialog(d, fullHeight = true, radiusDp = 22, scrimAlpha = 0x56)
            }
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
        page.addView(text("‹  HOME", 12f, LiquidGlassUi.activeAccentColor, true).apply {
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
        kernelSectionBodies.forEachIndexed { i, container ->
            val lines = kernelSnapshot.getOrNull(i)?.lines ?: listOf("Waiting for kernel settings…")
            val sig = lines.joinToString("\u0000")
            if (kernelSectionSignatures[i] == sig) return@forEachIndexed
            kernelSectionSignatures[i] = sig
            container.removeAllViews()
            val kvEntries = lines.mapNotNull { l ->
                if (l.isBlank() || l.startsWith(KernelSettingsReader.HEADER_PREFIX) || !l.contains(":")) null
                else l.substringBefore(":").trim() to l.substringAfter(":").trim()
            }
            val paint = android.graphics.Paint().apply {
                textSize = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics
                )
            }
            val maxLabelPx = kvEntries.maxOfOrNull { paint.measureText(it.first) }?.toInt() ?: 0
            val labelColWidth = if (maxLabelPx > 0) (maxLabelPx + dp(10)).coerceAtMost(dp(195)) else -2
            lines.forEach { raw ->
                if (raw.isBlank()) {
                    container.addView(View(this), LinearLayout.LayoutParams(-1, dp(10)))
                    return@forEach
                }
                if (raw.startsWith(KernelSettingsReader.HEADER_PREFIX)) {
                    val hdr = raw.removePrefix(KernelSettingsReader.HEADER_PREFIX).trim()
                    container.addView(text("●  $hdr", 11f, LiquidGlassUi.activeAccentColor, true).apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
                    })
                    return@forEach
                }
                if (!raw.contains(":")) {
                    container.addView(text(raw, 11.5f, 0xFFE4E4E4.toInt()).apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
                    })
                    return@forEach
                }
                val key = raw.substringBefore(":").trim()
                val value = raw.substringAfter(":").trim()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
                }
                row.addView(text(key, 11.5f, 0xFFEAF3EE.toInt()).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(labelColWidth, -2))
                row.addView(text(":", 11.5f, 0xFFB8C9BD.toInt()).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }, LinearLayout.LayoutParams(dp(14), -2))
                row.addView(text(value.ifEmpty { "—" }, 11.5f, 0xFFE4E4E4.toInt()).apply {
                    setLineSpacing(dp(1).toFloat(), 1.08f)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                container.addView(row)
            }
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
                    if (fresh.ramTotalMb == null && previous.ramTotalMb != null) {
                        fresh = fresh.copy(ramUsedMb = previous.ramUsedMb, ramTotalMb = previous.ramTotalMb)
                    }
                    if (fresh.zramTotalMb == null && previous.zramTotalMb != null) {
                        fresh = fresh.copy(zramUsedMb = previous.zramUsedMb, zramTotalMb = previous.zramTotalMb, zramRamMb = previous.zramRamMb)
                        zramMissStreak++
                    } else if (fresh.zramTotalMb != null) zramMissStreak = 0
                    // Preserve last-known-good GPU and per-core load/freq fields so a transient slow/empty root read
                    // never blanks the Home card back to "—" after restoring from rog_dashboard_cache.
                    val mergedCores = if (fresh.cpuCores.isEmpty()) {
                        previous.cpuCores
                    } else if (previous.cpuCores.isNotEmpty()) {
                        val prevByIdx = previous.cpuCores.associateBy { it.index }
                        fresh.cpuCores.map { c ->
                            val old = prevByIdx[c.index]
                            if (old != null) c.copy(
                                mhz = c.mhz ?: old.mhz,
                                loadPercent = c.loadPercent ?: old.loadPercent,
                                minMhz = c.minMhz ?: old.minMhz,
                                maxMhz = c.maxMhz ?: old.maxMhz
                            ) else c
                        }
                    } else fresh.cpuCores
                    val stableFresh = fresh.copy(
                        cpuCores = mergedCores,
                        gpuMhz = fresh.gpuMhz ?: previous.gpuMhz,
                        gpuMinMhz = fresh.gpuMinMhz ?: previous.gpuMinMhz,
                        gpuMaxMhz = fresh.gpuMaxMhz ?: previous.gpuMaxMhz,
                        gpuLoad = fresh.gpuLoad ?: previous.gpuLoad,
                        gpuGovernor = if (fresh.gpuGovernor.isNotBlank() && fresh.gpuGovernor != "—") fresh.gpuGovernor else previous.gpuGovernor,
                        gpuModel = fresh.gpuModel?.takeIf { it.isNotBlank() } ?: previous.gpuModel,
                        gpuGles = fresh.gpuGles?.takeIf { it.isNotBlank() } ?: previous.gpuGles
                    )
                    dashboardSnapshot = stableFresh
                    saveDashboardCache(stableFresh)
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

    // Dashboard Deep sleep is always since boot; BatteryMonitorService keeps its separate since-unplug session metric.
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
                                core.copy(mhz = live.cpuMhzByIndex[core.index] ?: core.mhz)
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
        // ROG row order and wording. A row is shown only when its value was read from the device.
        val cpuRows = mutableListOf<RogRow>()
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
            cores.firstOrNull { it.maxMhz != null }?.maxMhz?.let { cpuRows += RogRow("${prefix}Max freq: $it MHz") }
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
        if (hwParts.isNotEmpty()) cpuRows += RogRow("Hardware Max: ${hwParts.joinToString(" • ")}")
        d.cpuCores.firstOrNull { it.governor.isNotBlank() && it.governor != "—" }?.let { cpuRows += RogRow("Governor: ${it.governor}") }

        val gpuRows = mutableListOf<RogRow>()
        d.gpuLoad?.let { gpuRows += RogRow("Usage: $it%") }
        d.gpuMhz?.let { gpuRows += RogRow("Current freq: $it MHz") }
        d.gpuMaxMhz?.let { gpuRows += RogRow("Max freq: $it MHz") }
        // Same source as ROG: Vendor, Renderer and Version from the GL strings, Model is the full SurfaceFlinger GLES line.
        d.gpuGles?.let { gles ->
            val parts = gles.split(", ", limit = 3)
            if (parts.size == 3) {
                gpuRows += RogRow("Vendor: ${parts[0]}")
                gpuRows += RogRow("Renderer: ${parts[1]}")
                gpuRows += RogRow("Version: ${parts[2]}")
            }
        }

        val memRows = mutableListOf<RogRow>(RogRow("RAM", bold = true))
        val total = d.ramTotalMb?.toLong()
        val used = d.ramUsedMb?.toLong()
        if (total != null) memRows += RogRow("Total: $total MiB")
        if (total != null && used != null && total > 0L) {
            val free = (total - used).coerceAtLeast(0L)
            val usedPercent = kotlin.math.round(used.coerceIn(0L, total) * 100.0 / total).toInt().coerceIn(0, 100)
            val freePercent = 100 - usedPercent
            memRows += RogRow("Free: $free MiB ($freePercent%)")
            memRows += RogRow("Used: $used MiB ($usedPercent%)")
        }
        val zTotal = d.zramTotalMb?.toLong()
        val zUsed = d.zramUsedMb?.toLong()
        // Total and Used always stay visible; a missing value is shown as Unavailable instead of hiding the card.
        memRows += RogRow("ZRAM", bold = true, gapTop = true)
        val zramDisabled = zTotal == 0L && zUsed == 0L
        memRows += RogRow("Total: ${when { zramDisabled -> "0 MiB (Disabled)"; zTotal != null -> "$zTotal MiB"; else -> "Unavailable" }}")
        memRows += RogRow("Used: ${when { zramDisabled -> "0 MiB (Disabled)"; zUsed != null -> if (zTotal != null && zTotal > 0L) "$zUsed MiB (${zUsed * 100 / zTotal}%)" else "$zUsed MiB"; else -> "Unavailable" }}")

        // ROG Dashboard battery card: capacity, percentage, status, health, temperature.
        // Values come from the device snapshot / Android battery sticky intent; no synthetic fields.
        val sensors = latestSensors
        val batRows = mutableListOf<RogRow>()
        // Prefer measured sysfs capacity; BatterySensorReader retains the last valid value on transient failures.
        val capacityFresh = sensors.chargeFullUah?.takeIf { it in 1L..20_000_000L }
        val fgCapFallback = BatterySensorReader.stableFgEstimateMah(sensors)?.takeIf { it in 500.0..20_000.0 }
        val capacityText = capacityFresh?.let { String.format(Locale.US, "%.0f mAh", it / 1000.0) }
            ?: fgCapFallback?.let { String.format(Locale.US, "~%.0f mAh", it) }
            ?: "—"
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
        val temperatureText = (ThermalDisplaySnapshotStore.read(this).batteryTempC ?: sensors.batteryTempC ?: stickyTempC)?.let { formatTemperature(it) } ?: "—"
        // Label dan format mengikuti ROG (strings: "Capacity", "Charge level", "Status", "Health: estimated", "Temperature").
        val sensorsNow = latestSensors
        val measuredHealthPct = sensorsNow.healthPercent
        val estimatedHealthPct = if (measuredHealthPct == null && sensorsNow.chargeFullUah?.let { it > 0L } != true) {
            val fg = BatterySensorReader.stableFgEstimateMah(sensorsNow)
            val design = sensorsNow.designMah
            if (fg != null && design != null && design > 0.0) fg * 100.0 / design else null
        } else null
        val healthText = when {
            measuredHealthPct != null && measuredHealthPct > 100.0 ->
                "100% (${englishText(batteryHealth())})"
            measuredHealthPct != null -> "${String.format(Locale.US, "%.1f", measuredHealthPct)}% (${englishText(batteryHealth())})"
            estimatedHealthPct != null && estimatedHealthPct > 100.0 -> "100% (${englishText(batteryHealth())})"
            estimatedHealthPct != null -> "estimated ${String.format(Locale.US, "%.1f", estimatedHealthPct)}% (${englishText(batteryHealth())})"
            else -> englishText(batteryHealth())
        }
        val tempRounded = (ThermalDisplaySnapshotStore.read(this).batteryTempC ?: sensorsNow.batteryTempC ?: stickyTempC)?.let { formatTemperature(it) } ?: "—"
        batRows += RogRow("Capacity kernel: $capacityText")
        batRows += RogRow("Design capacity: $designCapacityText")
        batRows += RogRow("Charge level: $levelText")
        batRows += RogRow("Status: ${sensorsNow.status ?: englishText(batteryStatus())}")
        batRows += RogRow("Current: $currentText")
        batRows += RogRow("Voltage: $voltageText")
        batRows += RogRow("Power: $powerText")
        batRows += RogRow("Health: $healthText")
        batRows += RogRow("Temperature: $tempRounded")

        val sysRows = mutableListOf<RogRow>()
        val effLoad = d.loadAverage?.takeIf { it.isNotBlank() }?.also { lastSystemLoadAvg = it } ?: lastSystemLoadAvg
        val effEntropy = d.entropy?.takeIf { it.isNotBlank() }?.also { lastSystemEntropy = it } ?: lastSystemEntropy
        val effWg = d.wireguardVersion?.takeIf { it.isNotBlank() }?.also { lastSystemWireguard = it } ?: lastSystemWireguard
        val compactKernel = run {
            val rel = d.kernelRelease?.trim()?.takeIf { it.isNotEmpty() }
            val fullVer = d.kernelVersion?.trim()?.takeIf { it.isNotEmpty() }
            val buildVer = fullVer?.let {
                val idx = it.indexOf("#")
                if (idx >= 0) it.substring(idx).trim() else null
            }
            listOfNotNull(rel, buildVer).joinToString("\n").ifBlank {
                DisplayText.kernelSummary(d.kernelVersion, d.kernelRelease).orEmpty()
            }
        }
        val effKernel = compactKernel.takeIf { it.isNotBlank() }?.also { lastSystemKernel = it } ?: lastSystemKernel
        effLoad?.let { sysRows += RogRow("Loadavg: $it") }
        entropyLabel(effEntropy)?.let { sysRows += RogRow(it) }
        if (d.uptime != "—") sysRows += RogRow("Uptime: ${d.uptime}")
        sysRows += RogRow("Deep sleep: ${deepSleepDetail()}")
        effWg?.let { sysRows += RogRow("Wireguard version: $it") }
        // ROG menampilkan satu baris kernel dari /proc/version. Baris rilis, build, dan compiler dihapus (duplikasi).
        effKernel?.let { sysRows += RogRow("Kernel: $it") }

        // Update only the card whose displayed data changed. CPU frequency changes no
        // longer force all five dashboard cards to be torn down and rebuilt each second.
        val cpuLoad = d.cpuCores.mapNotNull { it.loadPercent }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        (dashboardContent.findViewWithTag<TextView>("dashboard_cpu_header"))?.text = "CPU${cpuLoad?.let { "  $it%" } ?: ""}"
        (dashboardContent.findViewWithTag<TextView>("dashboard_gpu_header"))?.text = "GPU${d.gpuLoad?.let { "  $it%" } ?: ""}"
        fillRogRows("dashboard_cpu", cpuRows, { rogCpuGrid(d.cpuCores) }, d.cpuCores.joinToString(",") { "${it.index}:${it.mhz}:${it.online}" } + "|" + cpuLoad)
        fillRogRows("dashboard_gpu", emptyList(), { rogGpuPanel(d) }, listOf(d.gpuMhz, d.gpuMinMhz, d.gpuMaxMhz, d.gpuLoad, d.gpuModel, d.gpuGles).joinToString("|"))
        fillRogRows("dashboard_memory", emptyList(), { rogMemoryPanel(d) }, listOf(d.ramUsedMb, d.ramTotalMb, d.zramUsedMb, d.zramTotalMb).joinToString("|"))
        fillRogRows("dashboard_battery", batRows, null)
        fillRogRows("dashboard_system", sysRows, null)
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

    private fun fillRogRows(tag: String, rows: List<RogRow>, gridFactory: (() -> LinearLayout)?, extraSignature: String = "") {
        val box = dashboardContent.findViewWithTag<LinearLayout>(tag) ?: return
        val signature = rows.joinToString("\u0000") { "${it.text}:${it.bold}:${it.gapTop}" } + "\u0001" + extraSignature
        if (dashboardCardSignatures[tag] == signature) return
        // Build the desired state off-tree. If the structure is stable (the normal telemetry
        // path), update TextViews/ProgressBars in place and keep the attached hierarchy intact.
        val kvMatches = rows.map { r -> kvMultiLineRegex.matchEntire(r.text.replace("  ·  ", " • ").replace(" · ", " • ")) }
        val builtRows = rows.map { rogRowView(it) }
        val sharedLabelStop = if (kvMatches.count { it != null } >= 2) {
            val maxPx = kvMatches.indices.mapNotNull { i ->
                val m = kvMatches[i] ?: return@mapNotNull null
                val tv = builtRows[i] as? TextView ?: return@mapNotNull null
                tv.paint.measureText(m.groupValues[1].trim())
            }.maxOrNull() ?: 0f
            (maxPx + dp(16)).toInt().coerceAtMost(dp(215))
        } else 0
        val sharedValStop = if (sharedLabelStop > 0) sharedLabelStop + dp(14) else 0
        val views = mutableListOf<View>()
        gridFactory?.invoke()?.let { views += it }
        rows.forEachIndexed { idx, _ ->
            val v = builtRows[idx]
            val m = kvMatches[idx]
            if (sharedLabelStop > 0 && m != null && v is TextView) {
                val key = m.groupValues[1].trim()
                val valText = m.groupValues[2].trim().ifEmpty { "—" }
                val ssb = android.text.SpannableStringBuilder().append(key).append('\t').append(':').append('\t').append(valText)
                ssb.setSpan(android.text.style.TabStopSpan.Standard(sharedLabelStop), 0, ssb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(android.text.style.TabStopSpan.Standard(sharedValStop), 0, ssb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(android.text.style.LeadingMarginSpan.Standard(0, sharedValStop), 0, ssb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                v.text = ssb
            }
            views += v
        }
        if (rows.isEmpty() && gridFactory == null) views += rogRowView(RogRow("Waiting for telemetry…"))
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

    // ROG: "Entropy: avail/pool (xx,xx% available)" dengan format angka locale Indonesia.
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
        return "${rogDurationText(ms / 1000L)} ($pct%)"
    }

    private fun readKernelVersion(): String? = try {
        java.io.File("/proc/version").readText().trim().takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    private class RogRow(val text: String, val bold: Boolean = false, val gapTop: Boolean = false)

    // ROG card: header tab on the top edge, dark card with accent stroke, rows inside.
    private fun rogDashboardCard(
        parent: LinearLayout,
        title: String,
        icon: Int,
        tag: String,
        onClick: (() -> Unit)? = null,
        footer: ((LinearLayout) -> Unit)? = null,
        referenceStyle: Boolean = false,
        showChevron: Boolean = true,
        topMarginDp: Int = 16
    ): LinearLayout {
        val frame = FrameLayout(this)
        parent.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(topMarginDp) })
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
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    rogGlassBackground(14),
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(0x36081018)
                    }
                ))
                addView(ImageView(this@MainActivity).apply {
                    val drawable = this@MainActivity.getDrawable(icon)?.mutate()
                    drawable?.setTint(0xFFF5FFF6.toInt())
                    setImageDrawable(drawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            headerRow.addView(iconTile, LinearLayout.LayoutParams(dp(42), dp(42)))
            val titleText = TextView(this).apply {
                text = title; this.tag = "${tag}_header"; textSize = 16f
                setTextColor(0xFFF5F5F5.toInt()); setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(12), 0, 0, 0)
            }
            headerRow.addView(titleText, LinearLayout.LayoutParams(0, -2, 1f))
            if (showChevron) {
                headerRow.addView(TextView(this).apply {
                    text = "›"; textSize = 28f; gravity = Gravity.CENTER
                    setTextColor(0xBFFFFFFF.toInt())
                }, LinearLayout.LayoutParams(dp(24), dp(42)))
            }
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

    private fun rogRowView(row: RogRow): TextView = TextView(this).apply {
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

    // ROG CPU detail: individual CPU0..CPU7 cells (four columns), then one
    // compact line per cluster. This preserves per-core visibility without repeating rows.
    private fun rogCpuGrid(cores: List<DashboardCpuCore>): LinearLayout {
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
            val freqs = members.mapNotNull { it.mhz }.distinct().sorted()
            val mhz = when {
                freqs.isEmpty() -> "—"
                freqs.size == 1 -> freqs.first().toString()
                else -> "${freqs.first()}–${freqs.last()}"
            }
            "$name $mhz"
        }
        if (summaryText.isNotBlank()) root.addView(TextView(this).apply {
            text = summaryText + " MHz"
            textSize = 12f; setTextColor(0xDFFFFFFF.toInt())
            gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(4))
        }, LinearLayout.LayoutParams(-1, -2))
        return root
    }

    private fun rogGpuPanel(d: DeviceDashboardSnapshot): LinearLayout {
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

    private fun rogMemoryPanel(d: DeviceDashboardSnapshot): LinearLayout {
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
                LiquidGlassUi.styleProgressBar(this, 8f, LiquidGlassUi.activeAccentColor, LiquidGlassUi.activeStrokeColor)
            }
            col.addView(track, LinearLayout.LayoutParams(-1, dp(10)))
            panel.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        memoryColumn("RAM", d.ramUsedMb, d.ramTotalMb)
        memoryColumn("ZRAM", d.zramUsedMb, d.zramTotalMb)
        return panel
    }

    private fun rogGlassActionButton(label: String, icon: Int, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(0xFFF5FFF6.toInt())
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(9), dp(18), dp(9))
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40)),
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(glassCornerRadiusDp.coerceIn(12, 40)).toFloat()
                setColor(0x28081018)
            }
        ))
        val iconDrawable = this@MainActivity.getDrawable(icon)?.mutate()
        iconDrawable?.setTint(0xFFF5FFF6.toInt())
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

    private val alignedKvRawCache = java.util.WeakHashMap<TextView, String>()
    private val kvLineRegex = Regex("^\\s*([A-Za-z0-9 ()/_.-]{1,36}):\\s+(.*)$")
    private val kvMultiLineRegex = Regex("^\\s*([A-Za-z0-9 ()/_.-]{1,36}):\\s+(.*)$", RegexOption.DOT_MATCHES_ALL)

    private fun measureLabelStop(tv: TextView, lines: List<String>): Int {
        val paint = tv.paint
        val maxLabelPx = lines.mapNotNull { kvLineRegex.matchEntire(it)?.groupValues?.get(1)?.trim() }
            .maxOfOrNull { paint.measureText(it) } ?: 0f
        return if (maxLabelPx > 0f) (maxLabelPx + dp(10)).toInt().coerceAtMost(dp(205)) else 0
    }

    private fun formatAlignedKv(tv: TextView, raw: String, forcedLabelStop: Int = 0): CharSequence {
        val normalized = raw
            .replace("  ·  ", " • ")
            .replace(" · ", " • ")
        val lines = normalized.split("\n")
        val kvMatches = lines.map { line -> kvLineRegex.matchEntire(line) }
        val matchCount = kvMatches.count { it != null }
        if (matchCount == 0 || (forcedLabelStop <= 0 && matchCount < 2)) return normalized
        val labelStop = if (forcedLabelStop > 0) forcedLabelStop else measureLabelStop(tv, lines)
        val valueStop = labelStop + dp(14)
        val ssb = android.text.SpannableStringBuilder()
        lines.forEachIndexed { idx, line ->
            if (idx > 0) ssb.append('\n')
            val start = ssb.length
            val m = kvMatches[idx]
            if (m != null) {
                val key = m.groupValues[1].trim()
                val valText = m.groupValues[2].trim().ifEmpty { "—" }
                ssb.append(key).append('\t').append(':').append('\t').append(valText)
                val end = ssb.length
                ssb.setSpan(android.text.style.TabStopSpan.Standard(labelStop), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(android.text.style.TabStopSpan.Standard(valueStop), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(android.text.style.LeadingMarginSpan.Standard(0, valueStop), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                ssb.append(line)
            }
        }
        return ssb
    }

    private fun setIfChanged(tv: TextView, value: String, forcedLabelStop: Int = 0) {
        val cacheKey = if (forcedLabelStop > 0) "$forcedLabelStop\u0000$value" else value
        if (alignedKvRawCache[tv] == cacheKey) return
        alignedKvRawCache[tv] = cacheKey
        tv.text = formatAlignedKv(tv, value, forcedLabelStop)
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
    private var glassPaletteIndex = 2
    private var glassTintPercent = 100
    private var glassBlurRadius = 4
    private var glassLiquidTintPercent = 13
    private var glassCornerRadiusDp = 23
    private var glassRefractionPercent = 68
    private var glassDepthPercent = 165
    private var glassRimLightPercent = GlassSettings.DEFAULT_RIM_LIGHT
    private var glassVibrancyPercent = 120
    private var glassOutlinePercent = 40
    private var glassShadowPercent = GlassSettings.DEFAULT_SHADOW
    private var glassShadowDp = GlassSettings.elevationDp(GlassSettings.DEFAULT_SHADOW)
    private var glassPerformanceMode = false
    private var glassBackdropMode = "system"
    private var glassCustomWallpaperPath = ""
    // Frosted = soft matte translucency; Liquid = AGSL lens refraction when supported.
    private var glassLiquidStyle = true
    private var glassSolidStyle = false
    private var glassIosStyle = true
    private var glassWindowBlurActive = false

    private fun readGlassEditorSettings() {
        val prefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
        glassTintPercent = prefs.getInt("glass_tint_percent", 100).coerceIn(20, 100)
        glassBlurRadius = prefs.getInt("glass_liquid_blur_dp", GlassSettings.DEFAULT_BLUR_DP).coerceIn(0, GlassSettings.MAX_BLUR_DP)
        glassLiquidTintPercent = prefs.getInt("glass_liquid_tint_percent", GlassSettings.DEFAULT_TINT).coerceIn(0, GlassSettings.MAX_TINT)
        glassCornerRadiusDp = prefs.getInt("glass_corner_radius", GlassSettings.DEFAULT_CORNER_RADIUS_DP).coerceIn(4, GlassSettings.MAX_CORNER_RADIUS_DP)
        glassRefractionPercent = prefs.getInt("glass_liquid_refraction", GlassSettings.DEFAULT_REFRACTION).coerceIn(0, GlassSettings.MAX_REFRACTION)
        glassDepthPercent = prefs.getInt("glass_liquid_depth", GlassSettings.DEFAULT_DEPTH).coerceIn(0, GlassSettings.MAX_DEPTH)
        glassRimLightPercent = prefs.getInt("glass_liquid_rim_light", GlassSettings.DEFAULT_RIM_LIGHT).coerceIn(0, GlassSettings.MAX_RIM_LIGHT)
        glassVibrancyPercent = prefs.getInt("glass_liquid_vibrancy", GlassSettings.DEFAULT_VIBRANCY).coerceIn(0, GlassSettings.MAX_VIBRANCY)
        glassShadowPercent = prefs.getInt("glass_liquid_shadow", GlassSettings.DEFAULT_SHADOW).coerceIn(0, GlassSettings.MAX_SHADOW)
        glassOutlinePercent = prefs.getInt("glass_outline_percent", 40).coerceIn(0, 100)
        LiquidGlassUi.activeCornerRadiusDp = glassCornerRadiusDp
        LiquidGlassUi.activeBlurDp = glassBlurRadius
        glassShadowDp = GlassSettings.elevationDp(glassShadowPercent)
        glassPerformanceMode = false
        glassBackdropMode = prefs.getString("backdrop_mode", "palette")?.takeIf { it == "custom" || it == "system" || it == "palette" } ?: "palette"
        glassCustomWallpaperPath = prefs.getString("backdrop_custom_path", "").orEmpty()
        glassLiquidStyle = true
        glassSolidStyle = false
        glassIosStyle = true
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

    private fun decodeWallpaperStream(input: InputStream): Bitmap? = RogBackdrop.decodeStream(this, input)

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

    private fun systemWallpaperId(): Int = try {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            WallpaperManager.getInstance(this).getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        } else 0
    } catch (_: Exception) { 0 }

    private fun readSystemWallpaperBitmap(tw: Int, th: Int): Bitmap? = RogBackdrop.readSystem(this, tw, th)

    private fun loadGlassBackdropSync(blurDp: Int): Triple<Bitmap, Bitmap, Boolean> {
        var bitmap: Bitmap? = null
        var systemAvailable = false
        try {
            val metrics = resources.displayMetrics
            val tw = metrics.widthPixels.coerceAtLeast(1)
            val th = metrics.heightPixels.coerceAtLeast(1)
            val mode = glassBackdropMode
            val customPath = glassCustomWallpaperPath
            val activePalette = activeGlassPalette()
            if (mode == "custom" && customPath.isNotBlank() && File(customPath).isFile) {
                File(customPath).inputStream().use { bitmap = decodeWallpaperStream(it) }
                bitmap = bitmap?.let { applyAdaptiveScrim(it) }
            } else if (activePalette.wallpaperResId != 0) {
                bitmap = decodeBundledWallpaper(activePalette.wallpaperResId)
            } else {
                bitmap = readSystemWallpaperBitmap(tw, th)
                if (bitmap != null) {
                    systemAvailable = true
                } else if (activePalette.wallpaperResId != 0) {
                    bitmap = decodeBundledWallpaper(activePalette.wallpaperResId)
                }
            }
        } catch (_: Exception) { }
        val base = bitmap ?: fallbackGlassBackdrop()
        val radiusPx = (blurDp.coerceIn(0, 30) * resources.displayMetrics.density).toInt()
        val blurred = try {
            blurGlassBitmap(base, radiusPx)
        } catch (_: Exception) { base }
        return Triple(base, blurred, systemAvailable && glassBackdropMode == "system")
    }

    private fun glassBackdropKey(
        mode: String = glassBackdropMode,
        customPath: String = glassCustomWallpaperPath,
        paletteResId: Int = activeGlassPalette().wallpaperResId,
        blurDp: Int = glassBlurRadius,
    ): String {
        val sysId = if (mode == "system") systemWallpaperId() else 0
        val modeKey = when (mode) {
            "custom" -> "custom:$customPath"
            "palette" -> "palette:$paletteResId"
            else -> "system:$sysId:pal:$paletteResId"
        }
        return "$modeKey:${blurDp.coerceIn(0, 30)}:${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}"
    }

    /**
     * Adaptive contrast for bright custom wallpapers: sample the mean luminance and, when the image is light,
     * lay a black scrim whose strength grows with brightness (0 below 0.45, capped at 55%) so white UI text stays readable.
     * Dark and mid-tone images are returned untouched.
     */
    private fun applyAdaptiveScrim(src: Bitmap): Bitmap = RogBackdrop.adaptiveScrim(src)

    private fun loadGlassBackdropAsync(blurDp: Int, completion: (() -> Unit)? = null, refreshActivity: Boolean = false) {
        val generation = glassBackdropGeneration.incrementAndGet()
        val mode = glassBackdropMode
        val customPath = glassCustomWallpaperPath
        val activePalette = activeGlassPalette()
        val key = glassBackdropKey(mode, customPath, activePalette.wallpaperResId, blurDp)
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
                } else if (activePalette.wallpaperResId != 0) {
                    bitmap = decodeBundledWallpaper(activePalette.wallpaperResId)
                } else {
                    bitmap = readSystemWallpaperBitmap(tw, th)
                    if (bitmap != null) {
                        systemAvailable = true
                    } else if (activePalette.wallpaperResId != 0) {
                        bitmap = decodeBundledWallpaper(activePalette.wallpaperResId)
                    }
                }
                if (bitmap == null) bitmap = fallbackGlassBackdrop()
                val base = bitmap!!
                val radiusPx = (blurDp.coerceIn(0, 30) * resources.displayMetrics.density).toInt()
                val blurred = blurGlassBitmap(base, radiusPx)
                if (generation == glassBackdropGeneration.get()) {
                    runOnUiThread {
                        // Do not manually recycle previous bitmaps: open dialogs/views may still draw them on the RenderThread.
                        glassBackdropBitmap = base
                        glassShaderBackdropBitmap = blurred
                        glassSystemWallpaperAvailable = systemAvailable && mode == "system"
                        try {
                            if (mode == "system" && !systemAvailable) window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                            else if (mode == "system") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                        } catch (_: Exception) { }
                        val previousKey = GlassBackdropMemory.key
                        GlassBackdropMemory.key = key
                        GlassBackdropMemory.base = base
                        GlassBackdropMemory.shader = blurred
                        GlassBackdropMemory.systemAvailable = glassSystemWallpaperAvailable
                        val root = findViewById<View>(android.R.id.content)?.let { (it as? android.view.ViewGroup)?.getChildAt(0) }
                        root?.background = glassAppBackground()
                        glassStudioPreviewUpdate?.invoke()
                        completion?.invoke()
                        if (refreshActivity && previousKey != key && glassStudioPreviewUpdate == null && !isFinishing && !isDestroyed) { carryTelemetryOver(); recreate() }
                    }
                } else {
                    // Let GC collect unreferenced superseded bitmaps safely without racing RenderThread.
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
        } else if (requestCode == 8321 && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                Thread {
                    val err = try {
                        val json = SettingsBackupManager.exportJson(this)
                        contentResolver.openOutputStream(uri, "w")?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: throw IllegalStateException("Storage provider did not open output stream")
                        null
                    } catch (e: Exception) { e }
                    runOnUiThread {
                        if (err == null) {
                            val label = SettingsBackupManager.defaultFileName()
                            SettingsBackupManager.setLastBackupLabel(this, label)
                            backupStatusLabelRef?.text = "Last backup: $label"
                            toast("Backup saved: $label")
                        } else {
                            toast("Backup failed: ${err.message}")
                        }
                    }
                }.start()
            }
        } else if (requestCode == 8322 && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                Thread {
                    val parsed = try {
                        val raw = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                            ?: throw IllegalStateException("Unable to read selected file")
                        Result.success(SettingsBackupManager.parseAndValidate(raw))
                    } catch (e: Exception) { Result.failure(e) }
                    runOnUiThread {
                        parsed.onFailure { toast("Invalid backup: ${it.message}") }
                        parsed.onSuccess { backup ->
                            val dlg = AlertDialog.Builder(this)
                                .setTitle("RESTORE SETTINGS")
                                .setMessage("${backup.summary}\n\nTotal keys: ${backup.totalKeys}\nCurrent settings will be replaced.")
                                .setNegativeButton("CANCEL", null)
                                .setPositiveButton("RESTORE") { _, _ ->
                                    val ok = SettingsBackupManager.applyBackup(this, backup)
                                    if (ok) {
                                        GlassBackdropMemory.base = null
                                        GlassBackdropMemory.shader = null
                                        GlassBackdropMemory.systemAvailable = false
                                        toast("Settings restored (${backup.totalKeys} keys)")
                                        recreate()
                                    } else {
                                        toast("Restore failed to save some preferences")
                                    }
                                }
                                .create()
                            dlg.show()
                            styleThemedAlertDialog(dlg)
                        }
                    }
                }.start()
            }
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

    private fun activeGlassPalette(): GlassPalette {
        val p = GLASS_PALETTES[glassPaletteIndex.coerceIn(0, GLASS_PALETTES.size - 1)]
        LiquidGlassUi.activeAccentColor = 0xFFF5FFF6.toInt()
        LiquidGlassUi.activeStrokeColor = p.selectedStroke
        return p
    }

    private fun readGlassPaletteIndex(): Int = try {
        getSharedPreferences("rog_ui", MODE_PRIVATE).getInt("glass_palette", GlassSettings.DEFAULT_PALETTE_INDEX)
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
        var textColorEnabled = themePrefs.getBoolean("theme_text_color_enabled", true)
        var textColor = themePrefs.getInt("theme_text_color", GlassSettings.DEFAULT_TEXT_COLOR)
        var palette = glassPaletteIndex
        var tint = glassLiquidTintPercent
        var blur = glassBlurRadius
        var cornerRadiusDp = glassCornerRadiusDp
        var refraction = glassRefractionPercent
        var depth = glassDepthPercent
        var rimLight = glassRimLightPercent
        var vibrancy = glassVibrancyPercent
        var outline = glassOutlinePercent
        var shadow = glassShadowPercent
        var performance = glassPerformanceMode
        var liquidStyle = glassLiquidStyle
        var solidStyle = false
        var frostedTint = glassTintPercent
        var backdropMode = glassBackdropMode
        val originalBackdropMode = glassBackdropMode
        val originalCustomWallpaperPath = glassCustomWallpaperPath
        var clearCustomWallpaperOnApply = false
        var studioChangesCommitted = false

        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(8)) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(8)) }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(root); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(root) } }
        val studioHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(16), dp(9))
            background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
            addView(text("GLASS STUDIO", 18f, 0xFFF5FFF6.toInt(), true))
            addView(text("SURFACE: LIQUID GLASS · OPTICAL MATERIAL", 10f, 0xFFD4E6DA.toInt()))
        }
        outer.addView(studioHeading, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(8) })
        outer.addView(text("AGSL lens refraction on Android 13+. Real-time iOS Liquid Glass material.", 9f, 0xFFBDD0C4.toInt()).apply {
            setPadding(dp(2), 0, dp(2), dp(6))
        })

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
        outer.addView(previewHost, LinearLayout.LayoutParams(-1, dp(148)).apply { topMargin = dp(10); bottomMargin = dp(10) })
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun updatePreview() {
            backdropMode = glassBackdropMode
            val bp = GLASS_PALETTES[palette.coerceIn(0, GLASS_PALETTES.lastIndex)]
            val metrics0 = resources.displayMetrics
            val tw0 = metrics0.widthPixels.coerceAtLeast(1)
            val th0 = metrics0.heightPixels.coerceAtLeast(1)
            val sourceLabel = when (backdropMode) {
                "custom" -> "Custom"
                "palette" -> bp.name
                else -> if (bp.wallpaperResId != 0) bp.name else "System Wallpaper"
            }
            glassStudioBackdropLabel?.text = "BACKDROP: $sourceLabel"
            preview.text = "LIVE PREVIEW\nROG MANAGER · iOS Liquid Glass\n$sourceLabel"
            val previewBmp = when (backdropMode) {
                "custom" -> glassBackdropBitmap
                "palette" -> if (bp.wallpaperResId != 0) decodeBundledWallpaper(bp.wallpaperResId) else glassBackdropBitmap
                else -> if (bp.wallpaperResId != 0) decodeBundledWallpaper(bp.wallpaperResId) else readSystemWallpaperBitmap(tw0, th0) ?: glassBackdropBitmap
            }
            previewWallpaper.setImageBitmap(previewBmp)
            if (android.os.Build.VERSION.SDK_INT >= 31 && blur > 0 && !performance) {
                previewWallpaper.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(blur).toFloat(), dp(blur).toFloat(), Shader.TileMode.CLAMP))
            } else if (android.os.Build.VERSION.SDK_INT >= 31) {
                previewWallpaper.setRenderEffect(null)
            }
            val previewBaseBmp = previewBmp?.takeIf { !it.isRecycled }
                ?: glassBackdropBitmap?.takeIf { !it.isRecycled }
                ?: fallbackGlassBackdrop()
            val previewSoftBmp = if (blur > 0 && !performance) {
                LiquidGlassUi.softBlurred(previewBaseBmp, blur)
            } else previewBaseBmp
            val metrics = resources.displayMetrics
            val previewTintColor = if (glassIosStyle) 0xFF1A1E24.toInt() else (bp.base.firstOrNull()?.or(0xFF000000.toInt()) ?: 0xFF10161E.toInt())
            preview.background = if (liquidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !performance) {
                LiquidGlassDrawable(
                    previewBaseBmp, previewSoftBmp,
                    metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
                    dp(cornerRadiusDp).toFloat(), tint, previewTintColor,
                    refraction, depth, rimLight, vibrancy, shadow, iosStyle = glassIosStyle
                )
            } else glassPreviewDrawable(palette, frostedTint, outline, cornerRadiusDp, false, false)
            miniGlass.background = if (liquidStyle && android.os.Build.VERSION.SDK_INT >= 33 && !performance) {
                LiquidGlassDrawable(
                    previewBaseBmp, previewSoftBmp,
                    metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
                    dp((cornerRadiusDp - 2).coerceAtLeast(4)).toFloat(), tint, previewTintColor,
                    refraction, depth, rimLight, vibrancy, shadow, iosStyle = glassIosStyle
                )
            } else glassPreviewDrawable(palette, frostedTint, outline, (cornerRadiusDp - 2).coerceAtLeast(4), false, false)
            preview.invalidate()
            miniGlass.invalidate()
            preview.elevation = dp(GlassSettings.elevationDp(shadow)).toFloat()
            miniGlass.elevation = dp(GlassSettings.elevationDp(shadow)).toFloat()
        }
        glassStudioPreviewUpdate = { updatePreview() }
        updatePreview()

        val backdropLabel = text("BACKDROP: ${if (backdropMode == "custom") "Custom Image" else "System Wallpaper"}", 11f, 0xFFE9F8EC.toInt(), true)
        glassStudioBackdropLabel = backdropLabel
        root.addView(backdropLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val chooseWallpaper = secondaryButton("Choose Wallpaper") { }
        chooseWallpaper.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
                startActivityForResult(Intent.createChooser(intent, "Choose wallpaper"), 8301)
            } catch (e: Exception) { toast("Image picker unavailable: ${e.message}") }
        }
        root.addView(chooseWallpaper, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        var selectedPaletteMode = backdropMode == "palette"
        fun wpButtonLabel(): String = when (backdropMode) {
            "custom" -> "WALLPAPER: Custom"
            "system" -> "WALLPAPER: System"
            else -> "WALLPAPER: ${GLASS_PALETTES[palette.coerceIn(0, GLASS_PALETTES.lastIndex)].name}"
        }
        val wpCount = GLASS_PALETTES.count { it.wallpaperResId != 0 }.coerceAtLeast(1)
        val paletteButton = secondaryButton(wpButtonLabel()) { }
        paletteButton.setOnClickListener {
            palette = if (backdropMode == "palette") (palette + 1) % wpCount else 0
            glassStudioPendingWallpaperPath?.let { File(it).delete() }
            glassStudioPendingWallpaperPath = null
            backdropMode = "palette"
            glassBackdropMode = "palette"
            glassCustomWallpaperPath = ""
            selectedPaletteMode = true
            clearCustomWallpaperOnApply = true
            paletteButton.text = wpButtonLabel()
            glassPaletteIndex = palette
            loadGlassBackdropAsync(blur, completion = { updatePreview() })
            updatePreview()
        }
        glassStudioWallpaperPicked = {
            backdropMode = "custom"
            selectedPaletteMode = false
            clearCustomWallpaperOnApply = false
            paletteButton.text = "WALLPAPER: Custom"
            updatePreview()
        }
        root.addView(paletteButton)

        // Single unified style: iOS Liquid Glass

        root.addView(text("TEXT COLORS", 13f, 0xFFE9F8EC.toInt(), true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val textColorButton = secondaryButton(
            if (textColorEnabled) "TEXT COLOR: ${RogTextTheme.hex(textColor)}" else "TEXT COLOR: ORIGINAL THEME"
        ) { }
        fun refreshTextColorPreview() {
            textColorButton.text = if (textColorEnabled) "TEXT COLOR: ${RogTextTheme.hex(textColor)}" else "TEXT COLOR: ORIGINAL THEME"
            preview.setTextColor(if (textColorEnabled) textColor else Color.WHITE)
        }
        textColorButton.setOnClickListener {
            val colorRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(6), dp(12), dp(6)) }
            val colorScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(colorRows); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(colorRows) } }
            val colorDialog = AlertDialog.Builder(this)
                .setTitle("Choose text color · ${RogTextTheme.presets.size} colors")
                .setView(colorScroll)
                .setNegativeButton("Original theme", null)
                .setNeutralButton("Custom HEX", null)
                .create()
            colorDialog.setOnShowListener {
                styleThemedAlertDialog(colorDialog, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C)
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
                        }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
            colorDialog.window?.setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
            /* Custom HEX is handled by the neutral action above. */
            return@setOnClickListener
        }
        root.addView(textColorButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        val resetTextColor = secondaryButton("RESET TEXT COLOR") { }
        resetTextColor.setOnClickListener { textColorEnabled = false; refreshTextColorPreview() }
        root.addView(resetTextColor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        liquidStyle = true
        solidStyle = false
        val liquidSliders = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val frostedSliders = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        fun syncSurfaceUi() {
            liquidStyle = true
            solidStyle = false
            liquidSliders.visibility = View.VISIBLE
            frostedSliders.visibility = View.GONE
            updatePreview()
        }

        var updateBackdropBlur: (() -> Unit)? = null
        fun addSetting(host: LinearLayout, label: String, max: Int, initial: Int, suffix: String, defaultValue: Int, changed: (Int) -> Unit) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val value = text("$label: $initial$suffix", 11f, 0xFFE9F8EC.toInt(), true)
            line.addView(value, LinearLayout.LayoutParams(0, -2, 1f))
            val reset = TextView(this).apply {
                text = "↻"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xFFE9F8EC.toInt())
                setPadding(dp(12), dp(2), dp(4), dp(2)); isClickable = true; isFocusable = true
            }
            line.addView(reset, LinearLayout.LayoutParams(dp(42), dp(32)))
            host.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            val bar = SeekBar(this).apply {
                this.max = max; progress = initial
                LiquidGlassUi.styleSeekBar(this, LiquidGlassUi.activeAccentColor, LiquidGlassUi.activeStrokeColor)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        value.text = "$label: $progress$suffix"
                        changed(progress)
                        updatePreview()
                        if (label == "Blur" || label == "Backdrop blur") loadGlassBackdropAsync(blur, completion = { updatePreview() })
                        updateBackdropBlur?.invoke()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            host.addView(bar)
            reset.setOnClickListener { bar.progress = defaultValue }
        }

        addSetting(liquidSliders, "Blur", GlassSettings.MAX_BLUR_DP, blur, " dp", GlassSettings.DEFAULT_BLUR_DP) { blur = it; LiquidGlassUi.activeBlurDp = it }
        addSetting(liquidSliders, "Tint", GlassSettings.MAX_TINT, tint, "%", GlassSettings.DEFAULT_TINT) { tint = it }
        addSetting(liquidSliders, "Corner radius", GlassSettings.MAX_CORNER_RADIUS_DP, cornerRadiusDp, " dp", GlassSettings.DEFAULT_CORNER_RADIUS_DP) { cornerRadiusDp = it.coerceIn(4, GlassSettings.MAX_CORNER_RADIUS_DP); LiquidGlassUi.activeCornerRadiusDp = cornerRadiusDp }
        addSetting(liquidSliders, "Refraction", GlassSettings.MAX_REFRACTION, refraction, "%", GlassSettings.DEFAULT_REFRACTION) { refraction = it }
        addSetting(liquidSliders, "Depth", GlassSettings.MAX_DEPTH, depth, "%", GlassSettings.DEFAULT_DEPTH) { depth = it }
        addSetting(liquidSliders, "Rim light", GlassSettings.MAX_RIM_LIGHT, rimLight, "%", GlassSettings.DEFAULT_RIM_LIGHT) { rimLight = it }
        addSetting(liquidSliders, "Vibrancy", GlassSettings.MAX_VIBRANCY, vibrancy, "%", GlassSettings.DEFAULT_VIBRANCY) { vibrancy = it }
        addSetting(liquidSliders, "Shadow", GlassSettings.MAX_SHADOW, shadow, "%", GlassSettings.DEFAULT_SHADOW) { shadow = it }
        liquidSliders.setPadding(dp(12), dp(10), dp(12), dp(12))
        liquidSliders.background = android.graphics.drawable.LayerDrawable(arrayOf(
            rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40)),
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(glassCornerRadiusDp.coerceIn(12, 40)).toFloat()
                setColor(0x2E081018)
            }
        ))
        root.addView(liquidSliders, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Pure Liquid Glass mode: Frosted Glass controls removed.
        syncSurfaceUi()
        performance = false

        val dialog = AlertDialog.Builder(this).setView(outer).setNegativeButton("Cancel", null).setPositiveButton("Apply", null).create()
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
            styleThemedAlertDialog(dialog, fullHeight = true, scrimAlpha = 0x52)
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
                glassCornerRadiusDp = cornerRadiusDp.coerceIn(4, 40)
                LiquidGlassUi.activeCornerRadiusDp = glassCornerRadiusDp
                LiquidGlassUi.activeBlurDp = glassBlurRadius
                glassRefractionPercent = refraction
                glassDepthPercent = depth
                glassRimLightPercent = rimLight
                glassVibrancyPercent = vibrancy
                glassOutlinePercent = outline
                glassShadowPercent = shadow
                glassShadowDp = GlassSettings.elevationDp(shadow)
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
                } else if (selectedPaletteMode) {
                    glassCustomWallpaperPath = ""
                    backdropMode = "palette"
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
                    .putInt("glass_corner_radius", glassCornerRadiusDp)
                    .putInt("glass_liquid_refraction", refraction)
                    .putInt("glass_liquid_depth", depth)
                    .putInt("glass_liquid_rim_light", rimLight)
                    .putInt("glass_liquid_vibrancy", vibrancy)
                    .putInt("glass_tint_percent", frostedTint)
                    .putInt("glass_blur_radius", blur)
                    .putInt("glass_outline_percent", outline)
                    .putInt("glass_liquid_shadow", shadow)
                    .putInt("glass_shadow_dp", GlassSettings.elevationDp(shadow))
                    .putBoolean("glass_performance_mode", false)
                    .putBoolean("glass_ios_style", true)
                    .putBoolean("glass_liquid_style", glassLiquidStyle)
                    .putBoolean("glass_solid_style", false)
                    .putString("backdrop_mode", backdropMode)
                    .putString("backdrop_custom_path", glassCustomWallpaperPath)
                    .putBoolean("theme_text_color_enabled", textColorEnabled)
                    .putInt("theme_text_color", textColor)
                    .commit()
                if (!prefsSaved) {
                    toast("Unable to save Glass Studio settings")
                    return@setOnClickListener
                }
                if (clearCustomWallpaperOnApply && backdropMode != "custom") File(filesDir, "glass_custom_wallpaper.jpg").delete()
                GlassBackdropMemory.key = ""
                GlassBackdropMemory.base = null
                GlassBackdropMemory.shader = null
                GlassBackdropMemory.systemAvailable = false
                studioChangesCommitted = true
                dialog.dismiss()
                carryTelemetryOver() // Apply must not blank CPU/GPU/temperature/RAM values
                recreate()
            }
        }
        dialog.show()
        styleThemedAlertDialog(dialog, fullHeight = true, scrimAlpha = 0x52)
    }

    private fun liquidGlassDrawable(radiusDp: Int, tint: Int, refraction: Int, depth: Int, rimLight: Int, vibrancy: Int, shadow: Int = glassShadowPercent): android.graphics.drawable.Drawable {
        val contentBmp = glassBackdropBitmap?.takeIf { !it.isRecycled } ?: glassShaderBackdropBitmap?.takeIf { !it.isRecycled } ?: fallbackGlassBackdrop()
        val softBmp = glassShaderBackdropBitmap?.takeIf { !it.isRecycled } ?: contentBmp
        val metrics = resources.displayMetrics
        return LiquidGlassDrawable(
            contentBmp, softBmp, metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1),
            dp(radiusDp).toFloat(), tint, if (glassIosStyle) 0xFF1A1E24.toInt() else 0xFF10161E.toInt(),
            refraction, depth, rimLight, vibrancy, shadow, iosStyle = glassIosStyle
        )
    }

    private fun glassPreviewDrawable(paletteIndex: Int, tint: Int, outline: Int, radius: Int, liquid: Boolean = glassLiquidStyle, solid: Boolean = glassSolidStyle): android.graphics.drawable.Drawable {
        if (liquid && !solid && android.os.Build.VERSION.SDK_INT >= 33 && !glassPerformanceMode) {
            return liquidGlassDrawable(radius, glassLiquidTintPercent, glassRefractionPercent, glassDepthPercent, glassRimLightPercent, glassVibrancyPercent, glassShadowPercent)
        }
        val p = GLASS_PALETTES[paletteIndex.coerceIn(0, GLASS_PALETTES.lastIndex)]
        return glassSurfaceDrawable(p.card, p.cardStroke, radius, tint, outline, liquid, solid)
    }

    private fun paletteButtonLabel(preview: TextView, palette: Int, tint: Int, outline: Int, shadow: Int, liquid: Boolean, solid: Boolean = glassSolidStyle) {
        preview.background = glassPreviewDrawable(palette, tint, outline, 24, liquid, solid)
        preview.elevation = dp(GlassSettings.elevationDp(shadow)).toFloat()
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
            val minimumAlpha = if (liquid) 42 else 68
            val alpha = (maxOf(Color.alpha(color), minimumAlpha) * tint.coerceIn(15, 100) / 100).coerceIn(0, 145)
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
            liquidGlassDrawable(radius, glassLiquidTintPercent, glassRefractionPercent, glassDepthPercent, glassRimLightPercent, glassVibrancyPercent, glassShadowPercent)
        } else glassSurfaceDrawable(
            activeGlassPalette().card, activeGlassPalette().cardStroke, radius,
            glassTintPercent, glassOutlinePercent, glassLiquidStyle, glassSolidStyle
        )

    // Static blue-purple backdrop: one base gradient plus two soft radial glows. Drawn once, no blur, no animation.
    private fun decodeBundledWallpaper(resId: Int): Bitmap? = RogBackdrop.decodeBundled(this, resId)

    private fun glassAppBackground(): android.graphics.drawable.Drawable {
        val palette = activeGlassPalette()
        if (glassBackdropMode == "system" && glassSystemWallpaperAvailable && palette.wallpaperResId == 0 && palette.name == "System Wallpaper") {
            return ColorDrawable(Color.TRANSPARENT)
        }
        val customBmp = glassBackdropBitmap?.takeIf { !it.isRecycled }
        val image: Bitmap? = when {
            glassBackdropMode == "custom" && customBmp != null -> customBmp
            palette.wallpaperResId != 0 -> decodeBundledWallpaper(palette.wallpaperResId)
            glassBackdropMode == "system" -> glassBackdropBitmap ?: fallbackGlassBackdrop()
            else -> null
        }
        val layers = RogBackdrop.themeLayers(this, palette, image, if (glassWindowBlurActive) 84 else 100)
        if (palette.dots != 0) {
            layers += android.graphics.drawable.BitmapDrawable(resources, dotTile(palette.dots)).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
            }
        }
        return android.graphics.drawable.LayerDrawable(layers.toTypedArray())
    }

    /** Applies the active theme wallpaper backdrop with a subtle readability scrim and rounded glass border. */
    private fun applyThemedSheetBackdrop(
        view: View,
        radiusDp: Int = 30,
        allCorners: Boolean = false,
        scrimAlpha: Int = 0x44
    ) {
        val radiusPx = dp(radiusDp).toFloat()
        val isCompactDialog = radiusDp > 0
        val effBlur = glassBlurRadius.coerceAtLeast(10)
        val rawBg = if (isCompactDialog) {
            val wpBmp = glassBackdropBitmap?.takeIf { !it.isRecycled } ?: fallbackGlassBackdrop()
            val blurredWp = if (!glassPerformanceMode) LiquidGlassUi.softBlurred(wpBmp, effBlur) else wpBmp
            val palette = activeGlassPalette()
            val tintOverlay = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(0x42, Color.red(palette.base.firstOrNull() ?: 0xFF0E141C.toInt()), Color.green(palette.base.firstOrNull() ?: 0xFF0E141C.toInt()), Color.blue(palette.base.firstOrNull() ?: 0xFF0E141C.toInt())),
                    0x54060B12
                )
            )
            val rim = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = radiusPx
                setStroke(dp(1), 0x4EFFFFFF)
            }
            android.graphics.drawable.LayerDrawable(
                arrayOf(BitmapDrawable(resources, blurredWp).apply { gravity = Gravity.FILL }, tintOverlay, rim)
            )
        } else {
            val candidateBg = glassAppBackground()
            if (candidateBg is ColorDrawable && candidateBg.color == Color.TRANSPARENT) {
                val palette = activeGlassPalette()
                val wpBmp = glassBackdropBitmap?.takeIf { !it.isRecycled } ?: fallbackGlassBackdrop()
                val baseFill = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        scaledAlpha(palette.base.firstOrNull() ?: 0xFF0E141C.toInt(), 92),
                        0xEB0A0F16.toInt()
                    )
                )
                android.graphics.drawable.LayerDrawable(
                    arrayOf(BitmapDrawable(resources, wpBmp).apply { gravity = Gravity.FILL }, baseFill)
                )
            } else candidateBg
        }
        val lightScrimAlpha = if (isCompactDialog) 0x22 else (scrimAlpha * 0.42f).toInt().coerceIn(0, 0x2E)
        val scrim = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb((lightScrimAlpha * 0.75f).toInt().coerceIn(0, 255), 0x08, 0x0D, 0x14),
                Color.argb(lightScrimAlpha, 0x05, 0x09, 0x0E)
            )
        )
        val layered = android.graphics.drawable.LayerDrawable(arrayOf(rawBg, scrim))
        // Strip screen-sized BitmapDrawable intrinsic/minimum dimensions so wrap-content AlertDialogs never stretch fullscreen.
        view.background = object : android.graphics.drawable.DrawableWrapper(layered) {
            override fun getIntrinsicWidth(): Int = -1
            override fun getIntrinsicHeight(): Int = -1
            override fun getMinimumWidth(): Int = 0
            override fun getMinimumHeight(): Int = 0
        }
        val radii = if (allCorners) {
            floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx)
        } else {
            floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
        }
        view.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, outline: android.graphics.Outline) {
                val bottom = if (allCorners) v.height else v.height + radiusPx.toInt()
                outline.setRoundRect(0, 0, v.width, bottom, radiusPx)
            }
        }
        view.clipToOutline = true
        if (Build.VERSION.SDK_INT >= 23) {
            view.foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadii = radii
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), 0x52FFFFFF)
            }
        }
    }

    /** Themes an AlertDialog with the active wallpaper backdrop and optionally expands it full-screen. */
    private fun styleThemedAlertDialog(
        dialog: AlertDialog,
        fullHeight: Boolean = false,
        radiusDp: Int = 24,
        scrimAlpha: Int = 0x56
    ) {
        applyDialogTextTheme(dialog)
        activeGlassPalette()
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.let { tv ->
                if (tv.tag != "rog_glass_heading" && !tv.text.isNullOrBlank()) {
                    tv.tag = "rog_glass_heading"
                    tv.layoutParams = (tv.layoutParams as? LinearLayout.LayoutParams)?.apply {
                        width = LinearLayout.LayoutParams.WRAP_CONTENT
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    } ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    tv.setPadding(dp(16), dp(8), dp(18), dp(8))
                    tv.setTextColor(0xFFF5FFF6.toInt())
                    tv.background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                    tv.elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
                }
            }
        }
        listOf(
            AlertDialog.BUTTON_POSITIVE to true,
            AlertDialog.BUTTON_NEGATIVE to false,
            AlertDialog.BUTTON_NEUTRAL to false
        ).forEach { (which, isPositive) ->
            dialog.getButton(which)?.let { btn ->
                LiquidGlassUi.styleDialogButton(btn, isPositive)
            }
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (fullHeight) {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                val params = attributes
                params.gravity = Gravity.BOTTOM
                attributes = params
            } else {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            }
            decorView.findViewById<View>(android.R.id.content)?.let { contentView ->
                applyThemedSheetBackdrop(
                    contentView,
                    radiusDp = if (fullHeight) 0 else radiusDp,
                    allCorners = !fullHeight,
                    scrimAlpha = scrimAlpha
                )
            }
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.38f)
            if (android.os.Build.VERSION.SDK_INT >= 31 && !glassPerformanceMode && glassBlurRadius > 0) {
                try {
                    addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    setBackgroundBlurRadius(dp(glassBlurRadius))
                } catch (_: Exception) { }
            }
        }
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

    private fun glassSelectedBackground(radius: Int = 22): android.graphics.drawable.Drawable {
        val palette = activeGlassPalette()
        val effRadius = glassCornerRadiusDp.coerceIn(10, 40)
        return android.graphics.drawable.LayerDrawable(arrayOf(
            rogGlassBackground(effRadius),
            LiquidGlassUi.activeGlowOverlay(dp(effRadius).toFloat(), dp(1), palette.selected, palette.selectedStroke)
        ))
    }

    private fun glassCard(parent: LinearLayout, radius: Int = 16): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rogGlassBackground(glassCornerRadiusDp)
        elevation = dp((glassShadowDp + 3).coerceAtMost(20)).toFloat()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        parent.addView(this)
    }

    private fun pageHeading(title: String, subtitle: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2), dp(6), dp(2), dp(14))
        val pill = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(18), dp(10))
            background = rogGlassBackground(glassCornerRadiusDp)
            elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
            addView(text(title, 22f, 0xFFF5FFF6.toInt(), true))
            addView(text(subtitle, 9f, 0xFFD4E6DA.toInt(), true))
        }
        addView(pill, LinearLayout.LayoutParams(-2, -2))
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
        background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7) }
    }

    private fun modeButton(mode: String, title: String, desc: String, action: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(8), dp(4), dp(8))
        minimumHeight = dp(94)
        tag = mode
        background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
        addView(text(title, 10f, LiquidGlassUi.activeAccentColor, true).apply {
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
                    setTextColor(if (active) 0xFFFFFFFF.toInt() else LiquidGlassUi.activeAccentColor)
                }
                (layout.getChildAt(1) as? TextView)?.setTextColor(if (active) 0xFFE9F8EC.toInt() else 0xFFB8C9BD.toInt())
            }
        }
    }

    private fun accentSpinner(tint: Int = LiquidGlassUi.activeAccentColor): LiquidGlassLoadingView =
        LiquidGlassLoadingView(this, showLabel = false, accentOverride = tint).apply {
            visibility = View.GONE
        }

    private fun toolRow(title: String, detail: String, actionLabel: String, spinnerOut: ((LiquidGlassLoadingView) -> Unit)? = null, action: () -> Unit): View =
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
            if (spinnerOut != null) {
                val sp = accentSpinner()
                spinnerOut(sp)
                addView(sp, LinearLayout.LayoutParams(dp(44), dp(18)).apply { marginEnd = dp(8) })
            }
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

        fun toggle(label: String, checked: Boolean): LiquidGlassToggle {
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
            val control = LiquidGlassToggle(this).apply {
                setCheckedImmediate(checked)
                contentDescription = englishText(label)
            }
            card.setOnClickListener { control.toggle() }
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
                .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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

        val optionsScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(layout); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(layout) } }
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
            .show().also { styleThemedAlertDialog(it, fullHeight = true, scrimAlpha = 0x52) }
    }

    private fun showBatteryHistory() = showBatteryHistory(0)

    private fun showBatteryHistory(initialTab: Int) {
        var activeTab = initialTab.coerceIn(0, 1) // 0 = Charging, 1 = Discharging
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val chargingTab = TextView(this).apply {
            text = "CHARGING"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val dischargingTab = TextView(this).apply {
            text = "DISCHARGING"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        tabRow.addView(chargingTab, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        tabRow.addView(dischargingTab, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        root.addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val histRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val histScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(histRoot)
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(histRoot) }
        }
        root.addView(histScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun styleTabButton(btn: TextView, selected: Boolean) {
            btn.setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xB3E8F0EC.toInt())
            btn.background = if (selected) rogGlassBackground(glassCornerRadiusDp) else null
            btn.alpha = if (selected) 1f else 0.72f
        }

        fun renderTab(tab: Int) {
            activeTab = tab
            styleTabButton(chargingTab, tab == 0)
            styleTabButton(dischargingTab, tab == 1)
            histRoot.removeAllViews()
            val blocks = if (tab == 0) sessionEngine.chargingHistoryBlocks() else sessionEngine.dischargingHistoryBlocks()
            val listToRender = if (blocks.isEmpty()) {
                listOf(if (tab == 0) "No charging session history yet." else "No discharging session history yet.")
            } else blocks

            listToRender.forEach { block ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = rogGlassBackground(glassCornerRadiusDp)
                    elevation = dp(4).toFloat()
                }
                val histTv = text("", 12f, 0xFFF2F7F4.toInt())
                histTv.text = formatAlignedKv(histTv, block)
                card.addView(histTv)
                histRoot.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
            val limitNote = text(
                "Retention limit: up to ${BatterySessionEngine.MAX_HISTORY} completed sessions per tab.",
                11f,
                0x99DDE8E2.toInt()
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(2), dp(4), dp(4))
            }
            histRoot.addView(limitNote, LinearLayout.LayoutParams(-1, -2))
            histScroll.scrollTo(0, 0)
        }

        var dialogRef: AlertDialog? = null
        chargingTab.setOnClickListener {
            renderTab(0)
            dialogRef?.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = "Reset Charging"
        }
        dischargingTab.setOnClickListener {
            renderTab(1)
            dialogRef?.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = "Reset Discharging"
        }

        renderTab(activeTab)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Battery Session History")
            .setView(root)
            .setNegativeButton(if (activeTab == 0) "Reset Charging" else "Reset Discharging") { _, _ ->
                val isChargingTab = activeTab == 0
                val title = if (isChargingTab) "Reset Charging History?" else "Reset Discharging History?"
                val msg = if (isChargingTab) {
                    "Clear current and completed charging session history?"
                } else {
                    "Clear current and completed discharging session history?"
                }
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(msg)
                    .setNegativeButton("Cancel") { _, _ -> showBatteryHistory(activeTab) }
                    .setPositiveButton("Reset") { _, _ ->
                        if (isChargingTab) {
                            sessionEngine.resetChargingHistory()
                            toast("Charging session history cleared")
                        } else {
                            sessionEngine.resetDischargingHistory()
                            toast("Discharging session history cleared")
                        }
                        showBatteryHistory(activeTab)
                    }
                    .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
            }
            .setPositiveButton("Close", null)
            .show()
        dialogRef = dialog
        styleThemedAlertDialog(dialog, fullHeight = true, radiusDp = 24, scrimAlpha = 0x58)
    }

    private fun formatTemperature(celsius: Double): String = TemperatureDisplay.format(this, celsius)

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

    private fun refreshRootSnapshot(showProgress: Boolean) {
        if (activityDestroyed || isFinishing || isDestroyed || !rootBusy.compareAndSet(false, true)) return
        lastRootPoll = System.currentTimeMillis()
        if (showProgress) {
            rootRefreshSpinner?.visibility = View.VISIBLE
            setIfChanged(moduleStatus, "Checking ROG backend and Fast Charging backend…")
            setIfChanged(rootStatus, en("Checking internal Root Engine…", "Checking internal Root Engine…"))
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
                val rootStr = englishText(when {
                    result.containsKey("error") ->
                        en("Root check failed: ${result["error"]}", "Root check failed: ${result["error"]}")
                    uid == "0" && engineReady ->
                        en("Root active • UID 0 • ${result["context"] ?: "SELinux context unavailable"}\nInternal Root Engine: ready", "Root active • UID 0 • ${result["context"] ?: "SELinux context unavailable"}\nInternal Root Engine: ready")
                    uid == "0" ->
                        en("Root active • UID 0 • Root Engine incomplete", "Root active • UID 0 • Root Engine incomplete")
                    else ->
                        en("Root not confirmed • UID ${uid ?: "?"}", "Root not confirmed • UID ${uid ?: "?"}")
                })
                val modStr = englishText(en("Internal ROG backend: ${result["rog_backend"] ?: "not found"}\nInternal Fast Charging backend: ${result["fc_backend"] ?: "not found"}", "Internal ROG backend: ${result["rog_backend"] ?: "not found"}\nInternal Fast Charging backend: ${result["fc_backend"] ?: "not found"}"))
                val sharedRootStop = measureLabelStop(moduleStatus, (rootStr + "\n" + modStr).split("\n"))
                setIfChanged(rootStatus, rootStr, sharedRootStop)
                setIfChanged(moduleStatus, modStr, sharedRootStop)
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
    private val fcSwitches = HashMap<String, LiquidGlassToggle>()
    private val fcCapChips = HashMap<Int, TextView>()
    private var fcCapChoice = 0 // 0 = Otomatis (kernel)
    private var fcCapKernelText: TextView? = null
    private var fcFormLoaded = false
    private var fcSyncingControls = false
    private var fcPendingClimitEnable = false
    private var fcClimitDirty = false
    private var fcLastSavedStop = "80"
    private var fcLastSavedResume = "70"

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
        val sw = LiquidGlassToggle(this)
        fcSwitches[key] = sw
        sw.setOnCheckedChangeListener { _, checked ->
            if (fcSyncingControls) return@setOnCheckedChangeListener
            when (key) {
                "cur" -> runBridge(listOf("fc_charge", if (checked) "on" else "off"), "FastCharging") {
                    refreshRootSnapshot(false)
                    FastChargingTileService.requestRefresh(this)
                }
                "climit" -> {
                    fcApplyClimit()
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
        val tv = text("Status: waiting for data", 11f, LiquidGlassUi.activeAccentColor).apply { setPadding(0, dp(8), 0, 0) }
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
            setTextColor(0xCCD9E8F0.toInt())
            background = rogGlassBackground(16)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
        })
        row.addView(primaryButton("APPLY", onApply).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = glassSelectedBackground(16)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(6); topMargin = 0 }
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
                    }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
            }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) } })
            fcStatusLine(c, "cur")
        }
        fcCard(page).also { c ->
            fcSwitchRow(c, "climit", "Charge Limit", "Stop and resume battery charging")
            fcInputRow(c, "stop", "Stop at (%) · 51–100", "%")
            fcInputRow(c, "resume", "Resume at (%) · 50 to below Stop", "%")
            listOfNotNull(fcInputs["stop"], fcInputs["resume"]).forEach { et ->
                et.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        if (!fcSyncingControls) fcClimitDirty = true
                    }
                })
            }
            val climitActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            }
            climitActions.addView(secondaryButton("CANCEL") {
                fcClimitDirty = false
                fcSyncingControls = true
                fcInputs["stop"]?.setText(fcLastSavedStop)
                fcInputs["resume"]?.setText(fcLastSavedResume)
                fcSyncingControls = false
                fcInputs["stop"]?.clearFocus()
                fcInputs["resume"]?.clearFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
                toast("Changes discarded")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) } })
            climitActions.addView(primaryButton("SAVE") {
                val stop = fcInputs["stop"]?.text?.toString()?.toIntOrNull()
                val res = fcInputs["resume"]?.text?.toString()?.toIntOrNull()
                if (stop == null || stop !in 51..100) {
                    toast("Stop threshold must be 51–100%")
                    return@primaryButton
                }
                if (res == null || res !in 50 until stop) {
                    toast("Resume threshold must be 50% and lower than Stop ($stop%)")
                    return@primaryButton
                }
                fcClimitDirty = false
                fcLastSavedStop = stop.toString()
                fcLastSavedResume = res.toString()
                fcInputs["stop"]?.clearFocus()
                fcInputs["resume"]?.clearFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
                fcApplyClimit()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(6) } })
            c.addView(climitActions)
            fcStatusLine(c, "climit")
        }
    }

    private fun fcFillForm(data: Map<String, String>) {
        fcPendingClimitEnable = false
        fcSyncingControls = true
        fcSwitches["cur"]?.isChecked = data["bridge_fc_cur_on"] == "1"
        fcSwitches["climit"]?.isChecked = data["bridge_fc_limit_on"] == "1"
        val srvStop = data["bridge_fc_limit_stop"]?.takeIf { it.toIntOrNull() != null } ?: "80"
        val srvRes = data["bridge_fc_limit_resume"]?.takeIf { it.toIntOrNull() != null } ?: "70"
        fcLastSavedStop = srvStop
        fcLastSavedResume = srvRes
        val editing = fcClimitDirty || fcInputs["stop"]?.hasFocus() == true || fcInputs["resume"]?.hasFocus() == true
        if (!editing) {
            if (fcInputs["stop"]?.text?.toString() != srvStop) fcInputs["stop"]?.setText(srvStop)
            if (fcInputs["resume"]?.text?.toString() != srvRes) fcInputs["resume"]?.setText(srvRes)
        }
        fcSyncingControls = false
    }

    private fun fcPickCapacity(mah: Int) {
        fcCapChoice = mah
        fcCapChips.forEach { (value, tv) ->
            val selected = value == mah
            tv.background = if (selected) glassSelectedBackground(14) else rogGlassBackground(14)
            tv.setTextColor(if (selected) Color.WHITE else 0xCCD9E8F0.toInt())
            tv.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun fcApplyClimit() {
        val on = fcSwitches["climit"]?.isChecked == true
        val stop = fcInputs["stop"]?.text?.toString()?.toIntOrNull()
        val res = fcInputs["resume"]?.text?.toString()?.toIntOrNull()
        if (on) {
            if (stop == null || stop !in 51..100) {
                fcSyncingControls = true
                fcSwitches["climit"]?.isChecked = false
                fcSyncingControls = false
                toast("Stop threshold must be 51–100%")
                return
            }
            if (res == null || res !in 50..(stop - 1)) {
                fcSyncingControls = true
                fcSwitches["climit"]?.isChecked = false
                fcSyncingControls = false
                toast("Resume threshold must be 50% and lower than Stop ($stop%)")
                return
            }
        }
        val safeStop = if (stop != null && stop in 51..100) stop else 80
        val safeRes = if (res != null && res in 50 until safeStop) res else 70.coerceAtMost(safeStop - 1).coerceAtLeast(50)
        fcPendingClimitEnable = false
        fcClimitDirty = false
        fcLastSavedStop = safeStop.toString()
        fcLastSavedResume = safeRes.toString()
        runBridge(listOf("fc_climit", "${if (on) 1 else 0}:$safeStop:$safeRes"), "Charge Limit") {
            refreshRootSnapshot(false)
        }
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
        val curStateNow = ap["cur_state"]
        val fcTileKey = "${curStateNow.orEmpty()}|${data["fc_boost_state"].orEmpty()}"
        if (fcTileKey != lastFcTileState) { lastFcTileState = fcTileKey; FastChargingTileService.requestRefresh(this) }
        val ownedNodes = ap["ult_owned_nodes"]?.toIntOrNull() ?: 0
        val ultReasonNow = ap["ult_reason"].orEmpty()
        val holdReasonsNow = ap["hold_reasons"].orEmpty()
        val isFullHoldNow = holdReasonsNow.contains("full")
        val isLimitHoldNow = data["bridge_fc_limit_on"] == "1" && (ap["hold"] == "1" || holdReasonsNow.contains("limit"))
        val curTxt = buildString {
            val boostState = data["fc_boost_state"].orEmpty()
            val thermalPaused = data["fc_thermal_paused"] == "1"
            val cclCur = data["fc_ccl_cur"].orEmpty()
            val cclMax = data["fc_ccl_max"].orEmpty()
            val pmicMc = data["fc_pmic_mc"]?.toLongOrNull()
            val quietMc = data["fc_quiet_mc"]?.toLongOrNull()
            val parts = mutableListOf<String>()
            if (cclCur.isNotBlank() && cclMax.isNotBlank()) parts += "CCL $cclCur/$cclMax"
            if (pmicMc != null && pmicMc > 0) parts += "PMIC ${TemperatureDisplay.format(this@MainActivity, pmicMc / 1000.0)}"
            if (quietMc != null && quietMc > 0) parts += "QUIET ${TemperatureDisplay.format(this@MainActivity, quietMc / 1000.0)}"
            val statusLine = when {
                curStateNow == "DISABLED" -> "Status: OFF • Default ROM/kernel"
                isFullHoldNow -> "Status: HOLD • Battery full (cutoff active)"
                isLimitHoldNow -> "Status: HOLD • Charge limit ${data["bridge_fc_limit_stop"] ?: "?"}%"
                curStateNow == "APPLIED" && boostState == "THERMAL_HOLD" -> {
                    val reasons = mutableListOf<String>()
                    val batC = ThermalDisplaySnapshotStore.read(this@MainActivity).batteryTempC ?: 0.0
                    if (batC >= 40.0) reasons += "BAT"
                    if (pmicMc != null && pmicMc >= 52000L) reasons += "PMIC"
                    if (quietMc != null && quietMc >= 46000L) reasons += "QUIET"
                    val why = if (reasons.isNotEmpty()) " (" + reasons.joinToString(", ") + ")" else ""
                    "Status: THERMAL HOLD$why"
                }
                curStateNow == "APPLIED" && boostState == "STANDBY" -> "Status: STANDBY • Waiting for charger"
                curStateNow == "APPLIED" -> if (thermalPaused) "Status: ACTIVE • Thermal paused" else "Status: ACTIVE"
                curStateNow == "ARMED" && ultReasonNow == "waiting_handshake" -> "Status: STANDBY • Waiting for handshake"
                curStateNow == "ARMED" && ultReasonNow == "waiting_for_hold_release" -> "Status: HOLD • Waiting for release"
                curStateNow == "ARMED" -> "Status: STANDBY • Waiting for charger"
                curStateNow == "REASSERTING" -> "Status: RE-ASSERTING • Re-applying"
                curStateNow == "UNSUPPORTED" -> "Status: UNSUPPORTED • No writable FCC node"
                curStateNow == "FAILED" -> "Status: FAILED • Rolled back safely"
                else -> "Status: NOT VERIFIED • Waiting backend"
            }
            append(statusLine)
            if (curStateNow == "APPLIED" && parts.isNotEmpty()) {
                val metaLabel = if (boostState == "THERMAL_HOLD") "Default ROM/kernel: " else "Telemetry: "
                append("\n" + metaLabel + parts.joinToString(" • "))
            }
        }
        fcStatus["cur"]?.let { setIfChanged(it, englishText(curTxt)) }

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
        fcStatus["climit"]?.let { setIfChanged(it, englishText("$climitTxt\nHold reasons: $reasonsTxt • daemon tick ${ap["tick_age"] ?: "N/A"} s ago")) }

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
        setIfChanged(fastStatus, englishText(if (data["fc_backend"] != "ready") {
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
            val temp = (ThermalDisplaySnapshotStore.read(this).batteryTempC ?: sensors.batteryTempC)?.let { formatTemperature(it) } ?: "N/A"
            // Baris "Measured" = pembacaan sensor. Baris "Configured" = nilai setting tersimpan, bukan hasil ukur.
            val fcOn = data["bridge_fc_cur_on"] == "1"
            val clOn = data["bridge_fc_limit_on"] == "1"
            val stop = data["bridge_fc_limit_stop"] ?: "?"
            val resume = data["bridge_fc_limit_resume"] ?: "?"
            val applied = fcApplied(data)
            val boostState = data["fc_boost_state"].orEmpty()
            val cclCur = data["fc_ccl_cur"].orEmpty()
            val cclMax = data["fc_ccl_max"].orEmpty()
            val pmicMc = data["fc_pmic_mc"]?.toLongOrNull()
            val quietMc = data["fc_quiet_mc"]?.toLongOrNull()
            val batC = ThermalDisplaySnapshotStore.read(this).batteryTempC ?: sensors.batteryTempC ?: 0.0
            val holdReasons = mutableListOf<String>()
            if (batC >= 40.0) holdReasons += "BAT"
            if (pmicMc != null && pmicMc >= 52000L) holdReasons += "PMIC"
            if (quietMc != null && quietMc >= 46000L) holdReasons += "QUIET"
            val holdLabel = if (holdReasons.isNotEmpty()) "HOLD (" + holdReasons.joinToString(", ") + ")" else "HOLD (cooldown)"
            val holdReasonsStr = applied["hold_reasons"].orEmpty()
            val ultReasonStr = applied["ult_reason"].orEmpty()
            val isFullHold = holdReasonsStr.contains("full")
            val isLimitHold = clOn && (applied["hold"] == "1" || holdReasonsStr.contains("limit"))
            val thermalMap = lastThermalRaw.lineSequence()
                .filter { '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            val disabledThermal = rogThermalSwitchRef?.isChecked == true || thermalMap["state"] == "on"
            val svcPairs = listOf(
                "mi_thermald" to thermalMap["mi_thermald"],
                "vendor.thermal-engine" to thermalMap["vendor_thermal_engine"],
                "thermal-engine" to thermalMap["thermald"],
            ).filter { it.second != null && it.second != "missing" && it.second != "not_present" }
            val targetSvcState = if (disabledThermal) "stopped" else "running"
            val matchingSvcs = svcPairs.filter { it.second == targetSvcState }.map { it.first }
            val halStatus = (thermalMap["vendor_thermal_hal"]?.takeIf { it.isNotBlank() } ?: "running").uppercase(Locale.US)
            val thermalLine = if (disabledThermal) {
                val names = if (matchingSvcs.isNotEmpty()) " (${matchingSvcs.joinToString(", ")})" else ""
                "Thermal: STOPPED$names\nHAL: $halStatus"
            } else {
                val names = if (matchingSvcs.isNotEmpty()) " (${matchingSvcs.joinToString(", ")})" else ""
                "Thermal: RUNNING$names\nHAL: $halStatus"
            }
            val fcState = when {
                isFullHold -> "HOLD • Battery full (cutoff active)"
                isLimitHold -> "HOLD • Charge limit $stop%"
                fcOn && boostState == "THERMAL_HOLD" -> holdLabel
                fcOn && boostState == "ACTIVE" -> "ACTIVE • Engine nodes read back"
                fcOn && boostState == "STANDBY" -> "STANDBY • Waiting for charger"
                applied["cur_state"] == "ARMED" && ultReasonStr == "waiting_handshake" -> "STANDBY • Waiting for handshake"
                applied["cur_state"] == "ARMED" && ultReasonStr == "waiting_for_hold_release" -> "HOLD • Waiting for release"
                applied["cur_state"] == "APPLIED" -> "ACTIVE • Engine nodes read back"
                applied["cur_state"] == "ARMED" -> "STANDBY • Waiting for charger"
                applied["cur_state"] == "DISABLED" -> "Default ROM/kernel"
                else -> "${applied["cur_state"] ?: "NOT VERIFIED"}"
            }
            val metaParts = mutableListOf<String>()
            if (cclCur.isNotBlank() && cclMax.isNotBlank()) metaParts += "CCL $cclCur/$cclMax"
            if (pmicMc != null && pmicMc > 0L) metaParts += "PMIC ${TemperatureDisplay.format(this, pmicMc / 1000.0)}"
            if (quietMc != null && quietMc > 0L) metaParts += "QUIET ${TemperatureDisplay.format(this, quietMc / 1000.0)}"
            val metaLabel = if (boostState == "THERMAL_HOLD") "Default ROM/kernel: " else "Telemetry: "
            val metaLine = (if (metaParts.isNotEmpty()) "\n" + metaLabel + metaParts.joinToString(" • ") else "") + "\n" + thermalLine
            val nowChargeLabel = when {
                isFullHold -> "Fully charged"
                isLimitHold && charging.equals("Not charging", ignoreCase = true) -> "Hold at $stop%"
                else -> charging
            }
            "STATUS: $nowChargeLabel • $current • $voltage • $watts • $temp\n" +
                "FastCharging: ${if (fcOn) "ON • $fcState" else "OFF • Default ROM/kernel"}\n" +
                "Charge Limit: ${if (clOn) "ON • $stop% stop • $resume% resume" else "OFF • saved $stop% → resume $resume%"}" +
                metaLine
        }))
    }

    private fun refreshRogTemperatureStats() {
        if (!::rogStatus.isInitialized || rogStatus.text.isNullOrBlank()) return
        val current = rogStatus.text.toString()
        if (!current.contains("Battery ") || !current.contains("CPU ") || !current.contains("GPU ")) return
        val shared = ThermalDisplaySnapshotStore.read(this)
        val battery = (shared.batteryTempC ?: latestSensors.batteryTempC)?.let { formatTemperature(it) } ?: "—"
        val th = shared.thermal
        val cpu = th.cpu?.nowC?.let { formatTemperature(it) } ?: "—"
        val gpu = th.gpu?.nowC?.let { formatTemperature(it) } ?: "—"
        val rawCurrent = alignedKvRawCache[rogStatus] ?: current
        val updated = rawCurrent.lineSequence().map { line ->
            when {
                line.startsWith("Temperature:") && line.contains("CPU ") && line.contains("GPU ") -> "Temperature: Battery $battery • CPU $cpu • GPU $gpu"
                line.startsWith("Battery ") && line.contains("CPU ") && line.contains("GPU ") -> "Battery $battery • CPU $cpu • GPU $gpu"
                else -> line
            }
        }.joinToString("\n")
        if (updated != rawCurrent) setIfChanged(rogStatus, updated)
    }

    private fun renderRog(data: Map<String, String>) {
        if (data["rog_backend"] != "ready") {
            applyRogModeSelection(null)
            setIfChanged(rogStatus, englishText("Internal ROG backend is not ready"))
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
        val cpuActualLines = dash.cpuCores.groupBy { it.cluster }.entries.joinToString("\n") { (cluster, cores) ->
            val cur = cores.firstOrNull { it.mhz != null }?.mhz?.toString() ?: "—"
            val max = cores.firstOrNull { it.maxMhz != null }?.maxMhz?.toString() ?: "—"
            "CPU $cluster: $cur / $max MHz"
        }.ifBlank { "CPU: Unavailable" }
        // A failed/empty GPU sysfs read during a mode transition keeps the last good line instead of "--/-- MHz · ".
        val gpuActual = if (dash.gpuMhz != null && dash.gpuMaxMhz != null) {
            "${dash.gpuMhz}/${dash.gpuMaxMhz}\u00A0MHz" + dash.gpuGovernor.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        } else lastGpuActual ?: "reading…"
        if (dash.gpuMhz != null && dash.gpuMaxMhz != null) lastGpuActual = gpuActual
        val sensorSnapshot = latestSensors
        val thermals = latestThermals
        val temp = "Battery ${(ThermalDisplaySnapshotStore.read(this).batteryTempC ?: sensorSnapshot.batteryTempC)?.let { formatTemperature(it) } ?: "—"}  ·  " +
            "CPU ${thermals.cpu?.nowC?.let { formatTemperature(it) } ?: "—"}  ·  " +
            "GPU ${thermals.gpu?.nowC?.let { formatTemperature(it) } ?: "—"}"
        setIfChanged(rogStatus, englishText(
            "Profile: $target\n" +
            "Apply: $applyText\n" +
            "$cpuActualLines\n" +
            "GPU: $gpuActual\n" +
            "Temperature: $temp"
        ))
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
        val isSystem: Boolean = false,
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
            if (netSwitcherStatus?.text.isNullOrBlank()) {
                netSwitcherStatus?.text = "Checking firewall status…"
            }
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
                    if (summary.startsWith("OK|") || summary.startsWith("DRIFT|")) {
                        cachedNetSwitcherBlocked = snapshot.blocked
                        cachedNetSwitcherSummary = summary
                        val blockedSerialized = snapshot.blocked.entries.joinToString("\n") { "${it.key}\t${it.value}" }
                        getSharedPreferences("rog_net_switcher_cache", Context.MODE_PRIVATE).edit()
                            .putString("last_status_display", display)
                            .putString("last_summary", summary)
                            .putString("last_blocked_map", blockedSerialized)
                            .apply()
                    }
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
        val blockedState = blocked.toMutableMap()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        var activeTab = "USER"
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val tabViews = mutableMapOf<String, TextView>()
        val search = EditText(this).apply {
            hint = "Search apps…"; setSingleLine(true); textSize = 13f
            setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
            setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(12)
        }
        root.addView(tabBar)
        root.addView(search, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(list); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(list) } }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val emptyView = TextView(this).apply {
            text = "No matching apps"
            textSize = 12f
            setTextColor(0xFFB8C9BD.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(24), dp(12), dp(24))
            visibility = View.GONE
        }
        list.addView(emptyView)

        data class RowRefs(
            val app: NetSwitcherApp,
            val view: View,
            val key: String,
            val action: TextView,
            val remove: TextView,
        )
        val rows = mutableListOf<RowRefs>()

        fun styleTabs() {
            val userCount = apps.count { !it.isSystem && blockedState[it.uid] != it.packageName }
            val sysCount = apps.count { it.isSystem && blockedState[it.uid] != it.packageName }
            val blkCount = apps.count { blockedState[it.uid] == it.packageName }
            val labels = mapOf("USER" to "USER APPS ($userCount)", "SYSTEM" to "SYSTEM APPS ($sysCount)", "BLOCKED" to "BLOCKED ($blkCount)")
            tabViews.forEach { (id, tv) ->
                val sel = activeTab == id
                tv.text = labels[id] ?: id
                tv.background = if (sel) glassSelectedBackground(10) else rogGlassBackground(10)
                tv.setTextColor(if (sel) LiquidGlassUi.activeAccentColor else 0xFFB8C9BD.toInt())
            }
        }

        fun updateRowState(r: RowRefs) {
            val owner = blockedState[r.app.uid]
            val isOwnerBlocked = owner == r.app.packageName
            val isSharedBlocked = owner != null && owner != r.app.packageName
            r.action.text = when {
                isOwnerBlocked -> "UNBLOCK"
                isSharedBlocked -> "BLOCKED"
                summary.startsWith("DRIFT|") -> "VERIFY"
                summary.startsWith("UNKNOWN|") -> "UNKNOWN"
                else -> "BLOCK"
            }
            r.action.setTextColor(if (isOwnerBlocked) 0xFFFFD7E2.toInt() else 0xFFFFFFFF.toInt())
            r.action.background = if (isOwnerBlocked) {
                android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0x66B83A5E, 0x557A203E)
                ).apply {
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), 0xBBFF88AA.toInt())
                }
            } else {
                rogGlassBackground(12)
            }
            r.action.isEnabled = !isSharedBlocked
            r.remove.visibility = View.GONE
        }

        val builtKeys = HashSet<String>()
        lateinit var buildRowForApp: (NetSwitcherApp) -> RowRefs

        fun applyFilters() {
            val q = search.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            var shown = 0
            apps.forEach { app ->
                val isBlk = blockedState[app.uid] == app.packageName
                val inTab = when (activeTab) {
                    "USER" -> !app.isSystem && !isBlk
                    "SYSTEM" -> app.isSystem && !isBlk
                    "BLOCKED" -> isBlk
                    else -> true
                }
                val keyLower = "${app.label} ${app.packageName}".lowercase(Locale.ROOT)
                val match = inTab && (q.isEmpty() || keyLower.contains(q))
                val uniqueKey = "${app.uid}|${app.packageName}"
                if (match) {
                    if (uniqueKey !in builtKeys) {
                        builtKeys.add(uniqueKey)
                        val r = buildRowForApp(app)
                        rows += r
                        list.addView(r.view)
                    }
                    shown++
                }
            }
            rows.forEach { r ->
                val isBlk = blockedState[r.app.uid] == r.app.packageName
                val inTab = when (activeTab) {
                    "USER" -> !r.app.isSystem && !isBlk
                    "SYSTEM" -> r.app.isSystem && !isBlk
                    "BLOCKED" -> isBlk
                    else -> true
                }
                val vis = inTab && (q.isEmpty() || r.key.contains(q))
                r.view.visibility = if (vis) View.VISIBLE else View.GONE
            }
            emptyView.visibility = if (shown == 0) View.VISIBLE else View.GONE
            styleTabs()
        }

        listOf("USER", "SYSTEM", "BLOCKED").forEachIndexed { idx, id ->
            val tv = TextView(this).apply {
                textSize = 9.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(9), dp(6), dp(9))
                maxLines = 1
                setOnClickListener {
                    activeTab = id
                    applyFilters()
                }
            }
            tabViews[id] = tv
            tabBar.addView(tv, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx > 0) marginStart = dp(5)
            })
        }

        val canQuickToggle = !summary.startsWith("UNKNOWN|") && !summary.startsWith("DRIFT|")
        fun handleAppAction(r: RowRefs) {
            val owner = blockedState[r.app.uid]
            val isOwnerBlocked = owner == r.app.packageName
            val isSharedBlocked = owner != null && owner != r.app.packageName
            if (!canQuickToggle || isSharedBlocked || !r.app.installed) {
                onSelect("${r.app.uid}|${r.app.packageName}")
                return
            }
            val nextAction = if (isOwnerBlocked) "net_unblock" else "net_block"
            r.action.isEnabled = false
            r.action.text = "…"
            runBridge(listOf(nextAction, r.app.uid.toString(), r.app.packageName), "Net Switcher") {
                if (isOwnerBlocked) blockedState.remove(r.app.uid) else blockedState[r.app.uid] = r.app.packageName
                rows.filter { it.app.uid == r.app.uid }.forEach { updateRowState(it) }
                applyFilters()
                refreshNetSwitcherStatus()
            }
        }

        buildRowForApp = { app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(7), dp(5), dp(7))
                background = rogGlassBackground(12)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            val icon = ImageView(this).apply {
                tag = app.packageName
                scaleType = ImageView.ScaleType.FIT_CENTER
                val cachedIcon = app.icon ?: AppListCache.peekIcon(app.packageName)
                if (cachedIcon != null) {
                    val d = try { cachedIcon.constantState?.newDrawable(resources)?.mutate() ?: cachedIcon } catch (_: Exception) { cachedIcon }
                    setImageDrawable(d)
                } else {
                    setImageDrawable(getDrawable(android.R.drawable.sym_def_app_icon))
                    if (app.installed) {
                        try {
                            netIconWorker.execute {
                                val loaded = AppListCache.getIcon(this@MainActivity, app.packageName, allowRootFallback = true) ?: return@execute
                                runOnUiThread {
                                    if (!activityDestroyed && !isFinishing && tag == app.packageName) {
                                        val d = try { loaded.constantState?.newDrawable(resources)?.mutate() ?: loaded } catch (_: Exception) { loaded }
                                        setImageDrawable(d)
                                    }
                                }
                            }
                        } catch (_: java.util.concurrent.RejectedExecutionException) { }
                    }
                }
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)))
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, dp(5), 0) }
            names.addView(TextView(this).apply { text = app.label; textSize = 13f; setTextColor(0xFFF5FFF6.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            names.contentDescription = "${app.label} · ${app.packageName}"
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            val action = TextView(this).apply {
                textSize = 9f; setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(9), dp(8), dp(9))
            }
            val remove = TextView(this).apply {
                text = "×"; textSize = 22f; setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER; setTextColor(0xFFFF5252.toInt())
                contentDescription = "Remove blocked app rule"
                setPadding(dp(8), 0, dp(8), 0)
            }
            val refs = RowRefs(app, row, "${app.label} ${app.packageName}".lowercase(Locale.ROOT), action, remove)
            action.setOnClickListener { handleAppAction(refs) }
            remove.setOnClickListener { handleAppAction(refs) }
            row.setOnClickListener { handleAppAction(refs) }
            updateRowState(refs)
            row.addView(action, LinearLayout.LayoutParams(-2, dp(36)))
            row.addView(remove, LinearLayout.LayoutParams(dp(38), dp(38)))
            refs
        }
        applyFilters()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { applyFilters() }
        })
        val appListDialog = AlertDialog.Builder(this).setTitle("App network access").setView(root)
            .setNegativeButton("CLOSE", null).create()
        appListDialog.show()
        styleThemedAlertDialog(appListDialog, fullHeight = true, scrimAlpha = 0x52)
    }

    private var cachedNetSwitcherApps: List<NetSwitcherApp> = emptyList()
    private var cachedNetSwitcherBlocked: Map<Int, String> = emptyMap()
    private var cachedNetSwitcherSummary: String = ""
    private var lastSystemLoadAvg: String? = null
    private var lastSystemEntropy: String? = null
    private var lastSystemWireguard: String? = null
    private var lastSystemKernel: String? = null
    private var netManageSpinner: LiquidGlassLoadingView? = null
    private var appProfilesSpinner: LiquidGlassLoadingView? = null
    private var deviceFakerSpinner: LiquidGlassLoadingView? = null
    private var engineActionSpinner: LiquidGlassLoadingView? = null
    private var restoreEngineSpinner: LiquidGlassLoadingView? = null
    private var debugReportSpinner: LiquidGlassLoadingView? = null

    private fun showNetSwitcherManager() {
        if (bridgeBusy.get()) { toast("Another root command is running"); return }
        if (!netSwitcherUiBusy.compareAndSet(false, true)) { toast("Net Switcher is already checking firewall status"); return }
        val netPrefs = getSharedPreferences("rog_net_switcher_cache", Context.MODE_PRIVATE)
        if (cachedNetSwitcherSummary.isBlank()) {
            val savedSummary = netPrefs.getString("last_summary", "") ?: ""
            if (savedSummary.startsWith("OK|") || savedSummary.startsWith("DRIFT|")) {
                cachedNetSwitcherSummary = savedSummary
                val savedMap = netPrefs.getString("last_blocked_map", "") ?: ""
                cachedNetSwitcherBlocked = savedMap.lineSequence().mapNotNull { line ->
                    val parts = line.split("\t", limit = 2)
                    val uid = parts.getOrNull(0)?.toIntOrNull()
                    val pkg = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (uid != null && pkg != null) uid to pkg else null
                }.toMap()
            }
        }
        val hasPersistedStatus = cachedNetSwitcherSummary.startsWith("OK|") || cachedNetSwitcherSummary.startsWith("DRIFT|")
        var loadingDialog: AlertDialog? = null
        val hasDiskAppCache = AppListCache.peek(this).isNotEmpty()
        val needsAppLoad = cachedNetSwitcherApps.isEmpty() && !hasDiskAppCache
        val mustCheckNow = !hasPersistedStatus || needsAppLoad
        netManageSpinner?.visibility = View.VISIBLE
        if (mustCheckNow) {
            val loadingMsg = if (!hasPersistedStatus) "Checking IPv4/IPv6 firewall status…" else "Loading app list…"
            val loadingCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                addView(accentSpinner().apply { visibility = View.VISIBLE }, LinearLayout.LayoutParams(dp(48), dp(18)))
                addView(text(loadingMsg, 13f, 0xFFF2F7F4.toInt()).apply {
                    setPadding(dp(14), 0, 0, 0)
                })
            }
            val loadingBody = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(8), dp(14), dp(12))
                addView(loadingCard, LinearLayout.LayoutParams(-1, -2))
            }
            loadingDialog = AlertDialog.Builder(this).setTitle("Net Switcher")
                .setView(loadingBody).setCancelable(false).create()
            loadingDialog.show()
            styleThemedAlertDialog(loadingDialog, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C)
        }
        Thread {
            val snapshot = if (hasPersistedStatus) {
                // Open immediately from cached verified status; no forced re-check on every open/close.
                NetSwitcherSnapshot(cachedNetSwitcherSummary, cachedNetSwitcherBlocked, "IPv4: cached", "IPv6: cached")
            } else {
                val fresh = readNetSwitcherStatus()
                if (fresh.summary.startsWith("OK|") || fresh.summary.startsWith("DRIFT|")) {
                    val blockedSerialized = fresh.blocked.entries.joinToString("\n") { "${it.key}\t${it.value}" }
                    netPrefs.edit()
                        .putString("last_summary", fresh.summary)
                        .putString("last_blocked_map", blockedSerialized)
                        .apply()
                }
                fresh
            }
            val summary = snapshot.summary
            val blocked = snapshot.blocked
            val installedApps = if (cachedNetSwitcherApps.isNotEmpty()) {
                cachedNetSwitcherApps.filter { it.installed }
            } else {
                AppListCache.get(this)
                    .asSequence()
                    .filter { it.uid >= 10000 && it.pkg != packageName }
                    .map { entry ->
                        NetSwitcherApp(
                            entry.uid,
                            entry.pkg,
                            entry.label,
                            installed = true,
                            icon = AppListCache.peekIcon(entry.pkg),
                            isSystem = entry.isSystem
                        )
                    }
                    .toList()
            }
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
                try { loadingDialog?.dismiss() } catch (_: Exception) { }
                netManageSpinner?.visibility = View.GONE
                netSwitcherUiBusy.set(false)
                cachedNetSwitcherApps = apps
                cachedNetSwitcherBlocked = blocked
                cachedNetSwitcherSummary = summary
                if (activityDestroyed || isFinishing) return@runOnUiThread
                val firewallUnknown = summary.startsWith("UNKNOWN|")
                if (!summary.startsWith("OK|") && !summary.startsWith("DRIFT|") && !firewallUnknown) {
                    AlertDialog.Builder(this)
                        .setTitle("Net Switcher unavailable")
                        .setMessage("${summary.substringAfter('|')}\n${snapshot.ipv4}\n${snapshot.ipv6}\n\nFirewall state is unknown. Check root access, iptables compatibility, and installed payload before changing rules.")
                        .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                    return@runOnUiThread
                }
                if (summary.contains("xtables_wait4=0") || summary.contains("xtables_wait6=0")) {
                    AlertDialog.Builder(this)
                        .setTitle("Net Switcher read-only")
                        .setMessage("The installed iptables/ip6tables pair does not support xtables lock waiting. Current rules can be inspected, but block/unblock/restore/cleanup are disabled to avoid racing Android netd.")
                        .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                    return@runOnUiThread
                }
                if (apps.isEmpty()) {
                    AlertDialog.Builder(this).setTitle("Net Switcher")
                        .setMessage("No eligible installed application UIDs were found.")
                        .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
                            cachedNetSwitcherSummary = ""
                            getSharedPreferences("rog_net_switcher_cache", Context.MODE_PRIVATE).edit()
                                .remove("last_summary").remove("last_blocked_map").apply()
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
                                .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                        } else {
                            AlertDialog.Builder(this)
                                .setTitle("Firewall status unknown")
                                .setMessage("Live firewall rules could not be verified. Blocking is disabled until the status parser can confirm the current rules.")
                                .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                        }
                        return@showNetSwitcherRows
                    }
                    if (savedOwner != null && savedOwner != app.packageName) {
                        AlertDialog.Builder(this)
                            .setTitle("Shared UID is already blocked")
                            .setMessage("${app.packageName} shares UID ${app.uid} with the saved firewall owner $savedOwner. The UID-level rule blocks all packages sharing it. Select the saved owner to unblock it; no action is offered here to avoid changing another package's rule.")
                            .setPositiveButton("OK", null).show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                        return@showNetSwitcherRows
                    }
                    if (!app.installed && isSavedBlocked) {
                        AlertDialog.Builder(this)
                            .setTitle("Remove stale firewall entry")
                            .setMessage("${app.packageName} is no longer installed, but its UID ${app.uid} is still recorded. Remove the saved rule for both IPv4 and IPv6?")
                            .setPositiveButton("UNBLOCK / CLEAN RULE") { _, _ -> runNetAction("net_unblock") }
                            .setNegativeButton("CANCEL", null)
                            .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
                    actionDialog.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                }
            }
        }.start()
    }

    private fun thermalStatusSummary(raw: String): String {
        if (raw.startsWith("Failed:")) return "Thermal status unavailable · root/backend check required"
        val values = raw.lineSequence().mapNotNull { line ->
            val i = line.indexOf('='); if (i > 0) line.substring(0, i) to line.substring(i + 1) else null
        }.toMap()
        val services = listOf(
            "mi_thermald" to (values["mi_thermald"] ?: "unknown"),
            "vendor.thermal-engine" to (values["vendor_thermal_engine"] ?: "unknown"),
            "thermald" to (values["thermald"] ?: "missing"),
            "thermal_factory" to (values["thermal_factory"] ?: "missing"),
        )
        val stopped = services.filter { it.second == "stopped" }.map { it.first }.toMutableList()
        val running = services.filter { it.second == "running" }.map { it.first }
        if (values["temp_state"] == "0" && values["state"] == "on") stopped.add("temp_state=0")
        val fcOwnedPause = values["fc_thermal_owner"] == "1" && values["state"] == "off" && stopped.isNotEmpty()
        val statusLine = when {
            values["state"] == "on" && stopped.isNotEmpty() -> "STOPPED: ${stopped.joinToString(", ")}"
            fcOwnedPause -> "STOPPED (by FastCharging): ${stopped.joinToString(", ")}"
            values["state"] == "partial" -> buildString {
                if (stopped.isNotEmpty()) append("STOPPED: ${stopped.joinToString(", ")}")
                if (running.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append("RUNNING: ${running.joinToString(", ")}")
                }
            }
            else -> "RUNNING: Default ROM/kernel"
        }
        val hal = (values["vendor_thermal_hal"] ?: "unknown").uppercase(Locale.US)
        val zoneSummary = "HAL: $hal · Zones ${values["thermal_zones_total"] ?: "?"} (${values["thermal_zones_protected"] ?: "?"} protected · ${values["thermal_zones_candidates_readonly"] ?: "?"} ro)"
        return "$statusLine\n$zoneSummary"
    }

    private fun requestThermalStatusRefresh(toggle: LiquidGlassToggle, statusView: TextView, quiet: Boolean = false) {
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
                if (raw.isNotBlank()) lastThermalRaw = raw
                val state = raw.lineSequence().firstOrNull { it.startsWith("state=") }?.substringAfter('=')
                toggle.setOnCheckedChangeListener(null)
                toggle.setCheckedImmediate(state == "on" || state == "partial")
                toggle.setOnCheckedChangeListener { _, checked ->
                    if (!toggle.isEnabled) return@setOnCheckedChangeListener
                    toggle.isEnabled = false
                    runBridge(listOf("rog_thermal_set", if (checked) "on" else "off"), "Disable Thermal") {
                        ThermalDisableTileService.requestRefresh(this)
                        requestThermalStatusRefresh(toggle, statusView)
                    }
                }
                toggle.isEnabled = state == "on" || state == "off" || state == "partial"
                val thStr = if (state == null) {
                    // One line only. thermalStatusSummary() already says "unavailable" for a failed read.
                    "Thermal status unavailable • root/backend check required (" + raw.trim().removePrefix("Failed:").trim().lineSequence().firstOrNull().orEmpty().take(80).ifBlank { "no response" } + ")"
                } else thermalStatusSummary(raw)
                val finalThStr = if (state == "partial") "Partial state detected • OFF remains available to restore the saved original services.\n" + thStr else thStr
                setIfChanged(statusView, finalThStr)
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
            committed && r.kind == ModeApplyKind.APPLIED -> "$mode applied"
            committed && r.kind == ModeApplyKind.PARTIAL && r.headline.contains("kernel overrides", true) -> "$mode limited (CPU dynamic)"
            committed && r.kind == ModeApplyKind.PARTIAL -> "$mode applied (partial)"
            committed -> "$mode committed (unconfirmed)"
            else -> {
                val failedPol = Regex("policy[0-9]+").find(detail + " " + output)?.value
                if (failedPol != null) "$mode failed ($failedPol)" else "$mode failed"
            }
        }
    }

    private fun appLabelOrPackage(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)).toString().ifBlank { pkg }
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
            return "$mode applied"
        }
        if (action == "rog_profile_set") {
            val pkg = args.getOrNull(1).orEmpty()
            val mode = when (args.getOrNull(2)?.lowercase(Locale.ROOT)) {
                "battery" -> "Battery"
                "balance" -> "Balance"
                "gaming" -> "Performance"
                else -> args.getOrNull(2).orEmpty()
            }
            return "${if (pkg.isBlank()) "App" else appLabelOrPackage(pkg)} · $mode"
        }
        if (action == "rog_profile_del") {
            val pkg = args.getOrNull(1).orEmpty()
            return "${if (pkg.isBlank()) "App" else appLabelOrPackage(pkg)} · Profile removed"
        }
        if (action == "rog_thermal_set" && raw.startsWith("OK|")) {
            return if (args.getOrNull(1)?.equals("on", true) == true) {
                "Disable Thermal ON verified · HAL/kernel protection untouched."
            } else {
                "Disable Thermal OFF verified · original services restored · HAL/kernel untouched."
            }
        }
        ActionResultFormatter.structuredOk(raw, ::appLabelOrPackage)?.let { return it }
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
                android.util.Log.w("RogManager", "ROG mode QS refresh request failed", e)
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
                val timeoutSec = if (args.firstOrNull() == "rog_set") 35L else 20L
                if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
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
                val needsModal = result.startsWith("Failed:") ||
                    result.startsWith("Unsupported on this device") ||
                    result.contains("applied partially", ignoreCase = true)
                if (needsModal) {
                    AlertDialog.Builder(this)
                        .setTitle(englishText(if (result.startsWith("Unsupported on this device")) "$title · unsupported" else title))
                        .setMessage(englishText(result))
                        .setPositiveButton(en("OK", "OK"), null)
                        // Dismiss (OK, back, or tap outside) always completes the action; otherwise a Disable
                        // Thermal switch could stay disabled and stale when the dialog was closed by tapping outside.
                        .setOnDismissListener { onComplete?.invoke() }
                        .show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
                } else {
                    toast(englishText(result).replace('\n', ' ').trim().take(140).ifBlank { "$title done" })
                    onComplete?.invoke()
                }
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
                styleThemedAlertDialog(dialog, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C)
            }
    }

    private fun showAppProfiles() {
        appProfilesSpinner?.visibility = View.VISIBLE
        Thread {
            val output = bridgeRead(listOf("rog_profile_list"))
            runOnUiThread {
                appProfilesSpinner?.visibility = View.GONE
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
                    setPadding(0, dp(8), 0, dp(8))
                }
                val profileSearch = EditText(this).apply {
                    hint = "Search installed apps or existing identities…"; setSingleLine(true); textSize = 12f
                    setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
                    setPadding(dp(12), dp(9), dp(12), dp(9)); background = rogGlassBackground(14)
                }
                body.addView(profileSearch, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(9) })
                val profileRows = mutableListOf<Pair<View, String>>()
                val profileCardByPkg = LinkedHashMap<String, View>()
                entries.forEach { item ->
                    val pkg = item[0]
                    val mode = item[1]
                    val label = appLabel(pkg)
                    val card = toolkitAppCard(pkg, label, "${en("Mode", "Mode")}: ${profileModeLabel(mode).uppercase(Locale.ROOT)}") {
                        showProfileActions(pkg, mode) { updatedMode ->
                            val card = profileCardByPkg[pkg]
                            if (updatedMode.isBlank()) {
                                (card?.parent as? ViewGroup)?.removeView(card)
                                profileCardByPkg.remove(pkg)
                            } else {
                                val labels = (card as? ViewGroup)?.getChildAt(1) as? ViewGroup
                                (labels?.getChildAt(1) as? TextView)?.text =
                                    "${en("Mode", "Mode")}: ${profileModeLabel(updatedMode).uppercase(Locale.ROOT)}"
                            }
                        }
                    }
                    profileRows.add(card to "$label $pkg".lowercase(Locale.ROOT))
                    profileCardByPkg[pkg] = card
                    body.addView(card)
                }
                // Installed apps that match the query but have no profile yet; tapping one adds a profile for it.
                val profiledPackages = entries.map { it[0] }.toSet()
                val installedApps by lazy { launcherApps() }
                val installedMatches = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                // Keep result views attached and reuse them while typing. Rebuilding this
                // container on every keystroke caused visible layout flashes on mid-range devices.
                val installedResultCards = LinkedHashMap<String, View>()
                body.addView(installedMatches)
                profileSearch.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        val q = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        profileRows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }
                        val matches = if (q.length >= 2) installedApps.filter { (pkg, label) ->
                            pkg !in profiledPackages &&
                                (label.lowercase(Locale.ROOT).contains(q) || pkg.lowercase(Locale.ROOT).contains(q))
                        }.take(12) else emptyList()
                        val visiblePackages = matches.map { it.first }.toSet()
                        installedResultCards.forEach { (pkg, card) ->
                            card.visibility = if (pkg in visiblePackages) View.VISIBLE else View.GONE
                        }
                        matches.forEach { (pkg, label) ->
                            val card = installedResultCards.getOrPut(pkg) {
                                toolkitAppCard(pkg, label, en("No profile yet · tap to add", "No profile yet · tap to add")) {
                                    showModeChoice(en("Mode for $label", "Mode for $label")) { mode ->
                                        val rowCard = installedResultCards[pkg]
                                        val labels = (rowCard as? ViewGroup)?.getChildAt(1) as? ViewGroup
                                        (labels?.getChildAt(1) as? TextView)?.text =
                                            "${en("Mode", "Mode")}: ${profileModeLabel(mode).uppercase(Locale.ROOT)}"
                                        runBridgeQuiet(listOf("rog_profile_set", pkg, mode)) { ok, message ->
                                            if (ok) toast("Saved")
                                            else {
                                                (labels?.getChildAt(1) as? TextView)?.text = en("No profile yet · tap to add", "No profile yet · tap to add")
                                                toast("Not saved: $message")
                                            }
                                        }
                                    }
                                }.also { installedMatches.addView(it) }
                            }
                            card.visibility = View.VISIBLE
                        }
                    }
                })
                body.addView(secondaryButton(en("＋ Add application", "＋ Add application")) { addAppProfileFlow() })
                body.addView(secondaryButton(en("⚙ Profile settings", "⚙ Profile settings")) { showProfileConfig() })
                showToolkitSheet(en("App Profiles", "App Profiles"), body)
            }
        }.start()
    }

    private fun showProfileActions(pkg: String, currentMode: String, onModeChanged: (String) -> Unit = {}) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        body.addView(text(pkg, 10f, 0xFFB8C9BD.toInt()))
        listOf("battery" to "BATTERY", "balance" to "BALANCE", "gaming" to "PERFORMANCE").forEach { (mode, label) ->
            body.addView(secondaryButton("${if (currentMode.equals(mode, true)) "✓  " else ""}$label") {
                runBridge(listOf("rog_profile_set", pkg, mode), "App Profile") {
                    onModeChanged(mode)
                    // Stay on this App Profile detail sheet and refresh the active checkmark.
                    showProfileActions(pkg, mode, onModeChanged)
                }
            })
        }
        body.addView(secondaryButton("Remove profile") {
            AlertDialog.Builder(this).setTitle("Remove profile?")
                .setMessage(pkg).setNegativeButton(en("Cancel", "Cancel"), null)
                .setPositiveButton("Remove") { _, _ ->
                    runBridge(listOf("rog_profile_del", pkg), "App Profile") {
                        onModeChanged("")
                        showAppProfiles()
                    }
                }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
                val appIcon = if (installed) AppListCache.getIcon(this@MainActivity, pkg) else null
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
            addView(text("›", 24f, LiquidGlassUi.activeAccentColor, true))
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
                try { if (Build.VERSION.SDK_INT >= 33) dialog.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) } catch (_: Exception) { }
                try { if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) } catch (_: Exception) { }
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
                if (onBack != null) onBack.invoke() else closeSheet()
                true
            } else false
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(20))
            applyThemedSheetBackdrop(this, radiusDp = 0, allCorners = false, scrimAlpha = 0x44)
        }
        val sheetHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(9), dp(18), dp(9))
            background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
            elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
            addView(text(englishText(title), 20f, 0xFFF5FFF6.toInt(), true))
        }
        sheet.addView(sheetHeading, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; clipToPadding = false; addView(body); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(body) } }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (onBack != null) {
            lateinit var backBtn: Button
            backBtn = secondaryButton("BACK TO LIST") {
                backBtn.isEnabled = false
                onBack.invoke()
            }
            sheet.addView(backBtn)
        }
        sheet.addView(secondaryButton("CLOSE") { closeSheet() })
        dialog.setContentView(sheet)
        // Configure window geometry, transparent background, dim, and disable platform animations
        // BEFORE dialog.show() so frame 1 never flashes the default opaque dialog background.
        val isSwap = previous != null && previous !== dialog && previous.isShowing
        dialog.window?.apply {
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
            val params = attributes
            params.gravity = Gravity.BOTTOM
            params.dimAmount = 0f
            attributes = params
        }
        // Apply text theme before first draw to avoid late color repaint flicker.
        applyDialogTextTheme(dialog)
        sheet.alpha = 1f
        sheet.translationY = 0f
        dialog.show()
        if (Build.VERSION.SDK_INT >= 33) {
            dialog.window?.let {
                backCallback = OnBackInvokedCallback { if (onBack != null) onBack.invoke() else closeSheet() }
                try { dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback!!) } catch (_: Exception) {
                    try { dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback!!) } catch (_: Exception) { }
                }
            }
        }
        if (isSwap) {
            // Dismiss previous sheet only after the new sheet commits its first frame.
            sheet.post {
                if (previous.isShowing) {
                    try { previous.dismiss() } catch (_: Exception) { }
                }
            }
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
                val toastModeInit = when (kv["toast_mode"]?.lowercase(Locale.ROOT)) {
                    "off", "perf", "all" -> kv["toast_mode"]!!.lowercase(Locale.ROOT)
                    else -> when {
                        kv["toast"] != "1" -> "off"
                        kv["toast_all"] == "1" -> "all"
                        else -> "perf"
                    }
                }
                val defaultMode = kv["default"] ?: "off"
                val restoreMode = kv["restore"] ?: kv["sys"] ?: "balance"
                val body = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), 0, dp(10))
                }
                class SettingRow(val card: View, val detail: TextView, val sw: LiquidGlassToggle?)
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
                    var sw: LiquidGlassToggle? = null
                    if (checked != null) {
                        sw = LiquidGlassToggle(this).apply { setCheckedImmediate(checked); isClickable = false }
                        card.addView(sw)
                    } else card.addView(text("›", 23f, LiquidGlassUi.activeAccentColor, true))
                    val row = SettingRow(card, detailView, sw)
                    card.setOnClickListener { onClick?.invoke(row) }
                    return row
                }
                // Each change is applied in place: no result dialog, no second root read, and the
                // sheet is not rebuilt or switched back to the App Profiles list.
                fun saveSetting(row: SettingRow, key: String, value: String, apply: () -> Unit, revert: () -> Unit) {
                    apply()
                    runBridgeQuiet(listOf("rog_profile_cfg", key, value)) { ok, message ->
                        if (ok) toast("Saved") else { revert(); toast("Not saved: $message") }
                    }
                }
                var onState = on
                var toastModeState = toastModeInit
                var defaultState = defaultMode
                var restoreState = restoreMode
                fun toastModeLabel(m: String): String = when (m) {
                    "off" -> "OFF"
                    "all" -> "ALL MODES"
                    else -> "PERFORMANCE ONLY"
                }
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
                body.addView(settingCard("Profile toast", toastModeLabel(toastModeState)) { row ->
                    val dialog = Dialog(this)
                    val sheet = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(18), dp(22), dp(18), dp(20))
                        applyThemedSheetBackdrop(this, radiusDp = 0, allCorners = false, scrimAlpha = 0x4C)
                    }
                    val sheetHeading = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(9), dp(18), dp(9))
                        background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
                        elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
                        addView(text("Profile toast", 20f, 0xFFF5FFF6.toInt(), true))
                        addView(text("Choose when floating profile notifications appear.", 10.5f, 0xFFB8C9BD.toInt()))
                    }
                    sheet.addView(sheetHeading, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
                    val listWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    val options = listOf(
                        Triple("off", "Off", "Never show profile switching or restore notifications"),
                        Triple("perf", "Performance only", "Show only when entering or exiting Performance mode (recommended)"),
                        Triple("all", "All modes", "Show for Battery, Balance, and Performance mode changes")
                    )
                    options.forEach { (key, title, desc) ->
                        val selected = key == toastModeState
                        val optCard = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(16), dp(14), dp(16), dp(14))
                            background = if (selected) glassSelectedBackground(18) else rogGlassBackground(18)
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                            val txtCol = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                            txtCol.addView(text(title, 15f, 0xFFFFFFFF.toInt(), selected))
                            txtCol.addView(text(desc, 10f, 0xFFB8C9BD.toInt()))
                            addView(txtCol, LinearLayout.LayoutParams(0, -2, 1f))
                            if (selected) {
                                addView(text("ACTIVE", 10f, 0xFFFFFFFF.toInt(), true).apply {
                                    setPadding(dp(10), dp(4), dp(10), dp(4))
                                    background = rounded(0x38FFFFFF, 99)
                                })
                            }
                            setOnClickListener {
                                dialog.dismiss()
                                if (key != toastModeState) {
                                    val before = toastModeState
                                    saveSetting(row, "TOAST_MODE", key,
                                        apply = { toastModeState = key; row.detail.text = toastModeLabel(key) },
                                        revert = { toastModeState = before; row.detail.text = toastModeLabel(before) })
                                }
                            }
                        }
                        listWrap.addView(optCard)
                    }
                    val scroll = ScrollView(this).apply {
                        isVerticalScrollBarEnabled = false
                        clipToPadding = false
                        addView(listWrap)
                        setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(listWrap) }
                    }
                    sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
                    sheet.addView(secondaryButton(en("Cancel", "Cancel")) { dialog.dismiss() }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
                    })
                    dialog.setContentView(sheet)
                    dialog.setCancelable(true)
                    dialog.setCanceledOnTouchOutside(true)
                    dialog.window?.apply {
                        setWindowAnimations(0)
                        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                        setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
                        val params = attributes
                        params.gravity = Gravity.BOTTOM
                        params.dimAmount = 0f
                        attributes = params
                    }
                    applyDialogTextTheme(dialog)
                    dialog.show()
                }.card)
                body.addView(settingCard("Restore mode", profileModeLabel(restoreState).uppercase(Locale.ROOT)) { row ->
                    pickProfileMode("Mode when app exits", listOf("battery", "balance", "gaming"), restoreState) { m ->
                        val before = restoreState
                        saveSetting(row, "RESTORE", m,
                            apply = { restoreState = m; row.detail.text = profileModeLabel(m).uppercase(Locale.ROOT) },
                            revert = { restoreState = before; row.detail.text = profileModeLabel(before).uppercase(Locale.ROOT) })
                    }
                }.card)
                val infoCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    background = rogGlassBackground(18)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) }
                    addView(text("Settings Overview", 11.5f, 0xFFE9F8EC.toInt(), true).apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                    })
                    val infoLines = listOf(
                        "• Automatic profiles: Automatically applies the assigned performance mode when a profiled application enters the foreground.",
                        "• Default app mode: Fallback mode for applications without an individual profile. When set to OFF, unprofiled applications keep the currently active mode.",
                        "• Profile toast: Controls when compact floating profile notifications (2.5 seconds) are shown — Off disables them completely, Performance only shows them solely when entering or exiting Performance mode (recommended for quiet daily multitasking), and All modes shows them for Battery, Balance, and Performance transitions.",
                        "• Restore mode: Target mode restored after a profiled application is closed.",
                        "• Exclusions: Home launchers and ROG MANAGER are excluded from all three automatic profile modes and will not trigger switching or restoration when opened."
                    )
                    infoLines.forEachIndexed { idx, line ->
                        addView(text(line, 9.5f, 0xFFB8C9BD.toInt()).apply {
                            setLineSpacing(dp(2).toFloat(), 1.12f)
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                                if (idx < infoLines.lastIndex) bottomMargin = dp(5)
                            }
                        })
                    }
                }
                body.addView(infoCard)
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
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(20))
            applyThemedSheetBackdrop(this, radiusDp = 0, allCorners = false, scrimAlpha = 0x4C)
        }
        val sheetHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(9), dp(18), dp(9))
            background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
            elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
            addView(text(englishText(title), 20f, 0xFFF5FFF6.toInt(), true))
        }
        sheet.addView(sheetHeading, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
        val listWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        modes.forEach { mode ->
            val selected = mode.equals(current, ignoreCase = true)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = if (selected) glassSelectedBackground(18) else rogGlassBackground(18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                addView(text(profileModeLabel(mode), 15f, 0xFFFFFFFF.toInt(), selected), LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) {
                    addView(text("ACTIVE", 10f, 0xFFFFFFFF.toInt(), true).apply {
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        background = rounded(0x38FFFFFF, 99)
                    })
                }
                setOnClickListener {
                    dialog.dismiss()
                    onPick(mode)
                }
            }
            listWrap.addView(row)
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; addView(listWrap); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(listWrap) } }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        sheet.addView(secondaryButton(en("Cancel", "Cancel")) { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
        })
        dialog.setContentView(sheet)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
            val params = attributes
            params.gravity = Gravity.BOTTOM
            params.dimAmount = 0f
            attributes = params
        }
        applyDialogTextTheme(dialog)
        dialog.show()
    }

    private fun showModeChoice(title: String, onPick: (String) -> Unit) {
        showChoiceList(title, listOf(
            Pair("battery", en("Battery", "Battery")),
            Pair("balance", en("Balance", "Balance")),
            Pair("gaming", en("Performance", "Performance"))
        ), confirmLabel = "Save", subtitles = mapOf(
            "battery" to "Low power",
            "balance" to "Daily use",
            "gaming" to "Max response"
        ), onSave = onPick)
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
        "iq16" to "iQOO 16",
        "iq15u" to "iQOO 15 Ultra",
        "honor8p" to "Honor Magic 8 Pro 5G",
        "honorPower" to "Honor Power",
        "honorWin" to "Honor Win",
        "huawei70p" to "HUAWEI Mate 70 Pro",
        "huawei70rs" to "HUAWEI Mate 70 RS Ultimate Design",
        "pura80u" to "HUAWEI Pura 80 Ultra",
        "iphduo" to "iPhone Duo",
        "iph18pm" to "iPhone 18 Pro Max",
        "iph17pm" to "iPhone 17 Pro Max",
        "iph16pm" to "iPhone 16 Pro Max"
    )

    private fun spoofBrandOf(model: String): String {
        val m = model.trim()
        return when {
            m.startsWith("iPhone", ignoreCase = true) -> "Apple"
            m.startsWith("ROG Phone", ignoreCase = true) -> "ASUS"
            m.startsWith("Honor", ignoreCase = true) -> "Honor"
            m.startsWith("HUAWEI", ignoreCase = true) -> "HUAWEI"
            m.startsWith("iQOO", ignoreCase = true) -> "iQOO"
            m.startsWith("OnePlus", ignoreCase = true) -> "OnePlus"
            m.startsWith("OPPO", ignoreCase = true) -> "OPPO"
            m.startsWith("POCO", ignoreCase = true) -> "POCO"
            m.startsWith("REDMI", ignoreCase = true) -> "REDMI"
            m.startsWith("RedMagic", ignoreCase = true) -> "RedMagic"
            m.startsWith("Samsung", ignoreCase = true) || m.startsWith("Galaxy", ignoreCase = true) -> "Samsung"
            m.startsWith("vivo", ignoreCase = true) -> "vivo"
            m.startsWith("Xiaomi", ignoreCase = true) -> "Xiaomi"
            else -> "Other"
        }
    }

    private fun pickSpoofProfile(pkg: String, onSaved: ((String) -> Unit)? = null) {
        val all = spoofProfiles()
        val grouped = all.groupBy { spoofBrandOf(it.second) }.toSortedMap(naturalLabelComparator)
        fun applyProfile(id: String) {
            runBridge(listOf("rog_spoof_add", pkg, id), "Device Faker") {
                val model = all.firstOrNull { it.first == id }?.second ?: id
                if (onSaved != null) {
                    onSaved(model)
                } else {
                    showSpoofProfiles()
                }
            }
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val expandedPanels = mutableMapOf<String, LinearLayout>()
        val brandArrows = mutableMapOf<String, TextView>()
        grouped.forEach { (brand, models) ->
            val brandCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = rogGlassBackground(14)
                isClickable = true
                isFocusable = true
            }
            val titleTv = text("$brand (${models.size})", 14f, 0xFFF5FFF6.toInt(), true)
            val arrowTv = text("▾", 16f, 0xBFFFFFFF.toInt(), true)
            brandCard.addView(titleTv, LinearLayout.LayoutParams(0, -2, 1f))
            brandCard.addView(arrowTv, LinearLayout.LayoutParams(-2, -2))
            brandArrows[brand] = arrowTv

            val modelsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(4), dp(6), dp(4), dp(8))
            }
            models.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(6))
                }
                pair.forEachIndexed { idx, (id, label) ->
                    val chip = Button(this).apply {
                        text = label
                        isAllCaps = false
                        textSize = 11.5f
                        setTextColor(0xFFF5FFF6.toInt())
                        background = glassSelectedBackground(12)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        setOnClickListener {
                            isEnabled = false
                            applyProfile(id)
                        }
                    }
                    row.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (idx == 1) leftMargin = dp(6)
                    })
                }
                if (pair.size == 1) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { leftMargin = dp(6) })
                }
                modelsBox.addView(row)
            }
            expandedPanels[brand] = modelsBox

            brandCard.setOnClickListener {
                val willExpand = modelsBox.visibility != View.VISIBLE
                expandedPanels.forEach { (b, panel) ->
                    val open = b == brand && willExpand
                    panel.visibility = if (open) View.VISIBLE else View.GONE
                    brandArrows[b]?.text = if (open) "▴" else "▾"
                }
            }
            body.addView(brandCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            body.addView(modelsBox, LinearLayout.LayoutParams(-1, -2))
        }
        showToolkitSheet(
            en("Choose device · ${appLabel(pkg)}", "Choose device · ${appLabel(pkg)}"),
            body,
            onBack = { showSpoofProfiles() }
        )
    }

    private fun addSpoofFlow() {
        showChoiceList(en("Choose an app for Device Faker", "Choose an app for Device Faker"), launcherApps(), confirmLabel = "Choose") { pkg -> pickSpoofProfile(pkg) }
    }

    private fun addAppProfileFlow() {
        showChoiceList(en("Choose an app for profile", "Choose an app for profile"), launcherApps(), confirmLabel = "Choose") { pkg ->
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
            try {
                if (launcherAppsCache == null) {
                    launcherAppsCache = AppListCache.launcherPairs(this)
                }
            } catch (_: Exception) { }
        }.apply { name = "rog-launcher-apps"; isDaemon = true; start() }
    }
    private fun computeLauncherApps(): List<Pair<String, String>> = AppListCache.launcherPairs(this)

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)).toString()
    } catch (e: Exception) {
        pkg
    }

    /** ROG-style searchable app picker with an explicit Save action. */
    private fun showChoiceList(title: String, items: List<Pair<String, String>>, confirmLabel: String = "Save", subtitles: Map<String, String> = emptyMap(), onSave: (String) -> Unit) {
        if (items.isEmpty()) {
            showMessage(title, "No selectable applications found")
            return
        }
        var selected = -1
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(20))
            applyThemedSheetBackdrop(this, radiusDp = 0, allCorners = false, scrimAlpha = 0x44)
        }
        val sheetHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(9), dp(18), dp(9))
            background = rogGlassBackground(glassCornerRadiusDp.coerceIn(12, 40))
            elevation = dp((glassShadowDp + 2).coerceAtMost(14)).toFloat()
            addView(text(englishText(title), 20f, 0xFFF5FFF6.toInt(), true))
        }
        sheet.addView(sheetHeading, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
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
        var saveButtonRef: Button? = null
        fun refreshSaveButtonState() {
            val btn = saveButtonRef ?: return
            val hasSelection = selected in items.indices
            btn.isEnabled = hasSelection
            btn.alpha = if (hasSelection) 1f else 0.72f
            btn.background = if (hasSelection) glassSelectedBackground(14) else rogGlassBackground(14)
            btn.setTextColor(if (hasSelection) 0xFFFFFFFF.toInt() else 0xB8E4F2E7.toInt())
        }
        items.forEachIndexed { index, item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(12), dp(13), dp(12))
                background = rogGlassBackground(18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
                tag = (item.second + " " + (subtitles[item.first] ?: item.first) + " " + item.first).lowercase(Locale.ROOT)
                // Net Switcher rows use a composite UID|package key. Resolve the real
                // installed package from that key so the picker shows the app icon just
                // like the + Add App Profile picker (which uses package-only keys).
                val iconPackage = item.first.substringAfter('|', item.first)
                val appIcon = AppListCache.getIcon(this@MainActivity, iconPackage)
                if (appIcon != null) addView(ImageView(this@MainActivity).apply {
                    setImageDrawable(appIcon); scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                })
                val labels = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(if (appIcon != null) dp(11) else 0, 0, dp(8), 0)
                    addView(text(item.second, 12f, 0xFFE9F8EC.toInt(), true))
                    addView(text(subtitles[item.first] ?: item.first, 9f, 0xFFB8C9BD.toInt()))
                }
                addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text("✓", 17f, LiquidGlassUi.activeAccentColor, true).apply { visibility = View.GONE; tag = "selected" })
                setOnClickListener {
                    if (selected == index) return@setOnClickListener
                    val prev = selected
                    selected = index
                    if (prev in cards.indices) {
                        cards[prev].background = rogGlassBackground(18)
                        cards[prev].getChildAt(cards[prev].childCount - 1).visibility = View.GONE
                    }
                    cards[selected].background = glassSelectedBackground(18)
                    cards[selected].getChildAt(cards[selected].childCount - 1).visibility = View.VISIBLE
                    refreshSaveButtonState()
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
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false; addView(body); setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(body) } }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        val cancel = secondaryButton(en("Cancel", "Cancel")) { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) }
        }
        val save = primaryButton(confirmLabel) {
            if (selected !in items.indices) {
                toast(en("Select an item first", "Select an item first"))
            } else {
                val value = items[selected].first
                dialog.dismiss()
                onSave(value)
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) } }
        saveButtonRef = save
        refreshSaveButtonState()
        footer.addView(cancel)
        footer.addView(save)
        sheet.addView(footer)
        dialog.setContentView(sheet)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)
            val params = attributes
            params.gravity = Gravity.BOTTOM
            params.dimAmount = 0f
            attributes = params
        }
        applyDialogTextTheme(dialog)
        dialog.show()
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
        deviceFakerSpinner?.visibility = View.VISIBLE
        Thread {
            val output = bridgeRead(listOf("rog_spoof_list"))
            runOnUiThread {
                deviceFakerSpinner?.visibility = View.GONE
                if (output.startsWith("Failed:")) {
                    showMessage("Device Faker", output)
                    return@runOnUiThread
                }
                val rows = parseSpoofRows(output)
                val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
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
                val fakerCardByPkg = LinkedHashMap<String, View>()
                val registeredPackages = rows.map { it.pkg }.toSet()
                val installedCatalog = launcherApps().filter { it.first !in registeredPackages }
                val searchResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                // Cache dynamic search cards by package. Do not detach/recreate the result
                // subtree for every TextWatcher callback; that produced the Device Faker flicker.
                val searchResultCards = LinkedHashMap<String, View>()
                val noMatches = text("No matching installed apps or Device Faker identities.", 11f, 0xFFB8C9BD.toInt()).apply { visibility = View.GONE }
                rows.forEach { row ->
                    val label = appLabel(row.pkg)
                    val card = toolkitAppCard(row.pkg, label, "${row.model}  ·  ${row.status}", row.installed) {
                        showSpoofRowActions(row, onUpdated = { updatedModel ->
                            val labels = (fakerCardByPkg[row.pkg] as? ViewGroup)?.getChildAt(1) as? ViewGroup
                            (labels?.getChildAt(1) as? TextView)?.text = "$updatedModel  ·  IDENTITY UPDATED"
                        }, onRemoved = {
                            val card = fakerCardByPkg.remove(row.pkg)
                            (card?.parent as? ViewGroup)?.removeView(card)
                        })
                    }
                    fakerCardByPkg[row.pkg] = card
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
                        val matches = if (q.isEmpty()) emptyList() else installedCatalog.filter { (pkg, label) ->
                            label.lowercase(Locale.ROOT).contains(q) || pkg.lowercase(Locale.ROOT).contains(q)
                        }.take(30)
                        val visiblePackages = matches.map { it.first }.toSet()
                        searchResultCards.forEach { (pkg, card) ->
                            card.visibility = if (pkg in visiblePackages) View.VISIBLE else View.GONE
                        }
                        matches.forEach { (pkg, label) ->
                            val card = searchResultCards.getOrPut(pkg) {
                                toolkitAppCard(pkg, label, "NOT CONFIGURED · Tap to add identity", true) {
                                    pickSpoofProfile(pkg)
                                }.also { searchResults.addView(it) }
                            }
                            card.visibility = View.VISIBLE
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

    private fun showSpoofRowActions(row: SpoofRow, onUpdated: (String) -> Unit = {}, onRemoved: () -> Unit = {}) {
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        actions.addView(secondaryButton(en("Change device model", "Change device model")) {
            pickSpoofProfile(row.pkg) { model ->
                onUpdated(model)
                showSpoofProfiles()
            }
        })
        if (row.installed) {
            actions.addView(secondaryButton(en("⏹ Force Stop app", "⏹ Force Stop app")) {
                confirmSpoofForceStop(row.pkg) {
                    // Force Stop does not change the configured identity; keep this detail sheet open.
                }
            })
        } else {
            actions.addView(text(en("The app is not installed, so Force Stop is unavailable. The Device Faker registration is kept.", "The app is not installed, so Force Stop is unavailable. The Device Faker registration is kept."), 11f, 0xFFB8C9BD.toInt()))
        }
        actions.addView(secondaryButton("Remove identity") {
            AlertDialog.Builder(this).setTitle("Remove identity?")
                .setMessage(row.pkg).setNegativeButton(en("Cancel", "Cancel"), null)
                .setPositiveButton("Remove") { _, _ ->
                    runBridge(listOf("rog_spoof_del", row.pkg), "Device Faker") {
                        onRemoved()
                        showSpoofProfiles()
                    }
                }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
        })
        showToolkitSheet(appLabel(row.pkg), actions, onBack = { showSpoofProfiles() })
    }

    private fun confirmSpoofForceStop(pkg: String, onComplete: (() -> Unit)? = null) {
        val name = appLabel(pkg)
        AlertDialog.Builder(this)
            .setTitle(en("Force Stop $name?", "Force Stop $name?"))
            .setMessage("$name\n$pkg\n\n" + en("Only this app will be stopped. The registration, spoofing config and app data are not removed.", "Only this app will be stopped. The registration, spoofing config and app data are not removed."))
            .setNegativeButton(en("Cancel", "Cancel"), null)
            .setPositiveButton(en("Force Stop", "Force Stop")) { _, _ ->
                runBridge(listOf("rog_spoof_restart", pkg), "Force Stop · $name") { onComplete?.invoke() }
            }.show().also { styleThemedAlertDialog(it, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C) }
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
        styleThemedAlertDialog(dialog, fullHeight = false, radiusDp = 22, scrimAlpha = 0x5C)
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
            if [ -f /data/adb/rog_manager/fc/fc-thermal.status ]; then
                echo "fc_boost_state=${'$'}(sed -n 's/^fc_boost_state=//p' /data/adb/rog_manager/fc/fc-thermal.status | head -n 1)"
                echo "fc_thermal_paused=${'$'}(sed -n 's/^fc_thermal_paused=//p' /data/adb/rog_manager/fc/fc-thermal.status | head -n 1)"
            fi
            echo "fc_ccl_cur=${'$'}(cat /sys/class/power_supply/battery/charge_control_limit 2>/dev/null | tr -d '\r\n')"
            echo "fc_ccl_max=${'$'}(cat /sys/class/power_supply/battery/charge_control_limit_max 2>/dev/null | tr -d '\r\n')"
            for _tz in /sys/class/thermal/thermal_zone*; do
                _tzt=${'$'}(cat "${'$'}_tz/type" 2>/dev/null | tr -d '\r\n')
                case "${'$'}_tzt" in
                    pm8150b_tz) echo "fc_pmic_mc=${'$'}(cat "${'$'}_tz/temp" 2>/dev/null | tr -d '\r\n')" ;;
                    quiet_therm) echo "fc_quiet_mc=${'$'}(cat "${'$'}_tz/temp" 2>/dev/null | tr -d '\r\n')" ;;
                esac
            done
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

    private fun section(label: String) = text(label, 11f, LiquidGlassUi.activeAccentColor, true).apply {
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
