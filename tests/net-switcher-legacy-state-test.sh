#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
BACKEND="$ROOT/app/src/main/assets/payload/rog/net_switcher.sh"
TMP=$(mktemp -d "${TMPDIR:-/tmp}/rog-net-legacy.XXXXXX")
trap 'rm -rf "$TMP"' EXIT INT TERM HUP
cat > "$TMP/fw" <<'MOCK'
#!/bin/sh
[ "${1:-}" = "-w" ] && shift 2
[ "${1:-}" = "-t" ] && shift 2
case "${1:-}:${2:-}" in
  -S:OUTPUT) exit 0 ;;
  -S:ROG_NETSWITCH) exit 1 ;;
  *) exit 0 ;;
esac
MOCK
chmod 755 "$TMP/fw"
mkdir -p "$TMP/state"
printf '10247|com.example.legacy|Legacy Game Label|old-metadata\n' > "$TMP/state/blocked_apps"
OUT=$(ROG_ROOT="$TMP/root" ROG_NETSWITCH_STATE_DIR="$TMP/state" ROG_NETSWITCH_IPTABLES4="$TMP/fw" ROG_NETSWITCH_IPTABLES6="$TMP/fw" sh "$BACKEND" status 2>&1 || true)
BACKUP=$(find "$TMP/state" -maxdepth 1 -name 'blocked_apps.legacy.*' -type f | head -n 1)
[ -s "$BACKUP" ] || { echo "FAIL: legacy backup missing"; echo "$OUT"; exit 1; }
grep -Fqx '10247|com.example.legacy' "$TMP/state/blocked_apps" || { echo "FAIL: legacy state not canonicalized"; cat "$TMP/state/blocked_apps"; exit 1; }
[ "$(awk -F'|' 'NF != 2 {bad=1} END {print bad+0}' "$TMP/state/blocked_apps")" = 0 ] || { echo "FAIL: extra fields remain"; exit 1; }
echo 'PASS: legacy extra-field state backed up and canonicalized'
