#!/bin/sh
# Verify a still-active Charge Limit recovers to the alternate node when ROM overrides the owned HOLD node.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
FAKE="$W/fake"; P="$FAKE/sys/class/power_supply"; B="$P/battery"; U="$P/usb"; D="$FAKE/data/adb/rog_manager/fc"
mkdir -p "$B" "$U" "$P/dc" "$D/reasons" "$D/orig"
sed 's#/sys/class/power_supply#'"$P"'#g; s#/sys/class/qcom-battery#'"$FAKE/sys/class/qcom-battery"'#g; s#/data/adb/rog_manager/fc#'"$D"'#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
base(){
  rm -f "$D"/*.journal "$D/hold" "$D/holdfail" "$D/presign" "$D/reasons"/*
  printf 'fc_policy_version=3\nlimit_on=1\nlimit_stop=75\nlimit_resume=70\nlimit_gap=5\ncur_on=0\n' > "$D/config"
  echo 75 > "$B/capacity"; echo Charging > "$B/status"; echo -3000000 > "$B/current_now"; echo 4000000 > "$B/voltage_now"
  echo 1 > "$U/present"; echo 1 > "$U/online"; : > "$D/reasons/limit"; echo neg > "$D/presign"
}
echo '== External CE override -> input_suspend fallback'
base; echo 1 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
printf '%s|1|0\n' "$B/battery_charging_enabled" > "$D/hold.journal"
echo ce > "$D/hold"
echo 1 > "$B/battery_charging_enabled" # external ROM override
echo 0 > "$B/current_now" # low-current telemetry after alternate node is engaged
(cd "$W" && sh backend.sh tick >/dev/null)
ok ce_override_switches_method "$(cat "$D/hold")" is
ok ce_external_value_preserved "$(cat "$B/battery_charging_enabled")" 1
ok ce_fallback_owned_and_active "$(cat "$B/input_suspend")" 1
grep -q 'HOLD recovered via input_suspend after CE override (verified:' "$D/fastcharge.log" && ok ce_recovery_logged yes yes || ok ce_recovery_logged no yes

echo '== External input_suspend override -> CE fallback'
base; echo 0 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
printf '%s|1|0\n%s|0|1\n' "$B/battery_charging_enabled" "$B/input_suspend" > "$D/hold.journal"
echo is > "$D/hold"
echo 0 > "$B/input_suspend" # external ROM override
echo 0 > "$B/current_now"
(cd "$W" && sh backend.sh tick >/dev/null)
ok is_override_switches_method "$(cat "$D/hold")" ce
ok is_external_value_preserved "$(cat "$B/input_suspend")" 0
ok ce_fallback_owned_and_active "$(cat "$B/battery_charging_enabled")" 0
grep -q 'HOLD recovered via CE after input_suspend override (verified:' "$D/fastcharge.log" && ok is_recovery_logged yes yes || ok is_recovery_logged no yes
printf '\nRESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
