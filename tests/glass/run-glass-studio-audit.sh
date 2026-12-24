#!/system/bin/sh
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
SHADER="$ROOT/app/src/main/java/com/kynos88/rog/LiquidGlassDrawable.kt"
fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "PASS: $*"; }
[ -s "$MAIN" ] || fail "MainActivity.kt missing"
[ -s "$SHADER" ] || fail "LiquidGlassDrawable.kt missing"
for token in 'ACTION_GET_CONTENT' 'image/*' 'glass_custom_wallpaper.jpg' 'backdrop_mode' 'backdrop_custom_path' 'FLAG_SHOW_WALLPAPER' 'readSystemWallpaperBitmap' 'Choose Wallpaper' 'BACKDROP:' 'WALLPAPER: ${GLASS_PALETTES[palette.coerceIn(0, GLASS_PALETTES.lastIndex)].name}'; do
  grep -Fq "$token" "$MAIN" || fail "missing backdrop integration token: $token"
done
pass "custom/system wallpaper selector and internal persistence"
for token in 'addSetting("Blur", 30, blur, " dp", 0)' 'addSetting("Tint", 100, tint, "%", 10)' 'addSetting("Refraction", 200, refraction, "%", 100)' 'addSetting("Depth", 200, depth, "%", 100)' 'addSetting("Dispersion", 200, dispersion, "%", 100)' 'addSetting("Vibrancy", 100, vibrancy, "%", 0)'; do
  grep -Fq "$token" "$MAIN" || fail "missing Liquid Glass default/range: $token"
done
pass "six Liquid Glass sliders and defaults"
for token in 'uniform shader backdrop;' 'uniform float2 iResolution;' 'uniform float2 uCardOffset;' 'uniform float2 uScreenSize;' 'uniform float uCornerRadius;' 'uniform float uTintAlpha;' 'uniform float uRefraction;' 'uniform float uDepth;' 'uniform float uDispersion;' 'uniform float uVibrancy;' 'backdrop.eval(clamp(baseCoord - normal * dispPx' 'smoothstep(0.60, 1.0, edge)'; do
  grep -Fq "$token" "$SHADER" || fail "missing AGSL shader component: $token"
done
pass "AGSL uniforms, RGB dispersion, refraction and rim highlight"
grep -Fq 'view.getLocationOnScreen(location)' "$SHADER" || fail "screen coordinate sync missing"
grep -Fq 'setFloatUniform("uCardOffset"' "$SHADER" || fail "uCardOffset update missing"
grep -Fq 'glassPerformanceMode' "$MAIN" || fail "performance fallback missing"
grep -Fq 'glassPerformanceMode = false' "$MAIN" || fail "unified Liquid Glass performance lock missing"
grep -Fq 'RenderEffect.createBlurEffect' "$MAIN" || fail "separate LIVE PREVIEW backdrop blur missing"
pass "screen-coordinate sync and performance fallback"
