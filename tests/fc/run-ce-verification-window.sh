#!/bin/sh
# Verify input_suspend HOLD waits for delayed current decay and requires two consecutive low-current samples.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
export FAKE="$W/fake"
P="$FAKE/sys/class/power_supply"; B="$P/battery"; U="$P/usb"; D="$FAKE/data/adb/rog_manager/fc"
mkdir -p "$B" "$U" "$P/dc" "$D"
sed 's#/sys/class/power_supply#'"$P"'#g; s#/sys/class/qcom-battery#'"$FAKE/sys/class/qcom-battery"'#g; s#/data/adb/rog_manager/fc#'"$D"'#g' "$ROOT/app/src/main/assets/payload/fc/backend.sh" > "$W/backend.sh"
sh -n "$W/backend.sh"
printf 'limit_on=1\nlimit_stop=89\nlimit_resume=70\nlimit_gap=19\ncur_on=0\nlimit=4000\n' > "$D/config"
echo 1 > "$B/battery_charging_enabled"; echo 0 > "$B/input_suspend"
echo 89 > "$B/capacity"; echo Charging > "$B/status"; echo -3000000 > "$B/current_now"
echo 1 > "$U/present"; echo 1 > "$U/online"
# Simulate a PMIC that needs five seconds to stop current after input_suspend is asserted.
# The drop instant is recorded so the assertion does not depend on how long startup takes on a slow host.
(
  sleep 5
  echo 0 > "$B/current_now"
  date +%s > "$W/drop_at"
) &
sh "$W/backend.sh" tick >/dev/null
END_AT=$(date +%s)
wait
DROP_AT=$(cat "$W/drop_at")
# HOLD may only be reported verified after the current really dropped AND a second low sample (>=1s later) was seen.
[ "$END_AT" -ge $((DROP_AT + 1)) ]
[ "$(cat "$B/input_suspend")" = 1 ]
grep -q 'HOLD aktif metode is (verified:' "$D/fastcharge.log"
grep -Eq 'verified: [3-8]s, 2 low-current samples' "$D/fastcharge.log"
[ "$(cat "$D/hold")" = is ]
echo 'PASS ce_waits_for_delayed_current_drop'
echo 'PASS ce_requires_verified_low_current_samples'
echo 'PASS input_suspend_is_primary_hold'
grep -q 'metode is' "$D/fastcharge.log"
echo 'PASS input_suspend_path_verified'
echo 'RESULT PASS=4 FAIL=0'
