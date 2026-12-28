#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
PRESET="$ROOT/app/src/main/assets/payload/rog/preset.sh"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
P="$T/devices/system/cpu/cpufreq/policy0"
G="$T/class/kgsl/kgsl-3d0/devfreq"
mkdir -p "$P" "$G" "$T/rogdata/config/tuning"
printf '0-3\n' > "$P/related_cpus"
printf '883200\n' > "$P/cpuinfo_min_freq"
printf '1804800\n' > "$P/cpuinfo_max_freq"
printf '883200 979200 1075200 1171200 1344000 1516800 1612800 1708800 1804800\n' > "$P/scaling_available_frequencies"
printf '883200\n' > "$P/scaling_min_freq"
printf '1804800\n' > "$P/scaling_max_freq"
printf '1171200\n' > "$P/scaling_cur_freq"
printf 'schedutil\n' > "$P/scaling_governor"
printf 'performance schedutil\n' > "$P/scaling_available_governors"
printf '257000000 345000000 427000000 499200000 585000000 692000000\n' > "$G/available_frequencies"
printf '257000000\n' > "$G/min_freq"
printf '427000000\n' > "$G/max_freq"
printf '257000000\n' > "$G/cur_freq"
printf 'msm-adreno-tz\n' > "$G/governor"
printf 'msm-adreno-tz\n' > "$G/available_governors"
run(){ ROG_SYS_ROOT="$T" ROG_DATA_DIR="$T/rogdata" sh "$PRESET" apply "$1"; }
B=$(run battery)
echo "$B" | grep -q 'STATUS|LIMITED|.*gpu=limited' || { echo 'FAIL battery reports governor fallback as LIMITED'; exit 1; }
[ "$(cat "$P/scaling_max_freq")" = 1171200 ] || { echo 'FAIL battery CPU OPP readback'; exit 1; }
[ "$(cat "$G/max_freq")" = 427000000 ] || { echo 'FAIL battery GPU OPP readback'; exit 1; }
echo 'PASS battery dynamically resolves CPU/GPU OPP and truthfully reports GPU governor fallback LIMITED'
L=$(run balance)
echo "$L" | grep -q 'OK|applied|adaptive|balance' || { echo 'FAIL balance verified apply'; echo "$L"; exit 1; }
[ "$(cat "$P/scaling_max_freq")" = 1516800 ] || { echo 'FAIL balance CPU OPP readback'; exit 1; }
[ "$(cat "$G/max_freq")" = 585000000 ] || { echo 'FAIL balance GPU OPP readback'; exit 1; }
echo 'PASS balance dynamically resolves OPP and reports APPLIED after readback'
M=$(run gaming)
echo "$M" | grep -q 'STATUS|LIMITED|.*cpu_limited=1|gpu=verified' || { echo 'FAIL gaming reports unsupported governor fallback LIMITED'; echo "$M"; exit 1; }
[ "$(cat "$P/scaling_max_freq")" = 1804800 ] || { echo 'FAIL gaming CPU max OPP readback'; exit 1; }
[ "$(cat "$G/max_freq")" = 692000000 ] || { echo 'FAIL gaming GPU max OPP readback'; exit 1; }
echo 'PASS gaming resolves hardware maximum and truthfully reports CPU governor fallback LIMITED'
# A second fixture proves cluster roles follow discovered policy maximums, not CPU indices.
T2=$(mktemp -d); trap 'rm -rf "$T" "$T2"' EXIT
for spec in '0 0-3 1804800' '4 4-6 2419200' '7 7 2956800'; do
  set -- $spec; Q="$T2/devices/system/cpu/cpufreq/policy$1"; mkdir -p "$Q"
  printf '%s\n' "$2" > "$Q/related_cpus"; printf '%s\n' "$3" > "$Q/cpuinfo_max_freq"
  printf '883200 979200 1075200 1171200 1344000 1516800 1612800 1708800 1804800\n' > "$Q/scaling_available_frequencies"
  printf '883200\n' > "$Q/cpuinfo_min_freq"; printf '883200\n' > "$Q/scaling_min_freq"
  printf '%s\n' "$3" > "$Q/scaling_max_freq"; printf '%s\n' "$3" > "$Q/scaling_cur_freq"
  printf 'schedutil\n' > "$Q/scaling_governor"; printf 'performance schedutil\n' > "$Q/scaling_available_governors"
done
C=$(ROG_SYS_ROOT="$T2" sh "$PRESET" detect balance)
echo "$C" | grep -q '^CPU|policy0|LITTLE|' || { echo 'FAIL dynamic LITTLE policy role'; exit 1; }
echo "$C" | grep -q '^CPU|policy4|BIG|' || { echo 'FAIL dynamic BIG policy role'; exit 1; }
echo "$C" | grep -q '^CPU|policy7|PRIME|' || { echo 'FAIL dynamic PRIME policy role'; exit 1; }
echo 'PASS CPU cluster roles are derived from discovered policy maximum frequencies'
echo 'ADAPTIVE OPP RUNTIME: PASS=4 FAIL=0'
