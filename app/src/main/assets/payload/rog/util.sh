#!/system/bin/sh
# Kynos88 - deterministic applet path for KernelSU service/daemon shells.
# Use applet symlinks to the multicall binary instead of eval-defined functions.
_ROG_UTIL_DIR=${0%/*}
[ "$_ROG_UTIL_DIR" = "$0" ] && _ROG_UTIL_DIR=.
_ROG_BIN="$_ROG_UTIL_DIR/.bin"
_ROG_BB=/data/adb/ksu/bin/busybox
[ -x "$_ROG_BB" ] || _ROG_BB=/system/bin/toybox
if [ -x "$_ROG_BB" ]; then
    "$_ROG_BB" mkdir -p "$_ROG_BIN" 2>/dev/null
    for _rog_app in cat chmod chown cp cut date dirname grep head ln mkdir mv rm rmdir sed sleep sort tail touch tr wc; do
        if [ ! -x "$_ROG_BIN/$_rog_app" ]; then
            "$_ROG_BB" ln -sf "$_ROG_BB" "$_ROG_BIN/$_rog_app.tmp.$$" 2>/dev/null && "$_ROG_BB" mv -f "$_ROG_BIN/$_rog_app.tmp.$$" "$_ROG_BIN/$_rog_app" 2>/dev/null || "$_ROG_BB" rm -f "$_ROG_BIN/$_rog_app.tmp.$$" 2>/dev/null
        fi
    done
    PATH="$_ROG_BIN:/system/bin:/system/xbin:$PATH"
    export PATH
    hash -r 2>/dev/null
fi
unset _ROG_UTIL_DIR _ROG_BIN _ROG_BB _rog_app
