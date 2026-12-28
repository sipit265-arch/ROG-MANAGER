#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${1:?Usage: bash tests/apk-source-pairing-check.sh <apk> }"
SRC="$ROOT/app/src/main/assets/payload"
command -v unzip >/dev/null
TMP=$(mktemp "${TMPDIR:-/tmp}/rog-apk-payload-check.XXXXXX")
trap 'rm -f "$TMP"' EXIT HUP INT TERM
fail=0; pass=0
while IFS= read -r f; do
  rel="${f#"$SRC/"}"
  if ! unzip -p "$APK" "assets/payload/$rel" > "$TMP" 2>/dev/null; then
    echo "FAIL missing APK asset: $rel"; fail=$((fail+1)); continue
  fi
  a=$(sha256sum "$f" | cut -d' ' -f1)
  b=$(sha256sum "$TMP" | cut -d' ' -f1)
  if [ "$a" = "$b" ]; then echo "PASS $rel"; pass=$((pass+1)); else echo "FAIL payload mismatch: $rel"; fail=$((fail+1)); fi
done < <(find "$SRC" -type f -print | sort)
echo "APK SOURCE PAIRING: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
