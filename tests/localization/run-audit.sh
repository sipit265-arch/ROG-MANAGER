#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
command -v kotlinc >/dev/null || { echo 'kotlinc is required'; exit 1; }
OUT="${TMPDIR:-/tmp}/rog-manager-localization-audit.jar"
kotlinc \
  "$ROOT/tests/localization/LocalizationContextStub.kt" \
  "$ROOT/app/src/main/java/com/kynos88/rog/UiLocalization.kt" \
  "$ROOT/tests/localization/LocalizationAudit.kt" \
  -include-runtime -d "$OUT"
java -jar "$OUT"
