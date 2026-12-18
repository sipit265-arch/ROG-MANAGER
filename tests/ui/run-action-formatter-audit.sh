#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
kotlinc "$ROOT/app/src/main/java/com/kynos88/rog/ActionResultFormatter.kt" "$ROOT/tests/ui/ActionResultFormatterAudit.kt" -include-runtime -d "$OUT/a.jar" 2>&1 | grep -v "^warning" || true
java -jar "$OUT/a.jar"
