#!/usr/bin/env bash
# Behavioural test of fps_daemon.sh with a FAKE dumpsys on PATH (no device needed).
# Verifies: atomic tick publishing (fps.tick = "seq uptime_ms line"), strictly increasing seq, FULL and MINIMAL
# line shapes, bg when the target is not in front, per-tick windows stats.<seq> with an exact "# tick=<seq>"
# header that is written BEFORE the tick is published (no mismatch while the daemon is busy), bounded retention,
# exact package matching when a second layer has a prefix-sharing name (com.game / com.game.lite), a daemon
# restart (strictly increasing seq, uptime rising), and atomic temp+rename writes.
# Limits: the fake dumpsys only mimics the output shape; no real SurfaceFlinger is involved.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON="${DAEMON:-$ROOT/app/src/main/assets/fps/fps_daemon.sh}"
TMP="$(mktemp -d)"
ACTIVE_DAEMON_PID=""
ACTIVE_LAUNCH_PID=""
cleanup_test() {
  local p
  for p in "$ACTIVE_DAEMON_PID" "$ACTIVE_LAUNCH_PID"; do
    if [ -n "$p" ] && kill -0 "$p" 2>/dev/null; then
      kill -TERM "$p" 2>/dev/null || true
      sleep 0.1
      kill -KILL "$p" 2>/dev/null || true
    fi
  done
  rm -rf "$TMP"
}
trap cleanup_test EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
BIN="$TMP/bin"; mkdir -p "$BIN"
BIN2="$TMP/bin_pkg"; mkdir -p "$BIN2"
pass=0; fail=0
ok(){ if [ "$1" = "true" ]; then echo "PASS $2"; pass=$((pass+1)); else
    echo "FAIL $2"; fail=$((fail+1))
    # Evidence for the next run on a slow host: what the daemon actually published (distinct ticks, first 8).
    [ -s "${LAST_SAMPLE:-/nonexistent}" ] && { echo "  DIAG last sample (distinct ticks):"; awk 'NF>=3 && !seen[$1]++' "$LAST_SAMPLE" | head -n 8 | sed 's/^/    /'; }
  fi; }
pid_running(){
  local pid="$1" state
  [ -r "/proc/$pid/stat" ] || return 1
  state=$(sed 's/^.*) //' "/proc/$pid/stat" 2>/dev/null | cut -d' ' -f1)
  [[ "$state" != Z && "$state" != X ]]
}

# Single-layer fake. FAKE_SLOW (seconds) delays the timestats dump so the daemon stays busy inside fps_of.
cat > "$BIN/dumpsys" <<'EOF'
#!/bin/sh
case "$*" in
  window*) echo "  mFocusedApp=ActivityRecord{1 u0 ${FAKE_FG:-com.test.game}/.MainActivity t5}" ;;
  *"--timestats -enable"*) [ "${FAKE_TSTATS_FAIL:-0}" = 1 ] && exit 1 ;;
  *"--timestats -dump"*)
    [ "${FAKE_TSTATS_FAIL:-0}" = 1 ] && exit 1
    [ -n "${FAKE_SLOW:-}" ] && sleep "$FAKE_SLOW"
    if [ "${FAKE_EMPTY_FIRST:-0}" = 1 ] && [ ! -f "${FAKE_EMPTY_MARKER:-/tmp/rog-fps-empty-marker}" ]; then
      : > "${FAKE_EMPTY_MARKER:-/tmp/rog-fps-empty-marker}"
      echo "statsStart = 1000000000"; echo "statsEnd = 2000000000"
      echo "layerName = SurfaceView[com.test.other/com.test.other.MainActivity]#1"
      echo "packageName = com.test.other"; echo "totalFrames = 60"; echo "droppedFrames = 0"
      echo "jankyFrames = 0"; echo "averageFPS = 60.0"
    else
      echo "statsStart = 1000000000"; echo "statsEnd = 2000000000"
      echo "layerName = SurfaceView[com.test.game/com.test.game.MainActivity]#1"
      echo "packageName = com.test.game"; echo "totalFrames = 60"; echo "droppedFrames = 1"
      echo "jankyFrames = 2"; echo "averageFPS = 59.9"
      echo "present2present histogram is as below:"; echo "16ms=55, 50ms=5"
    fi ;;
  *"SurfaceFlinger --list"*)
    # First transient sample deliberately has no latency layer either. The next
    # TimeStats window must recover independently and publish a numeric FPS.
    if [ "${FAKE_EMPTY_FIRST:-0}" = 1 ] && [ -f "${FAKE_EMPTY_MARKER:-/tmp/rog-fps-empty-marker}" ] && [ ! -f "${FAKE_EMPTY_MARKER:-/tmp/rog-fps-empty-marker}.latency" ]; then
      : > "${FAKE_EMPTY_MARKER:-/tmp/rog-fps-empty-marker}.latency"
    else
      echo "SurfaceView[com.test.game/com.test.game.MainActivity]#1"
    fi ;;

  *"SurfaceFlinger --latency"*)
    echo 16666666
    echo '0 1000000000 1000000000'
    echo '0 1016666667 1016666667'
    echo '0 1033333334 1033333334'
    echo '0 1050000001 1050000001' ;;
