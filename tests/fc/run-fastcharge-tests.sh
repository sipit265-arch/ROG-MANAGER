#!/bin/sh
# FastCharging v5 safe FCC-ceiling policy. Fake sysfs only; no real device nodes are touched.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT INT TERM
export FAKE="$W/fake"
P=$FAKE/sys/class/power_supply; Q=$FAKE/sys/class/qcom-battery; D=$FAKE/data/rogbattery/fc
sed 's#/sys/class/power_supply#$FAKE/sys/class/power_supply#g; s#/sys/class/qcom-battery#$FAKE/sys/class/qcom-battery#g; s#/sys/class/thermal#$FAKE/sys/class/thermal#g; s#/sys/module/msm_thermal#$FAKE/sys/module/msm_thermal#g; s#/sys/kernel/msm_thermal#$FAKE/sys/kernel/msm_thermal#g; s#/sys/kernel/fast_charge#$FAKE/sys/kernel/fast_charge#g; s#/data/adb/rog_manager/fc#$FAKE/data/rogbattery/fc#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
cd "$W"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
b(){ sh backend.sh "$@" 2>/dev/null; }
setup(){
  rm -rf "$FAKE"; mkdir -p "$P/battery" "$P/main" "$P/usb" "$D" "$P/bms" "$Q" "$FAKE/sys/class/thermal/thermal_zone0"
  echo 3000000 > "$P/battery/constant_charge_current_max"; echo 6000000 > "$P/main/constant_charge_current_max"
  echo 1 > "$P/battery/battery_charging_enabled"; echo 0 > "$P/battery/input_suspend"
  echo 4000000 > "$P/battery/constant_charge_current"; echo 2500000 > "$P/usb/current_max"; echo 777 > "$P/battery/input_current_limited"
  echo 1 > "$P/battery/restricted_charging"; echo 0 > "$P/battery/step_charging_enabled"; echo 3 > "$P/battery/system_temp_level"
  echo 1 > "$Q/restrict_chg"; echo 1500000 > "$Q/restrict_cur"
  echo 50 > "$P/battery/capacity"; echo 250 > "$P/battery/temp"; echo Charging > "$P/battery/status"
  echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"; echo 2000000 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"
  echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"
  echo 450 > "$P/bms/temp_warm"
  printf 'fc_policy_version=5\ncur_on=0\n' > "$D/config"
}
safe_snapshot(){ for f in "$P/battery/constant_charge_current" "$P/battery/input_current_limited" "$P/battery/battery_charging_enabled" "$P/battery/input_suspend" "$P/bms/temp_warm"; do printf '%s=%s;' "$f" "$(cat "$f")"; done; }

echo '== ON: only FCC ceiling nodes may be changed; ROM/kernel thermal controls remain untouched'
setup; FS=$(safe_snapshot)
OUT=$(b charge on); echo "$OUT" | grep -q '^OK|' && A=ok || A=bad; ok on_ok "$A" ok
ok battery_cap_raised "$(cat "$P/battery/constant_charge_current_max")" 6000000
ok main_cap_kept_top "$(cat "$P/main/constant_charge_current_max")" 6000000
ok usb_current_max_raised "$(cat "$P/usb/current_max")" 6000000
ok safety_and_rom_nodes_untouched "$(safe_snapshot)" "$FS"
ok journaled_nodes_tracked "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 4
ok cur_on_one "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 1
AP=$(b applied); echo "$AP" | grep -q 'cur_state=APPLIED' && A=APPLIED || A=BAD; ok status_applied "$A" APPLIED
echo "$AP" | grep -q 'ult_owned_nodes=2' && A=TWO || A=BAD; ok owned_cap_counted "$A" TWO

echo '== ROM thermal state changes: ROG must not reassert or overwrite them'
echo 7 > "$P/battery/system_temp_level"; echo 0 > "$Q/restrict_chg"; echo 900000 > "$Q/restrict_cur"
echo 1 > "$P/battery/restricted_charging"; echo 4000000 > "$P/battery/constant_charge_current_max"
b tick >/dev/null
ok rom_thermal_level_lifted "$(cat "$P/battery/system_temp_level")" 0
ok qcom_votes_lifted "$(cat "$Q/restrict_chg")/$(cat "$Q/restrict_cur")" 0/6000000
ok restricted_flag_lifted "$(cat "$P/battery/restricted_charging")" 0
ok fcc_ceiling_reasserted "$(cat "$P/battery/constant_charge_current_max")" 6000000

