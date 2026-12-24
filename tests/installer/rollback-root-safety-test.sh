#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
W="$(mktemp -d)"
trap 'rm -rf "$W"' EXIT
mkdir -p "$W/data/adb/rog_manager/fc" "$W/backup/root" "$W/data/adb/service.d" "$W/data/adb/modules"
cp "$ROOT/app/src/main/assets/payload/rollback-root.sh" "$W/rollback-root.template"
sed "s|/data/adb|$W/data/adb|g" "$W/rollback-root.template" > "$W/rollback-root.sh"
chmod 700 "$W/rollback-root.sh"
BACKUP="$W/backup"
: > "$BACKUP/.had-root"
echo yes > "$BACKUP/.had-root"
echo restored > "$BACKUP/root/restored.txt"
echo original > "$W/data/adb/rog_manager/keep-me"
cat > "$W/data/adb/rog_manager/fc/backend.sh" <<'BACKEND'
#!/bin/sh
case "${MOCK_BACKEND_MODE:-fail}" in
  fail) echo 'ERR|simulated_restore_failure'; exit 1 ;;
  ok) echo 'OK|AIO-owned charging controls restored and verified'; exit 0 ;;
esac
BACKEND
chmod 700 "$W/data/adb/rog_manager/fc/backend.sh"

# 1. A failed restore must abort before deleting runtime ownership data or backups.
set +e
MOCK_BACKEND_MODE=fail sh "$W/rollback-root.sh" "$BACKUP" > "$W/fail.log" 2>&1
rc=$?
set -e
[ "$rc" -eq 3 ] && grep -q 'fc_restore_failed=1' "$W/fail.log" &&
  [ -f "$W/data/adb/rog_manager/keep-me" ] && [ -f "$BACKUP/root/restored.txt" ] ||
  { echo 'FAIL restore failure must preserve runtime and backup'; cat "$W/fail.log"; exit 1; }
echo 'PASS restore failure preserves runtime and backup'

# 2. Even an OK backend response cannot purge a remaining ownership journal.
echo owned > "$W/data/adb/rog_manager/fc/smooth-values.journal"
set +e
MOCK_BACKEND_MODE=ok sh "$W/rollback-root.sh" "$BACKUP" > "$W/journal.log" 2>&1
rc=$?
set -e
[ "$rc" -eq 3 ] && grep -q 'fc_ownership_remains=smooth-values.journal' "$W/journal.log" &&
  [ -f "$W/data/adb/rog_manager/keep-me" ] && [ -f "$BACKUP/root/restored.txt" ] ||
  { echo 'FAIL remaining ownership journal must block rollback'; cat "$W/journal.log"; exit 1; }
echo 'PASS remaining ownership journal blocks rollback'

# 3. A verified restore with no remaining journals permits snapshot restoration.
rm -f "$W/data/adb/rog_manager/fc/smooth-values.journal"
MOCK_BACKEND_MODE=ok sh "$W/rollback-root.sh" "$BACKUP" > "$W/success.log" 2>&1
grep -q '^ROLLBACK_RESTORED|reboot_required=1$' "$W/success.log" &&
  [ -f "$W/data/adb/rog_manager/restored.txt" ] &&
  [ ! -e "$W/data/adb/rog_manager/keep-me" ] ||
  { echo 'FAIL verified rollback did not restore snapshot'; cat "$W/success.log"; exit 1; }
echo 'PASS verified restore permits snapshot rollback'

# 4. Symlink backup directories are rejected before touching runtime.
rm -rf "$W/data/adb/rog_manager"
mkdir -p "$W/data/adb/rog_manager/fc"
ln -s "$BACKUP" "$W/backup-link"
set +e
sh "$W/rollback-root.sh" "$W/backup-link" > "$W/symlink.log" 2>&1
rc=$?
set -e
[ "$rc" -eq 2 ] && [ -d "$W/data/adb/rog_manager/fc" ] ||
  { echo 'FAIL symlink backup must be rejected safely'; cat "$W/symlink.log"; exit 1; }
echo 'PASS symlink backup rejected safely'

echo 'ROLLBACK ROOT SAFETY: PASS=4 FAIL=0'
