package com.kynos88.rog

import android.app.Activity
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.TimeUnit

/**
 * Beta 1.0 onboarding + mandatory permission gate (XML-free View code, same style as the rest of the app).
 *
 * Flow: one Welcome slide ("WELCOME TO ROG" + NEXT) -> six mandatory permission cards (red X / green check,
 * no skip) -> Home. Completion is persisted; afterwards the gate only reappears (without the Welcome slide)
 * when a permission is revoked. Every state is read from the real system API, never from a stored guess.
 * The gate view is attached synchronously in onCreate so Home is never drawn first (no flicker).
 */
internal class PermissionGate(
    private val activity: Activity,
    private val rootBinary: () -> String,
    private val openRootManager: () -> Boolean,
    private val onRootStatusChanged: (Boolean) -> Unit = {},
    private val onComplete: () -> Unit
) {
    enum class Perm(val title: String, val why: String, val button: String) {
        BATTERY("Battery optimization", "Keep ROG running in the background without Android stopping it.", "Allow"),
        NOTIFICATIONS("Notifications", "Show service, FPS recording and charge-limit status.", "Allow"),
        USAGE("Usage access", "Detect which game or app is in the foreground for profiles and FPS.", "Open settings"),
        OVERLAY("Display over other apps", "Draw the FPS bubble and PerfMon overlay on top of games.", "Open settings"),
        FILES("All files access", "Save FPS recordings, debug reports and backups.", "Open settings"),
        ROOT("Root (KernelSU Next)", "Control charging, modes and the firewall. Verified with su -c id (UID 0).", "Request root")
    }

    private enum class RootState { UNKNOWN, CHECKING, OK, DENIED }

    private val ctx: Context get() = activity
    private val pkg: String get() = activity.packageName
    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var rootState = RootState.UNKNOWN
    private var root: FrameLayout? = null
    private var listHost: LinearLayout? = null
    private var continueButton: Button? = null
    private var finished = false
    val isShowing: Boolean get() = root?.parent != null && !finished

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    // ---------- state ----------
    private fun batteryOk() = try {
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(pkg)
    } catch (_: Exception) { false }

    private fun notificationsOk() = if (Build.VERSION.SDK_INT >= 33) {
        activity.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
    } else try {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()
    } catch (_: Exception) { true }

    @Suppress("DEPRECATION")
    private fun usageOk() = try {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val uid = android.os.Process.myUid()
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) { false }

    private fun overlayOk() = Settings.canDrawOverlays(ctx)

    private fun filesOk() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else activity.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED

    fun isGranted(p: Perm): Boolean = when (p) {
        Perm.BATTERY -> batteryOk()
        Perm.NOTIFICATIONS -> notificationsOk()
        Perm.USAGE -> usageOk()
        Perm.OVERLAY -> overlayOk()
        Perm.FILES -> filesOk()
        Perm.ROOT -> rootState == RootState.OK
    }

    fun allNonRootGranted() = Perm.values().filter { it != Perm.ROOT }.all { isGranted(it) }

    // ---------- root ----------
    /** Real check: `su -c id` must print uid=0. Runs off the UI thread; callback on the UI thread. */
    private fun checkRootAsync(done: (Boolean) -> Unit, onRequestStarted: (() -> Boolean)? = null) {
        Thread {
            var ok = false
            var managerPromptSent = false
            try {
                val proc = ProcessBuilder(rootBinary(), "-c", "id").redirectErrorStream(true).start()
                if (onRequestStarted != null) {
                    managerPromptSent = true
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed && !onRequestStarted()) {
                            Toast.makeText(activity, "KernelSU Next / Root Manager app not found. Approve ROG from the manager manually.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                val out = StringBuilder()
                val reader = Thread { try { out.append(proc.inputStream.bufferedReader().readText()) } catch (_: Exception) {} }
                reader.start()
                val finished = proc.waitFor(30, TimeUnit.SECONDS)
                if (!finished) proc.destroyForcibly()
                reader.join(1000)
                ok = finished && proc.exitValue() == 0 && Regex("\\buid=0\\b").containsMatchIn(out)
            } catch (_: Exception) {
                ok = false
                if (onRequestStarted != null && !managerPromptSent) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed && !onRequestStarted()) {
                            Toast.makeText(activity, "Unable to launch the Root Manager. Open KernelSU Next and approve ROG manually.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) done(ok) }
        }.start()
    }

    fun requestRoot() {
        if (rootState == RootState.CHECKING) return
        rootState = RootState.CHECKING
        refresh()
        checkRootAsync({ ok ->
            rootState = if (ok) RootState.OK else RootState.DENIED
            activity.getSharedPreferences("rog_first_launch_setup", Context.MODE_PRIVATE).edit()
                .putBoolean("complete", true).putBoolean("root_granted", ok).apply()
            onRootStatusChanged(ok)
            refresh()
        }) {
            openRootManager()
        }
    }

    // ---------- entry points ----------
    /** Called from onCreate. Attaches the gate synchronously when needed; otherwise verifies root quietly. */
    fun startIfNeeded() {
        val complete = prefs.getBoolean(KEY_COMPLETE, false)
        if (!complete) { show(withWelcome = !prefs.getBoolean(KEY_WELCOME_DONE, false)); return }
        if (!allNonRootGranted()) { show(withWelcome = false); return }
        verifyRootQuietly()
    }

    /** onResume: re-check everything; a revoked permission brings the gate back with the relevant card red. */
    fun onResume() {
        if (finished) { startIfNeededAfterFinish(); return }
        val r = root
        if (r != null) {
            if (r.parent == null) activity.addContentView(r, ViewGroup.LayoutParams(-1, -1)) // content was replaced by a UI rebuild
            refresh()
            // Returning from KernelSU Next must trigger a fresh UID-0 check even while the
            // permission gate is still visible; otherwise a granted request can look stale.
            if (allNonRootGranted()) verifyRootQuietly()
            return
        }
        startIfNeededAfterFinish()
    }

    private fun startIfNeededAfterFinish() {
        if (!prefs.getBoolean(KEY_COMPLETE, false)) return
        if (!allNonRootGranted()) { finished = false; show(withWelcome = false); return }
        verifyRootQuietly()
    }

    private var quietCheckRunning = false
    private fun verifyRootQuietly() {
        if (quietCheckRunning || rootState == RootState.OK && System.currentTimeMillis() - lastRootOkAt < 60_000L) return
        quietCheckRunning = true
        checkRootAsync(done = { ok ->
            quietCheckRunning = false
            rootState = if (ok) RootState.OK else RootState.DENIED
            if (ok) lastRootOkAt = System.currentTimeMillis()
            // Keep the persisted permission snapshot and MainActivity's dashboard in sync with
            // the live KernelSU decision. In particular, do not wait for a stale root_granted
            // preference after the user approves the request in KernelSU Next.
            activity.getSharedPreferences("rog_first_launch_setup", Context.MODE_PRIVATE)
                .edit().putBoolean("root_granted", ok).apply()
            onRootStatusChanged(ok)
            // Repaint the gate: without this the Root card kept its red/"checking" state after the user approved ROG
            // in KernelSU Next and returned, until some unrelated refresh happened.
            if (root?.parent != null) refresh()
            if (!ok && root == null) { finished = false; show(withWelcome = false) }
        })
    }
    private var lastRootOkAt = 0L

    // ---------- UI ----------
    private fun show(withWelcome: Boolean) {
        if (root?.parent != null) { refresh(); return }
        finished = false
        val frame = FrameLayout(activity).apply {
            setBackgroundColor(Color.rgb(5, 9, 18))
            isClickable = true; isFocusable = true // swallow touches so Home underneath is never usable
        }
        root = frame
        activity.addContentView(frame, ViewGroup.LayoutParams(-1, -1))
        if (withWelcome) showWelcome() else showPermissions()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun showWelcome() {
        val frame = root ?: return
        frame.removeAllViews()
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(28), dp(40), dp(28), dp(40))
        }
        col.addView(label("WELCOME TO\n𝙍•𝙊•𝙂", 26f, 0xFFF5FAFF.toInt(), true).apply { gravity = Gravity.CENTER })
        col.addView(label("ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ", 15f, 0xFF55DFF5.toInt(), true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        // Gift artwork (the bundled animated welcome GIF) sits below the title; a decode failure must not block onboarding.
        try {
            col.addView(WelcomeGifView(activity), LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(14) })
        } catch (_: Throwable) {}
        col.addView(label("A few permissions are needed before ROG can manage your device.", 14f, 0xFFB8C7D9.toInt()).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22); bottomMargin = dp(34) })
        col.addView(Button(activity).apply {
            text = "NEXT"; isAllCaps = true; textSize = 15f; minHeight = dp(48)
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF087E9A.toInt())
            setOnClickListener {
                prefs.edit().putBoolean(KEY_WELCOME_DONE, true).apply()
                showPermissions()
            }
        }, LinearLayout.LayoutParams(dp(220), -2))
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
    }

    private fun showPermissions() {
        val frame = root ?: return
        frame.removeAllViews()
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(36), dp(18), dp(16))
        }
        page.addView(label("PERMISSIONS REQUIRED", 20f, 0xFFF5FAFF.toInt(), true))
        page.addView(label("All six are mandatory. Tap each red card to grant it.", 13f, 0xFFB8C7D9.toInt()),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(12) })
        val host = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        listHost = host
        val scroll = ScrollView(activity).apply { addView(host) }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val cont = Button(activity).apply {
            text = "CONTINUE"; isAllCaps = true; textSize = 15f; minHeight = dp(48)
            setTextColor(Color.WHITE)
            setOnClickListener { tryFinish() }
        }
        continueButton = cont
        page.addView(cont, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        frame.addView(page, FrameLayout.LayoutParams(-1, -1))
        refresh()
        // Root is verified once automatically so a previously granted KernelSU shows green immediately.
        if (rootState == RootState.UNKNOWN) {
            rootState = RootState.CHECKING
            refresh()
            verifyRootQuietly()
        }
    }

    fun refresh() {
        val host = listHost ?: return
        if (root?.parent == null) return
        host.removeAllViews()
        for (p in Perm.values()) host.addView(card(p), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val all = Perm.values().all { isGranted(it) }
        continueButton?.apply {
            isEnabled = all; alpha = if (all) 1f else 0.4f
            backgroundTintList = android.content.res.ColorStateList.valueOf(if (all) 0xFF087E9A.toInt() else 0xFF3A4350.toInt())
        }
    }

    private fun card(p: Perm): View {
        val granted = isGranted(p)
        val checking = p == Perm.ROOT && rootState == RootState.CHECKING
        val accent = if (granted) 0xFF2ECC71.toInt() else 0xFFFF4D4D.toInt()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(0xFF101B2B.toInt()); cornerRadius = dp(14).toFloat(); setStroke(dp(1), accent)
            }
            contentDescription = "${p.title}: ${if (granted) "granted" else "not granted"}"
        }
        val badge = TextView(activity).apply {
            text = if (granted) "✓" else "✗"; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(p.title, 15f, 0xFFF5FAFF.toInt(), true))
        val sub = when {
            checking -> "Checking root…"
            p == Perm.ROOT && rootState == RootState.DENIED -> "Root was not granted. Approve ROG in KernelSU Next, then tap again."
            else -> p.why
        }
        texts.addView(label(sub, 12f, 0xFFB8C7D9.toInt()))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (!granted && !checking) {
            row.addView(Button(activity).apply {
                text = if (p == Perm.ROOT && rootState == RootState.DENIED) "Retry" else p.button
                isAllCaps = false; textSize = 12f; minHeight = dp(40); minWidth = 0
                setTextColor(Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF087E9A.toInt())
                setOnClickListener { request(p) }
            })
            row.setOnClickListener { request(p) }
        }
        return row
    }

    // ---------- requests ----------
    private fun request(p: Perm) {
        try {
            when (p) {
                Perm.BATTERY -> activity.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")))
                Perm.NOTIFICATIONS -> {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        activity.shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS").not() &&
                        prefs.getBoolean(KEY_NOTIF_ASKED, false)) {
                        openNotificationSettings()
                    } else if (Build.VERSION.SDK_INT >= 33) {
                        prefs.edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
                        activity.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_NOTIFICATIONS)
                    } else openNotificationSettings()
                }
                Perm.USAGE -> activity.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$pkg")))
                Perm.OVERLAY -> activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg")))
                Perm.FILES -> if (Build.VERSION.SDK_INT >= 30) {
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$pkg")))
                } else {
                    activity.requestPermissions(arrayOf("android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"), REQ_FILES)
                }
                Perm.ROOT -> requestRoot()
            }
        } catch (_: Exception) {
            // Some ROMs lack the per-app screen: fall back to the generic list for the same setting.
            try {
                val generic = when (p) {
                    Perm.BATTERY -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                    Perm.USAGE -> Settings.ACTION_USAGE_ACCESS_SETTINGS
                    Perm.OVERLAY -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION
                    Perm.FILES -> if (Build.VERSION.SDK_INT >= 30) Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    else -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                }
                activity.startActivity(Intent(generic))
            } catch (_: Exception) {}
        }
    }

    private fun openNotificationSettings() {
        activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
    }

    /** Forwarded from MainActivity.onRequestPermissionsResult. */
    fun onPermissionResult() { refresh() }

    private fun tryFinish() {
        if (!Perm.values().all { isGranted(it) }) { refresh(); return }
        prefs.edit().putBoolean(KEY_COMPLETE, true).putBoolean(KEY_WELCOME_DONE, true).apply()
        lastRootOkAt = System.currentTimeMillis()
        finished = true
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null; listHost = null; continueButton = null
        onComplete()
    }

    companion object {
        const val PREFS = "rog_permission_gate"
        const val KEY_COMPLETE = "gate_complete_15"
        const val KEY_WELCOME_DONE = "welcome_done_15"
        private const val KEY_NOTIF_ASKED = "notif_asked"
        const val REQ_NOTIFICATIONS = 9801
        const val REQ_FILES = 9802
    }
}
