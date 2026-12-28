#!/bin/bash
# Charge Limit HOLD: battery_charging_enabled first, input_suspend as a VERIFIED fallback with its own ownership.
# Fake sysfs + a background "PMIC" that reacts to the nodes. NOT a device test.
set -u
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
W=$(mktemp -d); MOCK=""
stop_mock(){
  if [ -n "$MOCK" ]; then
    kill -KILL "$MOCK" 2>/dev/null || true
    wait "$MOCK" 2>/dev/null || true
    MOCK=""
  fi
}
trap 'stop_mock; rm -rf "$W"' EXIT INT TERM
export FAKE="$W/fake"
P="$FAKE/sys/class/power_supply"; B="$P/battery"; U="$P/usb"; D="$FAKE/data/adb/rog_manager/fc"
sed 's#/sys/class/power_supply#'"$P"'#g; s#/sys/class/qcom-battery#'"$FAKE/sys/class/qcom-battery"'#g; s#/data/adb/rog_manager/fc#'"$D"'#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh" || { echo "FAIL syntax"; exit 1; }
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
setup(){ # $1 = pmic behaviour: ce (battery_charging_enabled works) | is (only input_suspend works) | none
  stop_mock
  rm -rf "$FAKE"; mkdir -p "$B" "$U" "$P/dc" "$D"
  printf 'fc_policy_version=3\nlimit_on=1\nlimit_stop=80\nlimit_resume=70\ncur_on=0\n' > "$D/config"
  echo 1 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
  echo 80 > "$B/capacity"; echo Charging > "$B/status"; echo -3000000 > "$B/current_now"; echo 4100000 > "$B/voltage_now"
  echo 1 > "$U/present"; echo 1 > "$U/online"
  ( while :; do
      ce=$(cat "$B/battery_charging_enabled"); is=$(cat "$B/input_suspend")
      case "$1" in
        ce)   [ "$ce" = 0 ] || [ "$is" = 1 ] && echo 0 > "$B/current_now" || echo -3000000 > "$B/current_now" ;;
        is)   [ "$is" = 1 ] && echo 0 > "$B/current_now" || echo -3000000 > "$B/current_now" ;;
        none) echo -3000000 > "$B/current_now" ;;
      esac
      sleep 0.2
    done ) & MOCK=$!
  sleep 0.5
}
tick(){ ( cd "$W" && sh backend.sh tick >/dev/null 2>&1 ); }
echo "== H1 battery_charging_enabled works: input_suspend is never touched"
setup ce; tick
ok h1_method_ce "$(cat "$D/hold" 2>/dev/null)" ce
ok h1_input_suspend_untouched "$(cat "$B/input_suspend")" 0
ok h1_no_is_log "$(grep -c 'metode is' "$D/fastcharge.log" 2>/dev/null || true)" 0
echo "== H2 only input_suspend stops the current: fallback engages, verified, journaled"
setup is; tick
ok h2_method_is "$(cat "$D/hold" 2>/dev/null)" is
ok h2_ce_written "$(cat "$B/battery_charging_enabled")" 0
ok h2_input_suspend_set "$(cat "$B/input_suspend")" 1
ok h2_journal_has_input_suspend "$(grep -c input_suspend "$D/hold.journal")" 1
ok h2_log_verified "$(grep -c 'HOLD aktif metode is (verified' "$D/fastcharge.log")" 1
echo "== H3 resume level: BOTH nodes restored to the exact original values, journal empty"
echo 70 > "$B/capacity"; tick; tick
ok h3_input_suspend_restored "$(cat "$B/input_suspend")" 0
ok h3_ce_restored "$(cat "$B/battery_charging_enabled")" 1
ok h3_hold_marker_gone "$([ ! -e "$D/hold" ] && echo yes || echo no)" yes
ok h3_journal_empty "$([ ! -s "$D/hold.journal" ] && echo yes || echo no)" yes
echo "== H4 nothing stops the current: HOLD is NOT claimed, every owned node is restored"
setup none; tick
ok h4_no_hold_marker "$([ ! -e "$D/hold" ] && echo yes || echo no)" yes
ok h4_ce_restored "$(cat "$B/battery_charging_enabled")" 1
ok h4_input_suspend_restored "$(cat "$B/input_suspend")" 0
ok h4_journal_empty "$([ ! -s "$D/hold.journal" ] && echo yes || echo no)" yes
ok h4_holdfail_cooldown "$([ -s "$D/holdfail" ] && echo yes || echo no)" yes
ok h4_failure_logged "$(grep -c 'HOLD tidak diverifikasi' "$D/fastcharge.log")" 1
echo "== H5 Fast Charging ON/OFF never writes input_suspend or battery_charging_enabled"
setup none; mkdir -p "$FAKE/sys/class/qcom-battery"; echo 1000000 > "$FAKE/sys/class/qcom-battery/restrict_cur"; echo 1 > "$FAKE/sys/class/qcom-battery/restrict_chg"
echo 5900000 > "$B/constant_charge_current_max"; printf 'fc_policy_version=3\nlimit_on=0\ncur_on=0\n' > "$D/config"
( cd "$W" && sh backend.sh charge on >/dev/null 2>&1 ); ( cd "$W" && sh backend.sh charge off >/dev/null 2>&1 )
ok h5_input_suspend_untouched "$(cat "$B/input_suspend")" 0
ok h5_ce_untouched "$(cat "$B/battery_charging_enabled")" 1
ok h5_input_suspend_never_in_fc_journals "$(cat "$D"/qcom_cur.journal "$D"/qcom_enable.journal "$D"/fc_flags.journal "$D"/cap.journal 2>/dev/null | grep -c 'input_suspend\|battery_charging_enabled')" 0
printf '\nHOLD INPUT_SUSPEND FALLBACK: PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
