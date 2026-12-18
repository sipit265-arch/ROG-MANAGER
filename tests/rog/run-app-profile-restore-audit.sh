#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ROG="$ROOT/app/src/main/assets/payload/rog"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
PASS=0; FAIL=0
ok(){ if [ "$1" = "$2" ]; then echo "PASS $3"; PASS=$((PASS+1)); else echo "FAIL $3 expected=$2 actual=$1"; FAIL=$((FAIL+1)); fi; }

# Verify an older module entry point is redirected to the exact runtime used by the APK bridge.
mkdir -p "$TMP/legacy/config" "$TMP/canonical/config"
cp "$ROG/game_lib.sh" "$TMP/canonical/game_lib.sh"
printf '#!/system/bin/sh\n' > "$TMP/canonical/backend.sh"
MODDIR="$TMP/legacy" ROG_MANAGER_RUNTIME="$TMP/canonical" sh -c '. "$MODDIR/../canonical/game_lib.sh"; printf "%s|%s|%s" "$MODDIR" "$DATA" "$PROF"' > "$TMP/runtime.out"
expected="$TMP/canonical|$TMP/canonical/config|$TMP/canonical/config/app_profiles"
actual="$(cat "$TMP/runtime.out")"
ok "$actual" "$expected" 'legacy watcher resolves canonical config/runtime path'
# The same canonical profile file is writable by the backend path used by MainActivity.
ROG_MANAGER_RUNTIME="$TMP/canonical" MODDIR="$TMP/legacy" sh -c '. "$MODDIR/../canonical/game_lib.sh"; prof_set RESTORE battery; cat "$PROF"' > "$TMP/profile.out"
actual="$(grep -c '^RESTORE=battery$' "$TMP/profile.out")"
ok "$actual" 1 'root-side settings write reaches canonical profile config'
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
grep -q 'Triple("/data/adb/rog_manager/rog/backend.sh", "profile_cfg"' "$MAIN" && PASS=$((PASS+1)) || { echo 'FAIL MainActivity profile settings route'; FAIL=$((FAIL+1)); }

G="$ROG/gamed.sh"
# Restore mode is read at exit from the active config; no session snapshot can pin stale Balanced.
grep -q '_restore_mode="$(restore_configured_mode 2>/dev/null)"' "$G" && PASS=$((PASS+1)) || { echo 'FAIL restore reads live configured mode'; FAIL=$((FAIL+1)); }
! grep -q 'PROF_RESTORE_TARGET' "$G" && PASS=$((PASS+1)) || { echo 'FAIL stale restore snapshot remains'; FAIL=$((FAIL+1)); }
# Game Ended only after actual mode change; profile_toast itself enforces TOAST=1.
grep -q '\[ "\$_was_game" = "1" \] && \[ "\$_restore_changed" = "1" \]' "$G" && PASS=$((PASS+1)) || { echo 'FAIL Game Ended requires actual mode change'; FAIL=$((FAIL+1)); }
grep -q '\[ "$(prof_get TOAST 0)" = "1" \]' "$G" && PASS=$((PASS+1)) || { echo 'FAIL toast setting guard'; FAIL=$((FAIL+1)); }
grep -q '_after_profile_mode="$(cur_mode)"' "$G" && PASS=$((PASS+1)) || { echo 'FAIL foreground toast verifies committed mode'; FAIL=$((FAIL+1)); }
! grep -q '_FAIL_TPL=' "$G" && PASS=$((PASS+1)) || { echo 'FAIL failed mode path still emits toast'; FAIL=$((FAIL+1)); }
# Ensure the transitional script cannot run a second independent stale implementation.
grep -q 'exec sh "\$_ROG_SCRIPT_DIR/gamed.sh"' "$ROG/gamed.pre-shim.sh" && PASS=$((PASS+1)) || { echo 'FAIL pre-shim does not delegate to sole watcher'; FAIL=$((FAIL+1)); }
grep -q 'LOCKDIR="$DATA/.gamed.lock"' "$G" && PASS=$((PASS+1)) || { echo 'FAIL watcher global atomic lock missing'; FAIL=$((FAIL+1)); }
grep -q 'sleep 1; OLD_LOCK_PID=' "$G" && PASS=$((PASS+1)) || { echo 'FAIL new lock owner publication grace missing'; FAIL=$((FAIL+1)); }
grep -q 'TOAST_DEBOUNCE_MS=700' "$G" && PASS=$((PASS+1)) || { echo 'FAIL toast debounce is not 700 ms'; FAIL=$((FAIL+1)); }
grep -q 'RECENT_MISSING_SINCE)) -ge 700' "$G" && PASS=$((PASS+1)) || { echo 'FAIL Recents close debounce is not 700 ms'; FAIL=$((FAIL+1)); }
grep -q 'FG_MISSING_SINCE)) -ge 700' "$G" && PASS=$((PASS+1)) || { echo 'FAIL missing-focus debounce is not 700 ms'; FAIL=$((FAIL+1)); }
grep -q 'Recents unavailable; preserve current mode' "$G" && PASS=$((PASS+1)) || { echo 'FAIL unreadable Recents does not fail safe'; FAIL=$((FAIL+1)); }
# Service canonicalizes before lock path is selected.
awk '/\. "\$MODDIR\/game_lib.sh"/ {print NR; exit}' "$ROG/service.sh" > "$TMP/source-line"
awk '/SERVICE_LOCK=/ {print NR; exit}' "$ROG/service.sh" > "$TMP/lock-line"
source_line=$(cat "$TMP/source-line"); lock_line=$(cat "$TMP/lock-line")
[ "$source_line" -lt "$lock_line" ] && PASS=$((PASS+1)) || { echo "FAIL service canonicalizes before singleton lock ($source_line >= $lock_line)"; FAIL=$((FAIL+1)); }

for f in "$ROG/game_lib.sh" "$ROG/gamed.sh" "$ROG/gamed.pre-shim.sh" "$ROG/service.sh" "$ROG/backend.sh"; do
  sh -n "$f" || { echo "FAIL shell syntax: $f"; FAIL=$((FAIL+1)); }
done
[ "$FAIL" -eq 0 ] && echo "RESULT PASS=$PASS FAIL=$FAIL" || echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
