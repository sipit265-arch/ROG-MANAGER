#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON="$ROOT/app/src/main/assets/fps/fps_daemon.sh"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
awk '/^thermal_snapshot\(\) \{/ {on=1} on {print} on && /^\}/ {exit}' "$DAEMON" > "$TMP/fn.sh"
source "$TMP/fn.sh"
THERMAL_SYSFS_ROOT="$TMP/thermal"
mkdir -p "$THERMAL_SYSFS_ROOT"
zone(){ mkdir -p "$THERMAL_SYSFS_ROOT/thermal_zone$1"; printf '%s\n' "$2" > "$THERMAL_SYSFS_ROOT/thermal_zone$1/type"; printf '%s\n' "$3" > "$THERMAL_SYSFS_ROOT/thermal_zone$1/temp"; printf '%s\n' "${4:-enabled}" > "$THERMAL_SYSFS_ROOT/thermal_zone$1/mode"; }
# Dense fixture resembling vayu's large thermal-zone inventory.
for i in $(seq 0 79); do zone "$i" "other-$i" 42000; done
zone 0 cpu-1-0-usr 56000
zone 1 cpuss-0-usr 61000
zone 10 cpu-1-1-usr 58000
zone 2 gpuss-0-usr 49000
zone 3 gpu_tmu0 52000
zone 11 gpuss-2-usr 51000
zone 4 soc-thermal 274000
zone 5 cpu-1-1-usr 0
zone 6 gpuss-1-usr -1000
zone 7 gpu_tmu1 151000
zone 8 gpuss-0-lowf 53500
zone 9 gpuss-1-lowf 68000 disabled
thermal_snapshot
[ "$CPU_T" = 57 ] || { echo "FAIL CPU physical-sensor AVG expected=57 actual=$CPU_T"; exit 1; }
[ "$GPU_T" = 50 ] || { echo "FAIL GPU usr-sensor AVG expected=50 actual=$GPU_T"; exit 1; }
# CPU subsystem and GPU control/alias zones are not substituted for physical sensor groups.
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone0/temp"
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone10/temp"
thermal_snapshot
[ "$CPU_T" = - ] || { echo "FAIL CPU subsystem excluded expected=- actual=$CPU_T"; exit 1; }
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone2/temp"
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone11/temp"
thermal_snapshot
[ "$GPU_T" = - ] || { echo "FAIL GPU lowf/TMU excluded expected=- actual=$GPU_T"; exit 1; }
echo 'RESULT PASS=3 FAIL=0 (80-zone fixture; SoC and alias/control zones excluded; physical sensor AVG verified)'
