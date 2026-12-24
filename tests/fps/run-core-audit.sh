#!/usr/bin/env bash
# Combined plain-JVM FPS audit. Compile once, then execute core, parser and HUD metrics mains.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
RB="$ROOT/app/src/main/java/com/kynos88/rog"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
KC="${KOTLINC:-}"
if [ -z "$KC" ]; then
  if command -v kotlinc >/dev/null 2>&1; then KC=kotlinc; else
    echo "FAIL: kotlinc tidak ditemukan (pasang kotlinc atau set KOTLINC=<perintah>). Tidak ada tes yang dijalankan."
    exit 2
  fi
fi
"$KC" \
  "$RB/FpsCore.kt" "$RB/FpsTimeStatsParser.kt" "$RB/FpsHistoryStore.kt" "$RB/FpsHudMetrics.kt" \
  "$ROOT/tests/fps/FpsCoreAudit.kt" "$ROOT/tests/fps/FpsParserAudit.kt" "$ROOT/tests/fps/FpsHudMetricsAudit.kt" \
  -include-runtime -d "$WORK/fps-audit.jar"
java -cp "$WORK/fps-audit.jar" FpsCoreAuditKt > "$WORK/core.log" 2>&1
result=$(grep -E '^RESULT ' "$WORK/core.log" | tail -n 1 || true)
[ "$result" = 'RESULT PASS=132 FAIL=0' ] || { cat "$WORK/core.log"; echo "FAIL: core audit $result"; exit 1; }
grep -E '^(FAIL |RESULT )' "$WORK/core.log" || true
echo 'OK: JVM core PASS=132 FAIL=0'
java -cp "$WORK/fps-audit.jar" FpsParserAuditKt > "$WORK/parser.log" 2>&1
grep -q '^FPS_PARSER_AUDIT_PASS' "$WORK/parser.log" || { cat "$WORK/parser.log"; echo 'FAIL: parser audit'; exit 1; }
cat "$WORK/parser.log"
echo 'OK: parser audit'
java -cp "$WORK/fps-audit.jar" com.kynos88.rog.FpsHudMetricsAuditKt > "$WORK/hud.log" 2>&1
grep -q '^FPS HUD METRICS AUDIT: 7 passed, 0 failed' "$WORK/hud.log" || { cat "$WORK/hud.log"; echo 'FAIL: HUD metrics audit'; exit 1; }
cat "$WORK/hud.log"
echo 'OK: HUD metrics audit'
echo 'CORE AUDIT PASS: core=132 parser=1 hud=7'
