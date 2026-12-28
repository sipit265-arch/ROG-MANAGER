package com.kynos88.rog

import android.content.Context
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView

/** Lightweight first-run animated WebP/GIF renderer using ImageDecoder on API 28+. */
internal class WelcomeGifView(context: Context) : ImageView(context) {
    private var animDrawable: AnimatedImageDrawable? = null

    init {
        scaleType = ScaleType.FIT_CENTER
        setBackgroundColor(Color.TRANSPARENT)
        contentDescription = "Animated ROG MANAGER welcome artwork"
        val loaded: Drawable? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(resources, R.raw.welcome_intro)
                val d = ImageDecoder.decodeDrawable(source)
                if (d is AnimatedImageDrawable) {
                    d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    animDrawable = d
                }
                d
            } else {
                resources.openRawResource(R.raw.welcome_intro).use { stream ->
                    Drawable.createFromStream(stream, "welcome_intro")
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (loaded != null) setImageDrawable(loaded)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { animDrawable?.start() } catch (_: Throwable) { }
    }

    override fun onDetachedFromWindow() {
        try { animDrawable?.stop() } catch (_: Throwable) { }
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            try { animDrawable?.start() } catch (_: Throwable) { }
        } else {
            try { animDrawable?.stop() } catch (_: Throwable) { }
        }
    }
}
