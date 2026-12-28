#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/rog-fps-parser-audit.jar"
command -v kotlinc >/dev/null || { echo "SKIP: kotlinc is unavailable"; exit 2; }
kotlinc "$ROOT/app/src/main/java/com/kynos88/rog/FpsCore.kt" "$ROOT/app/src/main/java/com/kynos88/rog/FpsTimeStatsParser.kt" "$ROOT/tests/fps/FpsParserAudit.kt" -include-runtime -d "$OUT"
java -jar "$OUT"
