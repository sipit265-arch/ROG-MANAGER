#!/bin/bash
# Mock/dry-run tests for the ROG MANAGER tuning engine. No device writes: every path points into a temp tree.
# Fixture values are taken from the vayu discovery output (kernel 4.14.357+17-perf).
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
PAY="$HERE/../../app/src/main/assets/payload/rog"
ENG="$PAY/tuning_engine.sh"; PRESET="$PAY/preset.sh"
F=$(mktemp -d "${TMPDIR:-/tmp}/rog-tune-test.XXXXXX")
trap 'rm -rf "${F:?}"' EXIT
# Keep preset snapshots inside the test sandbox. Production defaults to /dev,
# which is root-writable on Android but not on ordinary host test runners.
mkdir -p "$F/tmp"
TMPDIR="$F/tmp"; export TMPDIR
SYS="$F/sys"; PROC="$F/proc"; DATA="$F/data"
export ROG_SYS_ROOT="$SYS" ROG_PROC_ROOT="$PROC" ROG_DATA_DIR="$DATA"
PASS=0; FAIL=0
ok()  { PASS=$((PASS+1)); echo "PASS $1"; }
ng()  { FAIL=$((FAIL+1)); echo "FAIL $1: $2"; }
eq()  { if [ "$2" = "$3" ]; then ok "$1"; else ng "$1" "got '$2' expected '$3'"; fi; }
getv(){ if [ -f "$SYS${1#/sys}" ]; then tr -d '\n' < "$SYS${1#/sys}"; else tr -d '\n' < "$PROC${1#/proc}"; fi; }
setv(){ printf '%s\n' "$2" > "$SYS${1#/sys}"; }
eng() { sh "$ENG" "$@"; }
preset() { timeout 60 sh "$PRESET" apply "$1" > "$F/preset.out" 2>&1; echo $? > "$F/preset.rc"; }
prof() { eng show "$1" | awk -F'|' -v p="$2" '$1==p{print $3}'; }

mkfake() {
  rm -rf "${F:?}/sys" "${F:?}/proc" "${DATA:?}"
  mkdir -p "$SYS" "$PROC/sys/vm" "$DATA"
  echo balance > "$DATA/current_mode"
  for p in 0 4 7; do
    d="$SYS/devices/system/cpu/cpufreq/policy$p"; mkdir -p "$d"
    echo schedutil > "$d/scaling_governor"
    echo "conservative ondemand userspace powersave performance schedhorizon walt schedutil" > "$d/scaling_available_governors"
    case $p in
      0) echo 300000 > "$d/scaling_min_freq"; echo 1478400 > "$d/scaling_max_freq"; echo 1036800 > "$d/scaling_cur_freq"
         echo "300000 403200 499200 576000 672000 768000 844800 940800 1036800 1113600 1209600 1305600 1382400 1478400 1555200 1632000 1708800 1785600" > "$d/scaling_available_frequencies" ;;
      4) echo 710400 > "$d/scaling_min_freq"; echo 1920000 > "$d/scaling_max_freq"; echo 1401600 > "$d/scaling_cur_freq"
         echo "710400 825600 940800 1056000 1171200 1286400 1401600 1497600 1612800 1708800 1804800 1920000 2016000 2131200 2227200 2323200 2419200" > "$d/scaling_available_frequencies" ;;
      7) echo 825600 > "$d/scaling_min_freq"; echo 2323200 > "$d/scaling_max_freq"; echo 1401600 > "$d/scaling_cur_freq"
         echo "825600 940800 1056000 1171200 1286400 1401600 1497600 1612800 1708800 1804800 1920000 2016000 2131200 2227200 2323200 2419200 2534400 2649600 2745600 2841600 2956800" > "$d/scaling_available_frequencies" ;;
    esac
  done
  g="$SYS/class/kgsl/kgsl-3d0/devfreq"; mkdir -p "$g"
  echo msm-adreno-tz > "$g/governor"; echo 150000000 > "$g/min_freq"; echo 585000000 > "$g/max_freq"
  echo "150000000 257000000 345000000 427000000 499200000 585000000 675000000 692000000" > "$g/available_frequencies"
  echo "cdspl3 compute mem_latency bw_hwmon msm-adreno-tz userspace powersave performance simple_ondemand" > "$g/available_governors"
  echo 585000000 > "$g/cur_freq"
  for dev in sda sdb; do mkdir -p "$SYS/block/$dev/queue"; echo 128 > "$SYS/block/$dev/queue/read_ahead_kb"; echo "noop deadline cfq [zen]" > "$SYS/block/$dev/queue/scheduler"; done
  mkdir -p "$SYS/block/zram0/queue"; echo 128 > "$SYS/block/zram0/queue/read_ahead_kb"; echo "[none]" > "$SYS/block/zram0/queue/scheduler"
  echo 160 > "$PROC/sys/vm/swappiness"
}

