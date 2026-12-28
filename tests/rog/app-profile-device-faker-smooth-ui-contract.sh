#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT
python3 - "$SRC" <<'PY'
import pathlib, re, sys
s = pathlib.Path(sys.argv[1]).read_text()
def body(name, next_name):
    start = s.index(name)
    end = s.index(next_name, start)
    return s[start:end]
checks = []
app = body("private fun showAppProfiles()", "private fun showProfileActions(")
faker = body("private fun showSpoofProfiles()", "private fun showSpoofRowActions(")
actions = body("private fun showSpoofRowActions(", "private fun confirmSpoofForceStop(")
profile_actions = body("private fun showProfileActions(", "private fun toolkitAppCard(")
checks += [
    ("App Profile search keeps result views attached", "installedResultCards" in app and "installedMatches.removeAllViews()" not in app),
    ("App Profile search reuses cached cards", "getOrPut(pkg)" in app),
    ("Device Faker search keeps result views attached", "searchResultCards" in faker and "searchResults.removeAllViews()" not in faker),
    ("Device Faker search reuses cached cards", "getOrPut(pkg)" in faker),
    ("App Profile action updates existing card in place", "onModeChanged(mode)" in profile_actions and "onModeChanged(\"\")" in profile_actions),
    ("Device Faker action updates/removes only affected row", "onUpdated(model)" in actions and "onRemoved()" in actions and "runBridge(listOf(\"rog_spoof_del\"" in actions),
    ("No forced whole-page view replacement in targeted search handlers",
     "removeAllViews()" not in app and "removeAllViews()" not in faker),
]
failed = 0
for label, ok in checks:
    print(("PASS" if ok else "FAIL") + ": " + label)
    failed += not ok
print(f"RESULT PASS={len(checks)-failed} FAIL={failed}")
raise SystemExit(1 if failed else 0)
PY
