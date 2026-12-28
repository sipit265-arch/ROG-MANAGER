package com.kynos88.rog

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.WindowInsets
import android.widget.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Root-backed app freezer. ROG only restores packages recorded in its ownership ledger. */
class AppFreezeActivity : Activity() {
    private data class AppRow(
        val pkg: String, val label: String, val system: Boolean,
        val icon: android.graphics.drawable.Drawable?, val frozen: Boolean, val owned: Boolean
    )

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "rog-app-freezer").apply { isDaemon = true } }
    private val iconWorker = Executors.newFixedThreadPool(2) { r -> Thread(r, "rog-freeze-icon").apply { isDaemon = true } }

    private fun bindLazyIcon(img: ImageView, pkg: String) {
        img.tag = pkg
        val cached = AppListCache.peekIcon(pkg)
        if (cached != null) {
            img.setImageDrawable(try { cached.constantState?.newDrawable(resources)?.mutate() ?: cached } catch (_: Exception) { cached })
            return
        }
        img.setImageDrawable(getDrawable(android.R.drawable.sym_def_app_icon))
        try {
            iconWorker.execute {
                val loaded = AppListCache.getIcon(this, pkg, allowRootFallback = true) ?: return@execute
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && img.tag == pkg) {
                        img.setImageDrawable(try { loaded.constantState?.newDrawable(resources)?.mutate() ?: loaded } catch (_: Exception) { loaded })
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }
    private lateinit var page: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private lateinit var status: TextView
    private lateinit var systemToggle: CheckBox
    private lateinit var filterBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var batchFreezeBtn: Button
    private lateinit var batchRestoreBtn: Button
    private var allRows: List<AppRow> = emptyList()
    private var disabledPackages: Set<String> = emptySet()
    private var ownedPackages: Set<String> = emptySet()
    private val selected = linkedSetOf<String>()
    private var selectionMode = false
    private var activeFilter = "USER APPS"
    private var busy = false
    @Volatile private var canManage = false
    private val prefs by lazy { getSharedPreferences("rog_app_freezer_groups", MODE_PRIVATE) }
    private val protectedPackages = setOf(
        "android", "com.kynos88.rog", "com.android.systemui", "com.android.settings",
        "com.android.providers.settings", "com.android.phone", "com.android.server.telecom",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.google.android.gms", "com.google.android.gsf", "com.google.android.permissioncontroller",
        "com.android.permissioncontroller", "com.android.launcher3"
    )

    private val accentColor: Int get() = LiquidGlassUi.activeAccentColor
    private var uiTextColor = 0xFFE9F8EC.toInt()
    private var glassBackdropBmp: android.graphics.Bitmap? = null
    private var showsSystemWallpaper = false
    private var activeTab = "HOME" // "HOME" or "APPS"
    private var gridMode = true
    private var searchOpen = false
    private var filterFrozen = true
    private var filterActive = true
    private var filterSystemApps = false
    private lateinit var homeTabBtn: LinearLayout
    private lateinit var appsTabBtn: LinearLayout
    private lateinit var fabFreeze: FrameLayout
    private lateinit var headerTitle: TextView
    private lateinit var searchWrap: LinearLayout
    private lateinit var groupScrollWrap: HorizontalScrollView
    private lateinit var gridToggleBtn: TextView
    private lateinit var filterFunnelBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uiPrefs = getSharedPreferences("rog_ui", MODE_PRIVATE)
        if (uiPrefs.getBoolean("theme_text_color_enabled", true)) {
            uiTextColor = uiPrefs.getInt("theme_text_color", 0xFFFFF4D6.toInt())
        }
        val backdrop = RogBackdrop.load(this)
        showsSystemWallpaper = backdrop.showsSystemWallpaper
        glassBackdropBmp = backdrop.bitmap
        if (showsSystemWallpaper) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        } else {
            window.statusBarColor = Color.rgb(10, 17, 24)
            window.navigationBarColor = Color.rgb(10, 17, 24)
        }
        window.decorView.systemUiVisibility = 0
        buildUi()
        reloadApps()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun activePalette(): GlassPalette {
        val idx = getSharedPreferences("rog_ui", MODE_PRIVATE).getInt("glass_palette", GlassSettings.DEFAULT_PALETTE_INDEX)
        val p = GLASS_PALETTES[idx.coerceIn(0, GLASS_PALETTES.size - 1)]
        val accent = p.selected.firstOrNull() ?: 0xCC1AA0F2.toInt()
        LiquidGlassUi.activeAccentColor = 0xFFF5FFF6.toInt()
        LiquidGlassUi.activeStrokeColor = p.selectedStroke
        return p
    }
    private fun scaleAlpha(color: Int, factor: Float): Int {
        val a = ((color ushr 24) * factor).toInt().coerceIn(24, 240)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
    private fun uiGlassPrefs() = getSharedPreferences("rog_ui", MODE_PRIVATE)
    private fun glass(radiusDp: Int = 20): android.graphics.drawable.Drawable {
        val p = activePalette()
        val up = uiGlassPrefs()
        val cr = up.getInt("glass_corner_radius", GlassSettings.DEFAULT_CORNER_RADIUS_DP).coerceIn(4, GlassSettings.MAX_CORNER_RADIUS_DP)
        LiquidGlassUi.activeCornerRadiusDp = cr
        LiquidGlassUi.activeBlurDp = up.getInt("glass_liquid_blur_dp", GlassSettings.DEFAULT_BLUR_DP).coerceIn(0, GlassSettings.MAX_BLUR_DP)
        val effRadius = if (radiusDp >= 18) cr else radiusDp
        return LiquidGlassUi.surface(
            backdrop = glassBackdropBmp,
            screenW = resources.displayMetrics.widthPixels,
            screenH = resources.displayMetrics.heightPixels,
            cornerRadiusPx = dp(effRadius).toFloat(),
            tintPercent = up.getInt("glass_liquid_tint_percent", GlassSettings.DEFAULT_TINT).coerceIn(0, GlassSettings.MAX_TINT),
            refraction = up.getInt("glass_liquid_refraction", GlassSettings.DEFAULT_REFRACTION).coerceIn(0, GlassSettings.MAX_REFRACTION),
            depth = up.getInt("glass_liquid_depth", GlassSettings.DEFAULT_DEPTH).coerceIn(0, GlassSettings.MAX_DEPTH),
            rimLight = up.getInt("glass_liquid_rim_light", GlassSettings.DEFAULT_RIM_LIGHT).coerceIn(0, GlassSettings.MAX_RIM_LIGHT),
            vibrancy = up.getInt("glass_liquid_vibrancy", GlassSettings.DEFAULT_VIBRANCY).coerceIn(0, GlassSettings.MAX_VIBRANCY),
            shadow = up.getInt("glass_liquid_shadow", GlassSettings.DEFAULT_SHADOW).coerceIn(0, GlassSettings.MAX_SHADOW),
            active = false,
            performanceMode = false,
            strokePx = dp(1),
            fallbackColors = p.card.map { scaleAlpha(it, 1.35f) }.toIntArray(),
            fallbackStroke = p.cardStroke
        )
    }
    private fun pillBg(active: Boolean = false, radiusDp: Int = 18): android.graphics.drawable.Drawable {
        val p = activePalette()
        val up = uiGlassPrefs()
        val fallbackColors = if (active) p.selected.map { scaleAlpha(it, 0.55f) }.toIntArray()
        else p.card.map { scaleAlpha(it, 1.25f) }.toIntArray()
        val fallbackStroke = if (active) p.selectedStroke else p.cardStroke
        val cr = up.getInt("glass_corner_radius", GlassSettings.DEFAULT_CORNER_RADIUS_DP).coerceIn(4, GlassSettings.MAX_CORNER_RADIUS_DP)
        LiquidGlassUi.activeCornerRadiusDp = cr
        LiquidGlassUi.activeBlurDp = up.getInt("glass_liquid_blur_dp", GlassSettings.DEFAULT_BLUR_DP).coerceIn(0, GlassSettings.MAX_BLUR_DP)
        val effRadius = if (radiusDp >= 18) cr else radiusDp
        return LiquidGlassUi.surface(
            backdrop = glassBackdropBmp,
            screenW = resources.displayMetrics.widthPixels,
            screenH = resources.displayMetrics.heightPixels,
            cornerRadiusPx = dp(effRadius).toFloat(),
            tintPercent = up.getInt("glass_liquid_tint_percent", GlassSettings.DEFAULT_TINT).coerceIn(0, GlassSettings.MAX_TINT),
            refraction = up.getInt("glass_liquid_refraction", GlassSettings.DEFAULT_REFRACTION).coerceIn(0, GlassSettings.MAX_REFRACTION),
            depth = up.getInt("glass_liquid_depth", GlassSettings.DEFAULT_DEPTH).coerceIn(0, GlassSettings.MAX_DEPTH),
            rimLight = up.getInt("glass_liquid_rim_light", GlassSettings.DEFAULT_RIM_LIGHT).coerceIn(0, GlassSettings.MAX_RIM_LIGHT),
            vibrancy = up.getInt("glass_liquid_vibrancy", GlassSettings.DEFAULT_VIBRANCY).coerceIn(0, GlassSettings.MAX_VIBRANCY),
            shadow = up.getInt("glass_liquid_shadow", GlassSettings.DEFAULT_SHADOW).coerceIn(0, GlassSettings.MAX_SHADOW),
            active = active,
            performanceMode = false,
            strokePx = dp(1),
            fallbackColors = fallbackColors,
            fallbackStroke = fallbackStroke,
            activeTintColors = p.selected,
            activeStrokeColor = p.selectedStroke
        )
    }
    private fun invalidateGlassTree(v: android.view.View) {
        val bg = v.background
        val isGlass = bg is LiquidGlassDrawable || (bg is android.graphics.drawable.LayerDrawable && (0 until bg.numberOfLayers).any { bg.getDrawable(it) is LiquidGlassDrawable })
        if (isGlass) { v.invalidate(); bg?.invalidateSelf() }
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val ch = v.getChildAt(i)
                if (ch.visibility == android.view.View.VISIBLE) invalidateGlassTree(ch)
            }
        }
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x77000000.toInt())
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private fun button(textValue: String, onClick: () -> Unit) = Button(this).apply {
        text = textValue; textSize = 11f; isAllCaps = false
        setTextColor(uiTextColor)
        background = pillBg()
        setPadding(dp(10), dp(6), dp(10), dp(6))
        minHeight = dp(34); minimumHeight = dp(34)
        minWidth = 0; minimumWidth = 0
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val rootFrame = FrameLayout(this).apply {
            background = resolveThemeBackdrop()
        }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(0))
        }

        // Top App Bar: title + search + grid/filter + overflow menu
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(0), dp(8))
        }
        headerTitle = label("APP FREEZER", 18f, 0xFFF2F7FC.toInt(), true).apply {
            setPadding(dp(14), dp(7), dp(16), dp(7))
            background = pillBg(false, 22)
        }
        val titleWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(headerTitle, LinearLayout.LayoutParams(-2, -2))
        }
        topBar.addView(titleWrap, LinearLayout.LayoutParams(0, -2, 1f))

        fun iconBtn(symbol: String, onClick: () -> Unit) = TextView(this).apply {
            text = symbol
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFEAF3FA.toInt())
            background = pillBg(false, 16)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val searchBtn = iconBtn("⌕") {
            val input = EditText(this).apply {
                hint = "Search app name or package"
                setSingleLine(true)
                textSize = 13f
                setTextColor(0xFFF5FFF6.toInt())
                setHintTextColor(0xFF9CB7A3.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setText(search.text?.toString().orEmpty())
                setSelection(text?.length ?: 0)
                background = pillBg(false, 16)
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(8))
                addView(input, LinearLayout.LayoutParams(-1, dp(44)))
            }
            val dlg = AlertDialog.Builder(this)
                .setTitle("Search apps")
                .setView(wrap)
                .setNeutralButton("Clear") { _, _ -> search.setText("") }
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Search") { _, _ -> search.setText(input.text?.toString().orEmpty()) }
                .create()
            dlg.show()
            styleFreezeDialog(dlg)
        }
        topBar.addView(searchBtn, LinearLayout.LayoutParams(dp(40), dp(36)).apply { marginEnd = dp(6) })

        gridToggleBtn = iconBtn("⊞") {
            gridMode = !gridMode
            gridToggleBtn.text = if (gridMode) "⊞" else "≡"
            renderRows()
        }
        topBar.addView(gridToggleBtn, LinearLayout.LayoutParams(dp(40), dp(36)).apply { marginEnd = dp(6) })

        filterFunnelBtn = iconBtn("▽") { showAppsFilterPopup(filterFunnelBtn) }.apply {
            visibility = android.view.View.GONE
        }
        topBar.addView(filterFunnelBtn, LinearLayout.LayoutParams(dp(40), dp(36)).apply { marginEnd = dp(6) })

        val menuBtn = iconBtn("⋮") {}
        menuBtn.setOnClickListener { showOverflowMenu(menuBtn) }
        topBar.addView(menuBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        page.addView(topBar)

        // Collapsible Search Bar
        searchWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(0, 0, 0, dp(6))
        }
        search = EditText(this).apply {
            hint = "Search app name or package"; setSingleLine(true); textSize = 13f
            setTextColor(0xFFF5FFF6.toInt()); setHintTextColor(0xFF9CB7A3.toInt())
            setPadding(dp(12), dp(7), dp(12), dp(7)); background = glass()
        }
        searchWrap.visibility = android.view.View.GONE

        // Hidden systemToggle retained for contract compatibility
        systemToggle = CheckBox(this).apply {
            LiquidGlassUi.styleCompoundButton(this)
            text = "Show system apps (advanced)"; textSize = 12f; setTextColor(0xFFD9E8F0.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(LiquidGlassUi.activeAccentColor)
            visibility = android.view.View.GONE
        }
        page.addView(systemToggle)

        // Compact status line with inline loading spinner
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        val loadingSpinner = LiquidGlassLoadingView(this, showLabel = false).apply {
            visibility = android.view.View.VISIBLE
            tag = "freeze_loading_spinner"
        }
        statusRow.addView(loadingSpinner, LinearLayout.LayoutParams(dp(40), dp(14)).apply { marginEnd = dp(8) })
        status = label("Checking root and installed apps…", 10.5f, 0xCCDBEAF4.toInt())
        statusRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(statusRow)

        // Horizontal group tab bar (Home tab)
        groupScrollWrap = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(6))
        }
        filterBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        groupScrollWrap.addView(filterBar)
        page.addView(groupScrollWrap, LinearLayout.LayoutParams(-1, dp(40)))

        // Main scrollable content area
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false;
            isFillViewport = false
            clipToPadding = false
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(list) }
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(88)) }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Hidden contract-compatible batch buttons (triggered cleanly from overflow menu & FAB)
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = android.view.View.GONE
        }
        batchFreezeBtn = button("FREEZE ALL", { confirmBatchFreeze() })
        batchRestoreBtn = button("RESTORE ALL", { confirmBatchRestore() })
        bottomBar.addView(batchFreezeBtn)
        bottomBar.addView(batchRestoreBtn)
        page.addView(bottomBar)

        // Bottom 2-tab Navigation Bar (Home | Apps)
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(10))
            background = glass(24)
        }
        fun navItem(icon: String, title: String, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(6), dp(22), dp(6))
            isClickable = true
            isFocusable = true
            addView(label(icon, 16f, 0xFFF2F7FC.toInt(), true).apply { gravity = Gravity.CENTER })
            addView(label(title, 10.5f, 0xFFD9E8F0.toInt(), true).apply { gravity = Gravity.CENTER })
            setOnClickListener { onClick() }
        }
        homeTabBtn = navItem("❄", "Home") { switchTab("HOME") }
        appsTabBtn = navItem("▦", "Apps") { switchTab("APPS") }
        navBar.addView(homeTabBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        navBar.addView(appsTabBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        page.addView(navBar, LinearLayout.LayoutParams(-1, -2))

        rootFrame.addView(page, FrameLayout.LayoutParams(-1, -1))

        // Floating Snowflake Freeze FAB (Home tab)
        fabFreeze = FrameLayout(this).apply {
            background = pillBg(active = true, radiusDp = 28)
            elevation = dp(6).toFloat()
            isClickable = true
            isFocusable = true
            addView(label("❄", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { confirmBatchFreeze() }
        }
        val fabParams = FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(20)
            bottomMargin = dp(98)
        }
        rootFrame.addView(fabFreeze, fabParams)

        updateTabVisuals()
        setContentView(rootFrame)
        page.post { RogTextTheme.apply(page, this) }

        // Explicitly consume system insets into the page padding to avoid header/status-bar overlap.
        val initialTop = dp(12)
        page.setOnApplyWindowInsetsListener { v, insets ->
            // Android 15/16 enforces edge-to-edge for targetSdk 35+. Read typed system-bar
            // insets on API 30+; keep the legacy fields only for older Android releases.
            val top = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.statusBars()).top
            } else insets.systemWindowInsetTop
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else insets.systemWindowInsetBottom
            v.setPadding(dp(16), initialTop + top, dp(16), dp(10) + bottom)
            insets
        }
        page.requestApplyInsets()

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderRows()
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun resolveThemeBackdrop(): android.graphics.drawable.Drawable {
        if (showsSystemWallpaper) return android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        return RogBackdrop.themeDrawable(this, activePalette(), glassBackdropBmp)
    }

    private fun isCustomGroupFilter(): Boolean =
        activeFilter !in listOf("USER APPS", "SYSTEM APPS", "FROZEN")

    private fun updateBatchButtons() {
        if (!::batchFreezeBtn.isInitialized || !::batchRestoreBtn.isInitialized) return
        when {
            selectionMode && selected.isNotEmpty() -> {
                batchFreezeBtn.text = "FREEZE (${selected.size})"
                batchRestoreBtn.text = "RESTORE (${selected.size})"
                batchFreezeBtn.isEnabled = !busy && canManage
                batchRestoreBtn.isEnabled = !busy && canManage
            }
            isCustomGroupFilter() -> {
                batchFreezeBtn.text = "FREEZE GROUP"
                batchRestoreBtn.text = "RESTORE GROUP"
                batchFreezeBtn.isEnabled = !busy && canManage
                batchRestoreBtn.isEnabled = !busy && canManage
            }
            activeFilter == "FROZEN" -> {
                batchFreezeBtn.text = "FREEZE ALL"
                batchRestoreBtn.text = "RESTORE ALL"
                batchFreezeBtn.isEnabled = false
                batchRestoreBtn.isEnabled = !busy && canManage
            }
            else -> {
                batchFreezeBtn.text = "FREEZE ALL"
                batchRestoreBtn.text = "RESTORE ALL"
                batchFreezeBtn.isEnabled = !busy && canManage
                batchRestoreBtn.isEnabled = !busy && canManage
            }
        }
    }

    private fun customGroups(): Set<String> = prefs.getStringSet("groups", emptySet())?.toSet() ?: emptySet()
    private fun groupFor(pkg: String): String? = prefs.getString("pkg_group:$pkg", null)
    private fun renderFilters() {
        if (!::filterBar.isInitialized) return
        filterBar.removeAllViews()
        val filters = listOf("USER APPS", "SYSTEM APPS", "FROZEN") + customGroups().sorted()
        if (activeFilter !in filters) activeFilter = "USER APPS"
        filters.forEach { name ->
            val selectedTab = activeFilter == name
            val b = button(if (selectedTab) "• $name" else name) {
                activeFilter = name
                systemToggle.isChecked = (name == "SYSTEM APPS")
                renderRows()
            }.apply {
                background = pillBg(active = selectedTab, radiusDp = 18)
                setTextColor(if (selectedTab) Color.WHITE else uiTextColor)
                setTypeface(null, if (selectedTab) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setPadding(dp(14), dp(6), dp(14), dp(6))
            }
            filterBar.addView(b, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        }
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
        if (busy) return
        page.findViewWithTag<android.view.View>("freeze_loading_spinner")?.visibility = android.view.View.VISIBLE
        status.text = "Reading installed apps and frozen state…"
        worker.execute {
            val freezeCache = getSharedPreferences("rog_freeze_cache", MODE_PRIVATE)
            val cachedEntries = AppListCache.peek(this)
            if (cachedEntries.isNotEmpty() && allRows.isEmpty()) {
                val cachedDisabled = freezeCache.getStringSet("disabled", emptySet()) ?: emptySet()
                val cachedOwned = freezeCache.getStringSet("owned", emptySet()) ?: emptySet()
                val previewRows = cachedEntries.map { e ->
                    AppRow(e.pkg, e.label, e.isSystem, AppListCache.peekIcon(e.pkg), e.pkg in cachedDisabled, e.pkg in cachedOwned)
                }.sortedWith(compareBy<AppRow> { it.system }.thenBy { it.label.lowercase(Locale.ROOT) })
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && allRows.isEmpty()) {
                        disabledPackages = cachedDisabled; ownedPackages = cachedOwned; allRows = previewRows
                        page.findViewWithTag<android.view.View>("freeze_loading_spinner")?.visibility = android.view.View.GONE
                        status.text = "Cached · ${previewRows.size} apps · ${cachedOwned.size} ROG frozen · ${cachedDisabled.size} disabled total"
                        renderRows()
                        page.post { RogTextTheme.apply(page, this) }
                    }
                }
            }
            val (rootCode, rootOut) = runCatching { runRoot("id") }.getOrElse { -1 to (it.message ?: "Root unavailable") }
            val rootOk = rootCode == 0 && rootOut.contains("uid=0")
            val (stateCode, stateOut) = if (rootOk) runCatching { runRoot("pm list packages -d --user 0") }.getOrElse { -1 to "" } else -1 to ""
            val disabled = if (stateCode == 0) stateOut.lineSequence().mapNotNull { it.trim().takeIf { s -> s.startsWith("package:") }?.removePrefix("package:") }.toSet() else emptySet()
            val (ownedCode, ownedOut) = if (rootOk) runCatching { runRoot("sh /data/adb/rog_manager/rog/app_freezer.sh list") }.getOrElse { -1 to "" } else -1 to ""
            val owned = if (ownedCode == 0) ownedOut.lineSequence().mapNotNull { it.trim().takeIf { s -> s.startsWith("OWNED|") }?.removePrefix("OWNED|") }.toSet() else emptySet()
            if (rootOk && stateCode == 0 && ownedCode == 0) {
                freezeCache.edit().putStringSet("disabled", disabled).putStringSet("owned", owned).apply()
            }
            val entries = AppListCache.get(this)
            val rows = entries.map { e ->
                AppRow(e.pkg, e.label, e.isSystem, AppListCache.peekIcon(e.pkg), e.pkg in disabled, e.pkg in owned)
            }.sortedWith(compareBy<AppRow> { it.system }.thenBy { it.label.lowercase(Locale.ROOT) })
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                disabledPackages = disabled; ownedPackages = owned; allRows = rows
                canManage = rootOk && stateCode == 0 && ownedCode == 0
                page.findViewWithTag<android.view.View>("freeze_loading_spinner")?.visibility = android.view.View.GONE
                status.text = when {
                    !rootOk -> "Root unavailable. Approve ROG MANAGER in KernelSU Next, then refresh."
                    stateCode != 0 -> "Root granted, but package state could not be read. No changes allowed."
                    ownedCode != 0 -> "Root ready, but ROG ownership ledger is unavailable. No changes allowed."
                    else -> "Root ready · ${rows.size} apps · ${owned.size} ROG frozen · ${disabled.size} disabled total"
                }
                renderRows()
                page.post { RogTextTheme.apply(page, this) }
            }
        }
    }

    private fun visibleRows(): List<AppRow> {
        val q = if (::search.isInitialized) search.text.toString().trim().lowercase(Locale.ROOT) else ""
        return allRows.filter { row ->
            val category = when (activeFilter) {
                "USER APPS" -> !row.system
                "SYSTEM APPS" -> row.system
                "FROZEN" -> row.owned && row.frozen
                else -> groupFor(row.pkg) == activeFilter
            }
            category &&
                (q.isBlank() || row.label.lowercase(Locale.ROOT).contains(q) || row.pkg.lowercase(Locale.ROOT).contains(q))
        }
    }

    private fun switchTab(tab: String) {
        activeTab = tab
        updateTabVisuals()
        renderRows()
    }

    private fun updateTabVisuals() {
        if (!::homeTabBtn.isInitialized || !::appsTabBtn.isInitialized) return
        val onHome = activeTab == "HOME"
        headerTitle.text = if (onHome) "APP FREEZER" else "Apps"
        groupScrollWrap.visibility = if (onHome) android.view.View.VISIBLE else android.view.View.GONE
        gridToggleBtn.visibility = if (onHome) android.view.View.VISIBLE else android.view.View.GONE
        filterFunnelBtn.visibility = if (onHome) android.view.View.GONE else android.view.View.VISIBLE
        fabFreeze.visibility = if (onHome) android.view.View.VISIBLE else android.view.View.GONE
        homeTabBtn.background = pillBg(active = onHome, radiusDp = 20)
        appsTabBtn.background = pillBg(active = !onHome, radiusDp = 20)
    }

    private fun showGlassMenuDialog(title: String, items: List<Pair<String, () -> Unit>>) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(10))
        }
        lateinit var dlg: AlertDialog
        items.forEach { (labelText, action) ->
            val btn = TextView(this).apply {
                text = labelText
                textSize = 13.5f
                setTextColor(0xFFF5FFF6.toInt())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = pillBg(false, 16)
                setOnClickListener { dlg.dismiss(); action() }
            }
            wrap.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false;
            addView(wrap)
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassTree(wrap) }
        }
        dlg = AlertDialog.Builder(this).setTitle(title).setView(scroll).setNegativeButton("Close", null).create()
        dlg.show()
        styleFreezeDialog(dlg)
    }

    private fun showAppsFilterPopup(anchor: android.view.View) {
        val items = listOf(
            ((if (!filterSystemApps) "● " else "○ ") + "User apps") to {
                filterSystemApps = false; systemToggle.isChecked = false; renderRows()
            },
            ((if (filterSystemApps) "● " else "○ ") + "System apps") to {
                filterSystemApps = true; systemToggle.isChecked = true; renderRows()
            },
            ((if (filterFrozen) "✓ " else "○ ") + "Frozen") to {
                filterFrozen = !filterFrozen; renderRows()
            },
            ((if (filterActive) "✓ " else "○ ") + "Active") to {
                filterActive = !filterActive; renderRows()
            }
        )
        showGlassMenuDialog("Filter Apps", items)
    }

    private fun showOverflowMenu(anchor: android.view.View) {
        val items = mutableListOf<Pair<String, () -> Unit>>(
            (if (selectionMode) "Exit selection mode" else "Selection mode") to {
                selectionMode = !selectionMode; if (!selectionMode) selected.clear(); renderRows()
            },
            "Select all" to { selectionMode = true; selected.addAll(visibleRows().map { it.pkg }); renderRows() },
            "Invert selection" to {
                selectionMode = true
                val cur = visibleRows().map { it.pkg }.toSet()
                val next = cur.filter { it !in selected }
                selected.removeAll(cur)
                selected.addAll(next)
                renderRows()
            },
            "+ New group" to { createGroupDialog() },
            "Add to group" to { chooseGroupFilter() },
            "Manage groups" to { manageGroupsDialog() }
        )
        val hasSelection = selectionMode && selected.isNotEmpty()
        if (hasSelection) {
            items += "Freeze selected (${selected.size})" to { confirmBatchFreeze() }
            items += "Restore selected (${selected.size})" to { confirmBatchRestore() }
            if (isCustomGroupFilter()) {
                items += "Freeze this group" to { confirmBatchFreeze(forceGroupOnly = true) }
                items += "Restore this group" to { confirmBatchRestore(forceGroupOnly = true) }
            }
        } else {
            items += (if (isCustomGroupFilter()) "Freeze this group" else "Freeze all") to { confirmBatchFreeze() }
            items += (if (isCustomGroupFilter()) "Restore this group" else "Restore all") to { confirmBatchRestore() }
        }
        items += "Pin App Freezer shortcut" to { pinFreezeShortcut() }
        items += "Update dynamic shortcuts" to { updateDynamicFreezeShortcuts() }
        items += "Clear dynamic shortcuts" to { clearDynamicFreezeShortcuts() }
        items += "Refresh app list" to { reloadApps() }
        showGlassMenuDialog("Apps Menu", items)
    }

    private fun pinFreezeShortcut() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            toast("Pinned shortcuts require Android 8.0+")
            return
        }
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        if (!sm.isRequestPinShortcutSupported) {
            toast("Launcher does not support pinned shortcuts")
            return
        }
        val launchIntent = android.content.Intent(this, AppFreezeActivity::class.java).apply {
            action = android.content.Intent.ACTION_VIEW
        }
        val sc = android.content.pm.ShortcutInfo.Builder(this, "rog_app_freezer_pin")
            .setShortLabel("App Freezer")
            .setLongLabel("ROG App Freezer")
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()
        val ok = sm.requestPinShortcut(sc, null)
        toast(if (ok) "Shortcut pin request sent" else "Could not pin shortcut")
    }

    private fun updateDynamicFreezeShortcuts() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        val shortcuts = mutableListOf<android.content.pm.ShortcutInfo>()
        val mainIntent = android.content.Intent(this, AppFreezeActivity::class.java).apply {
            action = android.content.Intent.ACTION_VIEW
        }
        shortcuts += android.content.pm.ShortcutInfo.Builder(this, "rog_freezer_home")
            .setShortLabel("App Freezer")
            .setLongLabel("Open App Freezer")
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(mainIntent)
            .build()
        runCatching {
            sm.dynamicShortcuts = shortcuts
            toast("Dynamic shortcuts updated")
        }.onFailure {
            toast("Failed to update dynamic shortcuts")
        }
    }

    private fun clearDynamicFreezeShortcuts() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        sm.removeAllDynamicShortcuts()
        toast("Dynamic shortcuts cleared")
    }

    private fun renderRows() {
        if (!::list.isInitialized) return
        renderFilters()
        list.removeAllViews()
        val rows = if (activeTab == "APPS") {
            val q = search.text.toString().trim().lowercase(Locale.ROOT)
            allRows.filter { row ->
                val catOk = if (filterSystemApps) row.system else !row.system
                val stateOk = (row.frozen && filterFrozen) || (!row.frozen && filterActive)
                catOk && stateOk && (q.isBlank() || row.label.lowercase(Locale.ROOT).contains(q) || row.pkg.lowercase(Locale.ROOT).contains(q))
            }
        } else {
            visibleRows()
        }
        if (rows.isEmpty()) {
            list.addView(label("No matching applications.", 12f, 0xFFB8C9BD.toInt()).apply { setPadding(dp(10), dp(20), dp(10), dp(20)) })
            return
        }

        if (activeTab == "HOME" && gridMode) {
            val gsFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
            rows.chunked(5).forEach { chunk ->
                val rowView = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, dp(6), 0, dp(6))
                }
                chunk.forEach { row ->
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                        if (selectionMode && row.pkg in selected) background = pillBg(true)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            if (selectionMode) {
                                if (!selected.add(row.pkg)) selected.remove(row.pkg)
                                renderRows()
                            } else {
                                confirmAction(row)
                            }
                        }
                        setOnLongClickListener {
                            selectionMode = true; selected.add(row.pkg); renderRows(); true
                        }
                    }
                    val iconFrame = FrameLayout(this)
                    val img = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        if (row.frozen) {
                            colorFilter = gsFilter
                            alpha = 0.58f
                        }
                    }
                    bindLazyIcon(img, row.pkg)
                    iconFrame.addView(img, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
                    if (row.frozen) {
                        val badge = label("❄", 9f, Color.WHITE, true).apply {
                            gravity = Gravity.CENTER
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(0xDD2E6EA8.toInt())
                                setStroke(dp(1), 0xAA8EC8FF.toInt())
                            }
                        }
                        iconFrame.addView(badge, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END))
                    }
                    cell.addView(iconFrame, LinearLayout.LayoutParams(dp(54), dp(54)))
                    cell.addView(label(row.label, 10.5f, if (row.frozen) 0xFF9FB0BE.toInt() else 0xFFF2F7FC.toInt()).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, dp(4), 0, 0)
                    }, LinearLayout.LayoutParams(-1, -2))
                    rowView.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                }
                repeat(5 - chunk.size) {
                    rowView.addView(android.view.View(this), LinearLayout.LayoutParams(0, 0, 1f))
                }
                list.addView(rowView)
            }
            updateSelectionStatus()
            return
        }

        // Clean List Mode (Apps tab or Home List toggle)
        rows.forEach { row ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8)); background = glass(); elevation = dp(GlassSettings.elevationDp(uiGlassPrefs().getInt("glass_liquid_shadow", GlassSettings.DEFAULT_SHADOW))).toFloat()
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            card.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                if (row.frozen) alpha = 0.58f
                bindLazyIcon(this, row.pkg)
            })
            val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
            textCol.addView(label(row.label, 13f, if (row.frozen) 0xFFB0C0CE.toInt() else 0xFFF2F7FC.toInt(), true))
            textCol.addView(label(row.pkg, 9.5f, 0xFF9CB7A3.toInt()))
            val group = groupFor(row.pkg)
            if (group != null) textCol.addView(label("GROUP · $group", 9f, LiquidGlassUi.activeAccentColor))
            card.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

            if (activeTab == "APPS" || selectionMode) {
                val toggle = LiquidGlassToggle(this).apply {
                    setCheckedImmediate(row.pkg in selected)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(row.pkg) else selected.remove(row.pkg)
                        if (activeTab == "APPS") selectionMode = selected.isNotEmpty()
                        updateSelectionStatus()
                    }
                }
                card.addView(toggle)
            } else {
                val isRestore = row.owned && row.frozen
                val toggle = LiquidGlassToggle(this).apply {
                    setCheckedImmediate(isRestore)
                    isEnabled = !busy && canManage
                    setInterceptClickListener {
                        confirmAction(row)
                        true
                    }
                }
                card.addView(toggle)
            }
            card.setOnLongClickListener {
                selectionMode = true; selected.add(row.pkg); renderRows(); true
            }
            list.addView(card)
        }
        updateSelectionStatus()
        page.post { RogTextTheme.apply(page, this) }
    }

    private fun updateSelectionStatus() {
        updateBatchButtons()
        if (::status.isInitialized && selectionMode) status.text = "Selection mode · ${selected.size} selected · long press or tick apps"
    }

    private fun homePackage(): String? = runCatching {
        packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }.getOrNull()

    private fun isProtected(pkg: String): Boolean {
        val home = homePackage()
        return pkg == home || pkg in protectedPackages || pkg.startsWith("com.android.providers.") ||
            pkg.startsWith("com.android.server.") || pkg == "com.google.android.permissioncontroller"
    }

    private fun styleFreezeDialog(dialog: AlertDialog): AlertDialog {
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.let { tv ->
                if (tv.tag != "freeze_glass_heading" && !tv.text.isNullOrBlank()) {
                    tv.tag = "freeze_glass_heading"
                    tv.layoutParams = (tv.layoutParams as? LinearLayout.LayoutParams)?.apply {
                        width = LinearLayout.LayoutParams.WRAP_CONTENT
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    } ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    tv.setPadding(dp(14), dp(7), dp(16), dp(7))
                    tv.setTextColor(0xFFF5FFF6.toInt())
                    tv.background = pillBg(false, 22)
                }
            }
        }
        val up = getSharedPreferences("rog_ui", MODE_PRIVATE)
        val perf = false
        val userBlur = up.getInt("glass_blur", 4).coerceAtLeast(10)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            decorView.findViewById<View>(android.R.id.content)?.let { content ->
                val radius = dp(up.getInt("glass_corner_radius", 23).coerceIn(12, 32)).toFloat()
                val layers = mutableListOf<android.graphics.drawable.Drawable>()
                val wp = glassBackdropBmp?.takeIf { !it.isRecycled }
                if (wp != null) {
                    val blurredWp = if (!perf) LiquidGlassUi.softBlurred(wp, userBlur) else wp
                    layers += android.graphics.drawable.BitmapDrawable(resources, blurredWp).apply { gravity = Gravity.FILL }
                }
                layers += GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    if (wp != null) intArrayOf(0x42081018, 0x56050A10) else intArrayOf(0xE8101720.toInt(), 0xF0080D14.toInt())
                )
                layers += GradientDrawable().apply {
                    cornerRadius = radius
                    setStroke(dp(1), 0x55FFFFFF)
                }
                val layered = android.graphics.drawable.LayerDrawable(layers.toTypedArray())
                content.background = object : android.graphics.drawable.DrawableWrapper(layered) {
                    override fun getIntrinsicWidth(): Int = -1
                    override fun getIntrinsicHeight(): Int = -1
                    override fun getMinimumWidth(): Int = 0
                    override fun getMinimumHeight(): Int = 0
                }
                content.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, v.width, v.height, radius)
                    }
                }
                content.clipToOutline = true
            }
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.42f)
            if (android.os.Build.VERSION.SDK_INT >= 31 && !perf) {
                try {
                    addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    setBackgroundBlurRadius(dp(userBlur))
                } catch (_: Exception) { }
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
        return dialog
    }

    private fun confirmAction(row: AppRow) {
        if (!canManage || busy) return
        if (row.frozen && !row.owned) {
            AlertDialog.Builder(this).setTitle("Externally disabled app")
                .setMessage("${row.label} (${row.pkg}) was disabled outside ROG MANAGER. By default, ROG will not enable an app it did not freeze.\n\nTap ENABLE ANYWAY only if you want to run pm enable --user 0 for this package.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("ENABLE ANYWAY") { _, _ -> enableExternalApp(row) }
                .show().also { styleFreezeDialog(it) }; return
        }
        if (!row.frozen && isProtected(row.pkg)) {
            Toast.makeText(this, "This package is protected.", Toast.LENGTH_LONG).show(); return
        }
        AlertDialog.Builder(this).setTitle(if (row.frozen) "Restore app?" else "Freeze app?")
            .setMessage(if (row.frozen) "Enable ${row.label} again?" else "Disable and force-stop ${row.label}? App data is retained.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (row.frozen) "Restore" else "Freeze") { _, _ -> runBatch(listOf(row), restoring = row.frozen) }.show().also { styleFreezeDialog(it) }
    }

    private fun enableExternalApp(row: AppRow) {
        if (busy || !canManage) return
        if (!row.pkg.matches(Regex("[A-Za-z0-9_.]+"))) {
            Toast.makeText(this, "Invalid package name.", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true; renderRows()
        status.text = "Enabling ${row.label}…"
        worker.execute {
            val (code, out) = runCatching { runRoot("pm enable --user 0 ${row.pkg}") }
                .getOrElse { -1 to (it.message ?: "root command failed") }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                if (code == 0) {
                    Toast.makeText(this, "Enabled ${row.label}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Enable failed: ${ActionResultFormatter.sanitize(out.trim()).ifBlank { "root error" }.take(120)}", Toast.LENGTH_LONG).show()
                }
                reloadApps()
            }
        }
    }

    private fun confirmBatchFreeze(forceGroupOnly: Boolean = false) {
        val scopeLabel: String
        val pool: List<AppRow>
        val useSelected = !forceGroupOnly && selectionMode && selected.isNotEmpty()
        when {
            useSelected -> {
                scopeLabel = "selected (${selected.size})"
                pool = allRows.filter { it.pkg in selected }
            }
            isCustomGroupFilter() -> {
                scopeLabel = "group '$activeFilter'"
                pool = allRows.filter { groupFor(it.pkg) == activeFilter }
            }
            else -> {
                scopeLabel = activeFilter
                pool = allRows.filter { if (activeFilter == "SYSTEM APPS") it.system else !it.system }
            }
        }
        val candidates = pool.filter { !it.frozen && !isProtected(it.pkg) && (!it.system || activeFilter == "SYSTEM APPS" || isCustomGroupFilter() || useSelected) }
        if (candidates.isEmpty()) { Toast.makeText(this, "No eligible applications to freeze in $scopeLabel.", Toast.LENGTH_LONG).show(); return }
        val btnText = if (useSelected) "FREEZE (${candidates.size})" else if (isCustomGroupFilter()) "FREEZE GROUP" else "FREEZE ALL"
        AlertDialog.Builder(this).setTitle("Freeze ${candidates.size} app(s) in $scopeLabel?")
            .setMessage("App data is kept. Protected & externally disabled apps are skipped.")
            .setNegativeButton("Cancel", null).setPositiveButton(btnText) { _, _ -> runBatch(candidates, restoring = false) }.show().also { styleFreezeDialog(it) }
    }

    private fun confirmBatchRestore(forceGroupOnly: Boolean = false) {
        val scopeLabel: String
        val candidates: List<AppRow>
        val useSelected = !forceGroupOnly && selectionMode && selected.isNotEmpty()
        when {
            useSelected -> {
                scopeLabel = "selected (${selected.size})"
                candidates = allRows.filter { it.pkg in selected && it.owned && it.frozen }
            }
            isCustomGroupFilter() -> {
                scopeLabel = "group '$activeFilter'"
                candidates = allRows.filter { groupFor(it.pkg) == activeFilter && it.owned && it.frozen }
            }
            else -> {
                scopeLabel = "all ROG-managed apps"
                candidates = allRows.filter { it.owned && it.frozen }
            }
        }
        if (candidates.isEmpty()) { Toast.makeText(this, "No ROG-owned frozen apps to restore in $scopeLabel.", Toast.LENGTH_LONG).show(); return }
        val btnText = if (useSelected) "RESTORE (${candidates.size})" else if (isCustomGroupFilter()) "RESTORE GROUP" else "RESTORE ALL"
        AlertDialog.Builder(this).setTitle("Restore ${candidates.size} app(s) from $scopeLabel?")
            .setMessage("Only packages in the ROG ownership ledger will be restored.")
            .setNegativeButton("Cancel", null).setPositiveButton(btnText) { _, _ -> runBatch(candidates, restoring = true) }.show().also { styleFreezeDialog(it) }
    }

    private fun runBatch(rows: List<AppRow>, restoring: Boolean) {
        if (busy || !canManage) return
        busy = true; renderRows()
        status.text = if (restoring) "Restoring ${rows.size} apps…" else "Freezing ${rows.size} apps…"
        worker.execute {
            var success = 0; var failed = 0; var skipped = 0; var unchanged = 0
            val details = StringBuilder()
            rows.forEach { row ->
                if (!restoring && isProtected(row.pkg)) { skipped++; details.append("SKIP|PROTECTED|${row.pkg}\n"); return@forEach }
                if (restoring && !row.owned) { skipped++; details.append("SKIP|NOT_OWNED|${row.pkg}\n"); return@forEach }
                if (restoring && !row.frozen || !restoring && row.frozen) { unchanged++; return@forEach }
                if (!row.pkg.matches(Regex("[A-Za-z0-9_.]+"))) { failed++; details.append("FAIL|INVALID|${row.pkg}\n"); return@forEach }
                val action = if (restoring) "restore" else "freeze"
                val (code, output) = runCatching {
                    runRoot("sh /data/adb/rog_manager/rog/app_freezer.sh $action ${row.pkg}")
                }.getOrElse { -1 to (it.message ?: "root command failed") }
                val expected = if (restoring) "OK|RESTORED|${row.pkg}" else "OK|FROZEN|${row.pkg}"
                if (code == 0 && output.lineSequence().any { it.trim().startsWith(expected) }) {
                    success++; details.append("PASS|${action.uppercase(Locale.ROOT)}|${row.pkg}\n")
                } else { failed++; details.append("FAIL|${row.pkg}|${output.trim().replace('\n',' ').take(180)}\n") }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                selected.clear(); selectionMode = false
                val summaryParts = mutableListOf<String>()
                if (success > 0) summaryParts += if (failed == 0 && skipped == 0 && unchanged == 0) "$success app${if (success == 1) "" else "s"}" else "$success ok"
                if (failed > 0) summaryParts += "$failed failed"
                if (skipped > 0) summaryParts += "$skipped skipped"
                if (unchanged > 0) summaryParts += "$unchanged unchanged"
                val shortSummary = if (summaryParts.isEmpty()) "No changes" else "Done · " + summaryParts.joinToString(", ")
                status.text = shortSummary
                Toast.makeText(this, shortSummary, Toast.LENGTH_SHORT).show()
                reloadApps()
            }
        }
    }

    private fun createGroupDialog() {
        val input = EditText(this).apply { hint = "Group name"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Create app group").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim().take(28)
                if (name.isBlank() || name in listOf("All", "User", "System", "Frozen", "USER APPS", "SYSTEM APPS", "FROZEN") || name in customGroups()) {
                    Toast.makeText(this, "Invalid or existing group name.", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putStringSet("groups", (customGroups() + name).toSet()).apply()
                    activeFilter = name; renderRows()
                }
            }.show().also { styleFreezeDialog(it) }
    }

    private fun manageGroupsDialog() {
        val groups = customGroups().sorted()
        if (groups.isEmpty()) {
            Toast.makeText(this, "No custom groups yet.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Manage custom groups")
            .setItems(groups.toTypedArray()) { _, which ->
                val group = groups[which]
                AlertDialog.Builder(this).setTitle(group)
                    .setItems(arrayOf("Rename group", "Delete group")) { _, action ->
                        if (action == 0) {
                            val input = EditText(this).apply { setText(group); setSingleLine(true) }
                            AlertDialog.Builder(this).setTitle("Rename group").setView(input)
                                .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                                    val next = input.text.toString().trim().take(28)
                                    if (next.isBlank() || (next in customGroups() && next != group)) {
                                        Toast.makeText(this, "Invalid or existing group name.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        prefs.edit().putStringSet("groups", (customGroups() - group + next).toSet()).apply()
                                        allRows.filter { groupFor(it.pkg) == group }.forEach {
                                            prefs.edit().putString("pkg_group:${it.pkg}", next).apply()
                                        }
                                        if (activeFilter == group) activeFilter = next
                                        renderRows()
                                    }
                                }.show().also { styleFreezeDialog(it) }
                        } else {
                            AlertDialog.Builder(this).setTitle("Delete $group?")
                                .setMessage("Applications will remain installed. Their group assignments will be cleared.")
                                .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                                    prefs.edit().putStringSet("groups", (customGroups() - group).toSet()).apply()
                                    allRows.filter { groupFor(it.pkg) == group }.forEach {
                                        prefs.edit().remove("pkg_group:${it.pkg}").apply()
                                    }
                                    if (activeFilter == group) activeFilter = "USER APPS"
                                    renderRows()
                                }.show().also { styleFreezeDialog(it) }
                        }
                    }.show().also { styleFreezeDialog(it) }
            }.show().also { styleFreezeDialog(it) }
    }

    private fun chooseGroupFilter() {
        if (selected.isEmpty()) {
            selectionMode = true
            Toast.makeText(this, "Select apps first, then tap Add to Group.", Toast.LENGTH_SHORT).show()
            renderRows()
            return
        }
        val groups = customGroups().sorted()
        if (groups.isEmpty()) {
            createGroupDialog()
            return
        }
        AlertDialog.Builder(this).setTitle("Add ${selected.size} app(s) to group")
            .setItems(groups.toTypedArray()) { _, which ->
                selected.forEach { prefs.edit().putString("pkg_group:$it", groups[which]).apply() }
                Toast.makeText(this, "Added to ${groups[which]}", Toast.LENGTH_SHORT).show()
                selected.clear(); selectionMode = false; renderRows()
            }
            .setPositiveButton("+ New Group") { _, _ -> createGroupDialog() }
            .setNeutralButton("Remove group") { _, _ ->
                selected.forEach { prefs.edit().remove("pkg_group:$it").apply() }
                selected.clear(); selectionMode = false; renderRows()
            }.show().also { styleFreezeDialog(it) }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        iconWorker.shutdownNow()
        super.onDestroy()
    }
}