esac
exit 0
EOF
chmod +x "$BIN/dumpsys"

# Two layers whose names share a prefix. The busier lite layer (300 frames, 30 FPS) must NOT be picked for com.test.game.
cat > "$BIN2/dumpsys" <<'EOF'
#!/bin/sh
case "$*" in
  window*) echo "  mFocusedApp=ActivityRecord{1 u0 ${FAKE_FG:-com.test.game}/.MainActivity t5}" ;;
  *"--timestats -dump"*)
    echo "statsStart = 1000000000"; echo "statsEnd = 2000000000"
    echo "layerName = SurfaceView[com.test.game.lite/com.test.game.lite.Main](BLAST)#7"
    echo "packageName = com.test.game.lite"; echo "totalFrames = 300"; echo "droppedFrames = 9"
    echo "jankyFrames = 9"; echo "averageFPS = 30.0"
    echo "present2present histogram is as below:"; echo "33ms=300"
    echo "layerName = SurfaceView[com.test.game/com.test.game.MainActivity](BLAST)#1"
    echo "packageName = com.test.game"; echo "totalFrames = 60"; echo "droppedFrames = 1"
    echo "jankyFrames = 2"; echo "averageFPS = 59.9"
    echo "present2present histogram is as below:"; echo "16ms=55, 50ms=5" ;;
esac
exit 0
EOF
chmod +x "$BIN2/dumpsys"

