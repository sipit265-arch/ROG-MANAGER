#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
K="$ROOT/app/src/main/java/com/kynos88/rog"
A="$ROOT/app/src/main/assets/payload"
# Production AVG includes only validated physical/user-space GPU sensor zones.
ok kotlin_snapshot_gpu_usr "$(grep -Fc 'gpuss-[0-9]+-usr' "$K/ThermalSnapshotReader.kt")" 1
ok battery_monitor_uses_shared_snapshot "$(grep -Fc 'ThermalDisplaySnapshotStore.read(this@BatteryMonitorService)' "$K/BatteryMonitorService.kt")" 1
ok battery_sensor_uses_shared_snapshot "$(grep -Fc 'ThermalSnapshotReader.read()' "$K/BatterySensorReader.kt")" 1
ok dashboard_uses_shared_snapshot "$(grep -Fc 'ThermalSnapshotReader.read()' "$K/DeviceDashboardReader.kt")" 2
ok production_snapshot_excludes_lowf "$(grep -Ec 'gpuss-[^" ]*lowf|gpuss-\(\[0-9\].*lowf' "$K/ThermalSnapshotReader.kt" || true)" 0
ok production_snapshot_excludes_max_step "$(grep -Fc 'gpuss-max-step' "$K/ThermalSnapshotReader.kt" || true)" 0
# The thermal safety/disable backend may still inspect lowf zones as protection candidates.
ok rog_backend_lowf "$(grep -Fc 'gpuss-[0-9]*-lowf' "$A/rog/backend.sh")" 1
ok rog_backend_summary_lowf "$(grep -Fc 'gpuss-[0-9]-lowf' "$A/rog/backend.sh")" 1
ok kotlin_snapshot_skips_disabled "$(grep -Fc 'mode != "enabled"' "$K/ThermalSnapshotReader.kt")" 1
ok battery_monitor_has_no_private_thermal_loop "$(grep -Ec 'thermal_zone|gpuss-' "$K/BatteryMonitorService.kt" || true)" 0
ok battery_sensor_has_no_private_thermal_loop "$(grep -Ec 'thermal_zone|gpuss-' "$K/BatterySensorReader.kt" || true)" 0
ok dashboard_has_no_private_thermal_loop "$(grep -Ec 'thermal_zone|gpuss-' "$K/DeviceDashboardReader.kt" || true)" 0
ok fps_snapshot_skips_disabled "$(grep -Fc '"$_mode" = enabled' "$A/../fps/fps_daemon.sh")" 1
ok fc_gate_skips_disabled "$(grep -Fc 'GMODE" = enabled' "$A/fc/backend.sh")" 1
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
