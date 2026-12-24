#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
K="$ROOT/app/src/main/java/com/kynos88/rog"
A="$ROOT/app/src/main/assets/payload"
ok kotlin_snapshot_lowf "$(grep -Fc 'gpuss-[0-9]+-(usr|lowf)' "$K/ThermalSnapshotReader.kt")" 1
ok battery_monitor_lowf "$(grep -Fc 'gpuss-([0-9]+-(usr|lowf)|max-step)' "$K/BatteryMonitorService.kt")" 1
ok battery_sensor_shell_lowf "$(grep -Fc 'gpuss-[0-9]*-lowf' "$K/BatterySensorReader.kt")" 1
ok battery_sensor_kotlin_lowf "$(grep -Fc 'gpuss-([0-9]+-(usr|lowf)|max-step)' "$K/BatterySensorReader.kt")" 1
ok dashboard_shell_lowf "$(grep -Fc 'gpuss-[0-9]*-lowf' "$K/DeviceDashboardReader.kt")" 1
ok rog_backend_lowf "$(grep -Fc 'gpuss-[0-9]*-lowf' "$A/rog/backend.sh")" 1
ok rog_backend_summary_lowf "$(grep -Fc 'gpuss-[0-9]-lowf' "$A/rog/backend.sh")" 1
ok kotlin_snapshot_skips_disabled "$(grep -Fc 'mode != "enabled"' "$K/ThermalSnapshotReader.kt")" 1
ok battery_monitor_skips_disabled "$(grep -Fc 'mode != "enabled"' "$K/BatteryMonitorService.kt")" 2
ok battery_sensor_skips_disabled "$(grep -Fc 'mode != "enabled"' "$K/BatterySensorReader.kt")" 1
ok dashboard_skips_disabled "$(grep -Fc 'mode" = enabled' "$K/DeviceDashboardReader.kt")" 1
ok fps_snapshot_skips_disabled "$(grep -Fc '"$_mode" = enabled' "$A/../fps/fps_daemon.sh")" 1
ok fc_gate_skips_disabled "$(grep -Fc 'GMODE" = enabled' "$A/fc/backend.sh")" 1
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
