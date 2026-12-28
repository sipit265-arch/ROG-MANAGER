#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
B="$ROOT/app/src/main/assets/payload/rog/backend.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok zone_classifier_present "$(grep -c '^thermal_zone_summary()' "$B")" 1
ok protected_zone_guard "$(grep -c '\*bcl\*.*\*pmic\*.*\*batt\*' "$B")" 1
ok read_only_summary_export "$(grep -c 'thermal_zones_candidates_readonly=' "$B")" 1
if grep -Eq 'echo .* > .*thermal_zone.*/mode|printf .* > .*thermal_zone.*/mode|echo 0 > .*kgsl.*/throttling|echo 1 > .*kgsl.*/force_' "$B"; then writes=1; else writes=0; fi
ok no_zone_or_gpu_throttle_bypass "$writes" 0
ok status_reports_zone_summary "$(grep -c 'thermal_zone_summary$' "$B")" 1
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