# run_daemon <workdir> <target> <mode> <seconds> <samplefile>
# Env: BINDIR (fake dumpsys directory), SAMPLE_SLEEP (sampling interval), FAKE_SLOW (see above).
# Writes: <samplefile> (fps.tick lines), <samplefile>.hdr ("seq|header of stats.<seq>" or "seq|MISSING"),
#         <samplefile>.cnt (number of stats.* files at each sample).
run_daemon(){
  local w="$1" target="$2" mode="$3" secs="$4" sample="$5"
  LAST_SAMPLE="$sample"
  mkdir -p "$w"; cd "$w"
  local ipc="${IPC_DIR:-$w/ipc}"
  local sf_lock="${SF_LOCK_PATH:-$w/sf.lock}"
  mkdir -p "$ipc"
  echo "$mode" > mode.txt
  [ -z "$target" ] || echo "$target" > target_pkg.txt
  touch "$ipc/fps.heartbeat" "$ipc/fps_target.heartbeat" running.flag
  if command -v setsid >/dev/null 2>&1; then
    setsid env PATH="${BINDIR:-$BIN}:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="${BINDIR:-$BIN}/dumpsys" ROG_TELEMETRY_IPC="$ipc" ROG_TELEMETRY_UID="${IPC_UID:-$(id -u)}" ROG_SF_TIMESTATS_LOCK_DIR="$sf_lock" sh "$DAEMON" "$w" >/dev/null 2>&1 &
  else
    env PATH="${BINDIR:-$BIN}:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="${BINDIR:-$BIN}/dumpsys" ROG_TELEMETRY_IPC="$ipc" ROG_TELEMETRY_UID="${IPC_UID:-$(id -u)}" ROG_SF_TIMESTATS_LOCK_DIR="$sf_lock" sh "$DAEMON" "$w" >/dev/null 2>&1 &
  fi
  local launch_pid=$!; ACTIVE_LAUNCH_PID=$launch_pid; ACTIVE_DAEMON_PID=$launch_pid
  : > "$sample"; : > "$sample.hdr"; : > "$sample.cnt"
  # Read the PID written by the daemon itself. This is more reliable than assuming
  # the optional setsid launcher PID is always the shell PID on Android/Termux.
  local pid="$launch_pid" pid_wait=0
  while [ "$pid_wait" -lt 50 ]; do
    if [ -s "$w/fps.txt.pid" ]; then
      local recorded_pid
      recorded_pid=$(cat "$w/fps.txt.pid" 2>/dev/null || true)
      if [[ "$recorded_pid" =~ ^[0-9]+$ ]] && kill -0 "$recorded_pid" 2>/dev/null; then
        pid="$recorded_pid"
        ACTIVE_DAEMON_PID="$pid"
        break
      fi
    fi
    sleep 0.02
    pid_wait=$((pid_wait + 1))
  done
  # Use bounded iteration counts instead of Bash SECONDS. SECONDS is inherited/reset
  # in some test wrappers, which could stretch the optional MIN_TICKS wait to its 4x cap.
  local min_ticks="${MIN_TICKS:-0}" sample_sleep="${SAMPLE_SLEEP:-0.2}" loops_per_sec=5
  case "$sample_sleep" in 0.02) loops_per_sec=50 ;; 0.05) loops_per_sec=20 ;; 0.1) loops_per_sec=10 ;; *) loops_per_sec=5 ;; esac
  local min_iterations=$((secs * loops_per_sec))
  local max_iterations=$((secs * loops_per_sec * 4))
  while [ "$min_iterations" -gt 0 ] || { [ "$min_ticks" -gt 0 ] && [ "$max_iterations" -gt 0 ] \
      && [ "$(awk 'NF>=3 {split($3,a,"|"); if (a[1] ~ /^[0-9.]+$/) print $1}' "$sample" 2>/dev/null | sort -u | wc -l | tr -d ' ')" -lt "$min_ticks" ]; }; do
    # The extended MIN_TICKS observation window can exceed the daemon's 30-second
    # consumer lease. Refresh the fake test consumer while observing, otherwise a
    # slow first dumpsys cycle can let the lease expire before the required ticks.
    : > "$ipc/fps.heartbeat"
    # This harness also owns an explicit FPS target. Keep its independent lease
    # alive during extended MIN_TICKS waits, or the daemon correctly drops target_pkg.
    [ -z "$target" ] || : > "$ipc/fps_target.heartbeat"
    # fps.tick is read ONCE. The same bytes give the line for the sample file and the seq that selects stats.<seq>.
    # A second read could return a newer tick between the two reads and pair a window with the wrong tick.
    tl=$(cat fps.tick 2>/dev/null || true)
    if [ -n "$tl" ]; then
      printf '%s\n' "$tl" >> "$sample"
      t=${tl%% *}
      h=$(head -n 1 "stats.$t" 2>/dev/null || true)
      [ -n "$h" ] || h=MISSING
      echo "$t|$h" >> "$sample.hdr"
      local window_count=0 window_file
      for window_file in stats.[0-9]*; do
        case "$window_file" in *.tmp) continue ;; esac
        [ -f "$window_file" ] && window_count=$((window_count + 1))
      done
      echo "$window_count" >> "$sample.cnt"
    fi
    sleep "$sample_sleep"
    [ "$min_iterations" -le 0 ] || min_iterations=$((min_iterations-1))
    [ "$max_iterations" -le 0 ] || max_iterations=$((max_iterations-1))
  done
  rm -f running.flag
  # Signal the daemon shell itself, not its process group. A group signal can
  # terminate a foreground helper before the shell reaps it, leaving wait stuck
  # on some Android/Termux and host shell combinations. run_bounded owns and
  # times out its helper; the daemon trap then performs the normal cleanup.
  kill -TERM "$pid" 2>/dev/null || true
  local stop_i=0
  while pid_running "$pid" && [ "$stop_i" -lt 25 ]; do sleep 0.1; stop_i=$((stop_i+1)); done
  pid_running "$pid" && kill -KILL "$pid" 2>/dev/null || true
  # Some setsid implementations retain a small launcher process while the
  # daemon shell runs as a distinct PID. Reap that launcher with a bounded stop
  # rather than allowing wait to block the entire regression suite indefinitely.
  if [ "$launch_pid" != "$pid" ] && pid_running "$launch_pid"; then
    kill -TERM "$launch_pid" 2>/dev/null || true
    local launch_stop=0
    while pid_running "$launch_pid" && [ "$launch_stop" -lt 10 ]; do sleep 0.1; launch_stop=$((launch_stop+1)); done
    pid_running "$launch_pid" && kill -KILL "$launch_pid" 2>/dev/null || true
  fi
  # The daemon and optional setsid launcher have already been bounded and signalled above.
  # Do not perform an unbounded wait on a launcher whose child may be in a vendor helper wait;
  # the shell reaps this terminated job at exit after the test completes.
  ACTIVE_DAEMON_PID=""
  ACTIVE_LAUNCH_PID=""
  cd "$ROOT"
}

