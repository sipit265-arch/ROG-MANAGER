#!/bin/sh
# Adaptive FCC regression tests. Fake sysfs only; NOT a device test.
set -eu
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
export FAKE="$W/fake"
P="$FAKE/sys/class/power_supply"; Q="$FAKE/sys/class/qcom-battery"; D="$FAKE/data/rogbattery/fc"
mkdir -p "$P/battery" "$P/main" "$P/usb" "$Q" "$D"
sed 's#/sys/class/power_supply#$FAKE/sys/class/power_supply#g; s#/sys/class/qcom-battery#$FAKE/sys/class/qcom-battery#g; s#/data/adb/rog_manager/fc#$FAKE/data/rogbattery/fc#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
echo 8000000 > "$P/battery/constant_charge_current_max"
echo 9000000 > "$P/main/constant_charge_current_max"
echo 1 > "$P/battery/battery_charging_enabled"; echo 0 > "$P/battery/input_suspend"
echo 250 > "$P/battery/temp"; echo 50 > "$P/battery/capacity"
echo 0 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"; echo Charging > "$P/battery/status"
echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"
mkdir -p "$P/bms" "$FAKE/sys/class/thermal/thermal_zone0"; echo 450 > "$P/bms/temp_warm"; echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"; [ -s "$P/battery/temp" ] || echo 250 > "$P/battery/temp"
echo 1000000 > "$Q/restrict_cur"; echo 0 > "$Q/restrict_chg"
cd "$W"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
# Fast Charging ON/OFF behavior is covered by tests/fc/run-fastcharge-tests.sh.
# Here: retired handlers are gone and a plain ON/OFF cycle leaves the fixtures exactly as found.
sh backend.sh charge on >/dev/null
sh backend.sh charge off >/dev/null
ok qcom_cur_rom_owned "$(cat "$Q/restrict_cur")" 1000000
ok qcom_vote_rom_owned "$(cat "$Q/restrict_chg")" 0
ok battery_fcc_untouched "$(cat "$P/battery/constant_charge_current_max")" 8000000
ok usb_icl_untouched "$(cat "$P/usb/current_max" 2>/dev/null || echo absent)" absent
SR=$(sh backend.sh smart on 2>/dev/null || true); ok smart_handler_removed "$SR" ""
TH=$(sh backend.sh thermal 0:40:2000 2>/dev/null || true); ok thermal_handler_removed "$TH" ""
# Charge Limit HOLD/RELEASE still operates independently of FCC.
rm -rf "$P/battery/constant_charge_current_max"; echo 8000000 > "$P/battery/constant_charge_current_max"
sh backend.sh climit 1:80:70 >/dev/null
echo 85 > "$P/battery/capacity"; sh backend.sh tick >/dev/null
ok climit_hold "$(cat "$P/battery/battery_charging_enabled")" 0
echo 70 > "$P/battery/capacity"; sh backend.sh tick >/dev/null
ok climit_release "$(cat "$P/battery/battery_charging_enabled")" 1
# Charge Limit must not mistake Not charging under an owned HOLD for unplug.
echo 80 > "$P/battery/capacity"
echo Charging > "$P/battery/status"
echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"
sh backend.sh climit 1:80:70 >/dev/null
sh backend.sh tick >/dev/null
ok hold_owned_before_restart "$(cat "$D/hold" 2>/dev/null)" ce
# A HOLD commonly changes Android battery status to Not charging; absent USB flags are ambiguous.
echo Not\ charging > "$P/battery/status"
echo 0 > "$P/usb/present"; echo 0 > "$P/usb/online"
sh backend.sh tick >/dev/null
ok hold_preserved_not_charging "$(cat "$P/battery/battery_charging_enabled")" 0
# Daemon reapply must preserve limit reason and owned HOLD.
sh backend.sh reapply >/dev/null
ok hold_preserved_restart "$(cat "$P/battery/battery_charging_enabled")" 0
ok reason_preserved_restart "$(test -f "$D/reasons/limit" && echo yes || echo no)" yes
# A real unplug is accepted only after three consecutive Discharging ticks.
echo Discharging > "$P/battery/status"
sh backend.sh tick >/dev/null
ok hold_after_unplug_tick1 "$(cat "$P/battery/battery_charging_enabled")" 0
sh backend.sh tick >/dev/null
ok hold_after_unplug_tick2 "$(cat "$P/battery/battery_charging_enabled")" 0
sh backend.sh tick >/dev/null
ok hold_released_after_unplug "$(cat "$P/battery/battery_charging_enabled")" 1
ok reason_cleared_after_unplug "$(test -f "$D/reasons/limit" && echo yes || echo no)" no
# Corrupt numeric thresholds must fall back to safe defaults without shell arithmetic errors.
echo 'limit_stop=abc' >> "$D/config"
OUT=$(sh backend.sh tick 2>&1 || true)
echo "$OUT" | grep -q 'Illegal number' && A=bad || A=ok
ok corrupt_limit_config_no_arithmetic_error "$A" ok

# One-time migration must force legacy cur_on=1 OFF before applying any saved preset.
sed -i '/^cur_on=/d; /^limit=/d; /^fc_policy_version=/d; /^limit_on=/d' "$D/config"
{
    echo 'cur_on=1'
    echo 'limit=3000'
    echo 'limit_on=0'
    echo 'thermal_on=1'
    echo 'smart_on=1'
} >> "$D/config"
BEFORE_MIGRATION=$(cat "$P/battery/constant_charge_current_max")
sh backend.sh reapply >/dev/null
ok legacy_policy_forced_off "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0
ok policy_version_migrated "$(grep -m1 '^fc_policy_version=' "$D/config" | cut -d= -f2)" 5
ok legacy_preset_not_applied "$(cat "$P/battery/constant_charge_current_max")" "$BEFORE_MIGRATION"
sh backend.sh charge on >/dev/null
ok independent_thermal_flag_preserved "$(grep -m1 '^thermal_on=' "$D/config" | cut -d= -f2)" 1
ok independent_smart_flag_preserved "$(grep -m1 '^smart_on=' "$D/config" | cut -d= -f2)" 1
sh backend.sh charge off >/dev/null
printf '\nRESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
