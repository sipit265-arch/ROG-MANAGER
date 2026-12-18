#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
G="$ROOT/app/src/main/assets/payload/rog/gamed.sh"
P="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
F="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
B="$ROOT/app/src/main/assets/payload/rog/backend.sh"
PASS=0; FAIL=0
check(){ if eval "$2"; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1"; FAIL=$((FAIL+1)); fi; }
SECTION_COUNT="$(grep -Fc 'sections["' "$MAIN")"
check "Debug Report declares 14 sections including app preferences" "[ \"$SECTION_COUNT\" -eq 14 ] && grep -Fq 'sections[\"app_preferences.txt\"]' '$MAIN'"
check "Debug Report section statuses preserve stable insertion order" "grep -Fq 'val statuses = linkedMapOf<String, String>()' '$MAIN' && grep -Fq 'statuses.forEach { (name, status)' '$MAIN'"
check "Automatic App Profiles setting is exposed" "grep -Fq 'Automatic profiles' '$MAIN' && grep -Fq 'rog_profile_cfg' '$MAIN'"
check "Automatic profile watcher is gated by saved ON state" "grep -Fq 'PROFILE_ON=\"\$(prof_get ON 0)\"' '$G' && grep -Fq '[ \"\$PROFILE_ON\" = \"1\" ] || PROFILE_ON=0' '$G'"
check "Foreground profile polling is skipped while screen is off" "grep -Fq 'if screen_on; then' '$G' && grep -Fq 'profile_tick' '$G'"
check "Game HUD visibility toggle does not stop monitor service" "grep -Fq 'hudCollapsed = !hudCollapsed' '$P' && ! sed -n '/val visibilityToggle/,/}/p' '$P' | grep -Fq 'stopSelf()'"
check "Game HUD restores only when user enabled it and overlay permission is granted" "grep -A13 'Restore the explicitly enabled PerfMon monitor after reboot' '$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt' | grep -Fq 'perfPrefs.getBoolean(\"enabled\", false)' && grep -A13 'Restore the explicitly enabled PerfMon monitor after reboot' '$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt' | grep -Fq 'canDrawOverlays(context)'"
check "FPS recording attempts bounded finalization on service destruction" "grep -A13 'override fun onDestroy' '$F' | grep -Fq 'worker.submit { finishRecording() }.get(3, TimeUnit.SECONDS)'"
check "Disable Thermal remains the single ROG-tab UI control" "[ \$(grep -c 'text(\"DISABLE THERMAL\"' '$MAIN') -eq 1 ] && grep -Fq 'rog_thermal_set' '$MAIN'"
check "Thermal backend keeps zone and cooling-device writes prohibited" "! grep -Eq 'echo .* > .*thermal_zone.*/mode|printf .* > .*thermal_zone.*/mode|echo 0 > .*kgsl.*/throttling|echo 1 > .*kgsl.*/force_' '$B'"
echo "ROUND5 OPEN-FINDINGS CONTRACT: PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
