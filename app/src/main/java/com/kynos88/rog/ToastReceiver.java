package com.kynos88.rog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.LinearGradient;
import android.graphics.drawable.Drawable;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Temporary toast-like overlay: dark glass pill, mode-colored 3D check badge and
 * a smaller grey subtitle. The first line of the message is the title; any
 * text after the first line is the subtitle.
 */
public final class ToastReceiver extends BroadcastReceiver {
    public static final String ACTION_SHOW = "com.kynos88.rogtoast.SHOW_TOAST";
    private static final long DURATION_MS = 2500L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View currentView;
    private static Runnable removeTask;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_SHOW.equals(intent.getAction())) return;
        String message = intent.getStringExtra("message");
        if (message == null || message.trim().isEmpty()) return;
        message = message.trim();
        Context app = context.getApplicationContext();

        // Template berisi {app}: diganti dengan label aplikasi dari nama paket.
        // Kalau label tidak ditemukan atau template kosong, pakai "message" (nama fallback dari skrip).
        String template = intent.getStringExtra("template");
        String pkg = intent.getStringExtra("pkg");
        if (template != null && template.contains("{app}") && pkg != null && !pkg.trim().isEmpty()) {
            String label = appLabel(app, pkg.trim());
            if (label != null) message = template.trim().replace("{app}", label);
        }
        message = message.replace("\\n", "\n");
        if (message.length() > 180) message = message.substring(0, 180);

        String title = message;
        String subtitle = "";
        int nl = message.indexOf('\n');
        if (nl >= 0) {
            title = message.substring(0, nl).trim();
            subtitle = message.substring(nl + 1).trim();
        }
        final String titleText = title;
        final String subtitleText = subtitle;

        if (!Settings.canDrawOverlays(app)) {
            android.util.Log.w("RogManagerToast", "Overlay permission missing; open ROG MANAGER and grant Display over other apps.");
            return;
        }
        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        final int maxWidth = (int) (app.getResources().getDisplayMetrics().widthPixels * 0.88f);

        // Liquid Glass #7: dark smoky glass; rim and badge share the active mode color.
        String mode = intent.getStringExtra("mode");
        int badgeColor = resolveModeColor(mode, titleText, subtitleText);
        LinearLayout pill = new LinearLayout(app);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(app, 14), dp(app, 12), dp(app, 20), dp(app, 12));
        pill.setElevation(dp(app, 6));
        pill.setBackground(new GlassPillDrawable(dp(app, 40), dp(app, 1.5f), dp(app, 2.5f), badgeColor));

        // Ikon centang 3D berwarna mengikuti mode aktif (battery/balance/gaming).
        CheckBadge badge = new CheckBadge(app, badgeColor);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(dp(app, 34), dp(app, 34));
        badgeParams.rightMargin = dp(app, 12);
        pill.addView(badge, badgeParams);

        // Separator vertikal halus seperti referensi Liquid Glass #7.
        View separator = new View(app);
        separator.setBackgroundColor(Color.rgb(205, 205, 210));
        LinearLayout.LayoutParams separatorParams = new LinearLayout.LayoutParams(dp(app, 1), dp(app, 34));
        separatorParams.rightMargin = dp(app, 12);
        pill.addView(separator, separatorParams);

        // Judul tebal putih, subjudul kecil abu-abu.
        LinearLayout texts = new LinearLayout(app);
        texts.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(app);
        titleView.setText(titleText);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        titleView.setMaxWidth(maxWidth - dp(app, 90));
        texts.addView(titleView);

        if (!subtitleText.isEmpty()) {
            TextView subView = new TextView(app);
            subView.setText(subtitleText);
            subView.setTextColor(Color.rgb(160, 160, 168));
            subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            subView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            subView.setMaxWidth(maxWidth - dp(app, 90));
            texts.addView(subView);
        }
        pill.addView(texts, new LinearLayout.LayoutParams(-2, -2));

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        int statusBar = 0;
        int id = app.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) statusBar = app.getResources().getDimensionPixelSize(id);
        params.y = statusBar + dp(app, 8);
        params.setTitle("ROG MANAGER Toast");

        MAIN.post(() -> {
            removeCurrent(wm);
            try {
                wm.addView(pill, params);
                currentView = pill;
                removeTask = () -> {
                    if (currentView == pill) {
                        try { if (pill.isAttachedToWindow()) wm.removeView(pill); } catch (Exception ignored) { }
                        currentView = null;
                        removeTask = null;
                    }
                };
                MAIN.postDelayed(removeTask, DURATION_MS);
            } catch (SecurityException | WindowManager.BadTokenException e) {
                android.util.Log.e("RogManagerToast", "Unable to show overlay", e);
            }
        });
    }


    /** Draws a native, touch-through-friendly smoky Liquid Glass pill.
     * Android limits opacity for non-touchable overlays, so this uses a dark
     * opaque-looking glass gradient plus painted edge reflections instead of
     * relying on backdrop blur, which is not consistently available to overlays.
     */
    private static final class GlassPillDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final float border;
        private final float shineWidth;
        private final int modeColor;

        GlassPillDrawable(float radius, float border, float shineWidth, int modeColor) {
            this.radius = radius;
            this.border = border;
            this.shineWidth = shineWidth;
            this.modeColor = modeColor;
            fill.setStyle(Paint.Style.FILL);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(border);
            rim.setColor(modeColor);
            shine.setStyle(Paint.Style.STROKE);
            shine.setStrokeCap(Paint.Cap.ROUND);
            shine.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            rect.set(b.left + border, b.top + border, b.right - border, b.bottom - border);
            float r = Math.min(radius, rect.height() / 2f);
            // Near-black opaque fill compensates for Android's 0.8 alpha cap on touch-through overlays.
            fill.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    new int[] { Color.rgb(22, 25, 30), Color.rgb(10, 12, 16), Color.rgb(5, 6, 9), Color.rgb(16, 12, 19) },
                    new float[] { 0f, 0.34f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, fill);
            fill.setShader(null);

            // Darkened smoky Liquid Glass fill with restrained reflections for stronger contrast under Android overlay opacity limits.
            shine.setStrokeWidth(shineWidth);
            shine.setColor(Color.argb(115, 225, 245, 255));
            canvas.drawArc(rect.left + 2, rect.top + 2, rect.left + rect.height() * 0.78f, rect.bottom - 2, 105, 145, false, shine);
            shine.setColor(Color.argb(95, 255, 255, 255));
            canvas.drawLine(rect.left + radius * 0.65f, rect.top + 2, rect.centerX(), rect.top + 2, shine);
            shine.setColor(Color.argb(125, 255, 95, 150));
            canvas.drawArc(rect.right - rect.height() * 0.88f, rect.top + 2, rect.right - 2, rect.bottom - 2, 285, 150, false, shine);

            // Mode-colored glass rim: green Battery, yellow Balance, red Gaming.
            rim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    new int[] { lighten(modeColor, 1.12f), modeColor, darken(modeColor, 0.72f), modeColor },
                    new float[] { 0f, 0.35f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            rim.setShadowLayer(shineWidth * 2.0f, 0f, 0f, modeColor);
            canvas.drawRoundRect(rect, r, r, rim);
            rim.clearShadowLayer();
            rim.setShader(null);
        }

        private static int lighten(int color, float factor) {
            return Color.rgb(Math.min(255, (int)(Color.red(color) * factor)),
                    Math.min(255, (int)(Color.green(color) * factor)),
                    Math.min(255, (int)(Color.blue(color) * factor)));
        }

        private static int darken(int color, float factor) {
            return Color.rgb((int)(Color.red(color) * factor),
                    (int)(Color.green(color) * factor),
                    (int)(Color.blue(color) * factor));
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); rim.setAlpha(alpha); shine.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) { fill.setColorFilter(colorFilter); rim.setColorFilter(colorFilter); shine.setColorFilter(colorFilter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Warna ikon mode: battery hijau, balance kuning, gaming merah.
     * Jika skrip belum mengirim extra "mode", deteksi dari judul/subjudul toast.
     */
    private static int resolveModeColor(String mode, String title, String subtitle) {
        String value = ((mode == null ? "" : mode) + " " +
                (title == null ? "" : title) + " " +
                (subtitle == null ? "" : subtitle)).toLowerCase(java.util.Locale.ROOT);
        if (value.contains("gaming") || value.contains("game mode") ||
                value.contains("mode game")) {
            return Color.rgb(255, 45, 65);
        }
        if (value.contains("balance") || value.contains("seimbang") ||
                value.contains("balanced")) {
            return Color.rgb(255, 202, 40);
        }
        return Color.rgb(57, 230, 74);
    }

    /** Label aplikasi dari PackageManager, atau null kalau paket tidak ditemukan. */
    private static String appLabel(Context context, String pkg) {
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return label == null ? null : label.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static void removeCurrent(WindowManager wm) {
        if (removeTask != null) MAIN.removeCallbacks(removeTask);
        if (currentView != null) {
            try { if (currentView.isAttachedToWindow()) wm.removeView(currentView); } catch (Exception ignored) { }
            currentView = null;
        }
        removeTask = null;
    }

    private static int dp(Context context, float value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Ikon centang glossy 3D: ring + tanda centang berwarna sesuai mode. */
    private static final class CheckBadge extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerShine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int baseColor;

        CheckBadge(Context context, int color) {
            super(context);
            baseColor = color;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeCap(Paint.Cap.ROUND);
            ring.setStrokeJoin(Paint.Join.ROUND);
            tickShadow.setStyle(Paint.Style.STROKE);
            tickShadow.setStrokeCap(Paint.Cap.ROUND);
            tickShadow.setStrokeJoin(Paint.Join.ROUND);
            tickShadow.setColor(Color.argb(150, 0, 0, 0));
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
            innerShine.setStyle(Paint.Style.STROKE);
            innerShine.setStrokeCap(Paint.Cap.ROUND);
            innerShine.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float size = Math.min(w, h), cx = w / 2f, cy = h / 2f;
            float radius = size * 0.43f;
            int bright = lighten(baseColor, 1.28f);
            int dark = darken(baseColor, 0.58f);

            ring.setStrokeWidth(size * 0.105f);
            ring.setShader(new LinearGradient(0, cy - radius, w, cy + radius,
                    new int[] { bright, baseColor, dark, bright },
                    new float[] { 0f, 0.42f, 0.78f, 1f }, Shader.TileMode.CLAMP));
            ring.setShadowLayer(size * 0.045f, 0f, size * 0.025f, dark);
            canvas.drawCircle(cx, cy, radius, ring);
            ring.clearShadowLayer();
            ring.setShader(null);

            path.reset();
            path.moveTo(w * 0.25f, h * 0.51f);
            path.lineTo(w * 0.43f, h * 0.68f);
            path.lineTo(w * 0.76f, h * 0.31f);

            tickShadow.setStrokeWidth(size * 0.19f);
            tickShadow.setShader(new LinearGradient(0, h * 0.3f, w, h * 0.75f,
                    new int[] { dark, baseColor }, null, Shader.TileMode.CLAMP));
            canvas.drawPath(path, tickShadow);

            tick.setStrokeWidth(size * 0.145f);
            tick.setShader(new LinearGradient(0, h * 0.25f, w * 0.8f, h * 0.8f,
                    new int[] { bright, baseColor, dark }, null, Shader.TileMode.CLAMP));
            canvas.drawPath(path, tick);
            tick.setShader(null);

            Path highlight = new Path();
            highlight.moveTo(w * 0.27f, h * 0.48f);
            highlight.lineTo(w * 0.43f, h * 0.63f);
            highlight.lineTo(w * 0.73f, h * 0.30f);
            innerShine.setStrokeWidth(size * 0.025f);
            innerShine.setColor(Color.argb(170, 255, 255, 255));
            canvas.drawPath(highlight, innerShine);
        }

        private static int lighten(int color, float factor) {
            return Color.rgb(Math.min(255, (int)(Color.red(color) * factor)),
                    Math.min(255, (int)(Color.green(color) * factor)),
                    Math.min(255, (int)(Color.blue(color) * factor)));
        }

        private static int darken(int color, float factor) {
            return Color.rgb((int)(Color.red(color) * factor),
                    (int)(Color.green(color) * factor),
                    (int)(Color.blue(color) * factor));
        }
    }
}
