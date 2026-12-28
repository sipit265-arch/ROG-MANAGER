#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check() { local name="$1"; shift; if "$@"; then echo "PASS $name"; ((pass+=1)); else echo "FAIL $name"; ((fail+=1)); fi; }
check 'five tabs preserve the original four and add Settings' grep -Fq 'listOf("HOME", "CHARGING", "ROG", "FPS", "SETTINGS")' "$MAIN"
check 'Settings has its own navigation item' grep -Fq '⚙'  "$MAIN"
check 'Disable Thermal control is constructed in the Charging page' grep -Fq 'requestThermalStatusRefresh(rogThermalSwitch, rogThermalStatus)' "$MAIN"
check 'Settings contains root/module refresh' grep -Fq 'refreshRow.addView(primaryButton("REFRESH ROOT & MODULE STATUS")' "$MAIN"
check 'Settings contains Themes shortcut' grep -Fq 'primaryButton("OPEN THEMES")' "$MAIN"
check 'Settings contains Telegram link icon' grep -Fq 'contentDescription = "Open Telegram @Kynos88"' "$MAIN"
check 'Settings contains Generate Debug Report' grep -Fq 'secondaryButton("GENERATE DEBUG REPORT") { generateDebugReport() }' "$MAIN"
check 'Settings contains Report History' grep -Fq 'secondaryButton("OPEN REPORT HISTORY") { showGeneratedDebugReports() }' "$MAIN"
check 'Home has no root/module refresh button' bash -c '! sed -n "/content = pages\[0\]/,/Detail pages are hosted/p" "$1" | grep -Fq "REFRESH ROOT & MODULE STATUS"' _ "$MAIN"
check 'Home has no Generate Debug Report action' bash -c '! sed -n "/content = pages\[0\]/,/Detail pages are hosted/p" "$1" | grep -Fq "GENERATE DEBUG REPORT"' _ "$MAIN"
check 'Settings has no Disable Thermal control' bash -c '! sed -n "/content = pages\[4\]/,/Remove empty placeholder/p" "$1" | grep -Fq "Disable Thermal"' _ "$MAIN"
check 'Charging page contains Disable Thermal control' bash -c 'sed -n "/content = pages\[1\]/,/ROG — mode selector/p" "$1" | grep -Fq "DISABLE THERMAL"' _ "$MAIN"
check 'Themes and Telegram are not on Home banner' bash -c '! sed -n "/HOME banner/,/val pageHost/p" "$1" | grep -Eiq "THEMES|Telegram @Kynos88"' _ "$MAIN"
check 'FPS tab exposes PerfMon settings directly' bash -c 'sed -n "/FPS — focused recorder panel/,/SETTINGS — root/p" "$1" | grep -Fq "PERFMON FLOATING WINDOW SETTINGS"' _ "$MAIN"
check 'Settings does not contain the PerfMon card' bash -c '! sed -n "/SETTINGS — root/,/Remove empty placeholder/p" "$1" | grep -Fq "PERFMON FLOATING WINDOW SETTINGS"' _ "$MAIN"
check 'Settings does not duplicate Generate Debug Report' bash -c '! grep -Fq "diagnosticCard.addView(primaryButton(\"GENERATE DEBUG REPORT\")" "$1"' _ "$MAIN"
check 'original ROG and FPS pages remain constructed' grep -Fq 'content = pages[2]' "$MAIN"
check 'original FPS page remains constructed' grep -Fq 'content = pages[3]' "$MAIN"
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
