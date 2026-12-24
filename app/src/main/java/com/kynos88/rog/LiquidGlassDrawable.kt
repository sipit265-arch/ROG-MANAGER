package com.kynos88.rog

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View

/**
 * Full iOS Liquid Glass optical Liquid Glass surface optimized for smooth 60/120 Hz on Adreno 640:
 * - Two pre-prepared input shaders (`content` = sharp backdrop, `soft` = pre-blurred copy) blended
 *   by `deepMix`, matching iOS Liquid Glass's `sdPane` / `sdStamp` pipeline without per-frame full-card blur.
 * - Tone grading (`saturation`, smooth S-curve highlight compression, `ambientLift`, neutral `dimAmt`).
 * - Exponential meniscus rim lens (`exp(-depth / decay)`) + lightweight 5-tap rim-only blur + 3-tap
 *   RGB chromatic dispersion + iOS Liquid Glass directional specular highlight on the curved edge only.
 * - Walks the `Drawable.Callback` chain so `getLocationOnScreen()` stays pixel-accurate inside
 *   `LayerDrawable` / `StateListDrawable`.
 */
internal class LiquidGlassDrawable(
    private val contentBitmap: Bitmap,
    private val softBitmap: Bitmap,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val cornerRadiusPx: Float,
    private val tintPercent: Int,
    private val tintColor: Int = 0xFF10161E.toInt(),
    private val refraction: Int = 68,
    private val depth: Int = 125,
    private val dispersion: Int = 42,
    private val vibrancy: Int = 22,
    private val deepMix: Float = 0.24f,
    private val iosStyle: Boolean = true,
) : Drawable() {
    private val boundsRect = RectF()
    private val location = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun buildScreenShader(bmp: Bitmap): BitmapShader =
        BitmapShader(bmp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            val bw = bmp.width.coerceAtLeast(1).toFloat()
            val bh = bmp.height.coerceAtLeast(1).toFloat()
            val sw = screenWidth.coerceAtLeast(1).toFloat()
            val sh = screenHeight.coerceAtLeast(1).toFloat()
            val scale = maxOf(sw / bw, sh / bh)
            val dx = (sw - bw * scale) * 0.5f
            val dy = (sh - bh * scale) * 0.5f
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            })
        }

    private val contentShader = buildScreenShader(contentBitmap)
    private val softShader = if (softBitmap === contentBitmap) contentShader else buildScreenShader(softBitmap)

    private val runtimeShader: RuntimeShader? = if (Build.VERSION.SDK_INT >= 33) {
        try { RuntimeShader(SOURCE) } catch (_: Throwable) { null }
    } else null

    init {
        runtimeShader?.let { shader ->
            shader.setInputShader("content", contentShader)
            shader.setInputShader("soft", softShader)
            shader.setFloatUniform("uScreenSize", screenWidth.toFloat(), screenHeight.toFloat())
            shader.setFloatUniform("uTintAlpha", tintPercent.coerceIn(0, 100) / 100f)
            shader.setColorUniform("uTintColor", tintColor)
            shader.setFloatUniform("uRefraction", refraction.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uDepth", depth.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uDispersion", dispersion.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uVibrancy", vibrancy.coerceIn(0, 100) / 100f)
            shader.setFloatUniform("uDeepMix", if (iosStyle) 0.14f else deepMix.coerceIn(0f, 1f))
            shader.setFloatUniform("uIosStyle", if (iosStyle) 1f else 0f)
            paint.shader = shader
        }
    }

    private fun resolveHostView(): View? {
        var cb: Callback? = callback
        var guard = 0
        while (cb != null && cb !is View && cb is Drawable && guard++ < 8) {
            cb = cb.callback
        }
        return cb as? View
    }

    override fun draw(canvas: Canvas) {
        val shader = runtimeShader
        if (shader == null || contentBitmap.isRecycled || softBitmap.isRecycled) {
            paint.shader = null
            val a = (0x38 + (tintPercent.coerceIn(0, 100) * 0.42f).toInt()).coerceIn(0x34, 0x7A)
            paint.color = (a shl 24) or (tintColor and 0x00FFFFFF)
            boundsRect.set(bounds)
            canvas.drawRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, paint)
            return
        }
        val view = resolveHostView()
        if (view != null) {
            view.getLocationInWindow(location)
        } else {
            location[0] = 0
            location[1] = 0
        }
        val w = bounds.width().coerceAtLeast(1)
        val h = bounds.height().coerceAtLeast(1)
        shader.setFloatUniform("iResolution", w.toFloat(), h.toFloat())
        shader.setFloatUniform("uCardOffset", location[0].toFloat(), location[1].toFloat())
        shader.setFloatUniform("uCornerRadius", cornerRadiusPx)
        boundsRect.set(bounds)
        canvas.drawRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha.coerceIn(0, 255); invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    companion object {
        private val SOURCE = """
            uniform shader content;
            uniform shader soft;
            uniform float2 iResolution;
            uniform float2 uCardOffset;
            uniform float2 uScreenSize;
            uniform float uCornerRadius;
            uniform float uTintAlpha;
            layout(color) uniform half4 uTintColor;
            uniform float uRefraction;
            uniform float uDepth;
            uniform float uDispersion;
            uniform float uVibrancy;
            uniform float uDeepMix;
            uniform float uIosStyle;

            // Polynomial smooth-max removes 45-degree diagonal corner seams inside curved rims.
            float smaxp(float a, float b, float k) {
                float h = clamp(0.5 + 0.5 * (a - b) / k, 0.0, 1.0);
                return mix(b, a, h) + k * h * (1.0 - h);
            }

            float sdPane(float2 p, float2 halfSize, float r, float k) {
                float2 q = abs(p) - halfSize + r;
                return length(max(q, float2(0.0))) + min(smaxp(q.x, q.y, k), 0.0) - r;
            }

            // iOS Liquid Glass two-copy mix: pre-blurred `soft` blended with crisp `content` via deepMix.
            half3 copyAt(float2 p, float2 maxCoord) {
                // Mirror-tiled BitmapShader wraps smoothly without stretched edge stripes.
                half3 softC = soft.eval(p).rgb;
                if (uDeepMix <= 0.005) return softC;
                half3 deepC = content.eval(p).rgb;
                return mix(softC, deepC, half(uDeepMix));
            }

            // Smooth highlight cap + shadow lift matching iOS Liquid Glass toneLut feel without 9 LUT uniforms.
            half3 gradeGlass(half3 rgb) {
                half luma = dot(rgb, half3(0.2126, 0.7152, 0.0722));
                rgb = clamp(mix(half3(luma), rgb, half(1.08 + uVibrancy * 0.42)), half3(0.0), half3(1.0));
                // Soft highlight roll-off keeps sunset clouds airy without blowing out white text.
                rgb = rgb / (half3(1.0) + rgb * half(0.18));
                // Subtle ambient lift + neutral iOS Liquid Glass dim veil.
                rgb = clamp(rgb * half(0.96) + half3(0.015), half3(0.0), half3(1.0));
                // iOS Liquid Glass uses a lighter, warmer neutral veil so wallpaper hues shine through naturally.
                float dimAmt = uIosStyle > 0.5
                    ? clamp(0.08 + uTintAlpha * 0.22, 0.06, 0.34)
                    : clamp(0.16 + uTintAlpha * 0.34, 0.12, 0.54);
                half3 neutralTint = uIosStyle > 0.5 ? half3(0.11, 0.13, 0.16) : uTintColor.rgb;
                half3 graded = mix(rgb, neutralTint, half(dimAmt));
                // Adaptive subtle dark scrim for bright wallpaper areas only (keeps dark glass crystal clear).
                half postLuma = dot(graded, half3(0.2126, 0.7152, 0.0722));
                float readScrim = smoothstep(0.28, 0.85, float(postLuma)) * (uIosStyle > 0.5 ? 0.38 : 0.28);
                return mix(graded, half3(0.05, 0.06, 0.08), half(readScrim));
            }

            half4 main(float2 fragCoord) {
                float2 halfSize = iResolution * 0.5;
                float2 p = fragCoord - halfSize;
                float minHalf = max(1.0, min(halfSize.x, halfSize.y));
                float r = min(uCornerRadius, minHalf);
                float k = max(min(r * 0.25, 6.0), 0.5);
                float d = sdPane(p, halfSize, r, k);
                if (d > 0.5) return half4(0.0);

                float edgeAA = clamp(0.5 - d, 0.0, 1.0);
                float2 screenCoord = uCardOffset + fragCoord;
                float2 maxCoord = max(uScreenSize - float2(1.5), float2(1.5));

                float depth = max(-d, 0.0);
                float maxBand = uIosStyle > 0.5 ? min(minHalf * 0.42, 42.0) : min(minHalf * 0.34, 34.0);
                float band = max(uIosStyle > 0.5 ? 11.0 : 8.0, maxBand * clamp(uDepth, 0.35, 1.45));
                float decay = max(band * (uIosStyle > 0.5 ? 0.42 : 0.38), 2.4);
                float cut = exp(-band / decay);
                float ex = exp(-depth / decay);
                // Exponential iOS Liquid Glass meniscus profile: 0 in flat interior, curved compression at rim.
                float v = depth < band ? max(ex - cut, 0.0) / max(1.0 - cut, 0.0001) : 0.0;

                half3 rgb;
                if (v <= 0.005) {
                    // Fast single-tap iOS Liquid Glass `copyAt` interior: zero loops, smooth scrolling on Adreno 640.
                    rgb = gradeGlass(copyAt(screenCoord, maxCoord));
                } else {
                    float2 g = float2(
                        sdPane(p + float2(1.0, 0.0), halfSize, r, k) - sdPane(p - float2(1.0, 0.0), halfSize, r, k),
                        sdPane(p + float2(0.0, 1.0), halfSize, r, k) - sdPane(p - float2(0.0, 1.0), halfSize, r, k)
                    );
                    float gl = length(g);
                    float2 nrm = gl > 0.0001 ? (g / gl) : float2(0.0, -1.0);

                    float lensScale = uIosStyle > 0.5 ? 0.36 : 0.28;
                    float lensAmt = clamp(uRefraction, 0.0, 1.6) * band * lensScale * v;
                    float2 sp = screenCoord + nrm * lensAmt;
                    float disp = clamp(uDispersion, 0.0, 1.6) * 0.16;
                    float2 tng = float2(-nrm.y, nrm.x);

                    // Lightweight 3-tap tangential edge softening + chromatic dispersion at the rim only.
                    half3 c0 = copyAt(sp, maxCoord);
                    if (lensAmt > 0.6) {
                        float rb = min(v * 2.2, 2.4);
                        half3 c1 = copyAt(sp + tng * rb, maxCoord);
                        half3 c2 = copyAt(sp - tng * rb, maxCoord);
                        rgb = c0 * half(0.5) + (c1 + c2) * half(0.25);
                        if (disp > 0.01) {
                            float2 dOff = nrm * lensAmt * disp;
                            rgb.r = mix(rgb.r, copyAt(sp + dOff, maxCoord).r, half(0.65));
                            rgb.b = mix(rgb.b, copyAt(sp - dOff, maxCoord).b, half(0.65));
                        }
                    } else {
                        rgb = c0;
                    }

                    rgb = gradeGlass(rgb);

                    // iOS Liquid Glass directional specular rim (light top-left, soft glint bottom-right).
                    float2 lightDir = float2(-0.62, -0.78);
                    float light = clamp(dot(nrm, lightDir), 0.0, 1.0);
                    float back = clamp(dot(nrm, -lightDir), 0.0, 1.0);
                    float rimBand = smoothstep(-2.4, 0.0, d);
                    half spec = uIosStyle > 0.5
                        ? half(clamp(rimBand * (0.16 + 0.48 * light + 0.24 * back) + (v * v) * 0.14 * light, 0.0, 0.68))
                        : half(clamp(rimBand * (0.10 + 0.38 * light + 0.15 * back) + (v * v) * 0.10 * light, 0.0, 0.56));
                    rgb = clamp(rgb + half3(spec), half3(0.0), half3(1.0));
                }

                // Slightly airy glass translucency (~92%) keeps the layered feel natural.
                float outAlpha = edgeAA * 0.94;
                return half4(rgb * outAlpha, outAlpha);
            }
        """.trimIndent()
    }
}
