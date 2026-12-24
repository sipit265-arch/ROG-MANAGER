#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
B="$ROOT/app/src/main/assets/payload/rog/backend.sh"
G="$ROOT/app/src/main/assets/payload/rog/gamed.sh"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
pass=0; fail=0
ok(){ if [ "$1" = "$2" ]; then echo "PASS $3"; pass=$((pass+1)); else echo "FAIL $3 expected=$2 actual=$1"; fail=$((fail+1)); fi; }
# Extract only the pure cluster frequency helper from backend.sh and exercise a fake sysfs tree.
awk '/^cluster_cur_mhz\(\) \{/ {on=1} on {print} on && /^\}/ {exit}' "$B" > "$TMP/fn.sh"
source "$TMP/fn.sh"
rd(){ [ -r "$1" ] && { IFS= read -r _v < "$1"; printf '%s' "$_v"; }; }
SYS="$TMP/sys"; CPU_SYS_ROOT="$SYS"; mkdir -p "$SYS/devices/system/cpu/cpufreq/policy0" "$SYS/devices/system/cpu/cpu0/cpufreq" "$SYS/devices/system/cpu/cpu1/cpufreq" "$SYS/devices/system/cpu/cpu2/cpufreq" "$SYS/devices/system/cpu/cpu3/cpufreq"
printf '0 1 2 3\n' > "$SYS/devices/system/cpu/cpufreq/policy0/related_cpus"
printf '300000\n' > "$SYS/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
printf '600000\n' > "$SYS/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq"
printf '900000\n' > "$SYS/devices/system/cpu/cpu2/cpufreq/scaling_cur_freq"
printf '1200000\n' > "$SYS/devices/system/cpu/cpu3/cpufreq/scaling_cur_freq"
printf '1785600\n' > "$SYS/devices/system/cpu/cpufreq/policy0/scaling_cur_freq"
actual="$(cluster_cur_mhz "$SYS/devices/system/cpu/cpufreq/policy0")"; ok "$actual" 750 'cluster current uses per-core mean, not policy stale value'
# Invalid per-core values fall back to policy current only when no valid core exists.
for n in 0 1 2 3; do : > "$SYS/devices/system/cpu/cpu$n/cpufreq/scaling_cur_freq"; done
actual="$(cluster_cur_mhz "$SYS/devices/system/cpu/cpufreq/policy0")"; ok "$actual" 1785 'policy-only fallback preserved'
# Restore function source-level contract: explicit session target wins, resolved config fallback is present,
# and toast is only reached after actual mode verification.
grep -q '_restore_mode=.*restore_configured_mode' "$G" && pass=$((pass+1)) || { echo 'FAIL live restore config resolver'; fail=$((fail+1)); }
grep -q 'restore_configured_mode' "$G" && pass=$((pass+1)) || { echo 'FAIL restore config resolver'; fail=$((fail+1)); }
grep -q '_after_mode.*cur_mode' "$G" && pass=$((pass+1)) || { echo 'FAIL restore verifies committed current mode'; fail=$((fail+1)); }
grep -q 'legacy_sys=' "$G" && pass=$((pass+1)) || { echo 'FAIL restore diagnostics'; fail=$((fail+1)); }
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
# Baseline correction: fresh-install Glass defaults stay performance-oriented (same as V87 original).
grep -q 'private var glassPerformanceMode = false' "$MAIN" && pass=$((pass+1)) || { echo 'FAIL fresh-install glass performance default changed'; fail=$((fail+1)); }
grep -q 'private var glassTintPercent = 100' "$MAIN" && pass=$((pass+1)) || { echo 'FAIL fresh-install glass tint default changed'; fail=$((fail+1)); }
grep -q 'glassPerformanceMode = false' "$MAIN" && grep -q 'glassIosStyle = true' "$MAIN" && pass=$((pass+1)) || { echo 'FAIL unified iOS Liquid Glass lock changed'; fail=$((fail+1)); }
# Execute the actual profile_restore function with controlled stubs: live canonical
# restore setting must win over the pre-profile base, and toast follows the applied mode.
awk '/^profile_restore\(\) \{/ {on=1} on {print} on && /^\}/ {exit}' "$G" > "$TMP/restore.fn"
cat > "$TMP/restore-test.sh" <<'EOF'
RESTORE_SETTING=battery
CURRENT_MODE=gaming
PROF_BASE=balance
PROF_PKG=com.mobile.legends
PROF_IS_GAME=1
RECENT_MISSING_SINCE=0
prof_get(){ case "$1" in RESTORE) echo "$RESTORE_SETTING";; SYS) echo balance;; TOAST) echo 1;; esac; }
cur_mode(){ echo "$CURRENT_MODE"; }
set_mode(){ CURRENT_MODE="$1"; return 0; }
restore_configured_mode(){ case "$RESTORE_SETTING" in battery|balance|gaming) echo "$RESTORE_SETTING";; *) return 1;; esac; }
glog(){ :; }
L(){ printf '%s' "$1"; }
app_short_name(){ echo MLBB; }
profile_toast(){ TOAST_TEXT="$1"; }
EOF
cat "$TMP/restore.fn" >> "$TMP/restore-test.sh"
cat >> "$TMP/restore-test.sh" <<'EOF'
profile_restore
[ "$CURRENT_MODE" = battery ] || exit 11
case "$TOAST_TEXT" in *"Battery Mode"*) ;; *) exit 12;; esac
EOF
if sh "$TMP/restore-test.sh"; then echo 'PASS runtime restore uses live Battery config + matching toast'; pass=$((pass+1)); else echo 'FAIL runtime restore uses live config'; fail=$((fail+1)); fi
# A restore no-op must not emit a Game Ended toast.
sed 's/CURRENT_MODE=gaming/CURRENT_MODE=battery/' "$TMP/restore-test.sh" | sed 's/case "$TOAST_TEXT" in \*"Battery Mode"\*) ;; \*) exit 12;; esac/[ -z "${TOAST_TEXT:-}" ] || exit 13/' > "$TMP/restore-noop.sh"
if sh "$TMP/restore-noop.sh"; then echo 'PASS no-op restore suppresses toast'; pass=$((pass+1)); else echo 'FAIL no-op restore toast suppression'; fail=$((fail+1)); fi
sh -n "$G"; sh -n "$ROOT/app/src/main/assets/payload/rog/gamed.pre-shim.sh"; sh -n "$B"
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
