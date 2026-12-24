#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
READER="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
BUILD="$ROOT/app/build.gradle.kts"
# Source trace for assertions that intentionally follow the latest agreed changes:
#  - Current HOME battery rows and zRAM presentation are asserted below.
#  - zRAM source is /proc/swaps in the current implementation; direct app-UID sysfs reads remain disabled.
#    Keep this assertion aligned with the privileged snapshot parser.
pass=0; fail=0
zram_kernel_backed(){ grep -Fq "awk '/zram/" "$READER"; }
# Beta 1.0 resets the release identity to 1/1/1 (version.properties is the single source of truth);
# historical UI4 floors do not apply. Assert the Beta 1.0 contract and the Gradle linkage instead.
beta10_version_contract(){ local v; v=$(sed -n 's/^APK_VERSION_CODE=//p' "$ROOT/version.properties" | head -n 1 | tr -d '\r'); [ "$v" = "1" ] && grep -Fq 'versionCode = releaseVersion.getProperty("APK_VERSION_CODE").toInt()' "$BUILD"; }
check(){ local label="$1"; shift; if "$@"; then echo "PASS $label"; ((pass+=1)); else echo "FAIL $label"; ((fail+=1)); fi; }
contains(){ grep -Fq "$2" "$1"; }
not_contains(){ ! grep -Eiq "$2" "$1"; }
check 'merged HOME navigation (no Dashboard tab)' contains "$MAIN" 'val navPageIndexes = intArrayOf(0, 1, 2, 3, 4)'
check 'Live Monitor UI removed' not_contains "$MAIN" 'Live Monitor|Live monitor|liveMonitor|LiveMonitor'
check 'CPU card opens CPU detail' contains "$MAIN" 'onClick = { showDashboardCpu() }'
check 'GPU card opens GPU detail' contains "$MAIN" 'onClick = { showDashboardGpu() }'
check 'Memory card opens Memory detail' contains "$MAIN" 'onClick = { showDashboardMemory() }'
check 'System card opens System detail' contains "$MAIN" 'onClick = { showDashboardSystem() }'
check 'Battery card exposes one ROG stats/options action' contains "$MAIN" 'rogGlassActionButton("STATS & OPTIONS", R.drawable.rog_ic_settings) { showBatteryMonitorDetail() }'
check 'Battery card includes learned / FG / design capacity' contains "$MAIN" 'RogRow("Capacity kernel: $capacityText")' && grep -Fq 'RogRow("FG estimated capacity: $fgEstimatedText")' "$MAIN" && grep -Fq 'RogRow("Design capacity: $designCapacityText")' "$MAIN"
check 'Battery card includes level/status/health/current/voltage/temperature' contains "$MAIN" 'RogRow("Charge level: $levelText")' && grep -Fq 'RogRow("Status: ${sensorsNow.status ?: englishText(batteryStatus())}")' "$MAIN" && grep -Fq 'RogRow("Health: $healthText")' "$MAIN" && grep -Fq 'RogRow("Current: $currentText")' "$MAIN" && grep -Fq 'RogRow("Voltage: $voltageText")' "$MAIN" && grep -Fq 'RogRow("Temperature: $tempRounded")' "$MAIN"
check 'RAM uses ActivityManager.MemoryInfo' contains "$READER" 'manager.getMemoryInfo(info)'
check 'RAM available uses availMem' contains "$READER" 'info.availMem'
check 'zRAM card shows Total and Used, Unavailable fallback' grep -Eq 'RogRow\("Total: \$\{(zTotal\?\.let|when)' "$MAIN" && grep -Eq 'RogRow\("Used: \$\{(zUsed\?\.let|when)' "$MAIN"
check 'zRAM reads privileged /proc/swaps snapshot' zram_kernel_backed
check 'Kernel build user/host exposed' contains "$READER" 'kernelBuildUserHost'
check 'Kernel compiler and build date parsed' contains "$READER" 'kernelCompiler' && grep -Fq 'kernelBuildDate' "$READER"
check 'System card shows architecture' contains "$MAIN" 'Architecture: $it'
check 'Memory detail page exists' contains "$MAIN" 'private fun memoryDetailText()'
check 'System detail page exists' contains "$MAIN" 'private fun systemDetailText()'
check 'Battery Monitor options remain accessible' contains "$MAIN" 'batteryMonitorDetail.addView(primaryButton("OPTIONS") { showOptions() })'
check 'APK versionCode follows Beta 1.0 contract (version.properties = 1, Gradle-linked)' beta10_version_contract
echo "RESULT PASS=$pass FAIL=$fail"
(( fail == 0 ))
