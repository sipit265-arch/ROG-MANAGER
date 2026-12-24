package com.kynos88.rog

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.view.View
import android.os.SystemClock

/** Lightweight first-run GIF renderer. Animation runs only while this view is attached. */
internal class WelcomeGifView(context: Context) : View(context) {
    private val movie: Movie? = context.resources.openRawResource(R.raw.welcome_intro).use { stream ->
        Movie.decodeStream(stream)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var startedAt = SystemClock.uptimeMillis()

    init {
        // android.graphics.Movie cannot be drawn on a hardware-accelerated canvas: the GIF
        // renders blank or flickers. A software layer keeps the frame stable.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        setBackgroundColor(Color.TRANSPARENT)
        contentDescription = "Animated ROG MANAGER welcome artwork"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Restart the loop from frame 0 whenever the slide is shown, instead of joining it mid-way.
        startedAt = SystemClock.uptimeMillis()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startedAt = SystemClock.uptimeMillis()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gif = movie ?: return
        val sourceW = gif.width().coerceAtLeast(1)
        val sourceH = gif.height().coerceAtLeast(1)
        val scale = minOf(width.toFloat() / sourceW, height.toFloat() / sourceH)
        if (!scale.isFinite() || scale <= 0f) return
        val left = (width - sourceW * scale) / 2f
        val top = (height - sourceH * scale) / 2f
        val duration = gif.duration().takeIf { it > 0 } ?: 1000
        val frameTime = ((SystemClock.uptimeMillis() - startedAt) % duration).toInt()
        gif.setTime(frameTime)
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        gif.draw(canvas, 0f, 0f, paint)
        canvas.restoreToCount(save)
        if (isAttachedToWindow && isShown) postInvalidateDelayed(16L)
    }
}
