package com.kynos88.rog

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * iOS Liquid Glass animated capsule pill loader inspired by the user's loading bar reference.
 *
 * Uses a completely transparent background (never renders a black box) so it blends naturally
 * over any Liquid Glass sheet, card, or wallpaper backdrop.
 *
 * - `showLabel = true`  → Full mode: renders "LOADING" above the glossy capsule pill.
 * - `showLabel = false` → Mini mode: renders only the compact glossy capsule pill for inline rows.
 */
class LiquidGlassLoadingView @JvmOverloads constructor(
    context: Context,
    private val showLabel: Boolean = false,
    accentOverride: Int? = null,
    private val labelText: String = "LOADING"
) : View(context) {

    private var customAccent: Int? = accentOverride
    private var phase: Float = 0f
    private var animator: ValueAnimator? = null

    private val trackRect = RectF()
    private val fillRect = RectF()
    private val highlightRect = RectF()
    private val clipPath = Path()

    private val trackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    init {
        setWillNotDraw(false)
        setBackgroundColor(Color.TRANSPARENT)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = labelText
    }

    fun setAccentColor(color: Int) {
        customAccent = color
        invalidate()
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun resolveAccent(): Int = customAccent ?: LiquidGlassUi.activeAccentColor

    private fun lighten(color: Int, factor: Float): Int {
        val r = (Color.red(color) + (255 - Color.red(color)) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * factor).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color) * (1f - factor)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * (1f - factor)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * (1f - factor)).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun ensureAnimatorRunning() {
        if (!isAttachedToWindow || visibility != VISIBLE) {
            stopAnimator()
            return
        }
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1450L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimator() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureAnimatorRunning()
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) ensureAnimatorRunning() else stopAnimator()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) ensureAnimatorRunning() else stopAnimator()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultW = if (showLabel) dp(188f).toInt() else dp(44f).toInt()
        val defaultH = if (showLabel) dp(64f).toInt() else dp(16f).toInt()
        val w = resolveSize(defaultW + paddingLeft + paddingRight, widthMeasureSpec)
        val h = resolveSize(defaultH + paddingTop + paddingBottom, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 4f || availH <= 4f) return

        val left = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val strokeW = if (showLabel) dp(1.25f) else dp(0.9f)

        val pillH: Float
        val pillTop: Float
        val pillW = (availW - strokeW * 2f).coerceAtLeast(8f)
        val pillLeft = left + strokeW

        if (showLabel) {
            pillH = (availH * 0.44f).coerceIn(dp(18f), dp(30f))
            pillTop = top + availH - pillH - strokeW

            val textSize = (availH * 0.30f).coerceIn(dp(13f), dp(22f))
            labelPaint.textSize = textSize
            labelPaint.letterSpacing = 0.14f
            labelPaint.color = withAlpha(0xFFEBF5F9.toInt(), 230)
            labelPaint.setShadowLayer(dp(4f), 0f, dp(1f), 0x66000000)
            val labelBaseline = pillTop - dp(8f)
            canvas.drawText(labelText, left + availW * 0.5f, labelBaseline, labelPaint)
            labelPaint.clearShadowLayer()
        } else {
            pillH = (availH - strokeW * 2f).coerceAtLeast(dp(6f))
            pillTop = top + (availH - pillH) * 0.5f
        }

        val radius = pillH * 0.5f
        trackRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)

        // 1. Translucent iOS Liquid Glass capsule track (no opaque black box)
        trackFillPaint.shader = LinearGradient(
            trackRect.left, trackRect.top,
            trackRect.left, trackRect.bottom,
            intArrayOf(0x5CEAF4FA, 0x30C8DFEB, 0x429EC2D4),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(trackRect, radius, radius, trackFillPaint)

        // Clip interior for liquid fill, sheen & specular highlights
        clipPath.reset()
        clipPath.addRoundRect(trackRect, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)

        // Subtle inner rim shadow at bottom edge for glass depth
        innerShadowPaint.strokeWidth = strokeW * 1.4f
        innerShadowPaint.color = 0x2608141E
        canvas.drawRoundRect(
            trackRect.left, trackRect.top + strokeW * 0.6f,
            trackRect.right, trackRect.bottom + strokeW * 0.6f,
            radius, radius, innerShadowPaint
        )

        // 2. Smooth sliding glossy liquid accent pill
        val inset = (pillH * 0.14f).coerceIn(dp(1.6f), dp(4.2f))
        val innerLeft = trackRect.left + inset
        val innerRight = trackRect.right - inset
        val innerW = (innerRight - innerLeft).coerceAtLeast(4f)
        val innerTop = trackRect.top + inset
        val innerBottom = trackRect.bottom - inset
        val innerH = (innerBottom - innerTop).coerceAtLeast(3f)
        val innerR = innerH * 0.5f

        val segmentW = (innerW * 0.44f).coerceAtLeast(innerH * 1.15f)
        val travel = innerW + segmentW
        // Smooth ease-in-out glide across the capsule
        val eased = 0.5f - 0.5f * kotlin.math.cos((phase * Math.PI * 2.0)).toFloat()
        val rawCenter = innerLeft - segmentW * 0.35f + (phase * travel)
        val fillLeft = (rawCenter - segmentW * 0.5f).coerceIn(innerLeft - segmentW * 0.45f, innerRight + segmentW * 0.45f)
        val fillRight = (fillLeft + segmentW).coerceAtLeast(fillLeft + innerH)
        fillRect.set(fillLeft, innerTop, fillRight, innerBottom)

        val accent = resolveAccent()
        val topGlow = lighten(accent, 0.36f)
        val midTone = withAlpha(accent, 238)
        val bottomDepth = withAlpha(darken(accent, 0.18f), 232)

        pillFillPaint.shader = LinearGradient(
            fillRect.left, fillRect.top,
            fillRect.left, fillRect.bottom,
            intArrayOf(withAlpha(topGlow, 245), midTone, bottomDepth),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(fillRect, innerR, innerR, pillFillPaint)

        // Liquid highlight band across upper half of the moving pill
        val shineH = innerH * 0.44f
        highlightRect.set(
            fillRect.left + innerR * 0.35f,
            fillRect.top + innerH * 0.08f,
            fillRect.right - innerR * 0.35f,
            fillRect.top + shineH
        )
        if (highlightRect.width() > 2f) {
            sheenPaint.shader = LinearGradient(
                highlightRect.left, highlightRect.top,
                highlightRect.left, highlightRect.bottom,
                intArrayOf(0x99FFFFFF.toInt(), 0x18FFFFFF),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(highlightRect, shineH * 0.5f, shineH * 0.5f, sheenPaint)
        }

        // 3. Static upper glass specular reflection across entire capsule track
        val specH = (pillH * 0.32f).coerceAtLeast(2f)
        specularPaint.shader = LinearGradient(
            trackRect.left, trackRect.top,
            trackRect.left, trackRect.top + specH,
            intArrayOf(
                withAlpha(Color.WHITE, (110 + (18f * eased).toInt()).coerceAtMost(150)),
                0x00FFFFFF
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(
            trackRect.left + pillH * 0.18f,
            trackRect.top + dp(0.6f),
            trackRect.right - pillH * 0.18f,
            trackRect.top + specH,
            specH * 0.5f, specH * 0.5f,
            specularPaint
        )

        canvas.restoreToCount(save)

        // 4. Crisp glossy outer capsule border
        trackStrokePaint.strokeWidth = strokeW
        trackStrokePaint.shader = LinearGradient(
            trackRect.left, trackRect.top,
            trackRect.left, trackRect.bottom,
            intArrayOf(0xCCFFFFFF.toInt(), 0x48FFFFFF, 0x7AFFFFFF),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(trackRect, radius, radius, trackStrokePaint)
    }
}
