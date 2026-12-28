#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
P="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
check() { grep -Fq "$2" "$1" || { echo "FAIL $3"; exit 1; }; echo "PASS $3"; }
reject() { if grep -Fq "$2" "$1"; then echo "FAIL $3"; exit 1; fi; echo "PASS $3"; }
check "$P" 'text = " FPS"' 'FPS headline exists'
reject "$P" 'PerfMonFpsGraphView' 'FPS graph removed from PerfMon window'
check "$P" 'TelemetryIpc.latest()' 'dashboard reads shared telemetry snapshot'
check "$P" 'substringBefore' 'FPS value parsed from the daemon FPS field'
check "$P" 'it.isFinite() && it > 0f' 'invalid and non-positive FPS samples are rejected'
reject "$P" 'coerceAtMost(120' 'no artificial 120 FPS cap'
reject "$P" 'min(120' 'no hidden 120 FPS cap'
reject "$P" 'fpsHistory.size' 'PerfMon does not duplicate FPS history storage'
check "$P" 'FPS recording remains owned by FpsRecorderService' 'FPS recorder ownership remains separate'
reject "$P" 'FpsDaemon.' 'PerfMon does not start or control the FPS daemon'
reject "$P" 'acquirePerfMonTarget' 'PerfMon does not acquire an FPS target'
echo 'ULTIMATUM PERFMON DASHBOARD: PASS'
