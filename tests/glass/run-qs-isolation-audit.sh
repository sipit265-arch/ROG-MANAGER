#!/system/bin/sh
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
APP="$ROOT/app/src/main"
fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "PASS: $*"; }
[ -s "$MAIN" ] || fail "MainActivity.kt missing"
# Glass Studio must remain an app-local preference editor. It must not execute
# shell commands or write global display/SystemUI configuration.
START=$(grep -n 'private fun showGlassStudio()' "$MAIN" | head -n1 | cut -d: -f1)
END=$(grep -n 'private fun liquidGlassDrawable' "$MAIN" | head -n1 | cut -d: -f1)
[ -n "$START" ] && [ -n "$END" ] && [ "$END" -gt "$START" ] || fail "Glass Studio function boundaries not found"
BLOCK=$(sed -n "${START},$((END - 1))p" "$MAIN")
printf '%s\n' "$BLOCK" | grep -Fq 'getSharedPreferences("rog_ui"' || fail "Glass Studio no longer uses app-local rog_ui preferences"
printf '%s\n' "$BLOCK" | grep -Fq 'recreate()' || fail "Glass Studio Apply no longer recreates the app activity"
if printf '%s\n' "$BLOCK" | grep -Eiq 'wm[[:space:]]+(density|size)|display_density|font_scale|cmd[[:space:]]+overlay|com\.android\.systemui|RootShellSession|ProcessBuilder|Runtime\.getRuntime'; then
  fail "Glass Studio contains a system-level display/overlay/root command"
fi
pass "Glass Studio is restricted to app-local theme preferences"
# No source-side app/backend script may alter global density, resolution,
# font scale, or SystemUI overlays as part of a theme operation.
if grep -RInE 'wm[[:space:]]+(density|size)|settings[[:space:]]+(put|delete)[[:space:]]+(system|secure)[[:space:]]+.*(display_density|font_scale)|cmd[[:space:]]+overlay[[:space:]]+(enable|disable)|resetprop[[:space:]].*(density|size)' "$APP" --exclude='*.md' --exclude='*.txt' >/dev/null 2>&1; then
  fail "app source contains global display or overlay mutation command"
fi
pass "no global density/resolution/font-scale/overlay mutation in app source"
