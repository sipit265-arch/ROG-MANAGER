#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
PASS=0; FAIL=0
ok(){ if [[ "$1" == "$2" ]]; then echo "PASS $3"; PASS=$((PASS+1)); else echo "FAIL $3 expected=[$1] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok 1 "$(grep -c '@Volatile private var initialized = false' "$SRC")" initialized_volatile
ok 3 "$(grep -c 'initialized = false' "$SRC")" failure_resets_initialized
ok 2 "$(awk '/private fun prepareLiveMonitor\(\)/{f=1} f{print; if(++n>=40) exit}' "$SRC" | grep -c 'FpsDaemon.releaseConsumer()')" failure_releases_consumer
ok 2 "$(grep -c 'Tap FPS to retry' "$SRC")" retry_hint_present
ok 2 "$(sed -n '115,140p' "$SRC" | grep -c 'pollTask?.cancel(false)')" failure_cancels_poll
ok 1 "$(grep -c 'if (showManualOverlay && Settings.canDrawOverlays(this)) {' "$SRC")" manual_start_reconciles_visibility
ok 1 "$(grep -c 'updateNotification("FPS overlay failed · ${e.javaClass.simpleName}")' "$SRC")" overlay_creation_failure_is_reported
[[ "$FAIL" -eq 0 ]]
echo "FPS RETRY INIT CONTRACT: PASS=$PASS FAIL=$FAIL"