CPU4MAX=/sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq
CPU4MIN=/sys/devices/system/cpu/cpufreq/policy4/scaling_min_freq
CPU0GOV=/sys/devices/system/cpu/cpufreq/policy0/scaling_governor
GPUMAX=/sys/class/kgsl/kgsl-3d0/devfreq/max_freq
GPUGOV=/sys/class/kgsl/kgsl-3d0/devfreq/governor
SWAP=/proc/sys/vm/swappiness
RA=/sys/block/sda/queue/read_ahead_kb

echo "== A. CPU Automatic + GPU Manual"
mkfake
eq "A1 GPU max applied live (balance active)" "$(eng apply balance "$GPUMAX" 427000000)" "APPLIED_LIVE|$GPUMAX|balance|427000000"
eq "A2 ownership recorded after apply" "$(eng owner "$GPUMAX")" MANUAL
preset balance
eq "A3 preset does not overwrite GPU max owned by Manual" "$(getv "$GPUMAX")" 427000000
eq "A4 preset still writes CPU policy4 max (Automatic)" "$(getv "$CPU4MAX")" 1920000
grep -q "SKIP_MANUAL|$GPUMAX" "$DATA/manual/tuning.log" && ok "A5 skip is logged" || ng "A5 skip is logged" "no SKIP_MANUAL entry"

echo "== B. CPU Manual + GPU Automatic"
mkfake
eng apply balance "$CPU4MAX" 1804800 >/dev/null
eq "B1 CPU policy4 max owned" "$(eng owner "$CPU4MAX")" MANUAL
preset balance
eq "B2 preset keeps Manual CPU policy4 max" "$(getv "$CPU4MAX")" 1804800
eq "B3 GPU max follows Automatic preset for balance" "$(getv "$GPUMAX")" 585000000

echo "== C. CPU Manual + GPU Manual"
mkfake
eng apply balance "$CPU4MAX" 1804800 >/dev/null; eng apply balance "$GPUMAX" 427000000 >/dev/null
preset balance
eq "C1 CPU policy4 max kept" "$(getv "$CPU4MAX")" 1804800
eq "C2 GPU max kept" "$(getv "$GPUMAX")" 427000000

echo "== D. CPU Automatic + GPU Automatic"
mkfake
preset gaming
eq "D1 CPU governor follows gaming preset (schedhorizon)" "$(getv "$CPU0GOV")" schedhorizon
eq "D2 GPU max follows gaming preset (MAX = top OPP 692000000)" "$(getv "$GPUMAX")" 692000000

echo "== E/F. GPU Manual Gaming -> Battery -> Gaming (profiles stay separate)"
mkfake
echo gaming > "$DATA/current_mode"; eng apply gaming "$GPUMAX" 585000000 >/dev/null
echo battery > "$DATA/current_mode"; eng apply_mode battery >/dev/null
eq "E1 battery profile GPU max seeded from pre-edit actual, not the gaming value" "$(prof battery "$GPUMAX")" 585000000
eng apply battery "$GPUMAX" 427000000 >/dev/null
echo gaming > "$DATA/current_mode"; eng apply_mode gaming >/dev/null
eq "E2 gaming profile value applied on mode change" "$(getv "$GPUMAX")" 585000000
echo battery > "$DATA/current_mode"; eng apply_mode battery >/dev/null
eq "F1 battery profile applied on mode change" "$(getv "$GPUMAX")" 427000000
eq "F2 gaming profile unchanged by battery edit" "$(prof gaming "$GPUMAX")" 585000000

echo "== G. GPU Manual + CPU Automatic during mode change"
mkfake
eng apply balance "$GPUMAX" 427000000 >/dev/null
preset gaming; eng apply_mode balance >/dev/null
eq "G1 CPU follows gaming preset while GPU stays Manual" "$(getv "$CPU0GOV")" schedhorizon
eq "G2 GPU max not overwritten by gaming preset" "$(getv "$GPUMAX")" 427000000

echo "== H/I. GPU Manual -> Automatic keeps profile and restores original"
mkfake
eng apply balance "$GPUMAX" 427000000 >/dev/null
eng restore "$GPUMAX" >/dev/null
eq "H1 restore writes the original device value" "$(getv "$GPUMAX")" 585000000
eq "H2 ownership returns to AUTO" "$(eng owner "$GPUMAX")" AUTO
eq "I1 Manual profile value kept after restore" "$(prof balance "$GPUMAX")" 427000000
preset balance
eq "H3 preset resumes control of GPU max" "$(getv "$GPUMAX")" 585000000

