#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
MODE="$ROOT/app/src/main/java/com/kynos88/rog/RogModeTileService.kt"
REC="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecordTileService.kt"
python3 - "$MANIFEST" "$FPS" "$MODE" "$REC" <<'PYTEST'
from pathlib import Path
import sys
manifest, fps, mode, rec = [Path(x).read_text() for x in sys.argv[1:]]
checks = {
  "ROG mode QS service registered": ".RogModeTileService" in manifest and "BIND_QUICK_SETTINGS_TILE" in manifest,
  "FPS record QS service registered": ".FpsRecordTileService" in manifest and "android.service.quicksettings.action.QS_TILE" in manifest,
  "mode tile cycles three supported modes": all(x in mode for x in ['"battery"', '"balance"', '"gaming"']) and "backend.sh set $next" in mode,
  "FPS tile uses service toggle action": "ACTION_TILE_TOGGLE" in rec,
  "FPS tile initializes monitor on first use": "initializeMonitor(showManualOverlay = false)" in fps,
  "FPS tile state persisted": 'putBoolean("tile_recording", true)' in fps and 'putBoolean("tile_recording", false)' in fps,
  "FPS tile refresh requested": "requestListeningState" in fps,
  "FPS tile reflects actual attached overlay state": "val visible = FpsRecorderService.isOverlayActive" in rec,
  "QS hide does not finish active recording": "if (isOverlayActive)" in fps and "hideOverlay()" in fps and "finishRecording()" not in fps[fps.index("            ACTION_TILE_TOGGLE -> {") : fps.index("            ACTION_DISABLE_AUTO_MONITOR -> {")],
  "overlay restores STOP control for ongoing recording": "if (gate.isActive())" in fps[fps.index("// A recording may continue") : fps.index("private fun actionBackground")],
  "QS notification reports continuing recording": "FPS overlay hidden · Recording continues" in fps,
  "automatic overlay ignores null snapshots": "if (snap != null)" in fps,
  "automatic overlay requires stable foreground decision": "autoVisibilityCandidateCount >= 2" in fps,
  "overlay visibility transitions are debounced": "if (candidate && Settings.canDrawOverlays(this))" in fps,
}
for name, ok in checks.items(): print(("PASS" if ok else "FAIL") + ": " + name)
if not all(checks.values()): raise SystemExit(1)
print(f"RESULT: {sum(checks.values())}/{len(checks)} PASS")
PYTEST
