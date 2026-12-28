#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
BACKEND="$ROOT/app/src/main/assets/payload/rog/backend.sh"
TMP=$(mktemp -d "${TMPDIR:-/tmp}/rog-cpu-cluster.XXXXXX")
trap 'rm -rf "$TMP"' EXIT INT TERM HUP
mkdir -p "$TMP/devices/system/cpu/cpufreq/policy0" "$TMP/devices/system/cpu/cpu0/cpufreq" "$TMP/devices/system/cpu/cpu1/cpufreq" "$TMP/devices/system/cpu/cpu2/cpufreq" "$TMP/devices/system/cpu/cpu3/cpufreq"
printf '0-3\n' > "$TMP/devices/system/cpu/cpufreq/policy0/related_cpus"
printf '1000000\n' > "$TMP/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
printf '1200000\n' > "$TMP/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq"
printf '1400000\n' > "$TMP/devices/system/cpu/cpu2/cpufreq/scaling_cur_freq"
printf '1600000\n' > "$TMP/devices/system/cpu/cpu3/cpufreq/scaling_cur_freq"
rd() { [ -r "$1" ] && cat "$1" || :; }
CPU_SYS_ROOT="$TMP"
FUNCTION=$(sed -n '/^cluster_cur_mhz() {/,/^}/p' "$BACKEND")
eval "$FUNCTION"
GOT=$(cluster_cur_mhz "$TMP/devices/system/cpu/cpufreq/policy0")
[ "$GOT" = 1300 ] || { echo "FAIL: expected 1300 MHz average for range cpulist, got $GOT"; exit 1; }
printf '0,2-3\n' > "$TMP/devices/system/cpu/cpufreq/policy0/related_cpus"
GOT=$(cluster_cur_mhz "$TMP/devices/system/cpu/cpufreq/policy0")
[ "$GOT" = 1333 ] || { echo "FAIL: expected 1333 MHz average for comma/range cpulist, got $GOT"; exit 1; }
echo 'PASS: CPU cluster current frequency expands cpulist ranges and comma lists'
