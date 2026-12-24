#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check() { if "$@"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
FPS_BLOCK="$(sed -n '/FPS — focused recorder panel/,/SETTINGS — root/p' "$MAIN")"
SETTINGS_BLOCK="$(sed -n '/SETTINGS — root/,/Remove empty placeholder/p' "$MAIN")"
if grep -Fq 'PERFMON FLOATING WINDOW SETTINGS' <<<"$FPS_BLOCK"; then echo 'PASS PerfMon settings entry is on FPS tab'; pass=$((pass+1)); else echo 'FAIL PerfMon settings entry is on FPS tab'; fail=$((fail+1)); fi
if ! grep -Fq 'PERFMON FLOATING WINDOW SETTINGS' <<<"$SETTINGS_BLOCK"; then echo 'PASS PerfMon settings entry is absent from Settings tab'; pass=$((pass+1)); else echo 'FAIL PerfMon settings entry is absent from Settings tab'; fail=$((fail+1)); fi
if grep -Fq 'showPerfMonSettings()' "$MAIN"; then echo 'PASS existing PerfMon settings dialog remains wired'; pass=$((pass+1)); else echo 'FAIL existing PerfMon settings dialog remains wired'; fail=$((fail+1)); fi
echo "PERFMON TAB PLACEMENT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
