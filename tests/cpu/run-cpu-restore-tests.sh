#!/bin/bash
# CPU min/max/governor apply + restore regression tests (fake sysfs only; NOT a device test).
# Runs the real payload scripts from a temp copy whose cpufreq writer is wrapped by a kernel
# emulation shim: it rejects min > max / max < min exactly like cpufreq and logs every write,
# so write ORDER and written VALUES are observable. Fixture OPPs follow vayu (SD860).
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
SRC="$HERE/../../app/src/main/assets/payload/rog"
W=$(mktemp -d "${TMPDIR:-/tmp}/rog-cpu-restore.XXXXXX")
trap 'rm -rf "${W:?}"' EXIT
PASS=0; FAIL=0
ok() { PASS=$((PASS+1)); echo "PASS $1"; }
ng() { FAIL=$((FAIL+1)); echo "FAIL $1: $2"; }
eq() { if [ "$2" = "$3" ]; then ok "$1"; else ng "$1" "got '$2' expected '$3'"; fi; }

PAY="$W/payload"; mkdir -p "$PAY"
cp "$SRC"/*.sh "$PAY"/
SYS="$W/sys"; DATA="$W/data"; KLOG="$W/kernel-writes.log"
export ROG_SYS_ROOT="$SYS" ROG_PROC_ROOT="$W/proc" ROG_DATA_DIR="$DATA" KLOG
export TMPDIR="$W"

# --- kernel emulation shim, injected before the command dispatch of preset.sh ---------------
cat > "$W/shim.sh" <<'EOF'
# TEST SHIM: kernel-like cpufreq semantics around the real write_node_retry contract.
write_node_retry() {
  _f=$1 _v=$2
  tc_skip_if_manual "$_f" && return 0
  [ -e "$_f" ] || return 1
  [ "$(rd "$_f")" = "$_v" ] && return 0
  _d=${_f%/*}; _b=${_f##*/}
  case "$_b" in
    scaling_min_freq|scaling_max_freq)
      # Like cpufreq: validate against the OPP table only when the driver exposes one.
      if [ -e "$_d/scaling_available_frequencies" ]; then
        case " $(all "$_d/scaling_available_frequencies") " in
          *" $_v "*) ;; *) echo "INVALID $_f $_v" >> "$KLOG"; return 1;;
        esac
      fi
      [ -z "${KREJECT:-}" ] || case "$_f" in *"$KREJECT") echo "REJECT-NODE $_f $_v" >> "$KLOG"; return 1;; esac
      if [ "$_b" = scaling_min_freq ]; then _o=$(rd "$_d/scaling_max_freq"); [ "$_v" -le "$_o" ] || { echo "REJECT $_f $_v" >> "$KLOG"; return 1; }
      else _o=$(rd "$_d/scaling_min_freq"); [ "$_v" -ge "$_o" ] || { echo "REJECT $_f $_v" >> "$KLOG"; return 1; }; fi;;
  esac
  echo "WRITE ${_f#"$SYS"/devices/system/cpu/cpufreq/} $_v" >> "$KLOG"
  printf '%s' "$_v" > "$_f" 2>/dev/null || :
  [ "$(rd "$_f")" = "$_v" ]
}
EOF
awk -v shim="$W/shim.sh" '/^case "\$1" in$/ && !done { while ((getline l < shim) > 0) print l; done=1 } {print}' "$SRC/preset.sh" > "$PAY/preset.sh"
grep -q 'TEST SHIM' "$PAY/preset.sh" || { echo "FATAL: shim not injected"; exit 2; }

