package com.kynos88.rog

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Checkable

/** Reusable optical Liquid Glass helpers: luminous active glow layers + glossy 3D pill toggle. */
/** Single source of truth for Liquid Glass defaults and clamped ranges across every screen & dialog. */
internal object GlassSettings {
    const val DEFAULT_PALETTE_INDEX = 0 // default wp (green leaf dew)
    const val DEFAULT_TEXT_COLOR = 0xFFFFFFFF.toInt() // #FFFFFF
    const val DEFAULT_BLUR_DP = 2
    const val DEFAULT_TINT = 38
    const val DEFAULT_CORNER_RADIUS_DP = 23
    const val DEFAULT_REFRACTION = 102
    const val DEFAULT_DEPTH = 193
    const val DEFAULT_RIM_LIGHT = 125
    const val DEFAULT_VIBRANCY = 18
    const val DEFAULT_SHADOW = 110

    const val MAX_BLUR_DP = 30
    const val MAX_TINT = 100
    const val MAX_CORNER_RADIUS_DP = 40
    const val MAX_REFRACTION = 300
    const val MAX_DEPTH = 300
    const val MAX_RIM_LIGHT = 200
    const val MAX_VIBRANCY = 100
    const val MAX_SHADOW = 300

    fun elevationDp(shadowPercent: Int): Int =
        ((shadowPercent.coerceIn(0, MAX_SHADOW) / 300f) * 18f + 0.5f).toInt()
}

internal object LiquidGlassUi {
    /** Active theme accent & rim colors synced from MainActivity so toggles & sliders match any palette. */
    @Volatile var activeAccentColor: Int = 0xFFF5FFF6.toInt()
    @Volatile var activeStrokeColor: Int = 0xEEB3EEFF.toInt()
    @Volatile var activeCornerRadiusDp: Int = 23
    @Volatile var activeBlurDp: Int = 4

    @Volatile private var cachedBlurSrcId: Int = 0
    @Volatile private var cachedBlurRadius: Int = -1
    @Volatile private var cachedSoftBmp: Bitmap? = null

    /** Fast downscaled box blur so LiquidGlassUi.surface() gets a real blurred soft layer everywhere. */
    fun softBlurred(src: Bitmap, blurDp: Int = activeBlurDp): Bitmap {
        val id = System.identityHashCode(src)
        val r = blurDp.coerceIn(1, 18)
        val existing = cachedSoftBmp
        if (existing != null && !existing.isRecycled && cachedBlurSrcId == id && cachedBlurRadius == r) {
            return existing
        }
        val scale = (1f / (2.5f + r * 0.35f)).coerceIn(0.10f, 0.35f)
        val sw = (src.width * scale).toInt().coerceAtLeast(16)
        val sh = (src.height * scale).toInt().coerceAtLeast(16)
        val small = runCatching { Bitmap.createScaledBitmap(src, sw, sh, true) }.getOrNull() ?: return src
        val out = small.copy(Bitmap.Config.ARGB_8888, true) ?: return small
        if (out !== small && small !== src) small.recycle()
        val w = out.width; val h = out.height
        val pix = IntArray(w * h)
        out.getPixels(pix, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val rad = (r / 2).coerceIn(1, 6)
        val div = rad * 2 + 1
        repeat(2) {
            for (y in 0 until h) {
                var rs = 0; var gs = 0; var bs = 0; var row = y * w
                for (x in -rad..rad) {
                    val p = pix[row + x.coerceIn(0, w - 1)]
                    rs += (p ushr 16) and 0xFF; gs += (p ushr 8) and 0xFF; bs += p and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = (0xFF shl 24) or ((rs / div) shl 16) or ((gs / div) shl 8) or (bs / div)
                    val pOut = pix[row + (x - rad).coerceIn(0, w - 1)]
                    val pIn = pix[row + (x + rad + 1).coerceIn(0, w - 1)]
                    rs += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    gs += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    bs += (pIn and 0xFF) - (pOut and 0xFF)
                }
            }
            for (x in 0 until w) {
                var rs = 0; var gs = 0; var bs = 0
                for (y in -rad..rad) {
                    val p = tmp[y.coerceIn(0, h - 1) * w + x]
                    rs += (p ushr 16) and 0xFF; gs += (p ushr 8) and 0xFF; bs += p and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = (0xFF shl 24) or ((rs / div) shl 16) or ((gs / div) shl 8) or (bs / div)
                    val pOut = tmp[(y - rad).coerceIn(0, h - 1) * w + x]
                    val pIn = tmp[(y + rad + 1).coerceIn(0, h - 1) * w + x]
                    rs += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    gs += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    bs += (pIn and 0xFF) - (pOut and 0xFF)
                }
            }
        }
        out.setPixels(pix, 0, w, 0, 0, w, h)
        cachedBlurSrcId = id
        cachedBlurRadius = r
        cachedSoftBmp = out
        return out
    }

    /** Tint CheckBox/RadioButton with the active Liquid Glass theme accent & crisp unchecked rim. */
    fun styleCompoundButton(
        btn: android.widget.CompoundButton,
        accentColor: Int = activeAccentColor,
        uncheckedColor: Int = 0xCCE0ECF5.toInt()
    ) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        btn.buttonTintList = android.content.res.ColorStateList(states, intArrayOf(accentColor, uncheckedColor))
    }

