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
zone 2 gpuss-0-usr 49000
zone 3 gpu_tmu0 52000
zone 4 soc-thermal 274000
zone 5 cpu-1-1-usr 0
zone 6 gpuss-1-usr -1000
zone 7 gpu_tmu1 151000
zone 8 gpuss-0-lowf 53500
zone 9 gpuss-1-lowf 68000 disabled
thermal_snapshot
[ "$CPU_T" = 56 ] || { echo "FAIL CPU core preference expected=56 actual=$CPU_T"; exit 1; }
[ "$GPU_T" = 53 ] || { echo "FAIL GPU lowf preference expected=53 actual=$GPU_T"; exit 1; }
# CPU fallback to cpuss when no core sensor is valid.
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone0/temp"
thermal_snapshot
[ "$CPU_T" = 61 ] || { echo "FAIL CPU cpuss fallback expected=61 actual=$CPU_T"; exit 1; }
# GPU fallback to gpu_tmu when gpuss is absent.
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone2/temp"
printf '0\n' > "$THERMAL_SYSFS_ROOT/thermal_zone8/temp"
thermal_snapshot
[ "$GPU_T" = 52 ] || { echo "FAIL GPU tmu fallback expected=52 actual=$GPU_T"; exit 1; }
echo 'RESULT PASS=3 FAIL=0 (80-zone fixture; SoC ignored; CPU/GPU fallbacks verified)'
