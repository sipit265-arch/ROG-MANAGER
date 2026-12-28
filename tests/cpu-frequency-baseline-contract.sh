#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
READER="$ROOT/app/src/main/java/com/kynos88/rog/CpuFrequencyStatsReader.kt"
ACTIVITY="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
METRICS="$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorMetrics.kt"
SERVICE="$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorService.kt"
pass=0; fail=0
ok(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
ok no_kernel_stats_reset '! grep -q "stats/reset" "$READER"'
ok prefs_persist_baseline 'grep -q "putString(BASELINE" "$READER" && grep -q "BASELINE_BOOT" "$READER" && grep -q "BASELINE_WALL" "$READER" && grep -q "BASELINE_ELAPSED" "$READER"'
ok boot_id_validation 'grep -q "bootId()" "$READER" && grep -q "countersValid" "$READER"'
ok reset_button_saves_local_baseline 'grep -Eq "saveResetBaseline\(this(@MainActivity)?\)" "$ACTIVITY"'
ok since_boot_action_clears_local_baseline 'grep -Eq "clearResetBaseline\(this(@MainActivity)?\)" "$ACTIVITY"'
ok since_labels_present 'grep -q "Since boot" "$READER" && grep -q "Since reset" "$READER"'
ok dashboard_deep_sleep_since_boot 'grep -q "deepSleepSinceBootMs()" "$METRICS"'
ok notification_keeps_session_metrics 'grep -q "metrics.deepSleep" "$SERVICE"'
ok no_avg_temperature_label '! grep -R -q "AVG" "$ROOT/app/src/main/java/com/kynos88/rog"'
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
