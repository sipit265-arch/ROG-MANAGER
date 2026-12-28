#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
SVC="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
DASHBOARD="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok long_int_compatible_pref_reader "$(grep -c 'private fun perfMonPrefInt' "$MAIN")" 1
ok perfmon_slider_uses_compat_reader "$(grep -c 'perfMonPrefInt(prefs, key, default)' "$MAIN")" 1
ok overlay_scroll_container "$(grep -c 'detailContainer = detail' "$SVC")" 1
ok overlay_close_button "$(grep -c 'Close PerfMon overlay' "$SVC")" 1
ok overlay_drag_only_header "$(grep -c 'dragHandle.setOnTouchListener' "$SVC")" 1
ok overlay_close_and_stop_disable_saved_state "$(grep -c 'disableAndStop()' "$SVC")" 4
ok gpu_telemetry_uses_root_ipc "$(grep -c 'snap?.fields?.get("gpu_mhz")' "$SVC")" 1
ok no_direct_kgsl_app_reads "$(grep -c '/sys/class/kgsl' "$SVC" || true)" 0
ok fastcharge_noop_toggle_removed "$(grep -c 'No ROG FastCharging control was applied' "$MAIN")" 0
ok no_app_uid_zram_sysfs_probe "$(grep -Ec 'File\("/sys/block/zram0|read(Long)?Node\("/sys/block/zram0' "$DASHBOARD" || true)" 0
ok zram_uses_privileged_proc_swaps "$(grep -c "awk '/zram/" "$DASHBOARD")" 1
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]

grep -Fq 'LIVE FPS' "$SVC" || { echo 'FAIL live FPS headline missing'; exit 1; }
! grep -Fq 'PerfMonFpsGraphView' "$SVC" || { echo 'FAIL FPS graph must not appear in PerfMon'; exit 1; }
grep -Fq 'substringBefore' "$SVC" || { echo 'FAIL FPS must come from the validated IPC line'; exit 1; }
! grep -Fq 'Frame time' "$SVC" || { echo 'FAIL frame time remains in PerfMon'; exit 1; }
echo 'PASS measured FPS headline uses shared telemetry; graph removed and frame time stays in FPS Recorder'
