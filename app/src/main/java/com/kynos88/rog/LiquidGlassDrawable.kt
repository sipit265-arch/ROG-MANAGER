package com.kynos88.rog

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View

/** AGSL liquid-glass surface. The supplied bitmap is a screen-sized, pre-blurred backdrop. */
internal class LiquidGlassDrawable(
    private val backdrop: Bitmap,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val cornerRadiusPx: Float,
    private val tintPercent: Int,
    private val tintColor: Int = Color.WHITE,
    private val refraction: Int = 100,
    private val depth: Int = 100,
    private val dispersion: Int = 100,
    private val vibrancy: Int = 0,
) : Drawable() {
    private val boundsRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bitmapShader = BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val runtimeShader: RuntimeShader? = if (Build.VERSION.SDK_INT >= 33) {
        try { RuntimeShader(SOURCE) } catch (_: Throwable) { null }
    } else null

    init {
        runtimeShader?.let { shader ->
            shader.setInputShader("backdrop", bitmapShader)
            shader.setFloatUniform("uScreenSize", screenWidth.toFloat(), screenHeight.toFloat())
            shader.setFloatUniform("uTintAlpha", tintPercent.coerceIn(0, 100) / 100f)
            shader.setColorUniform("uTintColor", tintColor)
            shader.setFloatUniform("uRefraction", refraction.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uDepth", depth.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uDispersion", dispersion.coerceIn(0, 200) / 100f)
            shader.setFloatUniform("uVibrancy", vibrancy.coerceIn(0, 100) / 100f)
            paint.shader = shader
        }
    }

    override fun draw(canvas: Canvas) {
        val shader = runtimeShader
        if (shader == null) {
            paint.shader = null
            paint.color = 0x44FFFFFF
            boundsRect.set(bounds)
            canvas.drawRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, paint)
            return
        }
        val view = callback as? View
        val location = IntArray(2)
        if (view != null) view.getLocationOnScreen(location)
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
            uniform shader backdrop;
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

            half4 main(float2 fragCoord) {
                float2 halfSize = iResolution * 0.5;
                float2 p = fragCoord - halfSize;
                float r = min(uCornerRadius, min(halfSize.x, halfSize.y));
                float2 q = abs(p) - (halfSize - float2(r));
                float dist = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
                if (dist > 0.0) return half4(0.0);

                float rimWidth = max(8.0, min(halfSize.x, halfSize.y) * 0.38 * uDepth);
                float edge = clamp(1.0 - (-dist / rimWidth), 0.0, 1.0);
                float lens = edge * edge * (3.0 - 2.0 * edge);
                float2 grad = float2(
                    q.x > 0.0 ? sign(p.x) * q.x : (q.x > q.y ? sign(p.x) : 0.0),
                    q.y > 0.0 ? sign(p.y) * q.y : (q.y >= q.x ? sign(p.y) : 0.0)
                );
                float gLen = length(grad);
                float2 normal = gLen > 0.0001 ? (grad / gLen) : float2(0.0);
                float2 screenCoord = uCardOffset + fragCoord;
                float displacePx = lens * rimWidth * 0.60 * uRefraction;
                float2 baseCoord = screenCoord - normal * displacePx;
                float dispPx = lens * 6.5 * uDispersion;
                float2 maxCoord = max(uScreenSize - float2(1.0), float2(1.0));
                half rCh = backdrop.eval(clamp(baseCoord - normal * dispPx, float2(0.0), maxCoord)).r;
                half gCh = backdrop.eval(clamp(baseCoord, float2(0.0), maxCoord)).g;
                half bCh = backdrop.eval(clamp(baseCoord + normal * dispPx, float2(0.0), maxCoord)).b;
                half3 rgb = half3(rCh, gCh, bCh);
                half luma = dot(rgb, half3(0.2126, 0.7152, 0.0722));
                rgb = clamp(mix(half3(luma), rgb, half(1.0 + uVibrancy)), half3(0.0), half3(1.0));
                rgb = mix(rgb, uTintColor.rgb, half(uTintAlpha));
                float rimHighlight = smoothstep(0.60, 1.0, edge) * clamp(0.38 - 0.25 * (normal.x + normal.y), 0.06, 0.55);
                rgb = clamp(rgb + half3(rimHighlight), half3(0.0), half3(1.0));
                float alpha = clamp(-dist * 1.5, 0.0, 1.0);
                return half4(rgb * alpha, alpha);
            }
        """.trimIndent()
    }
}
