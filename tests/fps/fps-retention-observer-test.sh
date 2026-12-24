#!/usr/bin/env bash
# Independent polling observer for FPS stats-window retention. Host mock only; not a device test.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON="$ROOT/app/src/main/assets/fps/fps_daemon.sh"
TMP="$(mktemp -d)"
PID=""
cleanup() {
  if [ -n "$PID" ]; then
    kill -TERM "$PID" 2>/dev/null || true
    for _ in $(seq 1 30); do
      kill -0 "$PID" 2>/dev/null || break
      sleep 0.1
    done
    kill -KILL "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  rm -rf "$TMP"
}
trap cleanup EXIT INT TERM
BIN="$TMP/bin"; W="$TMP/work"; IPC="$TMP/ipc"
mkdir -p "$BIN" "$W" "$IPC"
cat > "$BIN/dumpsys" <<'MOCK'
#!/bin/sh
case "$*" in
  window*) echo 'mFocusedApp=ActivityRecord{1 u0 com.test.game/.MainActivity t5}' ;;
  *'--timestats -dump'*)
    echo 'statsStart = 1000000000'
    echo 'statsEnd = 2000000000'
    echo 'layerName = SurfaceView[com.test.game/com.test.game.MainActivity]#1'
    echo 'packageName = com.test.game'
    echo 'totalFrames = 60'
    echo 'droppedFrames = 1'
    echo 'jankyFrames = 2'
    echo 'averageFPS = 59.9'
    ;;
  *'SurfaceFlinger --list'*) echo 'SurfaceView[com.test.game/com.test.game.MainActivity]#1' ;;
  *'SurfaceFlinger --latency'*)
    echo 16666666
    echo '0 1000000000 1000000000'
    echo '0 1016666667 1016666667'
    echo '0 1033333334 1033333334'
    ;;
esac
exit 0
MOCK
chmod +x "$BIN/dumpsys"
printf 'FULL\n' > "$W/mode.txt"
printf 'com.test.game\n' > "$W/target_pkg.txt"
touch "$IPC/fps.heartbeat" "$IPC/fps_target.heartbeat" "$W/running.flag"
PATH="$BIN:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="$BIN/dumpsys" ROG_TELEMETRY_IPC="$IPC" ROG_TELEMETRY_UID="$(id -u)" ROG_SF_TIMESTATS_LOCK_DIR="$W/sf.lock" sh "$DAEMON" "$W" >/dev/null 2>&1 &
PID=$!
max=0; observed=0; deadline=$((SECONDS + 20))
while [ "$SECONDS" -lt "$deadline" ]; do
  touch "$IPC/fps.heartbeat" "$IPC/fps_target.heartbeat"
  count=0
  for f in "$W"/stats.[0-9]*; do
    case "$f" in *.tmp) continue ;; esac
    [ -f "$f" ] && count=$((count + 1))
  done
  [ "$count" -gt "$max" ] && max=$count
  [ "$count" -gt 0 ] && observed=$((observed + 1))
  sleep 0.05
done
printf 'OBSERVER_SECONDS=20\nMAX_NUMERIC_WINDOWS=%s\nOBSERVED_SAMPLES=%s\n' "$max" "$observed"
[ "$observed" -gt 0 ] || { echo 'FAIL no FPS windows observed'; exit 1; }
[ "$max" -le 3 ] || { echo 'FAIL more than three numeric stats windows were simultaneously visible'; exit 1; }
echo 'PASS FPS retention observer: never more than three numeric stats windows'
