#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
UTIL="$ROOT/app/src/main/assets/payload/rog/util.sh"
BIN="$ROOT/app/src/main/assets/payload/rog/.bin"
fail() { echo "FAIL $1"; exit 1; }
pass() { echo "PASS $1"; }
[ -f "$UTIL" ] || fail 'shared utility bootstrap exists'
! [ -e "$BIN" ] || fail 'unused bundled multicall copies are absent'
grep -Fq '/data/adb/ksu/bin/busybox' "$UTIL" || fail 'KernelSU BusyBox fallback retained'
grep -Fq '/system/bin/toybox' "$UTIL" || fail 'Android Toybox fallback retained'
grep -Fq 'ln -sf "$_ROG_BB" "$_ROG_BIN/$_rog_app"' "$UTIL" || fail 'runtime applet symlinks are created from system multicall binary'
sh -n "$UTIL" || fail 'utility bootstrap shell syntax'
pass '21 identical unused ARM64 applet payloads removed safely; runtime BusyBox/Toybox applet setup retained'