L0="300000 403200 499200 576000 672000 768000 844800 940800 1036800 1113600 1209600 1305600 1382400 1478400 1555200 1632000 1708800 1785600"
L4="710400 825600 940800 1056000 1171200 1286400 1401600 1497600 1612800 1708800 1804800 1920000 2016000 2131200 2227200 2323200 2419200"
L7="825600 940800 1056000 1171200 1286400 1401600 1497600 1612800 1708800 1804800 1920000 2016000 2131200 2227200 2323200 2419200 2534400 2649600 2745600 2841600 2956800"
pol() { echo "$SYS/devices/system/cpu/cpufreq/policy$1"; }
mkpol() { # id table min max [gov]
  d=$(pol "$1"); mkdir -p "$d"
  echo "${5:-schedutil}" > "$d/scaling_governor"
  echo "schedutil schedhorizon walt performance powersave" > "$d/scaling_available_governors"
  [ -n "$2" ] && echo "$2" > "$d/scaling_available_frequencies"
  echo "$3" > "$d/scaling_min_freq"; echo "$4" > "$d/scaling_max_freq"
  echo "$3" > "$d/cpuinfo_min_freq"; echo "$4" > "$d/cpuinfo_max_freq"; echo "$3" > "$d/scaling_cur_freq"
  case "$1" in 0) echo "0 1 2 3" > "$d/related_cpus";; 4) echo "4 5 6" > "$d/related_cpus";; 7) echo 7 > "$d/related_cpus";; esac
}
mkfake() { # initial [min max] triples per policy via args: m0 x0 m4 x4 m7 x7
  rm -rf "${SYS:?}" "${DATA:?}" "$W/proc" "$KLOG"; mkdir -p "$SYS" "$DATA" "$W/proc/sys/vm"
  mkpol 0 "$L0" "$1" "$2"; mkpol 4 "$L4" "$3" "$4"; mkpol 7 "$L7" "$5" "$6"
  g="$SYS/class/kgsl/kgsl-3d0/devfreq"; mkdir -p "$g"
  echo msm-adreno-tz > "$g/governor"; echo 150000000 > "$g/min_freq"; echo 585000000 > "$g/max_freq"
  echo "150000000 257000000 345000000 427000000 499200000 585000000 675000000" > "$g/available_frequencies"
  echo "msm-adreno-tz powersave performance simple_ondemand" > "$g/available_governors"
  : > "$KLOG"
}
st() { d=$(pol "$1"); echo "$(cat "$d/scaling_min_freq")/$(cat "$d/scaling_max_freq")/$(cat "$d/scaling_governor")"; }
apply() { timeout 120 sh "$PAY/preset.sh" apply "$1" > "$W/apply.out" 2>&1; echo $? > "$W/apply.rc"; }
rc() { cat "$W/apply.rc"; }
noreject() { ! grep -qE '^(REJECT|INVALID)' "$KLOG"; }

echo "== A. Modes never pin min == max, only valid OPP values are written"
mkfake 300000 1785600 710400 2419200 825600 2956800
for m in gaming balance battery gaming; do
  apply "$m"
  eq "A-$m rc" "$(rc)" 0
  for p in 0 4 7; do
    d=$(pol "$p"); mn=$(cat "$d/scaling_min_freq"); mx=$(cat "$d/scaling_max_freq")
    [ "$mn" -lt "$mx" ] && ok "A-$m policy$p min<max ($mn/$mx)" || ng "A-$m policy$p min<max" "$mn/$mx"
  done
  noreject && ok "A-$m no rejected/invalid writes" || ng "A-$m no rejected/invalid writes" "$(grep -E '^(REJECT|INVALID)' "$KLOG" | head -3 | tr '\n' ';')"
done
eq "A gaming ceiling = highest OPP (little)" "$(st 0 | cut -d/ -f2)" 1785600
eq "A gaming floor = lowest OPP (big)" "$(st 4 | cut -d/ -f1)" 710400

echo "== B. Leaving Gaming / a pinned policy restores a usable floor, safe write order"
mkfake 1785600 1785600 2419200 2419200 2956800 2956800    # pinned min==max (e.g. left by a previous tool)
apply battery
eq "B battery rc" "$(rc)" 0
eq "B little battery" "$(st 0)" "300000/844800/schedutil"
eq "B big battery" "$(st 4)" "710400/1286400/schedutil"
noreject && ok "B pinned->battery: floor lowered before ceiling (no kernel rejection)" || ng "B order" "$(grep -E '^REJECT' "$KLOG" | head -3 | tr '\n' ';')"