# ---- FULL mode, target in front -------------------------------------------------------------
S1="$TMP/full.samples"
# Require three distinct ticks, but allow a bounded observation window (up to 4x)
# so slow Termux/Android hosts are not falsely failed by startup/scheduling latency.
# The assertion below remains >= 3; this changes only the observation budget.
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=3 run_daemon "$TMP/w_full" "com.test.game" "FULL" 4 "$S1"
seqs=$(awk 'NF>=3 {print $1}' "$S1" | awk '!seen[$0]++')
n=$(printf '%s\n' "$seqs" | grep -c . || true)
ok "$([ "$n" -ge 3 ] && echo true || echo false)" "FULL: at least 3 distinct ticks observed (got $n)"
pkg_tick=$(awk 'NF>=4 {print $4}' "$S1" | sort -u | tr '\n' ' ')
ok "$([ "$pkg_tick" = "com.test.game " ] && echo true || echo false)" "package: each published FULL tick carries its own package (got '$pkg_tick')"
mono=$(printf '%s\n' "$seqs" | awk 'NR>1 && $1<=prev {bad=1} {prev=$1} END{print bad?"false":"true"}')
ok "$mono" "FULL: tick sequence strictly increasing"
shape=$(awk 'NF>=3 && $1 ~ /^[0-9]+$/ && ($2 ~ /^-?[0-9]+$/) {print "ok"}' "$S1" | sort -u)
ok "$([ "$shape" = "ok" ] && echo true || echo false)" "FULL: every tick is 'seq uptime_ms line'"
fps_ok=$(awk 'NF>=3 {split($3,a,"|"); if (a[1]=="59.9") c++} END{print (c>=3)?"true":"false"}' "$S1")
ok "$fps_ok" "FULL: fps field is 59.9 from averageFPS"
tele=$(awk 'NF>=3 {n=split($3,a,"|"); if (n>=5) c++} END{print (c>=1)?"true":"false"}' "$S1")
ok "$tele" "FULL: telemetry fields present (5 pipe-separated parts; SoC removed)"
ts_mono=$(awk 'NF>=3 && $2 ~ /^[0-9]+$/ {if (have && $2+0 < prev) bad=1; prev=$2+0; have=1} END{print bad?"false":"true"}' "$S1")
ok "$ts_mono" "FULL: uptime timestamps non-decreasing"
# Every sampled tick must find its own window: stats.<seq> exists and its header is exactly "# tick=<seq>".
hdr_ok=$(awk -F'|' 'NF==2 { c++; if ($2 != "# tick=" $1) bad++ } END { print (c>=5 && bad==0) ? "true" : "false" }' "$S1.hdr")
ok "$hdr_ok" "FULL: every sampled tick has stats.<seq> with header '# tick=<seq>'"
cnt_ok=$(awk '{ if ($1+0 > max) max = $1+0 } END { print (max>=1 && max<=3) ? "true" : "false" }' "$S1.cnt")
ok "$cnt_ok" "FULL: at most 3 per-tick window files are kept (retention)"

