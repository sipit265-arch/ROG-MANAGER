package com.kynos88.rog

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView

/** Shared app text-color override used by Themes. Semantic status colors remain meaningful. */
internal object RogTextTheme {
    data class Preset(val name: String, val color: Int)

    val presets = listOf(
        Preset("Snow White", 0xFFFFFFFF.toInt()), Preset("Soft Ivory", 0xFFFFF4D6.toInt()),
        Preset("Silver", 0xFFD7DEE8.toInt()), Preset("Slate", 0xFF94A3B8.toInt()),
        Preset("Charcoal", 0xFF364152.toInt()), Preset("Black", 0xFF111827.toInt()),
        Preset("Rose", 0xFFFF6B9A.toInt()), Preset("Hot Pink", 0xFFFF2D95.toInt()),
        Preset("Magenta", 0xFFE040FB.toInt()), Preset("Purple", 0xFFB388FF.toInt()),
        Preset("Violet", 0xFF8B5CF6.toInt()), Preset("Indigo", 0xFF818CF8.toInt()),
        Preset("Royal Blue", 0xFF4169E1.toInt()), Preset("Electric Blue", 0xFF38BDF8.toInt()),
        Preset("Sky Blue", 0xFF7DD3FC.toInt()), Preset("Cyan", 0xFF22D3EE.toInt()),
        Preset("Aqua", 0xFF5EEAD4.toInt()), Preset("Teal", 0xFF2DD4BF.toInt()),
        Preset("Mint", 0xFF6EE7B7.toInt()), Preset("Emerald", 0xFF34D399.toInt()),
        Preset("Lime", 0xFFA3E635.toInt()), Preset("Neon Green", 0xFF4ADE80.toInt()),
        Preset("Olive", 0xFFA3A34A.toInt()), Preset("Yellow", 0xFFFDE047.toInt()),
        Preset("Gold", 0xFFFBBF24.toInt()), Preset("Amber", 0xFFF59E0B.toInt()),
        Preset("Orange", 0xFFFB923C.toInt()), Preset("Coral", 0xFFFF7F50.toInt()),
        Preset("Tomato", 0xFFFF6347.toInt()), Preset("Red", 0xFFEF4444.toInt()),
        Preset("Crimson", 0xFFDC143C.toInt()), Preset("Brown", 0xFFA16207.toInt()),
        Preset("Copper", 0xFFB87333.toInt()), Preset("Lavender", 0xFFE9D5FF.toInt()),
        Preset("Pastel Pink", 0xFFFBCFE8.toInt()), Preset("Pastel Blue", 0xFFBFDBFE.toInt()),
        Preset("Pastel Green", 0xFFBBF7D0.toInt()), Preset("Pastel Yellow", 0xFFFEF08A.toInt()),
        Preset("Pastel Peach", 0xFFFED7AA.toInt()), Preset("Pastel Aqua", 0xFFA5F3FC.toInt())
    )

    private val semanticColors = setOf(
        0xFF4CAF50.toInt(), 0xFF00C853.toInt(), 0xFF34C759.toInt(), 0xFF2ECC71.toInt(),
        0xFFFF9800.toInt(), 0xFFFFA726.toInt(), 0xFFFFC107.toInt(), 0xFFFDE047.toInt(),
        0xFFF44336.toInt(), 0xFFEF5350.toInt(), 0xFFFF5252.toInt(), 0xFFFF1744.toInt(),
        0xFF35D6A3.toInt(), 0xFFFF6666.toInt(), 0xFFFFC15A.toInt()
    )

    fun colorOverride(context: Context): Int? {
        val prefs = context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE)
        return if (prefs.getBoolean("theme_text_color_enabled", true)) prefs.getInt("theme_text_color", GlassSettings.DEFAULT_TEXT_COLOR) else null
    }

    fun apply(root: View?, context: Context) {
        if (root == null) return
        val color = colorOverride(context) ?: return
        fun visit(view: View) {
            if (view is TextView) {
                val c = if (view.currentTextColor !in semanticColors) {
                    view.setTextColor(color)
                    if (view is EditText) view.setHintTextColor((color and 0x00FFFFFF) or 0x88000000.toInt())
                    color
                } else view.currentTextColor
                val lum = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
                if (lum > 0.50) {
                    val d = view.resources.displayMetrics.density
                    view.setShadowLayer(2f * d, 0f, 1f * d, 0x66000000.toInt())
                } else {
                    view.setShadowLayer(0f, 0f, 0f, 0)
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        visit(root)
    }

    fun hex(color: Int): String = String.format("#%06X", color and 0x00FFFFFF)
}
