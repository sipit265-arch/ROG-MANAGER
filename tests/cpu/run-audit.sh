#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc "$ROOT/app/src/main/java/com/kynos88/rog/CpuFrequencySelection.kt" "$ROOT/tests/cpu/CpuFrequencySelectionAudit.kt" -include-runtime -d "$OUT/audit.jar"
java -jar "$OUT/audit.jar"