echo "== C. Idempotence: second apply of the same mode writes nothing"
mkfake 300000 1785600 710400 2419200 825600 2956800
apply balance; : > "$KLOG"; apply balance
eq "C rc" "$(rc)" 0
eq "C second apply performs zero cpufreq writes" "$(grep -c '^WRITE' "$KLOG")" 0

echo "== D. Kernel scaling_max_freq override reports applied_partial without destructive rollback (V25.79)"
mkfake 403200 1555200 825600 1708800 940800 2016000     # deliberately odd, non-default initial values
KREJECT=policy4/scaling_max_freq apply battery
eq "D override rc" "$(rc)" 0
grep -q 'STATUS|LIMITED|kernel-override' "$W/apply.out" && ok "D reported kernel-override status" || ng "D reported kernel-override status" "$(tail -5 "$W/apply.out")"
grep -q 'OK|applied_partial|adaptive|battery|kernel-override' "$W/apply.out" && ok "D reported OK|applied_partial" || ng "D reported OK|applied_partial" "$(tail -5 "$W/apply.out")"
eq "D overridden policy4 kept max" "$(st 4 | cut -d/ -f2)" "1708800"
eq "D sibling little applied battery max" "$(st 0)" "300000/844800/schedutil"
eq "D sibling prime applied battery max" "$(st 7)" "825600/1612800/schedutil"
# Whole-mode override on all scaling_max_freq nodes stays honest (applied_partial) instead of false rollback failure.
mkfake 403200 1555200 825600 1708800 940800 2016000
KREJECT=scaling_max_freq apply battery
eq "D all-override rc" "$(rc)" 0
grep -q 'OK|applied_partial|adaptive|battery|kernel-override' "$W/apply.out" && ok "D all-override reported applied_partial" || ng "D all-override reported applied_partial" "$(tail -5 "$W/apply.out")"
eq "D all-override little max preserved" "$(st 0 | cut -d/ -f2)" "1555200"
eq "D all-override big max preserved" "$(st 4 | cut -d/ -f2)" "1708800"
eq "D all-override prime max preserved" "$(st 7 | cut -d/ -f2)" "2016000"

echo "== E. Regression: Manual-owned node must not fail the whole policy / mode apply"
mkfake 300000 1785600 710400 2419200 825600 2956800
mkdir -p "$DATA/manual"
for p in 0 4 7; do echo "/sys/devices/system/cpu/cpufreq/policy$p/scaling_max_freq|MANUAL" >> "$DATA/manual/ownership.conf"; done
apply battery
eq "E rc with every policy max Manual-owned" "$(rc)" 0
eq "E Manual max untouched (little)" "$(st 0 | cut -d/ -f2)" 1785600
eq "E Manual max untouched (prime)" "$(st 7 | cut -d/ -f2)" 2956800
eq "E min still follows the mode (lowest OPP)" "$(st 4 | cut -d/ -f1)" 710400
echo "$(cat "$W/apply.out")" | grep -q 'OK|applied|adaptive|battery' && ok "E reported applied" || ng "E reported applied" "$(tail -3 "$W/apply.out")"
# Manual governor ownership
mkfake 300000 1785600 710400 2419200 825600 2956800
mkdir -p "$DATA/manual"; echo "/sys/devices/system/cpu/cpufreq/policy0/scaling_governor|MANUAL" > "$DATA/manual/ownership.conf"
apply gaming
eq "E governor Manual-owned: policy0 governor kept" "$(st 0 | cut -d/ -f3)" schedutil
eq "E governor Manual-owned: other policy follows mode" "$(st 4 | cut -d/ -f3)" schedhorizon
eq "E governor Manual-owned: rc" "$(rc)" 0
# Manual floor above the mode ceiling: never write min > max, ceiling follows the floor
mkfake 1478400 1785600 710400 2419200 825600 2956800
mkdir -p "$DATA/manual"; echo "/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq|MANUAL" > "$DATA/manual/ownership.conf"
apply battery
eq "E manual floor 1478400 > battery ceiling: rc" "$(rc)" 0
eq "E manual floor kept, ceiling raised to it" "$(st 0 | cut -d/ -f1,2)" "1478400/1478400"
noreject && ok "E no rejected write" || ng "E no rejected write" "$(grep -E '^REJECT' "$KLOG")"

