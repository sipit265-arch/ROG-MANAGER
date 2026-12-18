#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TILE="$ROOT/app/src/main/java/com/kynos88/rog/ThermalDisableTileService.kt"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check() { local name="$1"; shift; if "$@"; then echo "PASS $name"; ((pass+=1)); else echo "FAIL $name"; ((fail+=1)); fi; }
check 'thermal QS tile reads backend status' grep -q 'thermal_status' "$TILE"
check 'thermal QS tile uses reversible backend set' grep -q 'thermal_set \$target' "$TILE"
check 'partial thermal state takes restore path' grep -q 'before.state == "off"' "$TILE"
check 'tile verifies resulting backend state' grep -q 'val verified = if (turnOn) after.state == "on" else after.state == "off"' "$TILE"
check 'manifest registers thermal tile service' grep -q 'android:name=".ThermalDisableTileService"' "$MANIFEST"
check 'app thermal toggle refreshes QS tile' grep -q 'ThermalDisableTileService.requestRefresh(this)' "$MAIN"
check 'tile explicitly documents untouched thermal HAL/kernel protection' grep -q 'HAL/kernel protection untouched' "$TILE"
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
