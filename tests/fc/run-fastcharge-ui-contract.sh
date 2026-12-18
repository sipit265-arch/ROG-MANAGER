#!/usr/bin/env bash
# Static contract: FastCharging UI = label + toggle, RESET below, no manual current presets.
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
B=$(grep -A22 'private fun buildFastChargingCards' "$M")
check 'FastCharging switch row present' 'grep -q "fcSwitchRow(c, \"cur\", \"FastCharging\"" <<<"$B"'
check 'RESET / ROM DEFAULT button present in same card' 'grep -q "RESET / ROM DEFAULT" <<<"$B"'
check 'FastCharging row carries no verbose helper label (removed by owner request)' '! grep -Fq "OFF restores ROM/kernel defaults" "$M"'
check 'switch row precedes reset button' '[ "$(grep -n "fcSwitchRow(c, \"cur\"" <<<"$B" | head -1 | cut -d: -f1)" -lt "$(grep -n "secondaryButton(\"RESET / ROM DEFAULT\")" <<<"$B" | head -1 | cut -d: -f1)" ]'
check 'no preset helpers remain' '! grep -Eq "fcPresetRows|fcApplyPreset|fcHighlightPreset|fcPresetButtons|fcCurChoice|snapLimit" "$M"'
check 'no 1A..6A preset list' '! grep -Fq "listOf(1000, 2000, 3000, 4000, 5000, 6000)" "$M"'
check 'ON/OFF sends on|off only' 'grep -Fq "if (checked) \"on\" else \"off\"" "$M" && ! grep -Fq "on:\$" "$M"'
check 'status text is derived from backend cur_state' 'grep -Fq "ap[\"cur_state\"]" "$M" && grep -Fq "REASSERTING" "$M"'
check 'APPLIED status confirms FCC ceiling and preserves ROM/kernel thermal protection' 'grep -Fq "FCC ceiling verified; ROM/kernel thermal protection remains active" "$M"'
check 'ARMED state has explicit UI text' 'grep -Fq "Status: ARMED" "$M"'
check 'FastCharging QS tile exists, is registered and runs the same backend charge on|off' 'T="$ROOT/app/src/main/java/com/kynos88/rog/FastChargingTileService.kt"; grep -Fq "charge \$arg" "$T" && grep -Fq "backend.sh" "$T" && grep -Fq ".FastChargingTileService" "$ROOT/app/src/main/AndroidManifest.xml"'
check 'tile state comes from backend read-back, not the saved toggle' 'grep -Fq "cur_state=" "$ROOT/app/src/main/java/com/kynos88/rog/FastChargingTileService.kt" && ! grep -Fq "cur_on" "$ROOT/app/src/main/java/com/kynos88/rog/FastChargingTileService.kt"'
check 'app switch refreshes the tile' 'grep -Fq "FastChargingTileService.requestRefresh(this)" "$M"'
check 'reset routes to dedicated reset_fastcharge' 'grep -Fq "\"reset_fastcharge\"" "$M"'
check 'periodic refresh does not removeAllViews' '! grep -n "content.removeAllViews()" "$M" | grep -q renderFcCards'
echo "FASTCHARGING UI CONTRACT: PASS=$pass FAIL=$fail"; [ "$fail" -eq 0 ]

MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
grep -Fq 'android.text.InputFilter.LengthFilter(3)' "$MAIN" || { echo 'FAIL Charge Limit input is capped at three digits'; exit 1; }
grep -Fq 'setSelectAllOnFocus(true)' "$MAIN" || { echo 'FAIL Charge Limit replaces selected value on focus'; exit 1; }
echo 'PASS Charge Limit numeric fields cap length and select existing value for replacement'
