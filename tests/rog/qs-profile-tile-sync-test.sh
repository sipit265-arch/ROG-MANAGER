#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
G="$ROOT/app/src/main/assets/payload/rog/gamed.sh"
T="$ROOT/app/src/main/java/com/kynos88/rog/RogModeTileService.kt"
R="$ROOT/app/src/main/java/com/kynos88/rog/ProfileTileRefreshReceiver.kt"
M="$ROOT/app/src/main/AndroidManifest.xml"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
pass=0; fail=0
ok(){ if [ "$1" = true ]; then echo "PASS $2"; pass=$((pass+1)); else echo "FAIL $2"; fail=$((fail+1)); fi; }

# Contract: authoritative profile state flows from gamed to a dynamic QS tile.
grep -q 'publish_qs_profile_state' "$G" && pass=$((pass+1)) || { echo 'FAIL daemon state publisher'; fail=$((fail+1)); }
grep -q 'PROFILE_TILE_REFRESH' "$G" && grep -q 'com.kynos88.rog/com.kynos88.rog.ProfileTileRefreshReceiver' "$G" && pass=$((pass+1)) || { echo 'FAIL daemon refresh broadcast component'; fail=$((fail+1)); }
grep -q 'profile_qs_state' "$T" && pass=$((pass+1)) || { echo 'FAIL tile state file reader'; fail=$((fail+1)); }
grep -q 'this.label = label' "$T" && grep -q 'take(18)' "$T" && pass=$((pass+1)) || { echo 'FAIL dynamic QS label/length guard'; fail=$((fail+1)); }
grep -q 'this.subtitle = subtitle' "$T" && grep -q 'live_mode' "$T" && pass=$((pass+1)) || { echo 'FAIL live QS subtitle/mode source'; fail=$((fail+1)); }
grep -q 'updateTile()' "$T" && pass=$((pass+1)) || { echo 'FAIL tile updateTile'; fail=$((fail+1)); }
grep -q 'requestListeningState' "$R" && pass=$((pass+1)) || { echo 'FAIL requestListeningState receiver'; fail=$((fail+1)); }
grep -q 'ProfileTileRefreshReceiver' "$M" && pass=$((pass+1)) || { echo 'FAIL receiver manifest registration'; fail=$((fail+1)); }

# Execute the real publisher with controlled state and an am stub.
awk '/^publish_qs_profile_state\(\) \{/ {on=1} on {print} on && /^\}/ {exit}' "$G" > "$TMP/publisher.fn"
mkdir -p "$TMP/bin" "$TMP/config"
cat > "$TMP/bin/am" <<'AM'
#!/bin/sh
echo "$*" >> "$AM_LOG"
AM
chmod +x "$TMP/bin/am"
cat > "$TMP/run.sh" <<'RUN'
#!/usr/bin/env bash
set -euo pipefail
DATA="$TEST_DATA"
QS_PROFILE_STATE="$DATA/profile_qs_state"
PROF_BASE=balance
PROF_PKG=com.example.game
MODE=gaming
cur_mode(){ printf '%s' "$MODE"; }
export AM_LOG
RUN
cat "$TMP/publisher.fn" >> "$TMP/run.sh"
cat >> "$TMP/run.sh" <<'RUN'
publish_qs_profile_state
publish_qs_profile_state
[ "$(cat "$QS_PROFILE_STATE")" = $'active=1\npackage=com.example.game\nmode=gaming' ]
[ "$(wc -l < "$AM_LOG")" -eq 1 ]
PROF_PKG=com.example.other
MODE=battery
publish_qs_profile_state
[ "$(grep -c PROFILE_TILE_REFRESH "$AM_LOG")" -eq 2 ]
[ "$(grep '^package=' "$QS_PROFILE_STATE")" = 'package=com.example.other' ]
PROF_BASE=; PROF_PKG=
publish_qs_profile_state
[ "$(grep '^active=' "$QS_PROFILE_STATE")" = 'active=0' ]
RUN
chmod +x "$TMP/run.sh"
if TEST_DATA="$TMP/config" AM_LOG="$TMP/am.log" PATH="$TMP/bin:$PATH" bash "$TMP/run.sh"; then ok true 'publisher atomically represents active app profile, suppresses unchanged broadcasts, and tracks transitions'; else ok false 'publisher runtime transition test'; fi

sh -n "$G" && ok true 'gamed.sh syntax' || ok false 'gamed.sh syntax'
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
