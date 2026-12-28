#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
F="$ROOT/app/src/main/java/com/kynos88/rog/FpsSession.kt"
P="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"

check() {
    grep -Fq "$2" "$1" || {
        echo "FAIL: $2 missing from $1"
        exit 1
    }
}

reject() {
    if grep -Fq "$2" "$1"; then
        echo "FAIL: obsolete reference '$2' remains in $1"
        exit 1
    fi
}

echo "========== PERFMON OWNERSHIP =========="
reject "$P" 'FpsDaemon.'
check "$P" 'TelemetryIpc.start(this)'
check "$P" 'TelemetryIpc.heartbeat("perfmon")'
check "$P" 'TelemetryIpc.stopConsumer("perfmon")'
check "$P" 'LIVE FPS'
reject "$P" 'PerfMonFpsGraphView'
reject "$P" 'Frame time'
echo "PASS: PerfMon displays shared measured FPS while retaining independent telemetry ownership and no FPS target ownership"

echo
echo "========== FPS RECORDER OWNERSHIP =========="
check "$F" 'fun setTarget(pkg: String): Boolean'
check "$F" 'recorderTargetActive = true'
check "$F" 'TelemetryIpc.heartbeat("fps")'
check "$F" 'TelemetryIpc.heartbeatFpsTarget()'
check "$F" 'fun readLatest(): FpsSnapshot?'
check "$F" 'fun releaseConsumer()'
check "$F" 'TelemetryIpc.stopConsumer("fps")'
echo "PASS: FPS Recorder retains its independent target, IPC, and consumer lifecycle"

echo
echo "========== NO PERFMON CALLER COUPLING =========="
reject "$P" 'acquirePerfMonTarget'
reject "$P" 'releasePerfMonTarget'
echo "PASS: PerfMon cannot acquire or release an FPS target"

echo
echo "INDEPENDENT FPS TARGET CONTRACT: PASS"
