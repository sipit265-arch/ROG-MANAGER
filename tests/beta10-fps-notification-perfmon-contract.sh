#!/usr/bin/env bash
# Contract: FPS notification lifecycle, PerfMon CPU temp row, toolkit sheet CLOSE semantics.
R="$(cd "$(dirname "$0")/.." && pwd)"; K="$R/app/src/main/java/com/kynos88/rog"
P=0;F=0
chk(){ if eval "$2"; then echo "PASS $1";P=$((P+1)); else echo "FAIL $1";F=$((F+1)); fi; }
S="$K/FpsRecorderService.kt"
chk "closing flag guards updateNotification" "grep -Fq 'if (closing) return@post' '$S'"
chk "closing set on close and destroy" "grep -Fq 'closing = true' '$S' && grep -A2 'override fun onDestroy' '$S' | grep -Fq 'closing = true'"
chk "closing reset for non-close start" "grep -Fq 'closing = false' '$S'"
chk "idle min-importance channel exists" "grep -Fq 'IMPORTANCE_MIN' '$S' && grep -Fq 'rog_fps_idle' '$S'"
chk "notification demoted when auto monitor has no bubble" "grep -Fq 'autoOverlayMode && !autoOverlayVisible && !isOverlayActive && !gate.isActive()' '$S'"
chk "visibility change refreshes notification" "grep -Fq 'updateNotification(if (candidate)' '$S'"
chk "idle notification no longer says waiting for selected app" "! grep -Fq 'Waiting for selected app' '$S' && grep -Fq 'FPS monitor active' '$S'"
chk "FPS foreground notification has no Close action button" "! grep -Fq '.addAction(android.R.drawable.ic_menu_close_clear_cancel, \"Close\"' '$S'"
chk "active FPS session gets bounded finalization on service destruction" "grep -A13 'override fun onDestroy' '$S' | grep -Fq 'if (gate.isActive())' && grep -Fq 'worker.submit { finishRecording() }.get(3, TimeUnit.SECONDS)' '$S'"
chk "PerfMon has in-game Hide/Show control without stopping service" "grep -Fq 'contentDescription = \"Hide or show Game HUD metrics\"' '$K/PerfMonService.kt' && grep -Fq 'hudCollapsed = !hudCollapsed' '$K/PerfMonService.kt' && ! grep -A12 'val visibilityToggle' '$K/PerfMonService.kt' | grep -Fq 'stopSelf()'"
chk "PerfMon monitor restores on boot only when user enabled and overlay permission exists" "grep -A13 'Restore the explicitly enabled PerfMon monitor after reboot' '$K/BatteryBootReceiver.kt' | grep -Fq 'perfPrefs.getBoolean(\"enabled\", false)' && grep -Fq 'PerfMonService.ACTION_START' '$K/BatteryBootReceiver.kt'"
chk "PerfMon CPU temp (max) row" "grep -Fq 'CPU temp (max)' '$K/PerfMonService.kt' && grep -Fq 'show_cpu_temp' '$K/PerfMonService.kt'"
chk "PerfMon CPU temp toggle in settings" "grep -Fq '\"show_cpu_temp\" to' '$K/MainActivity.kt'"
chk "CPU temp never invented (N/A fallback)" "grep -F 'CPU temp (max)' '$K/PerfMonService.kt' | grep -Fq 'N/A'"
chk "toolkit sheet has no returnToParent" "! grep -Fq returnToParent '$K/MainActivity.kt'"
M="$R/app/src/main/assets/payload/rog/mode.sh"
chk "mode_info is built privately and published by one atomic rename" "grep -Fq 'INFO_WORK=' '$M' && grep -Fq 'mv \"\$INFO_WORK\" \"\$INFO_FILE\"' '$M'"
chk "mode_info published before current_mode commit marker" "[ \$(grep -n '^refresh_mode_info ||' '$M' | cut -d: -f1) -lt \$(grep -n 'mv \"\$_mode_tmp\" \"\$MODE_FILE\"' '$M' | cut -d: -f1) ]"
chk "mode.sh is valid sh" "sh -n '$M'"
chk "CPU live frequency hold is 10 s" "grep -Fq 'LIVE_FREQUENCY_HOLD_MS = 10_000L' '$K/DeviceDashboardReader.kt'"
echo "RESULT PASS=$P FAIL=$F"; [ $F -eq 0 ]
