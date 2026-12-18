#!/bin/sh
# Real-device regression (POCO X3 Pro, kernel 4.14 openela, 15 Dec 2026 log): constant_charge_current_max is READ-ONLY, the
# writable control is main/force_main_fcc, and with no charger the old code reported FAILED and rolled back.
# Backend runs as an unprivileged uid so read-only sysfs attributes really refuse writes (root would bypass mode bits).
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
command -v setpriv >/dev/null 2>&1 || { echo "SKIPPED setpriv unavailable"; exit 0; }
[ "$(id -u)" = 0 ] || { echo "SKIPPED needs root to drop privileges"; exit 0; }
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT INT TERM
export FAKE="$W/fake"
P=$FAKE/sys/class/power_supply; D=$FAKE/data/rogbattery/fc
sed 's#/sys/class/power_supply#$FAKE/sys/class/power_supply#g; s#/sys/class/qcom-battery#$FAKE/sys/class/qcom-battery#g; s#/data/adb/rog_manager/fc#$FAKE/data/rogbattery/fc#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
b(){ (cd "$W" && setpriv --reuid=65534 --regid=65534 --clear-groups sh backend.sh "$@" 2>/dev/null); }
setup(){ # $1 = main FCC value, $2 = plugged (1/0)
  rm -rf "$FAKE"; mkdir -p "$P/battery" "$P/main" "$P/usb" "$D" "$P/bms" "$FAKE/sys/class/qcom-battery" "$FAKE/sys/class/thermal/thermal_zone0"
  echo 5900000 > "$P/battery/constant_charge_current_max"; echo "$1" > "$P/main/constant_charge_current_max"
  echo "$1" > "$P/main/force_main_fcc"; echo 2500000 > "$P/main/force_main_icl"
  echo 1 > "$P/battery/battery_charging_enabled"; echo 0 > "$P/battery/input_suspend"
  echo 50 > "$P/battery/capacity"; echo 350 > "$P/battery/temp"; echo 2000000 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"
  echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"; echo 450 > "$P/bms/temp_warm"
  printf 'fc_policy_version=5\ncur_on=0\n' > "$D/config"
  if [ "$2" = 1 ]; then echo Charging > "$P/battery/status"; echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"
  else echo Discharging > "$P/battery/status"; echo 0 > "$P/usb/present"; echo 0 > "$P/usb/online"; fi
  chmod -R a+rwX "$W"
  # Kernel-style read-only attributes: mode 0444, owned by root, so uid 65534 cannot write them.
  chmod 444 "$P/battery/constant_charge_current_max" "$P/main/constant_charge_current_max"
}
echo '== no charger: ON is not a failure, nothing is written, toggle stays ON'
setup 2500000 0
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|.*state=ARMED.*waiting for a charger' && A=armed_wait || A="bad:$OUT"; ok on_without_charger_is_armed "$A" armed_wait
ok force_node_untouched_without_charger "$(cat "$P/main/force_main_fcc")" 2500000
ok toggle_stays_on "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 1
echo '== charger connected, main FCC read-only and below 3.6A: ceiling held through force_main_fcc'
setup 2500000 1
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|' && A=ok || A="bad:$OUT"; ok on_ok_with_readonly_fcc "$A" ok
ok force_main_fcc_raised_to_3_6A "$(cat "$P/main/force_main_fcc")" 3600000
ok force_main_icl_untouched "$(cat "$P/main/force_main_icl")" 2500000
ok battery_input_nodes_untouched "$(cat "$P/battery/battery_charging_enabled")$(cat "$P/battery/input_suspend")" 10
echo "$(b applied)" | grep -q 'cur_state=APPLIED' && A=APPLIED || A=BAD; ok status_applied "$A" APPLIED
echo '== OFF restores the exact original value'
OUT=$(b charge off || true); echo "$OUT" | grep -q '^OK|' && A=ok || A="bad:$OUT"; ok off_ok "$A" ok
ok force_main_fcc_restored "$(cat "$P/main/force_main_fcc")" 2500000
ok no_journal_left "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 0
echo '== charger connected, main FCC already at 3.6A: nothing to write, still verified ON'
setup 3600000 1
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|' && A=ok || A="bad:$OUT"; ok on_ok_at_ceiling "$A" ok
ok no_ownership_taken "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 0
echo '== no force node and read-only FCC below ceiling: honest FAILED + rollback'
setup 2500000 1; rm -f "$P/main/force_main_fcc"
OUT=$(b charge on || true); echo "$OUT" | grep -q '^ERR|' && A=err || A="bad:$OUT"; ok failed_when_no_writable_control "$A" err
ok cur_on_rolled_back "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 0
echo "RESULT PASS=$PASS FAIL=$FAIL"; [ "$FAIL" -eq 0 ]