echo "== F. No OPP table: pinned floor is released to cpuinfo_min_freq, otherwise limits kept"
mkfake 300000 1785600 2419200 2419200 825600 2956800
rm -f "$(pol 4)/scaling_available_frequencies"; echo 710400 > "$(pol 4)/cpuinfo_min_freq"
rm -f "$(pol 0)/scaling_available_frequencies"; echo 1785600 > "$(pol 0)/scaling_min_freq"
rm -f "$(pol 0)/cpuinfo_min_freq"                                  # no hardware floor known -> must not guess
rm -f "$(pol 7)/scaling_available_frequencies"
apply balance
eq "F big (pinned, cpuinfo_min known) floor released" "$(st 4 | cut -d/ -f1,2)" "710400/2419200"
eq "F little (pinned, no cpuinfo_min) kept, nothing guessed" "$(st 0 | cut -d/ -f1,2)" "1785600/1785600"
eq "F prime (healthy, no table) untouched" "$(st 7 | cut -d/ -f1,2)" "825600/2956800"

echo "== G. tuning_engine restore_all: floors/ceilings restored in kernel-safe order"
ENG="$W/engine"; mkdir -p "$ENG"; cp "$SRC"/tuning_common.sh "$SRC"/tuning_engine.sh "$ENG"/
cat >> "$ENG/tuning_common.sh" <<'EOF'
# TEST SHIM: cpufreq semantics for tc_write (reject min > max, max < min)
tc_write() {
  _tc_p=$(tc_phys "$1") || return 1
  _d=${_tc_p%/*}; _b=${_tc_p##*/}
  case "$_b" in
    scaling_min_freq) [ "$2" -le "$(tc_rd "$_d/scaling_max_freq")" ] || { echo "REJECT $_tc_p $2" >> "$KLOG"; return 1; } ;;
    scaling_max_freq) [ "$2" -ge "$(tc_rd "$_d/scaling_min_freq")" ] || { echo "REJECT $_tc_p $2" >> "$KLOG"; return 1; } ;;
  esac
  printf '%s\n' "$2" > "$_tc_p" 2>/dev/null || return 1
  [ "$(tc_rd "$_tc_p")" = "$2" ]
}
EOF
mkfake 300000 1785600 710400 1920000 825600 2956800
export ROG_TUNE_DIR="$DATA/manual"
echo balance > "$DATA/current_mode"
P4=/sys/devices/system/cpu/cpufreq/policy4
sh "$ENG/tuning_engine.sh" apply balance "$P4/scaling_max_freq" 2419200 > /dev/null
sh "$ENG/tuning_engine.sh" apply balance "$P4/scaling_min_freq" 2016000 > /dev/null
eq "G setup: raised floor above the original ceiling" "$(st 4 | cut -d/ -f1,2)" "2016000/2419200"
sh "$ENG/tuning_engine.sh" restore_all > "$W/restore.out" 2>&1
eq "G restore_all rc" "$?" 0
eq "G policy4 restored to exact originals" "$(st 4 | cut -d/ -f1,2)" "710400/1920000"
! grep -q '^REJECT' "$KLOG" && ok "G no kernel-rejected write during restore" || ng "G no kernel-rejected write" "$(grep REJECT "$KLOG")"
sh "$ENG/tuning_engine.sh" restore_all > "$W/restore2.out" 2>&1
eq "G restore_all idempotent rc" "$?" 0
eq "G restore_all idempotent state" "$(st 4 | cut -d/ -f1,2)" "710400/1920000"
eq "G ownership returned to AUTO" "$(sh "$ENG/tuning_engine.sh" owner "$P4/scaling_max_freq")" AUTO
unset ROG_TUNE_DIR