echo '== OFF restores the exact pre-ON FCC values; all ROM controls remain as currently set'
b charge off >/dev/null
ok off_restores_battery_cap "$(cat "$P/battery/constant_charge_current_max")" 3000000
ok off_restores_usb_current_max "$(cat "$P/usb/current_max")" 2500000
ok off_restores_original_rom_votes "$(cat "$Q/restrict_chg")/$(cat "$Q/restrict_cur")" 1/1500000
ok off_restores_original_thermal_level "$(cat "$P/battery/system_temp_level")" 3
ok off_preserves_restricted_flag "$(cat "$P/battery/restricted_charging")" 1
ok off_journal_removed "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 0

echo '== RESET is idempotent and restores only ROG-owned FCC values'
b charge on >/dev/null
R1=$(b reset_fastcharge); R2=$(b reset_fastcharge); R3=$(b reset_fastcharge)
printf '%s\n%s\n%s\n' "$R1" "$R2" "$R3" | grep -c '^OK|' | tr -d ' ' > cnt
ok reset_three_times_ok "$(cat cnt)" 3
ok reset_value_exact "$(cat "$P/battery/constant_charge_current_max")" 3000000
ok reset_cur_on_zero "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0

echo '== ON-OFF-ON snapshots the new ROM value on each cycle'
setup; b charge on >/dev/null; b charge off >/dev/null
echo 4200000 > "$P/battery/constant_charge_current_max"; b charge on >/dev/null; b charge off >/dev/null
ok second_cycle_restores_fresh_value "$(cat "$P/battery/constant_charge_current_max")" 4200000

echo '== unsupported FCC nodes fail closed'
setup; rm -f "$P/battery/constant_charge_current_max" "$P/main/constant_charge_current_max"
OUT=$(b charge on || true); echo "$OUT" | grep -q '^ERR|' && A=ERR || A=BAD; ok unsupported_reports_error "$A" ERR
ok unsupported_cur_on_zero "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0
ok unsupported_no_journal "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 0

echo '== safety gate: missing/invalid sensor data fails closed before any write'
setup; rm -f "$P/battery/temp"
OUT=$(b charge on || true); echo "$OUT" | grep -q '^ERR|.*safety gate failed' && A=GATED || A=BAD; ok missing_battery_temp_gated "$A" GATED
ok missing_sensor_no_cap_write "$(cat "$P/battery/constant_charge_current_max")" 3000000
ok missing_sensor_cur_on_zero "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0
setup; echo 460 > "$P/battery/temp"
OUT=$(b charge on || true); echo "$OUT" | grep -q '^ERR|.*safety gate failed.*battery_temp=FAIL' && A=GATED || A=BAD
ok hot_battery_above_45c_gated "$A" GATED
ok hot_battery_cap_unchanged "$(cat "$P/battery/constant_charge_current_max")" 3000000

echo '== legacy override journals are restored on OFF, never re-applied'
setup
echo 0 > "$Q/restrict_chg"; echo 6000000 > "$Q/restrict_cur"; echo 0 > "$P/battery/restricted_charging"; echo 0 > "$P/battery/system_temp_level"
printf '%s|1|0\n' "$Q/restrict_chg" > "$D/qcom_enable.journal"
printf '%s|1500000|6000000\n' "$Q/restrict_cur" > "$D/qcom_cur.journal"
printf '%s|1|0\n%s|3|0\n' "$P/battery/restricted_charging" "$P/battery/system_temp_level" > "$D/fc_flags.journal"
b charge off >/dev/null
ok legacy_qcom_enable_restored "$(cat "$Q/restrict_chg")" 1
ok legacy_qcom_current_restored "$(cat "$Q/restrict_cur")" 1500000
ok legacy_restricted_flag_restored "$(cat "$P/battery/restricted_charging")" 1
ok legacy_thermal_level_restored "$(cat "$P/battery/system_temp_level")" 3

echo '== policy v4 migration forces OFF and restores legacy takeover journals'
setup; setconf="$D/config"; printf 'fc_policy_version=4\ncur_on=1\n' > "$setconf"
echo 0 > "$Q/restrict_chg"; echo 0 > "$P/battery/system_temp_level"
printf '%s|1|0\n' "$Q/restrict_chg" > "$D/qcom_enable.journal"
printf '%s|3|0\n' "$P/battery/system_temp_level" > "$D/fc_flags.journal"
b reapply >/dev/null
ok migration_v5 "$(grep -m1 '^fc_policy_version=' "$D/config" | cut -d= -f2)" 5
ok migration_forces_off "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0
ok migration_restores_qcom "$(cat "$Q/restrict_chg")" 1
ok migration_restores_thermal_level "$(cat "$P/battery/system_temp_level")" 3

echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