# A valid TimeStats dump with a layer from another package is a transient no-frame
# sample, not a broken collector. The next tick must retry TimeStats and recover FPS.
S8="$TMP/transient.samples"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=1 FAKE_EMPTY_MARKER="$TMP/empty-first.marker" BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$TMP/w_transient" "com.test.game" "FULL" 4 "$S8"
transient_recovered=$(awk 'NF>=3 { split($3,a,"|"); if (a[1]=="nofps") saw_empty=1; if (a[1]=="59.9" && saw_empty) recovered=1 } END { print recovered?"true":"false" }' "$S8")
ok "$transient_recovered" "transient missing layer: nofps is reported during gap and TimeStats recovers numeric FPS later"

# ---- Race: slow dumpsys keeps the daemon busy inside fps_of while the reader samples every 20 ms ----
S5="$TMP/race.samples"
FAKE_SLOW=0.15 FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 BINDIR="$BIN" SAMPLE_SLEEP=0.02 MIN_TICKS=0 run_daemon "$TMP/w_race" "com.test.game" "FULL" 4 "$S5"
race_bad=$(awk -F'|' 'NF==2 { c++; if ($2 != "# tick=" $1) bad++ } END { print bad+0 }' "$S5.hdr")
race_n=$(awk -F'|' 'NF==2 { c++ } END { print c+0 }' "$S5.hdr")
ok "$([ "$race_n" -ge 20 ] && [ "$race_bad" -eq 0 ] && echo true || echo false)" "race: $race_n concurrent samples (minimum 20), mismatches=$race_bad (expected 0)"
race_missing=$(awk -F'|' '$2=="MISSING"{c++} END{print c+0}' "$S5.hdr")
ok "$([ "$race_missing" -eq 0 ] && echo true || echo false)" "race: no sampled tick is missing its window (missing=$race_missing)"

# ---- MINIMAL mode: same tick format, status only -----------------------------------------
S2="$TMP/min.samples"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=3 run_daemon "$TMP/w_min" "com.test.game" "MINIMAL" 3 "$S2"
min_shape=$(awk 'NF>=3 {if ($3 ~ /^[0-9.]+$/) c++} END{print (c>=2)?"true":"false"}' "$S2")
ok "$min_shape" "MINIMAL: line is status only (no telemetry parts)"

# ---- Package matching: com.test.game must not take the com.test.game.lite layer ---------------
S6="$TMP/pkg_game.samples"
# Package-isolation needs two distinct numeric samples. Use a fixed 20-second
# observation window rather than an unbounded-by-progress extension: if the daemon
# cannot publish two samples, fail the assertion instead of hanging the full suite.
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game BINDIR="$BIN2" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$TMP/w_pkg_game" "com.test.game" "FULL" 6 "$S6"
pkg_game=$(awk 'NF>=3 {split($3,a,"|"); print a[1]}' "$S6" | sort -u | tr '\n' ' ')
pkg_game_ticks=$(awk 'NF>=3 && $1 ~ /^[0-9]+$/ {split($3,a,"|"); if (a[1] == "59.9") print $1}' "$S6" | sort -u | wc -l | tr -d ' ')
ok "$([ "$pkg_game" = "59.9 " ] && [ "$pkg_game_ticks" -ge 2 ] && echo true || echo false)" "package: target com.test.game reports only 59.9 on at least 2 distinct ticks (ticks=$pkg_game_ticks, got '$pkg_game')"
S7="$TMP/pkg_lite.samples"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game.lite BINDIR="$BIN2" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$TMP/w_pkg_lite" "com.test.game.lite" "FULL" 6 "$S7"
pkg_lite=$(awk 'NF>=3 {split($3,a,"|"); print a[1]}' "$S7" | sort -u | tr '\n' ' ')
pkg_lite_ticks=$(awk 'NF>=3 && $1 ~ /^[0-9]+$/ {split($3,a,"|"); if (a[1] == "30.0") print $1}' "$S7" | sort -u | wc -l | tr -d ' ')
ok "$([ "$pkg_lite" = "30.0 " ] && [ "$pkg_lite_ticks" -ge 2 ] && echo true || echo false)" "package: target com.test.game.lite reports only its own 30.0 on at least 2 distinct ticks (ticks=$pkg_lite_ticks, got '$pkg_lite')"

