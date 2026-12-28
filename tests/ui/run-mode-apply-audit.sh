#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
kotlinc "$ROOT/app/src/main/java/com/kynos88/rog/ModeApplyDetail.kt" "$ROOT/tests/ui/ModeApplyDetailAudit.kt" -include-runtime -d "$OUT/a.jar" 2>&1 | grep -v "^warning" || true
java -jar "$OUT/a.jar" 2>&1 | grep -v "^Picked up"
