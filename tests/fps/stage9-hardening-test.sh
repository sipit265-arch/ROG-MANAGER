#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON="$ROOT/app/src/main/assets/fps/fps_daemon.sh"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT INT TERM
BIN="$TMP/bin"; mkdir -p "$BIN"
cat > "$BIN/dumpsys" <<'EOF'
#!/bin/sh
[ -n "${FAKE_DUMPSYS_LOG:-}" ] && printf '%s\n' "$*" >> "$FAKE_DUMPSYS_LOG"
case "$*" in
  window*) echo 'mFocusedApp=ActivityRecord{1 u0 com.test.game/.MainActivity t5}' ;;
  *'--timestats -enable'*) [ "${FAKE_TSTATS_FAIL:-0}" = 1 ] && exit 1 ;;
  *'--timestats -dump'*)
    [ "${FAKE_TSTATS_HANG:-0}" = 1 ] && exec sleep 10
    [ "${FAKE_TSTATS_FAIL:-0}" = 1 ] && exit 1
    echo 'statsStart = 1000000000'; echo 'statsEnd = 2000000000'
    echo 'layerName = SurfaceView[com.test.game/com.test.game.MainActivity]#1'
    echo 'packageName = com.test.game'; echo 'totalFrames = 60'; echo 'averageFPS = 59.9' ;;
  *'SurfaceFlinger --list'*) echo 'SurfaceView[com.test.game/com.test.game.MainActivity]#1' ;;
  *'SurfaceFlinger --latency'*)
    echo 16666666
    echo '0 1000000000 1000000000'; echo '0 1016666667 1016666667'
    echo '0 1033333334 1033333334'; echo '0 1050000001 1050000001' ;;