# ---- target not in front -> 'bg' ---------------------------------------------------------
S3="$TMP/bg.samples"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$TMP/w_bg" "com.test.other" "FULL" 2 "$S3"
# FULL-mode lines carry telemetry after the status: "bg|-|-|-|-". The recorder reads the first field.
bg_ok=$(awk 'NF>=3 {split($3,a,"|"); if (a[1]=="bg") c++} END{print (c>=2)?"true":"false"}' "$S3")
ok "$bg_ok" "bg: target not in foreground publishes 'bg' with a sequence"
bg_nohdr=$(awk -F'|' 'NF==2 && $2 ~ /^# tick=/ {c++} END{ print (c==0)?"true":"false" }' "$S3.hdr")
ok "$bg_nohdr" "bg: no window is bound to a bg tick"

# ---- Restart: second daemon run in the same directory -----------------------------------------
S4a="$TMP/restart1.samples"; S4b="$TMP/restart2.samples"
W4="$TMP/w_restart"
# A 10-second window accommodates slow Android dumpsys startup while still requiring
# at least two distinct ticks from the restarted daemon below.
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$W4" "com.test.game" "FULL" 4 "$S4a"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$W4" "com.test.game" "FULL" 4 "$S4b"
first_b=$(awk 'NF>=3 {print $1; exit}' "$S4b")
last_a=$(awk 'NF>=3 {last=$1} END{print last+0}' "$S4a")
ok "$([ -n "$first_b" ] && [ "$first_b" -gt "$last_a" ] && echo true || echo false)" "restart: second run starts above the last seq of run 1 (first=$first_b, last_run1=$last_a)"
distinct_b=$(awk 'NF>=3 {print $1}' "$S4b" | awk '!seen[$0]++' | grep -c . || true)
ok "$([ "$distinct_b" -ge 2 ] && echo true || echo false)" "restart: new ticks keep being published with monotonic sequence (got $distinct_b)"
hdr_b=$(awk -F'|' 'NF==2 { c++; if ($2 != "# tick=" $1) bad++ } END { print (c>=2 && bad==0) ? "true" : "false" }' "$S4b.hdr")
ok "$hdr_b" "restart: windows of the second run bind to its own seq (no stale window from run 1)"
up_mono=$(cat "$S4a" "$S4b" | awk 'NF>=3 && $2 ~ /^[0-9]+$/ {if (have && $2+0 < prev) bad=1; prev=$2+0; have=1} END{print bad?"false":"true"}')
ok "$up_mono" "restart: uptime stays non-decreasing across the daemon restart"

# ---- Crash window: fps.tick may be newer than seq.state if the process died between renames ----
W9="$TMP/w_crash_recovery"; mkdir -p "$W9"
printf 'MINIMAL\n' > "$W9/mode.txt"
printf 'com.test.game\n' > "$W9/target_pkg.txt"
printf '5\n' > "$W9/seq.state"
printf '9000000000000 12345 59.9 com.test.game\n' > "$W9/fps.tick"
S9="$TMP/crash-recovery.samples"
FAKE_SLOW= FAKE_TSTATS_FAIL=0 FAKE_TSTATS_HANG=0 FAKE_EMPTY_FIRST=0 FAKE_FG=com.test.game BINDIR="$BIN" SAMPLE_SLEEP=0.2 MIN_TICKS=0 run_daemon "$W9" "com.test.game" "MINIMAL" 3 "$S9"
crash_seq=$(awk 'NF>=3 {seq=$1} END {if (seq != "") print seq}' "$S9")
ok "$([ -n "$crash_seq" ] && [ "$crash_seq" -gt 9000000000000 ] 2>/dev/null && echo true || echo false)" "restart recovery: sequence exceeds a newer committed fps.tick when seq.state is stale"

