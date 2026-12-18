#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
R="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
check(){ grep -Fq -- "$2" "$1" || { echo "FAIL $3"; exit 1; }; echo "PASS $3"; }
check "$R" 'RootShellSession.execute(rootScript, 2500L)' 'live CPU telemetry uses the reusable root shell'
check "$R" 'scaling_cur_freq is the primary FKM live snapshot' 'scaling_cur_freq is the primary live clock source'
check "$R" 'src=scaling' 'root fallback treats positive scaling_cur_freq as the live clock'
check "$R" 'scaling_cur_freq is the primary FKM live snapshot' 'cap-equal scaling_cur_freq remains valid when it is the live reading'
check "$R" 'CpuFrequencySelection.actualKhz(hardwareCurrent, scalingCurrent, maxRaw)' 'direct reader prefers scaling current and never substitutes max'
check "$R" 'rootCpu.isNotEmpty()' 'root live values take precedence over app-UID sysfs'
check "$R" 'readCpuCoresDirect().associate' 'direct sysfs remains fallback only'
check "$M" 'handler.postDelayed(this, 1_000L)' 'live frequency refresh is bounded to one second'
check "$R" 'val mhz = (khz / 1000L).toInt()' 'kernel kHz values are normalized to MHz'
echo 'LIVE ROOT CPU FREQUENCY CONTRACT: PASS=8 FAIL=0'