    /** Build translucent optical Liquid Glass bar layers shared by SeekBar and horizontal ProgressBar. */
    private fun glassTrackDrawable(
        density: Float,
        trackH: Int,
        accentColor: Int,
        strokeColor: Int
    ): LayerDrawable {
        val radius = density * 99f
        val strokePx = (density * 1f).toInt().coerceAtLeast(1)

        val bgFill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x22101A26, 0x340A121C)
        ).apply {
            cornerRadius = radius
            setStroke(strokePx, Color.argb(0x4C, 0xFF, 0xFF, 0xFF))
        }
        val bgSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x24FFFFFF, 0x04FFFFFF, 0x00000000)
        ).apply { cornerRadius = radius }
        val bgLayer = LayerDrawable(arrayOf(bgFill, bgSheen))

        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        val accentStart = Color.argb(0x62, (r * 0.78f).toInt(), (g * 0.78f).toInt(), (b * 0.78f).toInt())
        val accentEnd = Color.argb(0x88, (r + (255 - r) * 0.30f).toInt(), (g + (255 - g) * 0.30f).toInt(), (b + (255 - b) * 0.30f).toInt())
        val progFill = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentStart, accentEnd)
        ).apply {
            cornerRadius = radius
            setStroke(strokePx, Color.argb(0xAA, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor)))
        }
        val progSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x44FFFFFF, 0x0AFFFFFF, 0x00000000)
        ).apply { cornerRadius = radius }
        val progLayer = LayerDrawable(arrayOf(progFill, progSheen))
        val progClip = android.graphics.drawable.ClipDrawable(progLayer, android.view.Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)

        return LayerDrawable(arrayOf(bgLayer, progClip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            setLayerHeight(0, trackH)
            setLayerGravity(0, android.view.Gravity.CENTER_VERTICAL)
            setLayerHeight(1, trackH)
            setLayerGravity(1, android.view.Gravity.CENTER_VERTICAL)
        }
    }

    /** Style any horizontal ProgressBar with a clear translucent Liquid Glass track & theme fill. */
    fun styleProgressBar(
        bar: android.widget.ProgressBar,
        heightDp: Float = 8f,
        accentColor: Int = activeAccentColor,
        strokeColor: Int = activeStrokeColor
    ) {
        val d = bar.resources.displayMetrics.density
        val trackH = (d * heightDp).toInt().coerceAtLeast(6)
        bar.progressTintList = null
        bar.progressBackgroundTintList = null
        bar.progressDrawable = glassTrackDrawable(d, trackH, accentColor, strokeColor)
    }

    /** Style any Android SeekBar with a translucent Liquid Glass track, glassy theme fill, and 3D glass sphere thumb. */
    fun styleSeekBar(
        bar: android.widget.SeekBar,
        accentColor: Int = activeAccentColor,
        strokeColor: Int = activeStrokeColor
    ) {
        val d = bar.resources.displayMetrics.density
        val trackH = (d * 10f).toInt().coerceAtLeast(6)
        val thumbSize = (d * 24f).toInt().coerceAtLeast(20)

        bar.progressDrawable = glassTrackDrawable(d, trackH, accentColor, strokeColor)
        bar.splitTrack = false

        val thumbOuter = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = thumbSize * 0.65f
            setGradientCenter(0.35f, 0.30f)
            colors = intArrayOf(
                0xCCFFFFFF.toInt(),
                Color.argb(0x58, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.argb(0xA6, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor))
            )
            setSize(thumbSize, thumbSize)
            setStroke((d * 1.25f).toInt().coerceAtLeast(1), 0xEEFFFFFF.toInt())
        }
        val thumbGlint = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xC8FFFFFF.toInt())
            setSize((thumbSize * 0.34f).toInt().coerceAtLeast(4), (thumbSize * 0.22f).toInt().coerceAtLeast(3))
        }
        val thumb = LayerDrawable(arrayOf(thumbOuter, thumbGlint)).apply {
            setLayerGravity(1, android.view.Gravity.TOP or android.view.Gravity.START)
            setLayerInset(1, (d * 5.0f).toInt(), (d * 3.5f).toInt(), 0, 0)
        }
        bar.thumb = thumb
        bar.thumbOffset = (d * 2f).toInt()
        bar.minimumHeight = (d * 34f).toInt()
    }

    /**
     * True optical Liquid Glass active overlay: keeps refraction visible underneath instead of
     * painting an opaque blue fill. Uses a subtle pearlescent wash (or theme-supplied translucent
     * tint), glossy top specular sheen, and a crisp luminous rim so active controls stay in sync
     * with whatever palette/wallpaper the user applies.
     */
    fun activeGlowOverlay(
        cornerRadiusPx: Float,
        strokePx: Int,
        tintColors: IntArray? = null,
        strokeColor: Int? = null
    ): Drawable {
        val fillColors = if (tintColors != null && tintColors.size >= 2) {
            tintColors.map { c ->
                val a = (Color.alpha(c) * 0.22f).toInt().coerceIn(0x12, 0x2E)
                Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
            }.toIntArray()
        } else {
            intArrayOf(0x280A0F14, 0x140A0F14, 0x200A0F14)
        }
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            fillColors
        ).apply {
            cornerRadius = cornerRadiusPx
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x2EFFFFFF, 0x0AFFFFFF, 0x00FFFFFF, 0x12FFFFFF)
        ).apply {
            cornerRadius = cornerRadiusPx
        }
        val rimColor = if (strokeColor != null) {
            Color.argb(0x66, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor))
        } else {
            0x58FFFFFF.toInt()
        }
        val rim = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setStroke(strokePx.coerceAtLeast(1), rimColor)
        }
        return LayerDrawable(arrayOf(fill, sheen, rim))
    }

    /** Subtle smoked glass rim overlay for inactive Liquid Glass pills/cards. */
    fun inactiveRimOverlay(cornerRadiusPx: Float, strokePx: Int): Drawable {
        val shade = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x0AFFFFFF, 0x00000000, 0x0A080C12)
        ).apply {
            cornerRadius = cornerRadiusPx
        }
        val rim = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setStroke(strokePx.coerceAtLeast(1), 0x18FFFFFF)
        }
        return LayerDrawable(arrayOf(shade, rim))
    }

    /** Crisp dark smoked optical glass pill button background for AlertDialogs across all activities. */
    fun pillButtonBackground(
        cornerRadiusPx: Float,
        strokePx: Int,
        isPositive: Boolean,
        accentColor: Int = activeAccentColor,
        strokeColor: Int = activeStrokeColor
    ): Drawable {
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (isPositive) {
                intArrayOf(
                    Color.argb(0x7A, (Color.red(accentColor) * 0.36f + 16).toInt(), (Color.green(accentColor) * 0.36f + 22).toInt(), (Color.blue(accentColor) * 0.36f + 30).toInt()),
                    Color.argb(0x88, (Color.red(accentColor) * 0.22f + 8).toInt(), (Color.green(accentColor) * 0.22f + 12).toInt(), (Color.blue(accentColor) * 0.22f + 18).toInt())
                )
            } else {
                intArrayOf(0x66121A24, 0x7A0A0F16)
            }
        ).apply { cornerRadius = cornerRadiusPx }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(if (isPositive) 0x36FFFFFF else 0x20FFFFFF, 0x04FFFFFF, 0x00000000)
        ).apply { cornerRadius = cornerRadiusPx }
        val rim = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setStroke(
                strokePx.coerceAtLeast(1),
                if (isPositive) Color.argb(0xB8, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor))
                else 0x58FFFFFF
            )
        }
        return LayerDrawable(arrayOf(fill, sheen, rim))
    }

    /** Apply consistent dark smoked Liquid Glass pill styling and non-clipping layout to a dialog Button. */
    fun styleDialogButton(btn: android.widget.Button, isPositive: Boolean) {
        val d = btn.resources.displayMetrics.density
        val stroke = (d * 1f).toInt().coerceAtLeast(1)
        val radius = d * 14f
        btn.isAllCaps = false
        btn.textSize = 11.5f
        btn.isSingleLine = true
        btn.maxLines = 1
        btn.ellipsize = null
        btn.minWidth = 0
        btn.minimumWidth = 0
        btn.minHeight = (d * 38f).toInt()
        btn.minimumHeight = (d * 38f).toInt()
        btn.setPadding((d * 13f).toInt(), (d * 8f).toInt(), (d * 13f).toInt(), (d * 8f).toInt())
        btn.background = pillButtonBackground(radius, stroke, isPositive)
        btn.setTextColor(if (isPositive) 0xFFFFFFFF.toInt() else 0xE6EAF2F8.toInt())
        (btn.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.leftMargin = (d * 4f).toInt()
            lp.rightMargin = (d * 4f).toInt()
            lp.topMargin = (d * 6f).toInt()
            lp.bottomMargin = (d * 6f).toInt()
            btn.layoutParams = lp
        }
        (btn.parent as? android.widget.LinearLayout)?.let { bar ->
            bar.setPadding((d * 10f).toInt(), (d * 4f).toInt(), (d * 10f).toInt(), (d * 10f).toInt())
            bar.gravity = android.view.Gravity.CENTER_VERTICAL
        }
    }

    /** Wallpaper-free clear translucent glass pill for buttons/rows nested inside glass cards. */
    fun clearGlassPill(
        cornerRadiusPx: Float,
        strokePx: Int,
        isActive: Boolean,
        tintColors: IntArray? = null,
        strokeColor: Int? = null,
    ): Drawable {
        val fillColors = if (isActive && tintColors != null && tintColors.size >= 2) {
            tintColors.map { c ->
                val a = (Color.alpha(c) * 0.24f).toInt().coerceIn(0x1E, 0x3A)
                Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
            }.toIntArray()
        } else if (isActive) {
            intArrayOf(0x36FFFFFF, 0x1EFFFFFF)
        } else {
            intArrayOf(0x2018222E, 0x180E141C)
        }
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            fillColors
        ).apply { cornerRadius = cornerRadiusPx }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (isActive) intArrayOf(0x2EFFFFFF, 0x0AFFFFFF, 0x00FFFFFF)
            else intArrayOf(0x1EFFFFFF, 0x05FFFFFF, 0x00FFFFFF)
        ).apply { cornerRadius = cornerRadiusPx }
        val rimColor = when {
            isActive && strokeColor != null -> Color.argb(0x88, Color.red(strokeColor), Color.green(strokeColor), Color.blue(strokeColor))
            isActive -> 0x6EFFFFFF.toInt()
            else -> 0x36FFFFFF.toInt()
        }
        val rim = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setStroke(strokePx.coerceAtLeast(1), rimColor)
        }
        return LayerDrawable(arrayOf(fill, sheen, rim))
    }

    /** Build a Liquid Glass drawable with active/inactive visual separation. */
    fun surface(
        backdrop: Bitmap?,
        screenW: Int,
        screenH: Int,
        cornerRadiusPx: Float,
        tintPercent: Int,
        refraction: Int,
        depth: Int,
        rimLight: Int,
        vibrancy: Int,
        shadow: Int = GlassSettings.DEFAULT_SHADOW,
        active: Boolean,
        performanceMode: Boolean,
        strokePx: Int,
        fallbackColors: IntArray,
        fallbackStroke: Int,
        activeTintColors: IntArray? = null,
        activeStrokeColor: Int? = null,
    ): Drawable {
        val useShader = Build.VERSION.SDK_INT >= 33 && !performanceMode && backdrop != null
        val base: Drawable = if (useShader && backdrop != null) {
            LiquidGlassDrawable(
                backdrop, softBlurred(backdrop, activeBlurDp), screenW.coerceAtLeast(1), screenH.coerceAtLeast(1),
                cornerRadiusPx, tintPercent, 0xFF1A1E24.toInt(), refraction, depth, rimLight, vibrancy, shadow,
                iosStyle = true
            )
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                fallbackColors
            ).apply {
                cornerRadius = cornerRadiusPx
                setStroke(strokePx.coerceAtLeast(1), fallbackStroke)
            }
        }
        val overlay = if (active) activeGlowOverlay(cornerRadiusPx, strokePx, activeTintColors, activeStrokeColor) else null
        return if (overlay != null) LayerDrawable(arrayOf(base, overlay)) else base
    }
}

