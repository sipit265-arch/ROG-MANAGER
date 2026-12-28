#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
THEME="$ROOT/app/src/main/java/com/kynos88/rog/RogTextTheme.kt"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/fps/FpsHistoryActivity.kt"
OVERLAY="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
CHART="$ROOT/app/src/main/java/com/kynos88/rog/fps/FpsTelemetryChartView.kt"
fail(){ echo "FAIL $1"; exit 1; }
[ -s "$THEME" ] || fail text_theme_engine_missing
grep -q 'Preset("Snow White"' "$THEME" || fail preset_palette_missing
COUNT=$(grep -o 'Preset("' "$THEME" | wc -l | tr -d ' ')
[ "$COUNT" -ge 36 ] || fail insufficient_text_color_presets
grep -q 'Color.parseColor' "$MAIN" || fail custom_hex_picker_missing
grep -q 'theme_text_color_enabled' "$MAIN" || fail text_color_enable_preference_missing
grep -q 'theme_text_color' "$MAIN" || fail text_color_value_preference_missing
grep -q 'TEXT COLORS' "$MAIN" || fail text_colors_not_inside_themes_editor
grep -q 'RogTextTheme.apply(window.decorView, this)' "$MAIN" || fail main_activity_text_theme_not_applied
grep -q 'RogTextTheme.apply(window.decorView, this)' "$FPS" || fail fps_history_text_theme_not_applied
grep -q 'RogTextTheme.colorOverride' "$OVERLAY" || fail fps_overlay_text_theme_not_applied
grep -q 'themedTextColor?.let { setTextColor(it) }' "$OVERLAY" || fail live_overlay_text_theme_refresh_missing
grep -q 'RogTextTheme.colorOverride' "$CHART" || fail fps_chart_text_theme_not_applied
grep -q 'semanticColors' "$THEME" || fail semantic_status_colors_not_preserved
grep -q 'theme_text_color_enabled' "$MAIN" && grep -q 'theme_text_color' "$MAIN" || fail theme_preferences_not_persisted
echo "TEXT COLOR THEME REGRESSION: PASS ($COUNT presets)"