echo "== J. Manual -> Automatic -> Manual restores the previous profile"
mkfake
eng apply balance "$CPU4MAX" 1804800 >/dev/null; eng restore "$CPU4MAX" >/dev/null
eng apply balance "$CPU4MAX" 1804800 >/dev/null
eq "J1 Manual profile value still stored when returning to Manual" "$(prof balance "$CPU4MAX")" 1804800

echo "== K. Automatic parameters follow presets while others are Manual"
mkfake
eng apply balance "$GPUMAX" 427000000 >/dev/null
preset battery
eq "K1 CPU policy4 max follows battery preset" "$(getv "$CPU4MAX")" 1401600
eq "K2 GPU max (Manual) unchanged by battery preset" "$(getv "$GPUMAX")" 427000000

echo "== L. Restore original per parameter and per category"
mkfake
orig_cpu4=$(getv "$CPU4MAX")
eng apply balance "$CPU4MAX" 1804800 >/dev/null; eng apply balance "$CPU4MIN" 1056000 >/dev/null
eq "L0 precondition: both CPU4 nodes now hold profile values" "$(getv "$CPU4MIN")" 1056000
eng restore_category /sys/devices/system/cpu >/dev/null
eq "L1 category restore: policy4 max back to original" "$(getv "$CPU4MAX")" "$orig_cpu4"
eq "L2 category restore: policy4 min back to original" "$(getv "$CPU4MIN")" 710400
eq "L3 category restore returns owner to AUTO" "$(eng owner "$CPU4MAX")" AUTO
eq "L4 category restore keeps profile values" "$(prof balance "$CPU4MAX")" 1804800
mkfake; eng apply balance "$SWAP" 120 >/dev/null; eng restore_all >/dev/null
eq "L5 restore_all returns swappiness to original 160" "$(getv "$SWAP")" 160
eq "L6 read_ahead restored to device original 128" "$(getv "$RA")" 128

echo "== Validation"
mkfake
eq "V1 frequency not in OPP list rejected" "$(eng validate "$CPU4MAX" 1800000)" "REJECT not_in_frequency_list"
eq "V2 max below current min rejected" "$(eng validate "$CPU4MAX" 700000)" "REJECT not_in_frequency_list"
eq "V3 governor not whitelisted (userspace) rejected" "$(eng validate "$CPU0GOV" userspace)" "REJECT governor_not_whitelisted"
eq "V4 walt not whitelisted" "$(eng validate "$CPU0GOV" walt)" "REJECT governor_not_whitelisted"
eq "V5 whitelisted governor available on node accepted" "$(eng validate "$CPU0GOV" performance)" OK
eq "V6 GPU userspace governor rejected" "$(eng validate "$GPUGOV" userspace)" "REJECT governor_not_whitelisted"
eq "V7 GPU msm-adreno-tz accepted" "$(eng validate "$GPUGOV" msm-adreno-tz)" OK
eq "V8 read_ahead outside candidate set rejected" "$(eng validate "$RA" 333)" "REJECT not_in_candidate_set"
eq "V9 read_ahead 512 accepted" "$(eng validate "$RA" 512)" OK
eq "V10 swappiness 201 rejected" "$(eng validate "$SWAP" 201)" "REJECT out_of_range_0_200"
eq "V11 swappiness 0 accepted" "$(eng validate "$SWAP" 0)" OK
eq "V12 missing node rejected" "$(eng validate /sys/devices/system/cpu/cpufreq/policy9/scaling_max_freq 1000000)" "REJECT node_missing"
eq "V13 unsupported parameter rejected" "$(eng validate /proc/sys/kernel/sched_boost 1)" "REJECT unsupported_parameter"
eq "V14 rejected apply reports REJECT" "$(eng apply balance "$SWAP" 201 | cut -d'|' -f1)" REJECT
eq "V15 rejected apply leaves value unchanged" "$(getv "$SWAP")" 160
eq "V16 rejected apply takes no ownership" "$(eng owner "$SWAP")" AUTO

