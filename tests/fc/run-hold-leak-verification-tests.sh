#!/bin/sh
# Charge Limit must not trust node read-back alone: if charging current continues while HOLD is claimed
# (CE node reads 0 but the PMIC keeps charging), the backend must escalate to the verified input_suspend
# fallback, or fail honestly and restore every node. Mock PMIC only; this is not a hardware test.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
W=$(mktemp -d)
MOCK_PID=""
cleanup() { stop_mock; rm -rf "$W"; }
trap cleanup EXIT INT TERM HUP
FAKE="$W/fake"; P="$FAKE/sys/class/power_supply"; B="$P/battery"; U="$P/usb"; D="$FAKE/data/adb/rog_manager/fc"
mkdir -p "$B" "$U" "$P/dc" "$D/reasons" "$D/orig"
sed 's#/sys/class/power_supply#'"$P"'#g; s#/sys/class/qcom-battery#'"$FAKE/sys/class/qcom-battery"'#g; s#/data/adb/rog_manager/fc#'"$D"'#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
tick() { (cd "$W" && sh backend.sh tick >/dev/null 2>&1) || true; }
stop_mock() { if [ -n "$MOCK_PID" ]; then kill "$MOCK_PID" 2>/dev/null || true; wait "$MOCK_PID" 2>/dev/null || true; fi; MOCK_PID=""; }
# Mock PMIC: charging current drops only once input_suspend=1 (models a charger path CE cannot stop).
start_pmic_honors_input_suspend() {
  ( while :; do [ "$(cat "$B/input_suspend" 2>/dev/null)" = 1 ] && echo 0 > "$B/current_now"; sleep 0.1; done ) &
  MOCK_PID=$!
}
base() {
  stop_mock
  rm -f "$D"/*.journal "$D/hold" "$D/holdfail" "$D/hold_leak" "$D/presign" "$D/reasons"/*
  printf 'fc_policy_version=3\nlimit_on=1\nlimit_stop=75\nlimit_resume=70\nlimit_gap=5\ncur_on=0\n' > "$D/config"
  echo 76 > "$B/capacity"; echo Charging > "$B/status"; echo -3000000 > "$B/current_now"; echo 4000000 > "$B/voltage_now"
  echo 1 > "$U/present"; echo 1 > "$U/online"; : > "$D/reasons/limit"; echo neg > "$D/presign"
  echo 0 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
  printf '%s|1|0\n' "$B/battery_charging_enabled" > "$D/hold.journal"; echo ce > "$D/hold"
}

echo '== CE reads 0 but charging continues -> verified input_suspend escalation'
base; start_pmic_honors_input_suspend
tick; tick
ok leak_not_acted_before_threshold "$(cat "$D/hold")|$(cat "$B/input_suspend")" "ce|0"
ok leak_counter_counts "$(cat "$D/hold_leak" 2>/dev/null)" 2
tick
ok leak_escalates_to_input_suspend "$(cat "$D/hold")|$(cat "$B/input_suspend")" "is|1"
ok leak_keeps_ce_hold "$(cat "$B/battery_charging_enabled")" 0
ok leak_journal_owns_both "$(grep -c . "$D/hold.journal")" 2
ok leak_counter_cleared "$([ -e "$D/hold_leak" ] && echo present || echo absent)" absent
grep -q 'HOLD recovered via input_suspend after CE leak (verified:' "$D/fastcharge.log" && ok leak_recovery_logged yes yes || ok leak_recovery_logged no yes
stop_mock

echo '== Charging continues and no node can stop it -> honest failure, nodes restored'
base
tick; tick; tick
ok unstoppable_hold_removed "$([ -e "$D/hold" ] && echo present || echo absent)" absent
ok unstoppable_holdfail_recorded "$([ -s "$D/holdfail" ] && echo yes || echo no)" yes
ok unstoppable_ce_restored "$(cat "$B/battery_charging_enabled")" 1
ok unstoppable_input_suspend_restored "$(cat "$B/input_suspend")" 0
ok unstoppable_journal_empty "$([ -s "$D/hold.journal" ] && echo kept || echo empty)" empty

echo '== No false positive when current is actually low'
base; echo 0 > "$B/current_now"
tick; tick; tick; tick
ok low_current_keeps_ce "$(cat "$D/hold")|$(cat "$B/input_suspend")" "ce|0"
ok low_current_no_counter "$([ -e "$D/hold_leak" ] && echo present || echo absent)" absent

echo '== Leak counter requires consecutive ticks'
base; start_pmic_honors_input_suspend
tick; tick
echo 0 > "$B/current_now"; tick
ok counter_reset_on_low_current "$([ -e "$D/hold_leak" ] && echo present || echo absent)" absent
echo -3000000 > "$B/current_now"; tick; tick
ok non_consecutive_leak_not_acted "$(cat "$D/hold")|$(cat "$B/input_suspend")" "ce|0"
stop_mock

printf '\nRESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