/**
 * Custom glossy optical Liquid Glass pill toggle switch matching the ROG MANAGER Water Splash
 * aesthetic: smoked translucent glass when OFF, luminous cyan-blue glass with a 3D specular
 * floating thumb when ON. Drop-in replacement for Switch (`isChecked`, `setOnCheckedChangeListener`).
 */
internal class LiquidGlassToggle(context: Context) : View(context), Checkable {
    private val density = context.resources.displayMetrics.density
    private fun dpF(v: Float) = v * density

    private var checked = false
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var listener: ((LiquidGlassToggle, Boolean) -> Unit)? = null
    private var interceptClick: ((LiquidGlassToggle) -> Boolean)? = null

    private val trackRect = RectF()
    private val innerRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (!isEnabled) return@setOnClickListener
            val handled = interceptClick?.invoke(this) ?: false
            if (!handled) toggle()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = dpF(54f).toInt()
        val desiredH = dpF(30f).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun isChecked(): Boolean = checked

    override fun setChecked(value: Boolean) {
        if (checked == value) return
        checked = value
        animateTo(if (checked) 1f else 0f)
        listener?.invoke(this, checked)
    }

    fun setCheckedImmediate(value: Boolean) {
        animator?.cancel()
        checked = value
        progress = if (value) 1f else 0f
        invalidate()
    }

