#!/system/bin/sh
# Host/Termux-compatible regression test for profile persistence and literal keys.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
LIB="$ROOT/app/src/main/assets/payload/rog/game_lib.sh"
TMP=${TMPDIR:-/tmp}/rog-profile-test.$$
trap 'rm -rf "$TMP"' EXIT INT TERM
mkdir -p "$TMP/mod/config"
MODDIR="$TMP/mod"
ANYMORE_DATA="$TMP/no-legacy"
export MODDIR ANYMORE_DATA
. "$LIB"

game_ensure_data
# First initialization seeds the bundled default.
grep -qx 'com.mobile.legends=gaming' "$PROF"
# A similarly-shaped package key must not be removed by regex matching.
printf '%s\n' 'comXmobileYlegends=balance' >> "$PROF"
prof_set com.mobile.legends ""
! grep -q '^com\.mobile\.legends=' "$PROF"
grep -qx 'comXmobileYlegends=balance' "$PROF"
# Re-running initialization must not recreate the deliberately deleted default.
game_ensure_data
! grep -q '^com\.mobile\.legends=' "$PROF"
grep -qx 'comXmobileYlegends=balance' "$PROF"
# Exact-key update must preserve unrelated keys and update only the requested key.
prof_set com.example.game gaming
prof_set com.example.game battery
grep -qx 'com.example.game=battery' "$PROF"
[ "$(grep -c '^com\.example\.game=' "$PROF")" -eq 1 ]
echo 'PASS: default seed is one-time; deleted profile stays deleted; package keys are literal.'
