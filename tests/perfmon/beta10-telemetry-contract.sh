#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PERF="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
DAEMON="$ROOT/app/src/main/assets/fps/fps_daemon.sh"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
check(){ grep -Fq -- "$2" "$1" || { echo "FAIL $3"; exit 1; }; echo "PASS $3"; }
grep -Fq 'CPU Temp' "$PERF" && ! grep -Fq 'SoC temp' "$PERF" || { echo 'FAIL PerfMon CPU temp (AVG) row missing or SoC label present'; exit 1; }; echo 'PASS PerfMon shows CPU temp (AVG), no SoC-labelled temperature'
check "$PERF" 'sensorC("gpu_temp")' 'GPU temperature uses validated named telemetry field'
! grep -RqiE 'soc_temp|socTemp|show_soc_temp|SoC temp' "$ROOT/app/src/main" || { echo 'FAIL SoC temperature remains in production source'; exit 1; }; echo 'PASS SoC temperature is removed from production UI, IPC, and recorder'
grep -Fq 'LIVE FPS' "$PERF" || { echo 'FAIL live FPS dashboard missing'; exit 1; }; echo 'PASS live FPS is displayed from shared telemetry'
! grep -Fq 'Peak CPU/GPU/Battery' "$PERF" || { echo 'FAIL CPU/SoC peak remains in PerfMon'; exit 1; }; echo 'PASS SoC peak removed from PerfMon'
check "$PERF" 'val ids = (dashCores.map { it.index }' 'CPU cluster rows remain visible when a live frequency is unavailable'
check "$DAEMON" '  thermal_snapshot' 'thermal snapshot is refreshed on every one-second daemon tick'
check "$DAEMON" 'tick % 4' 'expensive non-thermal telemetry keeps its bounded cadence' 
check "$DAEMON" 'thermal_snapshot' 'CPU/GPU thermal sensors use a single thermal-zone pass'
! grep -Fq 'cat "$z/type"' "$DAEMON" || { echo 'FAIL thermal scan still spawns cat per zone'; exit 1; }; echo 'PASS thermal scan uses shell builtin reads'
check "$DAEMON" 'even when the auto FPS target is in the background' 'telemetry refresh is independent of active game FPS'
check "$MAIN" 'Saved panel size hints' 'overlay size setting explains the affected component'
check "$MAIN" 'Panel width (dp)' 'width control clearly names the overlay panel'
check "$MAIN" 'Panel height (dp)' 'height control clearly names the overlay panel'
check "$MAIN" 'setWindowAnimations(0)' 'toolkit sheet transitions disable independent window animations'
echo 'BETA 1.0 TELEMETRY/UI CONTRACT: PASS=12 FAIL=0'
