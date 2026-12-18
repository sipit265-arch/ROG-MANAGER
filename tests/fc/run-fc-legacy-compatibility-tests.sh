#!/usr/bin/env bash
# Regression guard replacing the retired v1.52 multi-node/Smooth-Thermals behavior.
# Policy: Fast Charging is a single automatic ON/OFF. A legacy "charge on:<mA>" request is accepted as plain ON and the
# number is ignored. JEITA/thermal nodes, USB ICL and constant_charge_current are never written; main FCC stays untouched.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
FAKE="$W/fake"; P="$FAKE/sys/class/power_supply"; B="$P/battery"; U="$P/usb"; M="$P/main"; Q="$FAKE/sys/class/qcom-battery"; D="$FAKE/data/rogbattery/fc"
mkdir -p "$B" "$U" "$M" "$Q" "$D"
sed "s#/sys/class/power_supply#$P#g; s#/sys/class/qcom-battery#$Q#g; s#/data/adb/rog_manager/fc#$D#g" "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
echo 8000000 > "$B/constant_charge_current_max"; echo 9000000 > "$M/constant_charge_current_max"
echo 1 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
echo 1 > "$B/restricted_charging"; chmod 640 "$B/restricted_charging"
echo 0 > "$B/step_charging_enabled"; chmod 600 "$B/step_charging_enabled"
echo 1 > "$B/sw_jeita_enabled"; chmod 640 "$B/sw_jeita_enabled"
echo 1 > "$Q/restrict_chg"; echo 1000000 > "$Q/restrict_cur"
echo 0 > "$U/present"; echo 0 > "$U/online"; echo 0 > "$U/current_max"
echo 0 > "$B/current_now"; echo 4000000 > "$B/voltage_now"; echo 50 > "$B/capacity"; echo Charging > "$B/status"
echo 250 > "$B/temp"; mkdir -p "$FAKE/sys/class/thermal/thermal_zone0"; echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"
cd "$W"
PASS=0; FAIL=0
ok(){ if [[ "$2" == "$3" ]]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
sh backend.sh charge on:3000 >/dev/null
ok manual_value_ignored "$([ "$(cat "$B/constant_charge_current_max")" != 3000000 ] && echo yes || echo no)" yes
ok main_fcc_untouched "$(cat "$M/constant_charge_current_max")" 9000000
ok qcom_current_vote_untouched_while_on "$(cat "$Q/restrict_cur")" 1000000
ok qcom_enable_vote_untouched_while_on "$(cat "$Q/restrict_chg")" 1
ok jeita_flag_untouched "$(cat "$B/sw_jeita_enabled")" 1
ok jeita_mode_untouched "$(stat -c %a "$B/sw_jeita_enabled")" 640
ok usb_icl_untouched "$(cat "$U/current_max")" 0
ok no_constant_charge_current "$(find "$P" -name constant_charge_current -type f | wc -l | tr -d ' ')" 0
THERMAL=$(sh backend.sh thermal 1:40:2000 2>/dev/null || true)
ok thermal_automation_retired "$(printf '%s' "$THERMAL" | grep -c '^OK' || true)" 0
SMART=$(sh backend.sh smart on 2>/dev/null || true)
ok smart_fc_retired "$(printf '%s' "$SMART" | grep -c '^OK' || true)" 0
sh backend.sh charge off >/dev/null
ok qcom_current_vote_still_rom_owned "$(cat "$Q/restrict_cur")" 1000000
ok qcom_enable_vote_still_rom_owned "$(cat "$Q/restrict_chg")" 1
ok ownership_journal_absent "$([ ! -s "$D/qcom_cur.journal" ] && [ ! -s "$D/fc_flags.journal" ] && echo yes || echo no)" yes
ok restricted_flag_untouched "$(cat "$B/restricted_charging")" 1
ok step_flag_untouched "$(cat "$B/step_charging_enabled")" 0
ok no_permission_widening "$(grep -c 'chmod 777' "$ROOT/app/src/main/assets/payload/fc/backend.sh" || true)" 0
ok no_smooth_apply_entrypoint "$(grep -c '^smooth_apply()' "$ROOT/app/src/main/assets/payload/fc/backend.sh" || true)" 0
printf '\nLEGACY FC POLICY GUARD: PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[[ "$FAIL" -eq 0 ]]
