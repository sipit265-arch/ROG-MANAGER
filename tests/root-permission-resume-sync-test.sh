#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GATE="$ROOT/app/src/main/java/com/kynos88/rog/PermissionGate.kt"
ACT="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check() { local name="$1"; shift; if "$@"; then echo "PASS $name"; ((pass+=1)); else echo "FAIL $name"; ((fail+=1)); fi; }
check 'onResume verifies root while gate remains visible' grep -q 'if (allNonRootGranted()) verifyRootQuietly()' "$GATE"
check 'quiet root verification persists live UID-0 result' grep -q 'edit().putBoolean("root_granted", ok).apply()' "$GATE"
check 'quiet root verification publishes state to activity' grep -q 'onRootStatusChanged(ok)' "$GATE"
check 'explicit root request publishes state to activity' test "$(grep -c 'onRootStatusChanged(ok)' "$GATE")" -ge 2
check 'activity refreshes root snapshot on verified state' grep -q 'onRootStatusChanged = { granted ->' "$ACT"
check 'activity invalidates stale root poll timestamp' grep -q 'lastRootPoll = 0L' "$ACT"
check 'root checks stay off main thread' grep -q 'Thread {' "$GATE"
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
