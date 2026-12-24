#!/bin/sh
set -eu
ROOT_SRC=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
HELPER="$ROOT_SRC/app/src/main/assets/payload/rog/app_freezer.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-freezer-runtime.XXXXXX")
trap 'rm -rf "$T"' EXIT INT TERM
mkdir -p "$T/bin" "$T/root/rog"
printf '' > "$T/disabled"
cat > "$T/bin/pm" <<'PM'
#!/bin/sh
STATE="$ROG_PM_STATE"
case "$1" in
  list)
    [ -f "$STATE" ] || exit 0
    while IFS= read -r p; do [ -n "$p" ] && echo "package:$p"; done < "$STATE"
    ;;
  disable-user)
    p="$4"; grep -F -x "$p" "$STATE" >/dev/null 2>&1 || echo "$p" >> "$STATE"
    ;;
  enable)
    p="$4"
    [ "${ROG_PM_FAIL_ENABLE:-}" != "$p" ] || exit 1
    grep -F -x -v "$p" "$STATE" > "$STATE.tmp" || true
    mv "$STATE.tmp" "$STATE"
    ;;
  *) exit 2 ;;
esac
PM
cat > "$T/bin/am" <<'AM'
#!/bin/sh
exit 0
AM
chmod +x "$T/bin/pm" "$T/bin/am"
export ROG_ROOT="$T/root" ROG_PM="$T/bin/pm" ROG_AM="$T/bin/am" ROG_PM_STATE="$T/disabled"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
sh "$HELPER" freeze com.example.game | grep -q '^OK|FROZEN|com.example.game' && v=1 || v=0
ok freeze_verified "$v" 1
grep -F -x com.example.game "$T/disabled" >/dev/null && v=1 || v=0
ok freeze_disabled_package "$v" 1
grep -F -x com.example.game "$T/root/rog/app_freezer_owned.list" >/dev/null && v=1 || v=0
ok freeze_persisted_ownership "$v" 1
sh "$HELPER" restore com.example.game | grep -q '^OK|RESTORED|com.example.game' && v=1 || v=0
ok restore_verified "$v" 1
! grep -F -x com.example.game "$T/disabled" >/dev/null 2>&1 && v=1 || v=0
ok restore_enabled_package "$v" 1
[ ! -e "$T/root/rog/app_freezer_owned.list" ] && v=1 || v=0
ok restore_removed_ledger_entry "$v" 1
# A package disabled externally is never claimed or re-enabled by ROG.
echo com.external.disabled > "$T/disabled"
if sh "$HELPER" freeze com.external.disabled >/dev/null 2>&1; then v=0; else v=1; fi
ok externally_disabled_rejected "$v" 1
grep -F -x com.external.disabled "$T/disabled" >/dev/null && v=1 || v=0
ok external_disabled_state_preserved "$v" 1
! grep -F -x com.external.disabled "$T/root/rog/app_freezer_owned.list" >/dev/null 2>&1 && v=1 || v=0
ok external_package_not_owned "$v" 1
# Uninstall-style restore_all must re-enable every ROG-owned app.
sh "$HELPER" freeze com.example.one >/dev/null
sh "$HELPER" freeze com.example.two >/dev/null
sh "$HELPER" restore_all | grep -q '^OK|RESTORE_ALL|2' && v=1 || v=0
ok restore_all_verified "$v" 1
[ ! -s "$T/root/rog/app_freezer_owned.list" ] && v=1 || v=0
ok restore_all_clears_ledger "$v" 1
# Failed enable must keep ownership so recovery can retry next boot.
sh "$HELPER" freeze com.example.retry >/dev/null
if ROG_PM_FAIL_ENABLE=com.example.retry sh "$HELPER" restore_all >/dev/null 2>&1; then v=0; else v=1; fi
ok restore_all_failure_reported "$v" 1
grep -F -x com.example.retry "$T/root/rog/app_freezer_owned.list" >/dev/null && v=1 || v=0
ok failed_restore_keeps_ledger "$v" 1
printf 'APP_FREEZER_RUNTIME: %d PASS / %d FAIL\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
