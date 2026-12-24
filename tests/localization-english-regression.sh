#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
LOC="$ROOT/app/src/main/java/com/kynos88/rog/UiLocalization.kt"
FC="$ROOT/app/src/main/assets/payload/fc/backend.sh"
fail=0
check() { grep -Fq "$2" "$1" && echo "PASS $3" || { echo "FAIL $3"; fail=$((fail+1)); }; }
check "$MAIN" 'Show battery percentage in notification' 'notification phrase is English'
check "$MAIN" 'Reset statistics when plugged in' 'plugged-in phrase is English'
check "$MAIN" '"FastCharging"' 'FastCharging label is present'
check "$LOC" 'private val exact = mapOf(' 'legacy backend localization map is present'
check "$FC" 'FastCharging ON · state=$ULT_ST' 'backend success response is English'
check "$FC" 'Charge Limit enabled: stop at $CST%, resume at $CRS%.' 'charge limit response is English'
check "$FC" 'Charge Limit disabled.' 'charge limit off response is English'
check "$FC" 'Node restoration is incomplete' 'restore error response is English'
check "$ROOT/app/src/main/java/com/kynos88/rog/ActionResultFormatter.kt" 'OK|FastCharging ON' 'app parser matches English backend response'
if [ "$fail" -ne 0 ]; then echo "RESULT FAIL=$fail"; exit 1; fi
echo 'RESULT PASS=9 FAIL=0'