echo "== Failure paths"
mkfake
mkdir -p "$SYS/block/sdb/queue/read_ahead_kb.dir"
rm -f "$SYS/block/sdb/queue/read_ahead_kb"; mkdir -p "$SYS/block/sdb/queue/read_ahead_kb"
eng apply balance "/sys/block/sdb/queue/read_ahead_kb" 512 >/dev/null
eq "F1 capture failure leaves ownership AUTO" "$(eng owner /sys/block/sdb/queue/read_ahead_kb)" AUTO
mkfake
printf '%s|%s\n' "$CPU4MAX" 1804800 2>/dev/null > "$DATA/manual/profiles/balance.conf" || { mkdir -p "$DATA/manual/profiles"; printf '%s|%s\n' "$CPU4MAX" 1804800 > "$DATA/manual/profiles/balance.conf"; }
printf '%s|%s\n' "$CPU4MIN" 1056000 >> "$DATA/manual/profiles/balance.conf"
mkdir -p "$DATA/manual"; printf '%s|MANUAL\n' "$CPU4MAX" > "$DATA/manual/ownership.conf"; printf '%s|MANUAL\n' "$CPU4MIN" >> "$DATA/manual/ownership.conf"
setv "$CPU4MAX" 1920000
# CPU4MIN node turned into a directory: its write/readback must fail after CPU4MAX was written
mkfake
mkdir -p "$DATA/manual/profiles"
printf '%s|%s\n' "$CPU4MAX" 1804800 > "$DATA/manual/profiles/balance.conf"
printf '%s|%s\n' "$CPU4MIN" 1056000 >> "$DATA/manual/profiles/balance.conf"
printf '%s|MANUAL\n' "$CPU4MAX" > "$DATA/manual/ownership.conf"; printf '%s|MANUAL\n' "$CPU4MIN" >> "$DATA/manual/ownership.conf"
eng apply_mode balance > "$F/o" 2>&1; rc=$?
eq "F2 apply_mode with healthy nodes succeeds" "$rc" 0
eq "F3 apply_mode wrote profile max" "$(getv "$CPU4MAX")" 1804800
mkfake
mkdir -p "$DATA/manual/profiles"
printf '%s|%s\n' "$CPU4MAX" 1804800 > "$DATA/manual/profiles/balance.conf"
printf '%s|%s\n' "$CPU4MIN" 1056000 >> "$DATA/manual/profiles/balance.conf"
printf '%s|MANUAL\n' "$CPU4MAX" > "$DATA/manual/ownership.conf"; printf '%s|MANUAL\n' "$CPU4MIN" >> "$DATA/manual/ownership.conf"
rm -f "$SYS/devices/system/cpu/cpufreq/policy4/scaling_min_freq"; mkdir -p "$SYS/devices/system/cpu/cpufreq/policy4/scaling_min_freq"
eng apply_mode balance > "$F/o" 2>&1; rc=$?
eq "F4 apply_mode reports failure when a later node fails" "$rc" 1
eq "F5 earlier node rolled back to its previous value" "$(getv "$CPU4MAX")" 1920000
eq "F6 failure is reported in the output" "$(grep -c '^FAILED|' "$F/o")" 1

echo "== Restore safety: kernel or build changed"
mkfake
eng apply balance "$GPUMAX" 427000000 >/dev/null
sed -i 's/|[^|]*|[^|]*|[0-9]*$/|0.0.0-other|build-other|0/' "$DATA/manual/originals.conf"
eq "R1 restore refused when recorded kernel/build differs" "$(eng restore "$GPUMAX" | cut -d'|' -f1)" NEEDS_VERIFY
eq "R2 value untouched when refused" "$(getv "$GPUMAX")" 427000000

echo "== Reset profile vs restore original"
mkfake
eng apply balance "$GPUMAX" 427000000 >/dev/null; eng apply balance "$GPUMAX" 585000000 >/dev/null
live_before=$(getv "$GPUMAX")
eng reset_profile balance "$GPUMAX" >/dev/null
eq "P1 reset profile returns to first stored value (pre-edit actual)" "$(prof balance "$GPUMAX")" 585000000
eq "P2 reset profile keeps the original backup" "$(awk -F'|' -v p="$GPUMAX" '$1==p{print $2}' "$DATA/manual/originals.conf")" 585000000
eq "P3 reset profile does not write the live node" "$(getv "$GPUMAX")" "$live_before"

echo "== Persistence across processes (reboot model)"
mkfake
eng apply gaming "$CPU4MAX" 2016000 >/dev/null
eq "S1 profile survives new process" "$(prof gaming "$CPU4MAX")" 2016000
eq "S2 ownership survives new process" "$(eng owner "$CPU4MAX")" MANUAL

echo "== Registry"
mkfake
eng registry > "$F/reg"
grep -q "^$CPU4MAX|CPU|1|1|AUTO|" "$F/reg" && ok "REG1 CPU node listed with owner and writable flag" || ng "REG1" "$(grep policy4 "$F/reg")"
grep -q "^/sys/block/zram0" "$F/reg" && ng "REG2 zram must not be listed" "zram listed" || ok "REG2 zram excluded"
grep -q "^$SWAP|VM" "$F/reg" && ok "REG3 swappiness listed as VM" || ng "REG3" "missing"

echo
echo "RESULT: $PASS passed, $FAIL failed"
[ "$FAIL" = 0 ]