echo "== H. Per-app profile session survives a daemon restart (no stuck Gaming)"
H="$W/h"; mkdir -p "$H/config"
cp "$SRC/game_lib.sh" "$H/game_lib.sh"; printf '#!/system/bin/sh\n' > "$H/backend.sh"
run_lib() { ROG_MANAGER_RUNTIME="$H" MODDIR="$H" sh -c ". \"$H/game_lib.sh\"; $1"; }
eq "H load without session fails" "$(run_lib 'prof_session_load && echo yes || echo no')" no
run_lib 'prof_session_save balance com.example.game'
eq "H session persisted" "$(run_lib 'prof_session_load; echo "$PS_BASE|$PS_PKG"')" "balance|com.example.game"
run_lib 'prof_session_save bogus x' ; eq "H invalid base refused" "$(run_lib 'prof_session_load; echo "$PS_BASE|$PS_PKG"')" "balance|com.example.game"
printf 'BASE=garbage\n' > "$H/config/.profile_session"
eq "H corrupt session ignored" "$(run_lib 'prof_session_load && echo yes || echo no')" no
run_lib 'prof_session_save battery pkg.a; prof_session_clear'
eq "H clear removes session" "$([ -e "$H/config/.profile_session" ] && echo present || echo gone)" gone
# Recovered session is restored by the real profile_restore() from gamed.sh.
G="$SRC/gamed.sh"
awk '/^profile_restore\(\) \{/ {on=1} /^# Debounce per kombinasi/ {on=0} on' "$G" > "$W/profile_restore.fn"
[ -s "$W/profile_restore.fn" ] || ng "H extract profile_restore" "empty"
cat > "$W/h-run.sh" <<EOF
. "$H/game_lib.sh"
cur_mode() { tr -d '\r\n' < "\$DATA/current_mode" 2>/dev/null; }
set_mode() { echo "\$1" > "\$DATA/current_mode"; SET_CALLS="\$SET_CALLS \$1"; }
glog() { :; }
profile_toast() { TOASTS=\$((TOASTS+1)); }
L() { echo "\$1"; }
app_short_name() { echo "\$1"; }
SET_CALLS=; TOASTS=0
. "$W/profile_restore.fn"
echo gaming > "\$DATA/current_mode"; prof_set RESTORE balance
prof_session_save balance com.example.game
PROF_BASE=; PROF_PKG=; PROF_IS_GAME=0
prof_session_load && { PROF_BASE=\$PS_BASE; PROF_PKG=\$PS_PKG; }
profile_restore; rc1=\$?
echo "rc1=\$rc1 mode=\$(cur_mode) calls=\$SET_CALLS toasts=\$TOASTS session=\$([ -e "\$PROF_SESSION_FILE" ] && echo present || echo gone) base=[\$PROF_BASE]"
profile_restore; echo "rc2=\$? calls=\$SET_CALLS"
EOF
OUT=$(ROG_MANAGER_RUNTIME="$H" MODDIR="$H" sh "$W/h-run.sh" 2>&1)
eq "H recovered session restores Gaming -> configured mode (no toast, session cleared)" "$(echo "$OUT" | sed -n 1p)" "rc1=0 mode=balance calls= balance toasts=0 session=gone base=[]"
eq "H restore twice is idempotent (no second set_mode)" "$(echo "$OUT" | sed -n 2p)" "rc2=0 calls= balance"

echo "== I. Syntax and static guards"
for f in preset.sh tuning_engine.sh game_lib.sh gamed.sh; do sh -n "$SRC/$f" && ok "I sh -n $f" || ng "I sh -n $f" syntax; done
grep -q 'prof_session_save' "$SRC/gamed.sh" && grep -q 'prof_session_clear' "$SRC/gamed.sh" && grep -q 'prof_session_load' "$SRC/gamed.sh" && ok "I gamed.sh persists, clears and re-adopts the profile session" || ng "I gamed.sh session wiring" missing

echo
echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
