#!/bin/sh
# Migration from the older Fast Charging profile to policy v5 (safe FCC ceiling only).
# Old QCOM restriction votes/flags are restored, the old ON intent is reset OFF,
# and legacy overrides are restored; users opt into the safe FCC ceiling.
set -u
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT INT TERM
export FAKE="$W/fake"
P=$FAKE/sys/class/power_supply; Q=$FAKE/sys/class/qcom-battery; D=$FAKE/data/rogbattery/fc
sed 's#/sys/class/power_supply#$FAKE/sys/class/power_supply#g; s#/sys/class/qcom-battery#$FAKE/sys/class/qcom-battery#g; s#/data/adb/rog_manager/fc#$FAKE/data/rogbattery/fc#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh" || { echo 'FAIL syntax'; exit 1; }
cd "$W"; PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
b(){ sh backend.sh "$@" 2>/dev/null; }
legacy_state(){
  rm -rf "$FAKE"; mkdir -p "$P/battery" "$P/main" "$P/usb" "$Q" "$D"; mkdir -p "$P/bms" "$FAKE/sys/class/thermal/thermal_zone0"; echo 450 > "$P/bms/temp_warm"; echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"; [ -s "$P/battery/temp" ] || echo 250 > "$P/battery/temp"
  echo 5900000 > "$P/battery/constant_charge_current_max"; echo 3000000 > "$P/main/constant_charge_current_max"
  echo 1 > "$P/battery/battery_charging_enabled"; echo 0 > "$P/battery/input_suspend"
  echo 1 > "$P/battery/step_charging_enabled"; echo 0 > "$P/battery/restricted_charging"
  echo 50 > "$P/battery/capacity"; echo 300 > "$P/battery/temp"; echo Charging > "$P/battery/status"
  echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"; echo 2000000 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"
  echo 5900000 > "$Q/restrict_cur"; echo 0 > "$Q/restrict_chg"
  printf '%s\n' "$Q/restrict_cur|1000000|5900000" "$Q/restrict_chg|1|0" > "$D/ultimate.journal"
  echo 5900000 > "$D/ultimate.state"
  printf 'fc_policy_version=2\nultimate_fast_on=1\ncur_on=1\n' > "$D/config"
}
echo '== M1 legacy ON profile migrates OFF and restores all old ownership'
legacy_state
b reapply >/dev/null
ok legacy_journal_gone "$([ ! -s "$D/ultimate.journal" ] && echo yes || echo no)" yes
ok legacy_state_gone "$([ ! -e "$D/ultimate.state" ] && echo yes || echo no)" yes
ok legacy_key_cleared "$(grep -c '^ultimate_fast_on=[01]' "$D/config")" 0
ok policy_version_5 "$(grep '^fc_policy_version=' "$D/config" | cut -d= -f2)" 5
ok old_on_intent_forced_off "$(grep '^cur_on=' "$D/config" | cut -d= -f2)" 0
ok legacy_qcom_restored "$(cat "$Q/restrict_cur")/$(cat "$Q/restrict_chg")" 1000000/1
ok legacy_flags_restored "$(cat "$P/battery/restricted_charging")/$(cat "$P/battery/step_charging_enabled")" 0/1

echo '== M2 user explicitly enables the v4 policy; restriction votes are taken over (journaled) and the cap is raised'
b charge on >/dev/null
ok forced_cap_raised "$(cat "$P/battery/constant_charge_current_max")" 6000000
ok qcom_current_vote_untouched "$(cat "$Q/restrict_cur")" 1000000
ok qcom_enable_vote_untouched "$(cat "$Q/restrict_chg")" 1
b charge off >/dev/null
ok off_keeps_qcom_values "$(cat "$Q/restrict_cur")/$(cat "$Q/restrict_chg")" 1000000/1

echo '== M3 previous profile OFF remains OFF'
legacy_state; sed -i 's/ultimate_fast_on=1/ultimate_fast_on=0/; s/cur_on=1/cur_on=0/' "$D/config"
b reapply >/dev/null
ok off_stays_off "$(grep '^cur_on=' "$D/config" | cut -d= -f2)" 0
ok off_released_cur "$(cat "$Q/restrict_cur")" 1000000

echo '== M4 ROM changed a legacy node: external value is never overwritten'
legacy_state; echo 4200000 > "$Q/restrict_cur"; b reapply >/dev/null
ok external_value_kept "$(cat "$Q/restrict_cur")" 4200000

echo '== M5 shutdown_restore clears old ownership'
legacy_state; b shutdown_restore >/dev/null
ok shutdown_restores_cur "$(cat "$Q/restrict_cur")" 1000000
ok shutdown_journal_gone "$([ ! -s "$D/ultimate.journal" ] && echo yes || echo no)" yes
printf '\nLEGACY PROFILE MIGRATION: PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
