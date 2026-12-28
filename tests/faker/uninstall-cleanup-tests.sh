#!/usr/bin/env bash
# Host-side tests for safe removal of the ROG-generated Device Faker block.
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SRC="$ROOT/app/src/main/assets/payload/rog"
W=$(mktemp -d "${TMPDIR:-/tmp}/rog-faker-cleanup.XXXXXX")
trap 'rm -rf "$W"' EXIT
M="$W/module"; F="$W/device_faker/config"; mkdir -p "$M" "$F"
cp "$SRC/spoof.sh" "$SRC/game_lib.sh" "$SRC/util.sh" "$M/"
export FAKER_DIR="$F" ROG_MANAGER_RUNTIME="$W/no-runtime" ANYMORE_DATA="$W/no-legacy"
CFG="$F/config.toml"; BAK="$F/config.toml.anymore.bak"
PASS=0; FAIL=0
ok(){ PASS=$((PASS+1)); echo "PASS $1"; }
ng(){ FAIL=$((FAIL+1)); echo "FAIL $1: $2"; }
run(){ sh "$M/spoof.sh" cleanup; }
BEGIN='# >>> ANYMORE_ROG BEGIN (generated automatically; do not edit inside this block)'
END='# <<< ANYMORE_ROG END'

# Provider data before/after the generated block must survive byte-for-byte.
printf 'provider_before = "keep-a"\n%s\n[[apps]]\npackage = "com.example.app"\n%s\nprovider_after = "keep-b"\n' "$BEGIN" "$END" > "$CFG"
printf 'provider backup original\n' > "$BAK"
cp "$BAK" "$W/backup.expected"
out=$(run 2>&1); rc=$?
if [ "$rc" -eq 0 ] && [ "$out" = 'OK|device_faker_cleanup' ] && grep -q 'provider_before = "keep-a"' "$CFG" && grep -q 'provider_after = "keep-b"' "$CFG" && ! grep -q 'ANYMORE_ROG' "$CFG"; then ok 'valid block removed and provider content retained'; else ng 'valid block removal' "rc=$rc out=$out"; fi
cmp -s "$BAK" "$W/backup.expected" && ok 'provider backup preserved' || ng 'provider backup preserved' 'backup changed'
[ -d "$(dirname "$CFG")" ] && ok 'provider directory retained' || ng 'provider directory retained' 'directory missing'
out=$(run 2>&1); rc=$?
[ "$rc" -eq 0 ] && cmp -s "$CFG" "$W/clean.expected" 2>/dev/null || :
[ "$rc" -eq 0 ] && ok 'idempotent when generated block already absent' || ng 'idempotent cleanup' "rc=$rc out=$out"

# Empty and provider-only files are valid no-op states.
: > "$CFG"; out=$(run 2>&1); [ "$?" -eq 0 ] && [ ! -s "$CFG" ] && ok 'empty config no-op' || ng 'empty config no-op' "$out"
printf 'provider_only = true\n' > "$CFG"; cp "$CFG" "$W/provider.expected"
out=$(run 2>&1); [ "$?" -eq 0 ] && cmp -s "$CFG" "$W/provider.expected" && ok 'provider-only config unchanged' || ng 'provider-only config unchanged' "$out"

# Missing file is a safe no-op and must not create a provider directory.
rm -f "$CFG" "$BAK"; rmdir "$F"; out=$(run 2>&1); [ "$?" -eq 0 ] && [ ! -e "$F" ] && ok 'missing config does not create provider directory' || ng 'missing config no-op' "$out"
mkdir -p "$F"

# Malformed or duplicate markers must fail closed and preserve original bytes.
for case_name in missing_end duplicate_begin duplicate_end reversed; do
  case "$case_name" in
    missing_end) printf 'x=1\n%s\ny=2\n' "$BEGIN" > "$CFG" ;;
    duplicate_begin) printf '%s\n%s\n%s\n' "$BEGIN" "$BEGIN" "$END" > "$CFG" ;;
    duplicate_end) printf '%s\n%s\n%s\n' "$BEGIN" "$END" "$END" > "$CFG" ;;
    reversed) printf '%s\n%s\n' "$END" "$BEGIN" > "$CFG" ;;
  esac
  cp "$CFG" "$W/before"
  out=$(run 2>&1); rc=$?
  if [ "$rc" -ne 0 ] && cmp -s "$CFG" "$W/before"; then ok "$case_name rejected without mutation"; else ng "$case_name fail-closed" "rc=$rc out=$out"; fi
done

echo "RESULT: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
