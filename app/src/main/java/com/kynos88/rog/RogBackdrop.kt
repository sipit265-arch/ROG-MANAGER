package com.kynos88.rog

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import java.io.File
import java.io.InputStream

/**
 * Single source of truth for the applied Glass Studio wallpaper.
 * Home, App Freezer and FPS History must resolve, decode and tint it here so they never diverge.
 * Priority: applied custom image, then the palette wallpaper, then the system wallpaper.
 * Nothing is cached here; each caller owns the bitmap it receives.
 */
internal object RogBackdrop {
    enum class Kind { CUSTOM, BUNDLED, SYSTEM, NONE }

    class Loaded(val kind: Kind, val bitmap: Bitmap?) {
        val showsSystemWallpaper: Boolean get() = kind == Kind.SYSTEM && bitmap != null
    }

    fun resolve(mode: String, customPath: String, wallpaperResId: Int): Kind = when {
        mode == "custom" && customPath.isNotBlank() && File(customPath).isFile -> Kind.CUSTOM
        wallpaperResId != 0 -> Kind.BUNDLED
        mode == "system" -> Kind.SYSTEM
        else -> Kind.NONE
    }

    fun appliedPalette(context: Context): GlassPalette {
        val index = context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE).getInt("glass_palette", GlassSettings.DEFAULT_PALETTE_INDEX)
        return GLASS_PALETTES[index.coerceIn(0, GLASS_PALETTES.lastIndex)]
    }

    /** Loads exactly what the user applied; used by screens other than the live Glass Studio preview. */
    fun load(context: Context): Loaded {
        val prefs = context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE)
        val mode = prefs.getString("backdrop_mode", "palette") ?: "palette"
        val customPath = prefs.getString("backdrop_custom_path", "").orEmpty()
        val resId = appliedPalette(context).wallpaperResId
        val kind = resolve(mode, customPath, resId)
        val bitmap = try {
            when (kind) {
                Kind.CUSTOM -> File(customPath).inputStream().use { decodeStream(context, it) }?.let(::adaptiveScrim)
                Kind.BUNDLED -> decodeBundled(context, resId)
                Kind.SYSTEM -> readSystem(context, screenWidth(context), screenHeight(context))
                Kind.NONE -> null
            }
        } catch (_: Exception) { null }
        android.util.Log.i("RogManager", "Backdrop source=$kind mode=$mode loaded=${bitmap != null}")
        return Loaded(kind, bitmap)
    }

    /** Wallpaper plus the palette tint and glows, identical on every screen. */
    fun themeLayers(context: Context, palette: GlassPalette, bitmap: Bitmap?, emptyOverlayPercent: Int): MutableList<Drawable> {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val layers = mutableListOf<Drawable>()
        if (bitmap != null) layers += BitmapDrawable(context.resources, bitmap).apply { gravity = Gravity.FILL }
        val overlayPercent = if (bitmap != null) 36 else emptyOverlayPercent
        val baseColors = palette.base.map { color ->
            (color and 0x00FFFFFF) or ((Color.alpha(color) * overlayPercent / 100) shl 24)
        }.toIntArray()
        layers += GradientDrawable(GradientDrawable.Orientation.TL_BR, baseColors)
        layers += GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.12f, 0.08f)
            gradientRadius = dp(380).toFloat()
            colors = intArrayOf(0x66000000 or palette.glowA, palette.glowA)
        }
        layers += GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.92f, 0.88f)
            gradientRadius = dp(420).toFloat()
            colors = intArrayOf(0x66000000 or palette.glowB, palette.glowB)
        }
        return layers
    }

    fun themeDrawable(context: Context, palette: GlassPalette, bitmap: Bitmap?): Drawable =
        LayerDrawable(themeLayers(context, palette, bitmap, 100).toTypedArray())

    private fun screenWidth(context: Context) = context.resources.displayMetrics.widthPixels.coerceAtLeast(1)
    private fun screenHeight(context: Context) = context.resources.displayMetrics.heightPixels.coerceAtLeast(1)

    fun centerCrop(source: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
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

    fun decodeStream(context: Context, input: InputStream): Bitmap? {
        val bytes = input.readBytes()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val targetW = screenWidth(context)
        val targetH = screenHeight(context)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val cropped = centerCrop(decoded, targetW, targetH)
        if (decoded !== cropped) decoded.recycle()
        return cropped
    }

    fun decodeBundled(context: Context, resId: Int): Bitmap? = try {
        val tw = screenWidth(context)
        val th = screenHeight(context)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, resId, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= tw && bounds.outHeight / (sample * 2) >= th) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        BitmapFactory.decodeResource(context.resources, resId, options)?.let { raw ->
            val cropped = centerCrop(raw, tw, th)
            if (raw !== cropped) raw.recycle()
            cropped
        }
    } catch (_: Exception) { null }

    fun readSystem(context: Context, tw: Int, th: Int): Bitmap? = try {
        val drawable = WallpaperManager.getInstance(context).peekDrawable()
        if (drawable != null) {
            val rawW = drawable.intrinsicWidth.takeIf { it > 0 } ?: tw
            val rawH = drawable.intrinsicHeight.takeIf { it > 0 } ?: th
            val raw = Bitmap.createBitmap(rawW.coerceAtMost(tw * 2), rawH.coerceAtMost(th * 2), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(raw)
            drawable.setBounds(0, 0, raw.width, raw.height)
            drawable.draw(canvas)
            val cropped = centerCrop(raw, tw, th)
            if (cropped !== raw) raw.recycle()
            cropped
        } else null
    } catch (_: Exception) { null }

    /**
     * Darkens bright custom images so white UI text stays readable
     * (0 below mean luminance 0.45, capped at 55%).
     */
    fun adaptiveScrim(src: Bitmap): Bitmap {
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
}
