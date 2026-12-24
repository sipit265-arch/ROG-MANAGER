#!/bin/sh
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC="$HERE/../../app/src/main/assets/payload"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/data/adb/rogbattery/rog/config"
printf legacy-config > "$T/data/adb/rogbattery/rog/config/user.conf"
sed "s#/data/adb#$T/data/adb#g" "$SRC/install-root.sh" > "$T/install-root.sh"
out=$(sh "$T/install-root.sh" "$SRC" 2>&1)
rc=$?
[ "$rc" -eq 0 ] || { echo "FAIL installer rc=$rc output=$out"; exit 1; }
backup=$(printf '%s\n' "$out" | sed -n 's/.*backup=\([^|]*\).*/\1/p')
[ -n "$backup" ] || { echo "FAIL backup path missing: $out"; exit 1; }
[ "$(cat "$backup/.had-root")" = no ] || { echo "FAIL snapshot recorded migrated root as preexisting"; exit 1; }
[ "$(cat "$T/data/adb/rog_manager/rog/config/user.conf")" = legacy-config ] || { echo "FAIL legacy data not migrated"; exit 1; }
echo 'PASS true pre-install snapshot marks canonical root absent before legacy migration'

cat > "$T/data/adb/rog_manager/fc/backend.sh" <<'MOCK'
#!/bin/sh
echo 'OK|shutdown_restore|verified'
MOCK
sed "s#/data/adb#$T/data/adb#g" "$SRC/rollback-root.sh" > "$T/rollback-root.sh"
out=$(sh "$T/rollback-root.sh" "$backup" 2>&1)
[ "$out" = 'ROLLBACK_RESTORED|reboot_required=1' ] || { echo "FAIL rollback output=$out"; exit 1; }
[ ! -e "$T/data/adb/rog_manager" ] || { echo 'FAIL rollback left migrated canonical root behind'; exit 1; }
[ "$(cat "$T/data/adb/rogbattery/rog/config/user.conf")" = legacy-config ] || { echo 'FAIL rollback damaged legacy runtime'; exit 1; }
echo 'PASS rollback removes migrated canonical copy and preserves original legacy runtime'
echo 'STANDALONE INSTALL SNAPSHOT ORDER: PASS=2 FAIL=0'