    override fun toggle() {
        setChecked(!checked)
    }

    fun setOnCheckedChangeListener(l: ((LiquidGlassToggle, Boolean) -> Unit)?) {
        listener = l
    }

    /** Optional hook when tapping should open a confirmation dialog instead of flipping immediately. */
    fun setInterceptClickListener(l: ((LiquidGlassToggle) -> Boolean)?) {
        interceptClick = l
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        if (!isAttachedToWindow) {
            progress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 170L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val cl = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * cl).toInt()
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * cl).toInt()
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * cl).toInt()
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * cl).toInt()
        return Color.argb(a, r, g, b)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = dpF(1.5f)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= pad * 2f || h <= pad * 2f) return

        trackRect.set(pad, pad, w - pad, h - pad)
        val radius = trackRect.height() * 0.5f

        val alphaScale = if (isEnabled) 1f else 0.45f

        // 1. Track base fill (smoked dark glass OFF -> active theme Liquid Glass ON)
        val ac = LiquidGlassUi.activeAccentColor
        val onLeft = Color.argb(0xC6, (Color.red(ac) * 0.72f).toInt(), (Color.green(ac) * 0.72f).toInt(), (Color.blue(ac) * 0.72f).toInt())
        val onRight = Color.argb(0xDC, (Color.red(ac) + (255 - Color.red(ac)) * 0.28f).toInt(), (Color.green(ac) + (255 - Color.green(ac)) * 0.28f).toInt(), (Color.blue(ac) + (255 - Color.blue(ac)) * 0.28f).toInt())
        val cLeft = lerpColor(0x5A1C2A3B, onLeft, progress)
        val cRight = lerpColor(0x460E1826, onRight, progress)
        trackPaint.shader = LinearGradient(
            trackRect.left, trackRect.top, trackRect.right, trackRect.bottom,
            cLeft, cRight, Shader.TileMode.CLAMP
        )
        trackPaint.alpha = (255 * alphaScale).toInt()
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        // 2. Inner top glossy sheen inside track
        innerRect.set(trackRect.left + dpF(1f), trackRect.top + dpF(1f), trackRect.right - dpF(1f), trackRect.centerY() + dpF(1f))
        sheenPaint.shader = LinearGradient(
            0f, innerRect.top, 0f, innerRect.bottom,
            0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
        )
        sheenPaint.alpha = (255 * alphaScale).toInt()
        canvas.drawRoundRect(innerRect, radius, radius, sheenPaint)

        // 3. Soft cyan inner glow when ON
        if (progress > 0.02f) {
            glowPaint.shader = RadialGradient(
                trackRect.centerX(), trackRect.centerY(), trackRect.width() * 0.55f,
                intArrayOf(Color.argb((110 * progress * alphaScale).toInt(), 110, 232, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(trackRect, radius, radius, glowPaint)
        }

        // 4. Crisp specular track rim
        rimPaint.strokeWidth = dpF(1.25f)
        rimPaint.shader = LinearGradient(
            trackRect.left, trackRect.top, trackRect.right, trackRect.bottom,
            lerpColor(0x88CFE2F5.toInt(), 0xEEB8F0FF.toInt(), progress),
            lerpColor(0x44FFFFFF, 0xBB7CD8FF.toInt(), progress),
            Shader.TileMode.CLAMP
        )
        rimPaint.alpha = (255 * alphaScale).toInt()
        canvas.drawRoundRect(trackRect, radius, radius, rimPaint)

        // 5. 3D Liquid Glass circular thumb
        val thumbPad = dpF(2.8f)
        val thumbR = (trackRect.height() - thumbPad * 2f) * 0.5f
        val cxMin = trackRect.left + thumbPad + thumbR
        val cxMax = trackRect.right - thumbPad - thumbR
        val cx = cxMin + (cxMax - cxMin) * progress
        val cy = trackRect.centerY()

        // Soft drop shadow beneath thumb
        thumbShadowPaint.color = Color.argb((95 * alphaScale).toInt(), 2, 10, 22)
        canvas.drawCircle(cx, cy + dpF(1.4f), thumbR * 1.02f, thumbShadowPaint)

        // Translucent optical glass sphere body
        val thumbTop = lerpColor(0xAA899BB0.toInt(), 0xE6D8F8FF.toInt(), progress)
        val thumbMid = lerpColor(0x6645566B, 0xAA6ED8FF.toInt(), progress)
        val thumbBot = lerpColor(0x99A5B8CC.toInt(), 0xCCE8FCFF.toInt(), progress)
        thumbPaint.shader = RadialGradient(
            cx - thumbR * 0.25f, cy - thumbR * 0.30f, thumbR * 1.25f,
            intArrayOf(thumbTop, thumbMid, thumbBot),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
        )
        thumbPaint.alpha = (255 * alphaScale).toInt()
        canvas.drawCircle(cx, cy, thumbR, thumbPaint)

        // Thumb specular rim highlight
        thumbRimPaint.strokeWidth = dpF(1.1f)
        thumbRimPaint.color = Color.argb((220 * alphaScale).toInt(), 240, 252, 255)
        canvas.drawCircle(cx, cy, thumbR - dpF(0.5f), thumbRimPaint)

        // Crisp top-left curved glint dot
        glintPaint.color = Color.argb((210 * alphaScale).toInt(), 255, 255, 255)
        canvas.drawCircle(cx - thumbR * 0.32f, cy - thumbR * 0.32f, thumbR * 0.24f, glintPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
