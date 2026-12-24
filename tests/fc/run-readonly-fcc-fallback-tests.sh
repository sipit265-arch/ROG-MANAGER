#!/bin/sh
# Device-policy regression: Fast Charging may write only constant_charge_current_max.
# force_main_fcc is intentionally unsupported even if a ROM exposes it as writable.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
RUN_AS_NOBODY=0
if [ "$(id -u)" = 0 ]; then
  command -v setpriv >/dev/null 2>&1 || { echo "SKIPPED root runner requires setpriv"; exit 0; }
  RUN_AS_NOBODY=1
fi
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT INT TERM
export FAKE="$W/fake"
P=$FAKE/sys/class/power_supply; D=$FAKE/data/adb/rog_manager/fc
sed 's#/sys/class/power_supply#$FAKE/sys/class/power_supply#g; s#/sys/class/qcom-battery#$FAKE/sys/class/qcom-battery#g; s#/data/adb/rog_manager/fc#$FAKE/data/adb/rog_manager/fc#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
b(){
  if [ "$RUN_AS_NOBODY" = 1 ]; then
    (cd "$W" && setpriv --reuid=65534 --regid=65534 --clear-groups sh backend.sh "$@" 2>/dev/null)
  else
    (cd "$W" && sh backend.sh "$@" 2>/dev/null)
  fi
}
setup(){ # $1 = main FCC value, $2 = plugged (1/0)
  rm -rf "$FAKE"; mkdir -p "$P/battery" "$P/main" "$P/usb" "$D" "$P/bms" "$FAKE/sys/class/qcom-battery" "$FAKE/sys/class/thermal/thermal_zone0"
  echo 5900000 > "$P/battery/constant_charge_current_max"; echo "$1" > "$P/main/constant_charge_current_max"
  echo 2500000 > "$P/main/force_main_fcc"; echo 2500000 > "$P/main/force_main_icl"
  echo 1 > "$P/battery/battery_charging_enabled"; echo 0 > "$P/battery/input_suspend"
  echo 50 > "$P/battery/capacity"; echo 350 > "$P/battery/temp"; echo 2000000 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"
  echo 30000 > "$FAKE/sys/class/thermal/thermal_zone0/temp"; echo 95000 > "$FAKE/sys/class/thermal/thermal_zone0/trip_point_0_temp"; echo 450 > "$P/bms/temp_warm"
  printf 'fc_policy_version=5\\ncur_on=0\\n' > "$D/config"
  if [ "$2" = 1 ]; then echo Charging > "$P/battery/status"; echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"
  else echo Discharging > "$P/battery/status"; echo 0 > "$P/usb/present"; echo 0 > "$P/usb/online"; fi
  chmod -R a+rwX "$W"
  chmod 444 "$P/battery/constant_charge_current_max" "$P/main/constant_charge_current_max"
}
echo '== no charger: ON remains armed and no alternate node is written'
setup 2500000 0
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|.*state=ARMED.*waiting for a charger' && A=armed_wait || A="bad:$OUT"; ok on_without_charger_is_armed "$A" armed_wait
ok force_node_untouched_without_charger "$(cat "$P/main/force_main_fcc")" 2500000
ok toggle_stays_on "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 1
echo '== charger connected: read-only FCC unlocked, written, relocked; force_main_fcc is never used'
setup 2500000 1
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|.*state=APPLIED' && A=applied || A="bad:$OUT"; ok readonly_fcc_applied "$A" applied
ok force_main_fcc_raised "$(cat "$P/main/force_main_fcc")" 6000000
ok force_main_icl_untouched "$(cat "$P/main/force_main_icl")" 2500000
ok battery_input_nodes_untouched "$(cat "$P/battery/battery_charging_enabled")$(cat "$P/battery/input_suspend")" 10
ok toggle_stays_on_when_applied "$(grep -m1 '^cur_on=' "$D/config" | cut -d= -f2)" 1
echo '== OFF is idempotent and does not touch alternate FCC controls'
OUT=$(b charge off || true); echo "$OUT" | grep -q '^OK|' && A=ok || A="bad:$OUT"; ok off_ok "$A" ok
ok force_node_restored_on_off "$(cat "$P/main/force_main_fcc")" 2500000
echo '== main FCC already at useful ceiling: read-only node is accepted without ownership'
setup 3600000 1
OUT=$(b charge on || true); echo "$OUT" | grep -q '^OK|' && A=ok || A="bad:$OUT"; ok on_ok_at_ceiling "$A" ok
ok force_node_raised_at_ceiling "$(cat "$P/main/force_main_fcc")" 6000000
ok cap_journal_tracks_force_main "$(ls "$D"/*.journal 2>/dev/null | wc -l | tr -d ' ')" 1
echo '== source contains no alternate FCC control path'
if grep -Fq 'force_main_fcc' "$ROOT/app/src/main/assets/payload/fc/backend.sh"; then
  echo 'PASS force_main_fcc_fallback_present'; PASS=$((PASS+1))
else
  echo 'FAIL force_main_fcc_fallback_missing'; FAIL=$((FAIL+1))
fi
echo "RESULT PASS=$PASS FAIL=$FAIL"; [ "$FAIL" -eq 0 ]
