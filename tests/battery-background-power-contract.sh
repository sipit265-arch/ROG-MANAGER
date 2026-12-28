#!/usr/bin/env bash
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
J="$ROOT/app/src/main/java/com/kynos88/rog"
fail=0
check(){ if eval "$2" >/dev/null 2>&1; then echo "PASS: $1"; else echo "FAIL: $1"; fail=1; fi; }
check 'Battery Monitor preference defaults OFF' 'grep -Fq "getBoolean(\"service_enabled\", false)" "$J/BatteryMonitorPreferences.kt"'
check 'Boot receiver does not auto-start monitor on a fresh install' 'grep -Fq "getBoolean(\"service_enabled\", false)" "$J/BatteryBootReceiver.kt"'
check 'Screen-off sampling is reduced to 120 seconds' 'grep -Fq "INTERVAL_SCREEN_OFF_MS = 120_000L" "$J/BatteryMonitorService.kt"'
check 'Screen-off releases the battery telemetry lease' 'grep -Fq "TelemetryIpc.stopConsumer(\"battery\")" "$J/BatteryMonitorService.kt"'
check 'Debug report reflects opt-in default' 'grep -Fq "getBoolean(\"service_enabled\", false)" "$J/MainActivity.kt"'
check 'Settings explains optional background monitoring' 'grep -Fq "OFF by default" "$J/MainActivity.kt"'
exit "$fail"
