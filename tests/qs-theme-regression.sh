#!/system/bin/sh
# QS theme regression contract. Static guardrails only; live SystemUI sizing requires a device test.
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
TILE="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecordTileService.kt"
REC="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
fail(){ echo "FAIL $*" >&2; exit 1; }
pass(){ echo "PASS $*"; }
[ -s "$MAIN" ] && [ -s "$TILE" ] && [ -s "$REC" ] || fail "theme/QS source missing"
BLOCK=$(sed -n '/private fun showGlassStudio()/,/private fun liquidGlassDrawable/p' "$MAIN")
printf '%s\n' "$BLOCK" | grep -Fq 'getSharedPreferences("rog_ui"' || fail "Glass Studio is no longer app-local"
printf '%s\n' "$BLOCK" | grep -Fq 'putInt("glass_palette"' || fail "theme palette is not persisted in app-local preferences"
printf '%s\n' "$BLOCK" | grep -Fq 'recreate()' || fail "theme Apply no longer recreates the activity"
if printf '%s\n' "$BLOCK" | grep -Eiq 'wm[[:space:]]+(density|size)|cmd[[:space:]]+overlay|settings[[:space:]]+(put|delete)|font_scale|display_density|com\.android\.systemui|ProcessBuilder|Runtime\.getRuntime'; then
  fail "Glass Studio attempts to change global display/SystemUI settings"
fi
pass "Glass Studio theme mutation is app-local; no global QS/density mutation"
grep -Fq 'label = "FPS OVERLAY"' "$TILE" || fail "FPS tile label changed"
grep -Fq 'ACTION_TILE_TOGGLE' "$TILE" || fail "FPS tile no longer uses overlay toggle action"
if grep -Eiq 'ACTION_(START|STOP)_RECORD|startRecording|stopRecording|ACTION_RECORD' "$TILE"; then fail "FPS QS tile unexpectedly controls recording"; fi
pass "FPS QS tile label and overlay-only action retained"
grep -Fq 'ACTION_TILE_TOGGLE' "$REC" || fail "recorder service missing overlay toggle handler"
grep -Fq 'isOverlayActive' "$TILE" || fail "tile no longer reads live overlay state"
pass "FPS tile state reads live overlay visibility"
# No source-owned command may alter SystemUI overlays or global density/scale as part of app theme code.
if grep -RInE 'wm[[:space:]]+(density|size)|cmd[[:space:]]+overlay[[:space:]]+(enable|disable)|settings[[:space:]]+(put|delete)[[:space:]]+(system|secure).*font_scale|resetprop.*(density|size)' "$ROOT/app/src/main" --exclude='*.md' --exclude='*.txt' >/dev/null 2>&1; then
  fail "global display or overlay mutation found in app source"
fi
pass "no global display/SystemUI overlay commands in app source"
echo "DEVICE TEST REQUIRED: capture QS tile dimensions before/after repeated theme Apply + reboot on target ROM; verify icons/labels and all four app tabs remain unchanged."
