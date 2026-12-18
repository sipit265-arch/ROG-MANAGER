#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON="${DAEMON:-$ROOT/app/src/main/assets/fps/fps_daemon.sh}"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
BAT="$TMP/battery"; BMS="$TMP/bms"; mkdir -p "$BAT" "$BMS"
write_set() { local dir="$1"; shift; for pair in "$@"; do printf '%s\n' "${pair#*:}" > "$dir/${pair%%:*}"; done; }
write_set "$BAT" 'capacity:72' 'current_now:-1250000' 'current_avg:-900000' 'voltage_now:3987000' 'charge_counter:3141000' 'charge_full:5220000' 'charge_full_design:5160000' 'temp:407' 'status:Not charging'
write_set "$BMS" 'current_now:-1100000' 'current_avg:-850000' 'temp:399'
# Load pure producer helpers without starting the daemon loop.
sed -n '/^BATTERY_SYSFS_ROOT=/,/^publish_telemetry() {/p' "$DAEMON" | sed '$d' > "$TMP/helpers.sh"
cat > "$TMP/run.sh" <<EOF
ROG_BATTERY_SYSFS_ROOT='$BAT'
ROG_BMS_SYSFS_ROOT='$BMS'
$(cat "$TMP/helpers.sh")
battery_telemetry
printf '%s|%s|%s|%s|%s|%s|%s\n' "\$B_LEVEL" "\$B_CURRENT" "\$B_VOLT" "\$B_COUNTER" "\$B_TEMP" "\$B_STATUS" "\$BS_OK"
printf '%s|%s|%s\n' "\$BV_battery_current_ua" "\$BV_battery_charge_counter_uah" "\$BV_battery_temp_deci_c"
printf '%s|%s|%s\n' "\$B_CURRENT_SRC" "\$B_AVG_SRC" "\$B_TEMP_SRC"
EOF
OUT="$(bash "$TMP/run.sh")"
EXPECTED=$'72|-1250000|3987000|3141000|407|Not charging|1\n1|1|1\nbattery|battery|battery'
if [[ "$OUT" != "$EXPECTED" ]]; then printf 'BATTERY PRIMARY FAIL\nExpected:\n%s\nGot:\n%s\n' "$EXPECTED" "$OUT"; exit 1; fi
# Remove battery-only attributes to prove per-attribute BMS fallback while retaining battery's status/capacity.
rm -f "$BAT/current_now" "$BAT/current_avg" "$BAT/temp"
OUT="$(bash "$TMP/run.sh")"
EXPECTED=$'72|-1100000|3987000|3141000|399|Not charging|1\n1|1|1\nbms|bms|bms'
if [[ "$OUT" == "$EXPECTED" ]]; then echo 'BATTERY PRODUCER PASS (primary + BMS fallback)'; else printf 'BATTERY BMS FALLBACK FAIL\nExpected:\n%s\nGot:\n%s\n' "$EXPECTED" "$OUT"; exit 1; fi
