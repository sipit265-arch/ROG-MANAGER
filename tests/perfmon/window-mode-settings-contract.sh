#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
PERF="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
TILE="$ROOT/app/src/main/java/com/kynos88/rog/FastChargingTileService.kt"
grep -q 'putStringSet("mini_metrics", miniSelected)' "$MAIN"
grep -q 'putStringSet("hide_metrics", hideSelected)' "$MAIN"
grep -q 'miniSelected.size > 3 || hideSelected.size > 3' "$MAIN"
if grep -q 'putBoolean("show_cpu_temp", false)' "$MAIN"; then echo "FAIL: CPU temperature setting forcibly disabled"; exit 1; fi
if grep -q 'PerfMonFpsGraphView\\|fpsGraph' "$PERF"; then echo "FAIL: FPS graph remains in PerfMon"; exit 1; fi
grep -q 'getStringSet("mini_metrics"' "$PERF"
grep -q 'ON_STATES = setOf("APPLIED", "REASSERTING", "ARMED")' "$TILE"
echo "PASS: PerfMon window mode settings + FC truthful tile state"
