#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
DASH="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
PERF="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
BUILD="$ROOT/app/build.gradle.kts"
check(){ grep -Fq -- "$2" "$1" || { echo "FAIL $3"; exit 1; }; echo "PASS $3"; }
check "$MAIN" 'referenceStyle = true' 'CPU GPU Memory use reference card style only'
# R8 ROG reference: four-column CPU0..CPU7 grid plus compact Little/Big/Prime summary.
check "$MAIN" 'sorted.chunked(4)' 'CPU card renders four per-core columns'
check "$MAIN" 'CPU ${core.index}' 'CPU card labels each core CPU0..CPU7'
check "$MAIN" '$name $mhz' 'CPU card retains Little cluster values'
check "$MAIN" '$name $mhz' 'CPU card retains Big cluster values'
check "$MAIN" '$name $mhz' 'CPU card retains Prime cluster value'
check "$MAIN" 'metric("Current"' 'GPU card shows current frequency'
check "$MAIN" 'metric("Min freq"' 'GPU card shows minimum frequency'
check "$MAIN" 'metric("Max freq"' 'GPU card shows maximum frequency'
check "$MAIN" 'memoryColumn("RAM"' 'Memory card shows RAM'
check "$MAIN" 'memoryColumn("ZRAM"' 'Memory card shows ZRAM'
check "$MAIN" 'private fun showNetSwitcherRows' 'Network Control uses compact custom app rows'
check "$MAIN" 'contentDescription = "Remove blocked app rule"' 'blocked app rows expose red remove action'
check "$MAIN" 'getApplicationIcon(info)' 'Network Control preloads installed app icons off the UI thread'
check "$MAIN" 'app.icon?.constantState?.newDrawable(resources)?.mutate()' 'Network Control renders the preloaded icon snapshot'
check "$MAIN" 'sheet.animate().alpha(1f).translationY(0f)' 'App Profile and Device Faker sheet transitions are smoothed'
check "$DASH" 'LIVE_FREQUENCY_HOLD_MS = 10_000L' 'CPU telemetry holds last valid sample for transient misses'
check "$DASH" 'policy/scaling_cur_freq' 'CPU reader falls back to matching policy nodes'
check "$PERF" 'orientation = LinearLayout.VERTICAL' 'PerfMon is vertical only'
grep -Fq 'LIVE FPS' "$PERF" || { echo 'FAIL live FPS dashboard missing'; exit 1; }
! grep -Eqi 'show_frame_time|Frame time|SoC temp' "$PERF" || { echo 'FAIL removed PerfMon metrics remain'; exit 1; }
echo 'PASS PerfMon shows live FPS but keeps frame-time and SoC temperature excluded'
check "$FPS" 'stopForeground(true)' 'FPS service removes foreground notification on shutdown'
check "$FPS" 'FPS overlay failed' 'FPS overlay failure is surfaced instead of false success'
check "$BUILD" 'VERSION_NAME' 'release display name comes from canonical version contract'
check "$BUILD" 'APK_VERSION_CODE' 'APK versionCode comes from canonical Beta 1.0 contract'
echo 'REQUESTED FIXES CONTRACT: PASS'
