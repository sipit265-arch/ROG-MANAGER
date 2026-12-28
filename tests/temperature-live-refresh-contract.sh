#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
THERMAL="$ROOT/app/src/main/java/com/kynos88/rog/ThermalSnapshotReader.kt"
ACTIVITY="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
SERVICE="$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorService.kt"
DASH="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
pass=0
check() { if "$@"; then echo "PASS: ${CHECK_NAME}"; pass=$((pass+1)); else echo "FAIL: ${CHECK_NAME}"; exit 1; fi; }
CHECK_NAME='thermal aggregation reads all matching zones in one pass'; check grep -Fq 'File("/sys/class/thermal").listFiles()' "$THERMAL"
CHECK_NAME='NOW and AVG use the primary same-snapshot average while MAX stays separate'; check grep -Fq 'ThermalRange(avg, valid.minOrNull()!!, avg, max, valid.size)' "$THERMAL"
CHECK_NAME='MIN and AVG use only valid same-snapshot sensors'; check grep -Fq 'val valid = values.filter' "$THERMAL" && grep -Fq 'valid.average()' "$THERMAL"
CHECK_NAME='CPU and GPU sensors are classified independently'; check grep -Fq 'cpuCore' "$THERMAL" && grep -Fq 'gpu +=' "$THERMAL"
CHECK_NAME='thermal snapshot refresh runs on a worker'; check grep -Fq 'thermalWorker.execute' "$ACTIVITY"
CHECK_NAME='thermal snapshot target refresh is one second'; check grep -Fq 'handler.postDelayed(this, 1_000L)' "$ACTIVITY"
CHECK_NAME='ROG card uses single shared snapshot without MIN/MEAN/MAX'; check grep -Fq 'ThermalDisplaySnapshotStore.read(this)' "$ACTIVITY" && ! grep -Fq 'formatThermalRange(' "$ACTIVITY"
CHECK_NAME='notification uses shared whole-degree CPU/GPU snapshot'; check bash -c 'grep -Fq "ThermalDisplaySnapshotStore.read(this@BatteryMonitorService)" "$1" && grep -Fq "CPU \$cpuText · GPU \$gpuText" "$1"' _ "$SERVICE"
CHECK_NAME='CPU live-frequency refresh target is 500ms'; check grep -Fq 'handler.postDelayed(this, 500L)' "$ACTIVITY"
CHECK_NAME='missing live CPU readings preserve last valid per-core values'; check grep -Fq 'live.cpuMhzByIndex[core.index] ?: core.mhz' "$ACTIVITY"
CHECK_NAME='GPU current remains owned by privileged dashboard refresh'; check grep -Fq 'val gpuMhz: Int? = null' "$DASH"
CHECK_NAME='CPU live frequency sample map preserves missing values'; check grep -Fq 'Map<Int, Int?>' "$DASH"
echo "$pass/12 same-snapshot telemetry contract checks passed"
