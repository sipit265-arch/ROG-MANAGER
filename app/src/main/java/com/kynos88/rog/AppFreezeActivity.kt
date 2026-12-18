package com.kynos88.rog

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Root-backed app freezer inspired by Hail's user-facing workflow.
 *  ROG owns only packages it successfully disabled; pre-disabled/external packages are never re-enabled.
 */
class AppFreezeActivity : Activity() {
    private data class AppRow(val pkg: String, val label: String, val system: Boolean, val icon: android.graphics.drawable.Drawable?, val frozen: Boolean, val owned: Boolean)

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "rog-app-freezer").apply { isDaemon = true } }
    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private lateinit var status: TextView
    private lateinit var systemToggle: CheckBox
    private var allRows: List<AppRow> = emptyList()
    private var disabledPackages: Set<String> = emptySet()
    @Volatile private var canManage = false
    private val protectedPackages = setOf(
        "android", "com.kynos88.rog", "com.android.systemui", "com.android.settings",
        "com.android.providers.settings", "com.android.phone", "com.android.server.telecom",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.google.android.gms", "com.google.android.gsf"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(20, 35, 49)
        window.navigationBarColor = Color.rgb(20, 35, 49)
        buildUi()
        reloadApps()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun glass() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xEE29445A.toInt(), 0xEE182B3E.toInt())).apply {
        cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x668FA8FF)
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(Color.rgb(13, 24, 36))
        }
        page.addView(label("APP FREEZER", 20f, 0xFFF2F7FC.toInt(), true))
        page.addView(label("HIBERNATE · RESTORE · APP CONTROL", 10f, 0xFFA8F2C2.toInt()).apply { setPadding(0, dp(3), 0, dp(12)) })
        page.addView(label("Freeze disables an app for Android user 0 and force-stops it. Its data is kept. Restore it here to enable it again.", 12f, 0xFFB8C9BD.toInt()).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); background = glass() })
        status = label("Checking root and installed apps…", 11f, 0xFFE9F8EC.toInt()).apply { setPadding(0, dp(10), 0, dp(8)) }
        page.addView(status)
        search = EditText(this).apply {
            hint = "Search app name or package"; setSingleLine(true); textSize = 13f
            setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8)); background = glass()
        }
        page.addView(search, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(6) })
        systemToggle = CheckBox(this).apply {
            text = "Show system apps (advanced)"; textSize = 12f; setTextColor(0xFFD9E8F0.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFFA8F2C2.toInt())
            setOnCheckedChangeListener { _, _ -> renderRows() }
        }
        page.addView(systemToggle)
        val scroll = ScrollView(this).apply { isFillViewport = false }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(20)) }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(Button(this).apply { text = "REFRESH APP LIST"; setOnClickListener { reloadApps() } })
        setContentView(page)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderRows()
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun runRoot(command: String): Pair<Int, String> {
        val outputFile = java.io.File.createTempFile("rog-freezer-", ".log", cacheDir)
        try {
            val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).redirectOutput(outputFile).start()
            if (!p.waitFor(12, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return 124 to "Root command timed out"
            }
            return p.exitValue() to outputFile.takeIf { it.isFile }?.readText().orEmpty()
        } finally { outputFile.delete() }
    }

    private fun reloadApps() {
        status.text = "Reading installed apps and frozen state…"
        list.removeAllViews()
        worker.execute {
            val (rootCode, rootOut) = runCatching { runRoot("id") }.getOrElse { -1 to (it.message ?: "Root unavailable") }
            val rootOk = rootCode == 0 && rootOut.contains("uid=0")
            val (stateCode, stateOut) = if (rootOk) runCatching { runRoot("pm list packages -d --user 0") }.getOrElse { -1 to "" } else -1 to ""
            val disabled = if (stateCode == 0) stateOut.lineSequence().mapNotNull { line ->
                line.trim().takeIf { it.startsWith("package:") }?.removePrefix("package:")
            }.toSet() else emptySet()
            val (ownedCode, ownedOut) = if (rootOk) runCatching { runRoot("sh /data/adb/rog_manager/rog/app_freezer.sh list") }.getOrElse { -1 to "" } else -1 to ""
            val owned = if (ownedCode == 0) ownedOut.lineSequence().mapNotNull { line ->
                line.trim().takeIf { it.startsWith("OWNED|") }?.removePrefix("OWNED|")
            }.toSet() else emptySet()
            val apps = runCatching { packageManager.getInstalledApplications(0) }.getOrDefault(mutableListOf())
            val rows = apps.mapNotNull { info ->
                val pkg = info.packageName
                if (pkg == packageName) return@mapNotNull null
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val name = runCatching { packageManager.getApplicationLabel(info).toString() }.getOrDefault(pkg)
                val icon = runCatching { packageManager.getApplicationIcon(info) }.getOrNull()
                AppRow(pkg, name, isSystem, icon, pkg in disabled, pkg in owned)
            }.sortedWith(compareBy<AppRow> { it.system }.thenBy { it.label.lowercase(Locale.ROOT) })
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                disabledPackages = disabled; allRows = rows
                canManage = rootOk && stateCode == 0 && ownedCode == 0
                status.text = when {
                    !rootOk -> "Root access unavailable. Approve ROG MANAGER in KernelSU Next, then refresh."
                    stateCode != 0 -> "Root granted, but Android package state could not be read. No changes allowed."
                    ownedCode != 0 -> "Root ready, but the persistent ROG ownership ledger is unavailable. No changes allowed."
                    else -> "Root ready · ${rows.size} apps · ${owned.size} managed frozen · ${disabled.size} disabled total"
                }
                renderRows()
            }
        }
    }

    private fun renderRows() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val query = if (::search.isInitialized) search.text.toString().trim().lowercase(Locale.ROOT) else ""
        val rows = allRows.filter { (systemToggle.isChecked || !it.system) &&
            (query.isBlank() || it.label.lowercase(Locale.ROOT).contains(query) || it.pkg.lowercase(Locale.ROOT).contains(query)) }
        if (rows.isEmpty()) {
            list.addView(label("No matching applications.", 12f, 0xFFB8C9BD.toInt()).apply { setPadding(dp(10), dp(20), dp(10), dp(20)) })
            return
        }
        rows.forEach { row ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10)); background = glass()
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            card.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)); setImageDrawable(row.icon ?: getDrawable(android.R.drawable.sym_def_app_icon))
            })
            val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
            textCol.addView(label(row.label, 13f, 0xFFF2F7FC.toInt(), true))
            textCol.addView(label(row.pkg, 9f, 0xFF9CB7A3.toInt()))
            val state = when {
                row.owned && row.frozen -> "FROZEN BY ROG"
                row.frozen -> "DISABLED OUTSIDE ROG · NOT MANAGED"
                row.system -> "SYSTEM APP"
                else -> "ACTIVE"
            }
            textCol.addView(label(state, 9f, if (row.frozen) 0xFFFFC58A.toInt() else 0xFFA8F2C2.toInt(), true))
            card.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
            val action = Button(this).apply {
                text = if (row.owned && row.frozen) "RESTORE" else if (row.frozen) "LOCKED" else "FREEZE"
                isEnabled = canManage && (row.owned && row.frozen || !row.frozen)
                setOnClickListener { confirmAction(row) }
            }
            card.addView(action)
            list.addView(card)
        }
    }

    private fun confirmAction(row: AppRow) {
        if (!canManage) {
            Toast.makeText(this, "Root and package-state verification are required. Refresh first.", Toast.LENGTH_LONG).show(); return
        }
        if (row.frozen && !row.owned) {
            AlertDialog.Builder(this).setTitle("Not managed by ROG")
                .setMessage("${row.pkg} is already disabled by Android or another tool. ROG will not enable an app it did not freeze.")
                .setPositiveButton("OK", null).show(); return
        }
        if (row.system && !row.frozen) {
            AlertDialog.Builder(this).setTitle("Freeze system app?")
                .setMessage("Disabling a system app can break Android or device features. Only continue if you know this package is safe to disable. Core Android, Settings, System UI, telephony and Google Play services are protected.")
                .setNegativeButton("Cancel", null).setPositiveButton("Continue") { _, _ -> performAction(row) }.show()
        } else {
            AlertDialog.Builder(this).setTitle(if (row.frozen) "Restore app?" else "Freeze app?")
                .setMessage(if (row.frozen) "Enable ${row.label} again?" else "Disable and force-stop ${row.label}? App data will be kept. You must restore it here before using it again.")
                .setNegativeButton("Cancel", null).setPositiveButton(if (row.frozen) "Restore" else "Freeze") { _, _ -> performAction(row) }.show()
        }
    }

    private fun performAction(row: AppRow) {
        val homePackage = runCatching {
            packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        if (!row.pkg.matches(Regex("[A-Za-z0-9_.]+")) || row.pkg in protectedPackages || row.pkg == homePackage) {
            Toast.makeText(this, "This package is protected.", Toast.LENGTH_LONG).show(); return
        }
        status.text = if (row.frozen) "Restoring ${row.label}…" else "Freezing ${row.label}…"
        worker.execute {
            val action = if (row.frozen) "restore" else "freeze"
            val (code, output) = runCatching { runRoot("sh /data/adb/rog_manager/rog/app_freezer.sh $action ${row.pkg}") }.getOrElse { -1 to (it.message ?: "Root command failed") }
            val expected = if (row.frozen) "OK|RESTORED|${row.pkg}" else "OK|FROZEN|${row.pkg}"
            val success = code == 0 && output.lineSequence().any { it.trim().startsWith(expected) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(this, when {
                    success && row.frozen -> "${row.label} restored"
                    success -> "${row.label} frozen"
                    else -> "Action not verified. No ownership record changed. ${output.trim().take(160)}"
                }, Toast.LENGTH_LONG).show()
                reloadApps()
            }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
