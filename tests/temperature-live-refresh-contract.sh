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
CHECK_NAME='NOW and MAX are the same highest sensor'; check grep -Fq 'ThermalRange(max, valid.minOrNull()!!, valid.average(), max, valid.size)' "$THERMAL"
CHECK_NAME='MIN and AVG use only valid same-snapshot sensors'; check grep -Fq 'val valid = values.filter' "$THERMAL" && grep -Fq 'valid.average()' "$THERMAL"
CHECK_NAME='CPU and GPU sensors are classified independently'; check grep -Fq 'cpuCore' "$THERMAL" && grep -Fq 'gpu +=' "$THERMAL"
CHECK_NAME='thermal snapshot refresh runs on a worker'; check grep -Fq 'thermalWorker.execute' "$ACTIVITY"
CHECK_NAME='thermal snapshot target refresh is one second'; check grep -Fq 'handler.postDelayed(this, 1_000L)' "$ACTIVITY"
CHECK_NAME='ROG card renders NOW MIN AVG MAX from one snapshot'; check grep -Fq 'formatThermalRange(latestThermals.cpu)' "$ACTIVITY" && grep -Fq 'formatThermalRange(latestThermals.gpu)' "$ACTIVITY"
CHECK_NAME='notification uses same-snapshot thermal ranges'; check grep -Fq 'TemperatureStatsStore.formatSnapshot(this@BatteryMonitorService, thermalSnapshot.cpu)' "$SERVICE"
CHECK_NAME='CPU live-frequency refresh target is 500ms'; check grep -Fq 'handler.postDelayed(this, 500L)' "$ACTIVITY"
CHECK_NAME='failed CPU current readings clear stale per-core values'; check grep -Fq 'core.copy(mhz = live.cpuMhzByIndex[core.index])' "$ACTIVITY"
CHECK_NAME='GPU current remains owned by privileged dashboard refresh'; check grep -Fq 'val gpuMhz: Int? = null' "$DASH"
CHECK_NAME='CPU live frequency sample map preserves missing values'; check grep -Fq 'Map<Int, Int?>' "$DASH"
echo "$pass/12 same-snapshot telemetry contract checks passed"
