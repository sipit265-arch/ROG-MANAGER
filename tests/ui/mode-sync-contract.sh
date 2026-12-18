#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
TILE="$ROOT/app/src/main/java/com/kynos88/rog/RogModeTileService.kt"
pass=0; fail=0
check(){ local name="$1"; shift; if "$@"; then echo "PASS $name"; pass=$((pass+1)); else echo "FAIL $name"; fail=$((fail+1)); fi; }
check 'Gaming backend ID maps to Performance active profile' grep -Fq '"gaming" -> "Performance"' "$MAIN"
check 'active indicator uses canonical backend ID, not translated display label' grep -Fq 'applyRogModeSelection(activeMode)' "$MAIN"
check 'selected Gaming button displays PERFORMANCE' grep -Fq '"gaming" -> "PERFORMANCE"' "$MAIN"
check 'app-originated mode change requests QS tile refresh' grep -Fq 'TileService.requestListeningState(' "$MAIN"
check 'tile maps gaming ID to PERFORMANCE subtitle' grep -Fq '"gaming" -> "PERFORMANCE"' "$TILE"
check 'tile toast uses display label' grep -Fq 'modeLabel(next)' "$TILE"
check 'tile accessibility description uses live mode label' grep -Fq 'ROG performance mode: $mode' "$TILE"
check 'tile dynamically labels active App Profile' grep -Fq 'APP PROFILE · $mode' "$TILE"
check 'app re-reads mode immediately when resumed after QS use' grep -Fq 'Re-read immediately on return instead of waiting for the periodic 10-second poll.' "$MAIN"
echo "MODE SYNC CONTRACT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