# ---- Atomic publish: temp file then rename, never a direct write ---------------------------
atomic_tick=$(grep -cF 'echo "$TICK_SEQ $_pl_ts $1 ${TICK_PKG:--}" > fps.tick.tmp && mv fps.tick.tmp fps.tick' "$DAEMON" || true)
ok "$([ "$atomic_tick" -ge 1 ] && echo true || echo false)" "atomic: fps.tick is written to fps.tick.tmp and renamed"
seq_before_tick=$(grep -n 'seq.state.tmp' "$DAEMON" | head -n 1 | cut -d: -f1 || true)
tick_publish=$(grep -nF 'echo "$TICK_SEQ $_pl_ts $1 ${TICK_PKG:--}" > fps.tick.tmp && mv fps.tick.tmp fps.tick' "$DAEMON" | cut -d: -f1 || true)
ok "$([ -n "$seq_before_tick" ] && [ -n "$tick_publish" ] && [ "$seq_before_tick" -lt "$tick_publish" ] && echo true || echo false)" "atomic: durable seq.state commit precedes fps.tick publication"
atomic_stats=$(grep -cF 'mv "stats.$n.tmp" "stats.$n"' "$DAEMON" || true)
ok "$([ "$atomic_stats" -ge 1 ] && echo true || echo false)" "atomic: validated stats window is renamed into its tick-bound filename"
direct=$(grep -cE '(^|[^.])> *fps\.tick( |$)|> *stats\.[^t]' "$DAEMON" || true)
ok "$([ "$direct" -eq 0 ] && echo true || echo false)" "atomic: no direct write to fps.tick or stats.<seq>"

# ---- Atomic app-readable IPC snapshot ------------------------------------------------------
IPC="$TMP/ipc"; mkdir -p "$IPC"
IPC_DIR="$IPC" IPC_UID="$(id -u)" run_daemon "$TMP/w_ipc" "com.test.game" "MINIMAL" 3 "$TMP/ipc.samples"
state="$IPC/telemetry.state"
ipc_exists="$([ -s "$state" ] && echo true || echo false)"
ok "$ipc_exists" "IPC: telemetry.state is published"
ipc_keys="$([ -s "$state" ] && grep -q '^fps_tick=' "$state" && grep -q '^fps_line=' "$state" && grep -q '^fps_pkg=' "$state" && grep -q '^fps_stats_b64=' "$state" && echo true || echo false)"
ok "$ipc_keys" "IPC: FPS tick, line, package and stats are in one snapshot"
ipc_mode="$([ -f "$state" ] && [ "$(stat -c %a "$state")" = 644 ] && echo true || echo false)"
ok "$ipc_mode" "IPC: snapshot permissions are 0644"
ipc_owner="$([ -f "$state" ] && [ "$(stat -c %u "$state")" = "$(id -u)" ] && echo true || echo false)"
ok "$ipc_owner" "IPC: snapshot is owned by the app uid"

# ---- Consumer and target heartbeat are separate protocol fields ------------------------------
contract_ok="$([ -f "$IPC" ] 2>/dev/null || true)"
ok "$(grep -q 'battery.heartbeat' "$DAEMON" && grep -q 'fps.heartbeat' "$DAEMON" && grep -q 'perfmon.heartbeat' "$DAEMON" && grep -q 'fps_target.heartbeat' "$DAEMON" && ! grep -q 'client.heartbeat' "$DAEMON" && echo true || echo false)" "lifecycle: consumer leases and FPS target lease are independent"

echo "RESULT PASS=$pass FAIL=$fail"
(( fail == 0 ))