esac
exit 0
EOF
chmod +x "$BIN/dumpsys"
PASS=0; FAIL=0
ok(){ if [[ "$1" == true ]]; then echo "PASS $2"; PASS=$((PASS+1)); else echo "FAIL $2"; FAIL=$((FAIL+1)); fi; }
start_daemon(){
  local w="$1"
  mkdir -p "$w/ipc"; echo MINIMAL > "$w/mode.txt"; echo com.test.game > "$w/target_pkg.txt"
  touch "$w/running.flag" "$w/ipc/fps.heartbeat" "$w/ipc/fps_target.heartbeat"
  env PATH="$BIN:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="$BIN/dumpsys" \
    ROG_TELEMETRY_IPC="$w/ipc" ROG_TELEMETRY_UID="$(id -u)" \
    ROG_SF_TIMESTATS_LOCK_DIR="${SF_LOCK_PATH:-$w/sf.lock}" \
    FAKE_TSTATS_FAIL="${FAKE_TSTATS_FAIL:-0}" FAKE_TSTATS_HANG="${FAKE_TSTATS_HANG:-0}" FAKE_DUMPSYS_LOG="${FAKE_DUMPSYS_LOG:-}" sh "$DAEMON" "$w" >"$w/daemon.log" 2>&1 &
  DAEMON_PID=$!
}
stop_daemon(){ local pid="$1" i=0; rm -f "${2}/running.flag"; kill -TERM "$pid" 2>/dev/null || true; while [ -d "/proc/$pid" ] && [ "$i" -lt 15 ]; do sleep 0.1; i=$((i+1)); done; [ ! -d "/proc/$pid" ] || kill -KILL "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; }
wait_for_tick(){
  local w="$1" tries=0
  while [[ ! -s "$w/fps.tick" && "$tries" -lt 200 ]]; do
    if ! kill -0 "$DAEMON_PID" 2>/dev/null; then
      echo "ERROR: FPS daemon exited before publishing a tick ($w)" >&2
      cat "$w/daemon.log" >&2 2>/dev/null || true
      return 1
    fi
    sleep 0.1
    tries=$((tries+1))
  done
  if [[ ! -s "$w/fps.tick" ]]; then
    echo "ERROR: FPS daemon did not publish a tick within 8s ($w)" >&2
    cat "$w/daemon.log" >&2 2>/dev/null || true
    return 1
  fi
}
wait_for_bound_stats(){
  # Read the atomic tick first, then its immutable stats window. During a fast
  # daemon restart, do not assume a fixed sleep means the matching window has
  # already become observable; wait for the exact published sequence instead.
  local w="$1" tries=0 seq header
  while [ "$tries" -lt 200 ]; do
    if ! kill -0 "$DAEMON_PID" 2>/dev/null; then
      echo "ERROR: FPS daemon exited before publishing a tick-bound stats window ($w)" >&2
      cat "$w/daemon.log" >&2 2>/dev/null || true
      return 1
    fi
    seq=$(awk 'NR==1 {print $1; exit}' "$w/fps.tick" 2>/dev/null || true)
    case "$seq" in ''|*[!0-9]*) ;; *)
      header=$(head -n1 "$w/stats.$seq" 2>/dev/null || true)
      if [ "$header" = "# tick=$seq" ]; then
        printf '%s\n' "$seq"
        return 0
      fi
    esac
    sleep 0.1
    tries=$((tries+1))
  done
  echo "ERROR: no stats window matched the currently published fps.tick within 8s ($w; seq=${seq:-empty}; header=${header:-empty})" >&2
  cat "$w/daemon.log" >&2 2>/dev/null || true
  return 1
}
# 1: regular TimeStats collection and persistent monotonic sequence across process restart.
W="$TMP/restart"; mkdir -p "$W"
start_daemon "$W"; PID=$DAEMON_PID; wait_for_tick "$W"; sleep 1.2; FIRST=$(awk '{print $1}' "$W/fps.tick" 2>/dev/null || true); stop_daemon "$PID" "$W"
start_daemon "$W"; PID=$DAEMON_PID; wait_for_tick "$W"; SECOND=$(wait_for_bound_stats "$W"); HEADER=$(head -n1 "$W/stats.$SECOND" 2>/dev/null || true); stop_daemon "$PID" "$W"
ok "$( [[ "$FIRST" =~ ^[0-9]+$ && "$SECOND" =~ ^[0-9]+$ ]] && (( SECOND > FIRST )) && echo true || echo false )" "sequence persists and increases across fast daemon restart ($FIRST -> $SECOND)"
ok "$( [[ "$HEADER" == "# tick=$SECOND" ]] && echo true || echo false )" "restarted daemon stats window is bound to its published tick"
# 2: unsupported TimeStats falls back to package-specific SurfaceFlinger latency.
W="$TMP/fallback"; mkdir -p "$W"; SFLOG="$TMP/tstats-fail.log"
FAKE_TSTATS_FAIL=1 FAKE_DUMPSYS_LOG="$SFLOG" start_daemon "$W"; PID=$DAEMON_PID; wait_for_tick "$W"; sleep 1; LINE=$(awk '{print $3}' "$W/fps.tick" 2>/dev/null || true); stop_daemon "$PID" "$W"
FPS="${LINE%%|*}"
ok "$(awk -v v="$FPS" 'BEGIN{exit !(v>=59 && v<=61)}' && echo true || echo false)" "TimeStats rejection falls back to per-layer latency (~60 FPS, got $FPS)"
ok "$( [[ "$(grep -c -- '--timestats -enable' "$SFLOG" 2>/dev/null || true)" = 1 ]] && echo true || echo false )" "unsupported TimeStats is not retried every second"
# 2b: a stuck dumpsys process is killed at the timeout and the daemon continues via latency.
W="$TMP/hung"; mkdir -p "$W"; HANGLOG="$TMP/tstats-hang.log"
FAKE_TSTATS_HANG=1 FAKE_DUMPSYS_LOG="$HANGLOG" start_daemon "$W"; PID=$DAEMON_PID; wait_for_tick "$W"; sleep 1; LINE=$(awk '{print $3}' "$W/fps.tick" 2>/dev/null || true); stop_daemon "$PID" "$W"
FPS="${LINE%%|*}"
ok "$(awk -v v="$FPS" 'BEGIN{exit !(v>=59 && v<=61)}' && echo true || echo false)" "hung TimeStats dump is bounded and falls back to per-layer latency (~60 FPS, got $FPS)"
ok "$( [[ "$(grep -c -- '--timestats -dump' "$HANGLOG" 2>/dev/null || true)" = 1 ]] && echo true || echo false )" "hung TimeStats dump is not retried every second"
# 3: another live collector owner is never cleared or removed; latency fallback remains available.
HELD="$TMP/held.lock"; mkdir -p "$HELD"; echo "$$" > "$HELD/pid"
BOOT_ID=""; IFS= read -r BOOT_ID < /proc/sys/kernel/random/boot_id || true
[ -n "$BOOT_ID" ] || { echo "ERROR: boot_id unavailable to test harness" >&2; exit 2; }
printf '%s\n' "$BOOT_ID" > "$HELD/boot_id"
SELF_STAT=""; IFS= read -r SELF_STAT < "/proc/$$/stat" || true
SELF_REST=${SELF_STAT##*) }; set -- $SELF_REST; SELF_START=""; i=1
while [ "$i" -lt 20 ] && [ "$#" -gt 1 ]; do shift; i=$((i + 1)); done
SELF_START=${1:-}
[ -n "$SELF_START" ] || { echo "ERROR: process start_ticks unavailable to test harness" >&2; exit 2; }
printf '%s\n' "$SELF_START" > "$HELD/start_ticks"
W="$TMP/locked"; mkdir -p "$W"
SF_LOCK_PATH="$HELD" start_daemon "$W"; PID=$DAEMON_PID; wait_for_tick "$W"; sleep 1; LINE=$(awk '{print $3}' "$W/fps.tick" 2>/dev/null || true); stop_daemon "$PID" "$W"
FPS="${LINE%%|*}"
ok "$( [[ "$(cat "$HELD/pid")" == "$$" && -s "$HELD/start_ticks" ]] && awk -v v="$FPS" 'BEGIN{exit !(v>=59 && v<=61)}' && echo true || echo false )" "live collector owner is preserved; latency fallback returns FPS"
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[[ "$FAIL" -eq 0 ]]
