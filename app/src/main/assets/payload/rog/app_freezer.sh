#!/system/bin/sh
# Kynos88 — ROG MANAGER App Freezer ownership ledger.
# Only packages recorded here are ever re-enabled by ROG or AIO uninstall.
set -eu
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
OWNED="$ROOT/rog/app_freezer_owned.list"
PM="${ROG_PM:-/system/bin/pm}"
AM="${ROG_AM:-/system/bin/am}"
mkdir -p "${OWNED%/*}" 2>/dev/null || { echo 'ERR|ledger_directory'; exit 1; }
valid_pkg() { case "$1" in ''|*[!A-Za-z0-9_.]*) return 1 ;; esac; }
is_disabled() {
  "$PM" list packages -d --user 0 2>/dev/null | grep -F -x "package:$1" >/dev/null 2>&1
}
ledger_has() { [ -f "$OWNED" ] && grep -F -x "$1" "$OWNED" >/dev/null 2>&1; }
ledger_add() {
  _tmp="$OWNED.tmp.$$"
  { [ ! -f "$OWNED" ] || cat "$OWNED"; echo "$1"; } | awk 'NF && !seen[$0]++' > "$_tmp" || { rm -f "$_tmp"; return 1; }
  chmod 0600 "$_tmp" 2>/dev/null || true
  mv -f "$_tmp" "$OWNED"
}
ledger_remove() {
  _tmp="$OWNED.tmp.$$"
  if [ -f "$OWNED" ]; then awk -v p="$1" '$0 != p && NF' "$OWNED" > "$_tmp" || { rm -f "$_tmp"; return 1; }
  else : > "$_tmp"; fi
  chmod 0600 "$_tmp" 2>/dev/null || true
  mv -f "$_tmp" "$OWNED"
  [ -s "$OWNED" ] || rm -f "$OWNED"
}
freeze_one() {
  _pkg="$1"; valid_pkg "$_pkg" || { echo 'ERR|invalid_package'; return 1; }
  if ledger_has "$_pkg"; then
    is_disabled "$_pkg" && { echo "OK|FROZEN|$_pkg|already_owned"; return 0; }
    # Previously owned but externally re-enabled: perform a fresh disable and verify.
  elif is_disabled "$_pkg"; then
    echo "ERR|externally_disabled|$_pkg"; return 1
  fi
  "$PM" disable-user --user 0 "$_pkg" >/dev/null 2>&1 || { echo "ERR|disable_failed|$_pkg"; return 1; }
  "$AM" force-stop --user 0 "$_pkg" >/dev/null 2>&1 || {
    "$PM" enable --user 0 "$_pkg" >/dev/null 2>&1 || true
    echo "ERR|force_stop_failed|$_pkg"; return 1
  }
  if ! is_disabled "$_pkg"; then
    "$PM" enable --user 0 "$_pkg" >/dev/null 2>&1 || true
    echo "ERR|disable_unverified|$_pkg"; return 1
  fi
  if ! ledger_add "$_pkg"; then
    "$PM" enable --user 0 "$_pkg" >/dev/null 2>&1 || true
    echo "ERR|ledger_write_failed|$_pkg"; return 1
  fi
  echo "OK|FROZEN|$_pkg"
}
restore_one() {
  _pkg="$1"; valid_pkg "$_pkg" || { echo 'ERR|invalid_package'; return 1; }
  ledger_has "$_pkg" || { echo "ERR|not_owned|$_pkg"; return 1; }
  "$PM" enable --user 0 "$_pkg" >/dev/null 2>&1 || { echo "ERR|enable_failed|$_pkg"; return 1; }
  if is_disabled "$_pkg"; then echo "ERR|enable_unverified|$_pkg"; return 1; fi
  ledger_remove "$_pkg" || { echo "ERR|ledger_update_failed|$_pkg"; return 1; }
  echo "OK|RESTORED|$_pkg"
}
restore_all() {
  [ -f "$OWNED" ] || { echo 'OK|RESTORE_ALL|0'; return 0; }
  _tmp="$OWNED.restore.$$"
  cp "$OWNED" "$_tmp" || { echo 'ERR|ledger_read_failed'; return 1; }
  _count=0; _failed=0
  while IFS= read -r _pkg || [ -n "$_pkg" ]; do
    [ -n "$_pkg" ] || continue
    valid_pkg "$_pkg" || { echo "ERR|invalid_ledger_entry|$_pkg"; _failed=1; continue; }
    if restore_one "$_pkg"; then _count=$((_count+1)); else _failed=1; fi
  done < "$_tmp"
  rm -f "$_tmp"
  if [ "$_failed" -ne 0 ]; then echo "ERR|RESTORE_ALL_INCOMPLETE|restored=$_count"; return 1; fi
  echo "OK|RESTORE_ALL|$_count"
}
case "${1:-}" in
  list)
    if [ -f "$OWNED" ]; then while IFS= read -r _pkg || [ -n "$_pkg" ]; do valid_pkg "$_pkg" && echo "OWNED|$_pkg"; done < "$OWNED"; fi
    ;;
  freeze) [ "$#" -eq 2 ] || { echo 'ERR|usage'; exit 2; }; freeze_one "$2" ;;
  restore) [ "$#" -eq 2 ] || { echo 'ERR|usage'; exit 2; }; restore_one "$2" ;;
  restore_all) restore_all ;;
  *) echo 'ERR|unknown_action'; exit 2 ;;
esac
