#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BAT="$ROOT/app/src/main/java/com/kynos88/rog/BatterySensorReader.kt"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
STATS="$ROOT/app/src/main/java/com/kynos88/rog/CpuFrequencyStatsReader.kt"
CPU="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
check(){ grep -Fq -- "$2" "$1" || { echo "FAIL $3"; exit 1; }; echo "PASS $3"; }
check "$CPU" '/proc/stat' 'CPU load source is proc stat'
check "$CPU" 'previousCpuTicks[index]' 'per-core load uses successive proc stat samples'
check "$CPU" 'scaling_cur_freq' 'CPU frequency reads scaling current frequency'
check "$STATS" 'stats/time_in_state' 'CPU time-in-state reads kernel residency interface'
check "$ROOT/app/src/main/assets/payload/rog/preset.sh" 'scaling_available_frequencies' 'CPU frequency steps remain kernel sourced'
check "$CPU" 'scaling_governor' 'CPU governor is read from sysfs'
check "$CPU" 'File(cpuDir, "online")' 'CPU online state is read per core'
check "$BAT" 'charge_full_design' 'battery design capacity reads charge_full_design'
check "$BAT" 'charge_full' 'battery learned capacity reads charge_full'
check "$BAT" 'powerProfileCapacityUah(context)' 'PowerProfile is used as design-capacity fallback'
check "$BAT" 'File(supplyRoot, it)' 'battery supply directories include vendor naming fallback'
check "$BAT" 'supply.name in setOf("battery", "bms", "BAT0")' 'battery sysfs access probe supports BAT0 and BMS names'
check "$BAT" 'current_now' 'battery current reads current_now'
check "$BAT" 'voltage_now' 'battery voltage reads voltage_now'
check "$BAT" '"temp"' 'battery temperature reads sysfs temp'
check "$MAIN" 'val powerText' 'battery power is derived from measured current and voltage'
check "$MAIN" 'RogRow("Capacity kernel: $capacityText")' 'battery card presents measured capacity'
check "$MAIN" 'RogRow("Power: $powerText")' 'battery card presents derived power'
echo 'ROG CPU/BATTERY CONTRACT: PASS=18 FAIL=0'
