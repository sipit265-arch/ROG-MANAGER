#!/system/bin/sh
# ROG MANAGER FPS daemon (root). Usage: sh fps_daemon.sh <workdir>
# Lifecycle: FPS, Battery Monitor and PerfMon hold independent telemetry leases; FPS target has a separate lease.
# Closing one consumer releases only its own lease; the others can keep telemetry alive.
# target_pkg.txt = package name, or "auto" (follow the last game in front; ROG MANAGER and systemui are ignored).
# Files: running.flag, mode.txt, target_pkg.txt, fps_target.heartbeat, ipc battery/fps consumer heartbeats,
#        fps.txt (legacy latest line), pkg.txt (legacy package), fps.tick (atomic tick + package), fps.txt.pid (this shell's PID).
# Line: MINIMAL -> "status" ; FULL -> "status|cpuTemp|gpuFreq|core0:core1:...|gpuTemp"
# status: FPS with 1 decimal | "bg" (target not in foreground, auto-pause) | "nofps" (target in front, no layer yet)

export PATH="/data/adb/ksu/bin:/system/bin:/system/xbin:/vendor/bin:${PATH:-}"
D="$1"
IPC_DIR="${ROG_TELEMETRY_IPC:-}"
IPC_UID="${ROG_TELEMETRY_UID:-}"
cd "$D" || exit 1
# Atomic lock prevents duplicate daemons after repeated service starts.
if ! mkdir daemon.lock 2>/dev/null; then
  old=$(cat fps.txt.pid 2>/dev/null)
  if [ -n "$old" ] && [ -r "/proc/$old/cmdline" ] && tr '\000' ' ' < "/proc/$old/cmdline" | grep -q '[f]ps_daemon.sh'; then exit 0; fi
  rm -rf daemon.lock
  mkdir daemon.lock 2>/dev/null || exit 0
fi
echo $$ > fps.txt.pid
[ -z "$IPC_DIR" ] || printf '3\n' > "$D/ipc.version"
# Stale per-tick windows from an earlier daemon must never bind to a new seq.
rm -f stats.[0-9]* stats.tmp
RUN=1
trap 'RUN=0' TERM INT HUP

cleanup() {
  # Only disable timestats when this daemon enabled it.
  sf_disable_owned
  rm -f fps.txt.pid heartbeat ipc.version target_pkg.txt stats.tmp fps.tick fps.tick.tmp seq.state.tmp stats.[0-9]*
  rm -rf daemon.lock
}
trap 'RUN=0' TERM INT HUP

# cleanup is centralized after the loop

TSTATS=0
TSTATS_BROKEN=0
SF_LOCK_BUSY=0

# SurfaceFlinger command seam for deterministic host regression tests. Production
# always uses Android dumpsys; the fake binary is honored only in explicit test mode.
# Bound every SurfaceFlinger call. A stuck dumpsys must never pin the daemon loop.
# 3 seconds is deliberately longer than a normal dumpsys response but finite on slow ROMs.
run_bounded() {
  _rb_out="$1"; shift
  _rb_tmp="${_rb_out}.tmp.$$"
  rm -f "$_rb_tmp"
  "$@" >"$_rb_tmp" 2>&1 &
  _rb_pid=$!
  _rb_i=0
  while :; do
    kill -0 "$_rb_pid" 2>/dev/null || break
    _rb_stat=""
    if IFS= read -r _rb_stat < "/proc/$_rb_pid/stat" 2>/dev/null; then
      _rb_rest=${_rb_stat##*) }
      _rb_state=${_rb_rest%% *}
      case "$_rb_state" in Z|X) break ;; esac
    fi
    [ "$_rb_i" -lt 30 ] || {
      kill -TERM "$_rb_pid" 2>/dev/null || true
      sleep 0.2
      kill -KILL "$_rb_pid" 2>/dev/null || true
      wait "$_rb_pid" 2>/dev/null || true
      rm -f "$_rb_tmp"
      return 124
    }
    sleep 0.1
    _rb_i=$((_rb_i + 1))
  done
  wait "$_rb_pid" 2>/dev/null
  _rb_rc=$?
  mv -f "$_rb_tmp" "$_rb_out" 2>/dev/null || { rm -f "$_rb_tmp"; return 1; }
  return "$_rb_rc"
}

# SurfaceFlinger timestats is a global collector. Cooperating daemons must use
# this same lock path; if another live owner holds it, ROG falls back to per-layer
# SurfaceFlinger latency instead of clearing another process' collection window.
SF_LOCK_DIR="${ROG_SF_TIMESTATS_LOCK_DIR:-/dev/rogmanager_sf_timestats.lock}"
SF_LOCKED=0
# Read proc identity fields with shell builtins. Avoid spawning cat/sed/cut in the
# FPS hot path; Android may reject those short-lived processes under memory pressure.
sf_boot_id() {
  _sbi=""
  IFS= read -r _sbi < /proc/sys/kernel/random/boot_id 2>/dev/null || return 1
  [ -n "$_sbi" ] || return 1
  printf '%s\n' "$_sbi"
}
sf_start_ticks() {
  _sft_line=""
  IFS= read -r _sft_line < "/proc/$1/stat" 2>/dev/null || return 1
  _sft_rest=${_sft_line##*) }
  set -- $_sft_rest
  [ "$#" -ge 20 ] || return 1
  _sft_i=1
  while [ "$_sft_i" -lt 20 ]; do shift; _sft_i=$((_sft_i + 1)); done
  printf '%s\n' "$1"
}
sf_lock_write_owner() {
  _sl_boot_now=$(sf_boot_id)
  _sl_start_now=$(sf_start_ticks "$$")
  [ -n "$_sl_boot_now" ] && [ -n "$_sl_start_now" ] || return 1
  printf '%s\n' "$$" > "$SF_LOCK_DIR/pid" || return 1
  printf '%s\n' "$_sl_boot_now" > "$SF_LOCK_DIR/boot_id" || return 1
  printf '%s\n' "$_sl_start_now" > "$SF_LOCK_DIR/start_ticks" || return 1
  [ -s "$SF_LOCK_DIR/pid" ] && [ -s "$SF_LOCK_DIR/boot_id" ] && [ -s "$SF_LOCK_DIR/start_ticks" ] || return 1
  SF_LOCKED=1
  return 0
}
sf_lock_acquire() {
  if mkdir "$SF_LOCK_DIR" 2>/dev/null; then
    sf_lock_write_owner || { rm -f "$SF_LOCK_DIR"/*; rmdir "$SF_LOCK_DIR" 2>/dev/null || true; return 1; }
    return 0
  fi
  _sl_owner=$(cat "$SF_LOCK_DIR/pid" 2>/dev/null)
  _sl_boot=$(cat "$SF_LOCK_DIR/boot_id" 2>/dev/null)
  _sl_start=$(cat "$SF_LOCK_DIR/start_ticks" 2>/dev/null)
  _sl_now_boot=$(sf_boot_id)
  _sl_now_start=""
  case "$_sl_owner" in ''|*[!0-9]*) ;; *) _sl_now_start=$(sf_start_ticks "$_sl_owner") ;; esac
  # A matching PID alone is insufficient: Android can reuse PIDs after a reboot
  # or after a crashed process. Boot ID + proc start ticks identify the owner.
  if [ -n "$_sl_owner" ] && [ "$_sl_boot" = "$_sl_now_boot" ] &&
     [ -n "$_sl_start" ] && [ "$_sl_start" = "$_sl_now_start" ]; then
    return 1
  fi
  rm -f "$SF_LOCK_DIR/pid" "$SF_LOCK_DIR/boot_id" "$SF_LOCK_DIR/start_ticks" 2>/dev/null
  rmdir "$SF_LOCK_DIR" 2>/dev/null || return 1
  mkdir "$SF_LOCK_DIR" 2>/dev/null || return 1
  sf_lock_write_owner || { rm -f "$SF_LOCK_DIR"/*; rmdir "$SF_LOCK_DIR" 2>/dev/null || true; return 1; }
  return 0
}
sf_lock_release() {
  [ "$SF_LOCKED" = 1 ] || return 0
  _sl_owner=$(cat "$SF_LOCK_DIR/pid" 2>/dev/null)
  _sl_boot=$(cat "$SF_LOCK_DIR/boot_id" 2>/dev/null)
  _sl_start=$(cat "$SF_LOCK_DIR/start_ticks" 2>/dev/null)
  if [ "$_sl_owner" = "$$" ] && [ "$_sl_boot" = "$(sf_boot_id)" ] &&
     [ "$_sl_start" = "$(sf_start_ticks "$$")" ]; then
    rm -f "$SF_LOCK_DIR/pid" "$SF_LOCK_DIR/boot_id" "$SF_LOCK_DIR/start_ticks"
    rmdir "$SF_LOCK_DIR" 2>/dev/null || true
  fi
  SF_LOCKED=0
}
sf_enable_owned() {
  SF_LOCK_BUSY=0
  sf_lock_acquire || { SF_LOCK_BUSY=1; return 1; }
  if ! sf_run_bounded "$D/sf-enable.out" -enable; then
    TSTATS_BROKEN=1
    sf_lock_release
    return 1
  fi
  if ! sf_run_bounded "$D/sf-clear.out" -clear; then
    TSTATS_BROKEN=1
    sf_run_bounded "$D/sf-disable.out" -disable >/dev/null 2>&1 || true
    sf_lock_release
    return 1
  fi
  TSTATS=1
  return 0
}
sf_disable_owned() {
  if [ "$TSTATS" = 1 ]; then
    sf_run_bounded "$D/sf-disable.out" -disable >/dev/null 2>&1 || true
  fi
  TSTATS=0
  sf_lock_release
}

# Bounded calls invoke the dumpsys executable directly (not a shell wrapper),
# so timeout kills the actual child process rather than leaving a grandchild alive.
sf_run_bounded() {
  _srb_out="$1"; shift
  if [ "${ROG_TEST_MODE:-0}" = "1" ] && [ -n "${ROG_TEST_DUMPSYS_BIN:-}" ] && [ -x "$ROG_TEST_DUMPSYS_BIN" ]; then
    run_bounded "$_srb_out" "$ROG_TEST_DUMPSYS_BIN" SurfaceFlinger --timestats "$@"
  else
    run_bounded "$_srb_out" dumpsys SurfaceFlinger --timestats "$@"
  fi
}
rog_run_bounded() {
  _rrb_out="$1"; shift
  if [ "${ROG_TEST_MODE:-0}" = "1" ] && [ -n "${ROG_TEST_DUMPSYS_BIN:-}" ] && [ -x "$ROG_TEST_DUMPSYS_BIN" ]; then
    run_bounded "$_rrb_out" "$ROG_TEST_DUMPSYS_BIN" "$@"
  else
    run_bounded "$_rrb_out" dumpsys "$@"
  fi
}

SELF=com.kynos88.rog
AUTO_PKG=""
MODE=FULL
read_mode() {
  case "$(cat mode.txt 2>/dev/null)" in
    MINIMAL) MODE=MINIMAL ;;
    *) MODE=FULL ;;
  esac
}

# Route foreground queries through the same explicit fake binary in host tests.
# In production this is exactly the Android dumpsys command.
# Foreground package: mFocusedApp, then mCurrentFocus, then the resumed activity. systemui is ignored.
pick_pkg() { sed -n 's/.*[ {]\([A-Za-z][A-Za-z0-9_.]*\)\/[^ }]*.*/\1/p' | head -n 1; }
fg_pkg() {
  p=""
  if rog_run_bounded "$D/fg-window.out" window; then
    p=$(grep -m1 'mFocusedApp' "$D/fg-window.out" 2>/dev/null | pick_pkg)
    case "$p" in ''|com.android.systemui) p=$(grep -m1 'mCurrentFocus' "$D/fg-window.out" 2>/dev/null | pick_pkg) ;; esac
  fi
  if [ -z "$p" ] || [ "$p" = com.android.systemui ]; then
    if rog_run_bounded "$D/fg-activities.out" activity activities; then
      p=$(grep -m1 -E 'topResumedActivity|mResumedActivity' "$D/fg-activities.out" 2>/dev/null | pick_pkg)
    fi
  fi
  if [ -z "$p" ] || [ "$p" = com.android.systemui ]; then
    if rog_run_bounded "$D/fg-top.out" activity top; then
      p=$(sed -n 's/.*ACTIVITY \([A-Za-z][A-Za-z0-9_.]*\)\/.*/\1/p' "$D/fg-top.out" 2>/dev/null | head -n 1)
    fi
  fi
  case "$p" in ''|com.android.systemui) ;; *) echo "$p" ;; esac
}

# FPS of the layer that belongs to package $1. The timestats dump has no FPS field; it has totalFrames per layer.
# The daemon clears timestats after each active sample; averageFPS is preferred when present.
fps_of() {
  # The window is written as stats.<seq> for the tick that publish_line writes next, BEFORE that tick is published.
  # The app reads fps.tick first and then stats.<seq> of that tick, so a later window can never replace the one
  # belonging to the tick being read. Only the last three windows are kept.
  n=$((TICK_SEQ + 1))
  if ! sf_run_bounded stats.tmp -dump; then
    rm -f stats.tmp
    echo nofps
    return 1
  fi
  if ! grep -Eq '^(statsStart|statsEnd|layerName|packageName|totalFrames|averageFPS) = ' stats.tmp 2>/dev/null; then
    rm -f stats.tmp
    echo nofps
    return 1
  fi
  # Prune the window that is three ticks old BEFORE publishing the new file.
  # Publishing first briefly exposes four numeric windows to concurrent readers.
  rm -f "stats.$((n - 3))"
  { echo "# tick=$n"; cat stats.tmp; } > "stats.$n.tmp" && mv "stats.$n.tmp" "stats.$n" 2>/dev/null
  rm -f stats.tmp
  awk -v p="$1" '
    # Package of a layer name such as "SurfaceView[com.game/com.game.Main](BLAST)#1" or "com.game/com.game.Main#2".
    # Exact equality is required later; "com.game" must never match "com.game.lite".
    function layer_pkg(s,  t) {
      t = s
      if (match(t, /\[[A-Za-z0-9_.]+\//)) return substr(t, RSTART + 1, RLENGTH - 2)
      if (match(t, /^[A-Za-z0-9_.]+\//)) return substr(t, 1, RLENGTH - 1)
      return ""
    }
    function commit_layer() {
      if (layerMatch && layerFrames >= 0) {
        # Rank by frame count first, average rate second. Layer-name
        # heuristics are only a final tie-breaker, never the primary selector.
        priority = (index(name, "SurfaceView") > 0 ? 2 : (index(name, "BLAST") > 0 ? 1 : 0))
        rate = (layerRate > 0 ? layerRate : 0)
        if (layerFrames > bestFrames || (layerFrames == bestFrames && rate > bestRate) ||
            (layerFrames == bestFrames && rate == bestRate && priority > bestPriority)) {
          bestPriority = priority; bestFrames = layerFrames; bestRate = rate
        }
      }
    }
    /^statsStart = / { v = $0; sub(/^statsStart = /, "", v); t0 = v + 0 }
    /^statsEnd = /   { v = $0; sub(/^statsEnd = /, "", v);   t1 = v + 0 }
    /^layerName = /  { commit_layer(); name = $0; sub(/^layerName = /, "", name); layerMatch = (layer_pkg(name) == p); layerFrames = -1; layerRate = 0; next }
    /^packageName = / { pkg = $0; sub(/^packageName = /, "", pkg); if (pkg != "") layerMatch = (pkg == p); next }
    /^totalFrames = / && layerMatch { v = $0; sub(/^totalFrames = /, "", v); layerFrames = v + 0 }
    /^averageFPS = / && layerMatch { v = $0; sub(/^averageFPS = /, "", v); layerRate = v + 0 }
    END {
      commit_layer()
      if (bestRate > 0) printf "%.1f", bestRate
      else if (bestFrames > 0 && t1 > t0) {
        elapsed = t1 - t0
        # SurfaceFlinger timestamps are commonly nanoseconds; some builds
        # expose milliseconds or seconds. Normalize conservatively.
        if (elapsed > 1000000) elapsed = elapsed / 1000000000
        else if (elapsed > 10) elapsed = elapsed / 1000
        if (elapsed > 0 && elapsed <= 10) printf "%.1f", bestFrames / elapsed
        else printf "nofps"
      }
      else printf "nofps"
    }' "stats.$n" 2>/dev/null
}

# Fallback when timestats is unavailable or has no matching frame layer. This uses
# SurfaceFlinger per-layer latency timestamps (not display refresh-rate sysfs), so it
# remains tied to the foreground package and never mistakes panel Hz for app FPS.
sf_latency_fallback() {
  _lf_pkg="$1"
  rog_run_bounded "$D/sf-layers.out" SurfaceFlinger --list || { echo nofps; return 1; }
  _lf_layer=$(awk -v p="$_lf_pkg" '
    index($0, p "/") {
      pos=index($0, p "/")
      before=(pos > 1 ? substr($0, pos-1, 1) : "")
      if (pos == 1 || before == "[" || before == " " || before == "(") {
        if (first == "") first=$0
        if (index($0, "SurfaceView") > 0 || index($0, "BLAST") > 0) preferred=$0
      }
    }
    END { if (preferred != "") print preferred; else if (first != "") print first }
  ' "$D/sf-layers.out")
  [ -n "$_lf_layer" ] || { echo nofps; return 1; }
  rog_run_bounded "$D/sf-latency.out" SurfaceFlinger --latency "$_lf_layer" || { echo nofps; return 1; }
  awk '
    NR == 1 { period=$1+0; next }
    NF >= 2 && $2 ~ /^[0-9]+$/ && $2+0 > 0 {
      t=$2+0
      if (n == 0 || t > last) { n++; last=t; if (n == 1) first=t }
    }
    END {
      elapsed=last-first
      if (n >= 3 && elapsed > 0) {
        fps=(n-1)*1000000000/elapsed
        if (fps >= 1 && fps <= 360) printf "%.1f\n", fps
        else print "nofps"
      } else print "nofps"
    }
  ' "$D/sf-latency.out"
}

THERMAL_SYSFS_ROOT="${ROG_THERMAL_SYSFS_ROOT:-/sys/class/thermal}"
CPU_T=-; GPU_T=-; GPU=-; CORES=-
# Read each thermal zone once using shell builtins. Large vendor thermal trees
# can contain 80+ zones; avoid spawning cat for every type/temp pair.
thermal_snapshot() {
  _cpu_core=0; _cpu_sub=0; _gpu_ss=0; _gpu_tmu=0; _gpu_generic=0
  for z in "$THERMAL_SYSFS_ROOT"/thermal_zone*; do
    [ -r "$z/type" ] && [ -r "$z/temp" ] || continue
    _type=""; _temp=""; _mode=""
    if [ -r "$z/mode" ]; then IFS= read -r _mode < "$z/mode" 2>/dev/null || true; fi
    [ -z "$_mode" ] || [ "$_mode" = enabled ] || continue
    IFS= read -r _type < "$z/type" 2>/dev/null || continue
    IFS= read -r _temp < "$z/temp" 2>/dev/null || continue
    case "$_temp" in ''|*[!0-9]*) continue ;; esac
    [ "$_temp" -gt 0 ] 2>/dev/null && [ "$_temp" -lt 150000 ] 2>/dev/null || continue
    case "$_type" in
      cpu-1-[0-7]-usr|cpu-[0-9]-[0-9]-usr|cpu-[0-9][0-9]-[0-9]-usr)
        [ "$_temp" -gt "$_cpu_core" ] && _cpu_core=$_temp ;;
      cpuss-[0-9]*-usr)
        [ "$_temp" -gt "$_cpu_sub" ] && _cpu_sub=$_temp ;;
    esac
    case "$_type" in
      gpuss-*) [ "$_temp" -gt "$_gpu_ss" ] && _gpu_ss=$_temp ;;
      gpu_tmu*) [ "$_temp" -gt "$_gpu_tmu" ] && _gpu_tmu=$_temp ;;
      *gpu*) [ "$_temp" -gt "$_gpu_generic" ] && _gpu_generic=$_temp ;;
    esac
  done
  if [ "$_cpu_core" -gt 0 ]; then CPU_T=$((_cpu_core / 1000))
  elif [ "$_cpu_sub" -gt 0 ]; then CPU_T=$((_cpu_sub / 1000))
  else CPU_T=-; fi
  if [ "$_gpu_ss" -gt 0 ]; then GPU_T=$((_gpu_ss / 1000))
  elif [ "$_gpu_tmu" -gt 0 ]; then GPU_T=$((_gpu_tmu / 1000))
  elif [ "$_gpu_generic" -gt 0 ]; then GPU_T=$((_gpu_generic / 1000))
  else GPU_T=-; fi
}
# Heavy telemetry, refreshed every 4 ticks while a valid FPS is being recorded (FULL mode).
telemetry() {
  thermal_snapshot
  GPU=-
  hz=$(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)
  [ -n "$hz" ] || hz=$(cat /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq 2>/dev/null)
  if [ -n "$hz" ] && [ "$hz" -gt 100000 ] 2>/dev/null; then GPU=$(( hz / 1000000 ))
  elif [ -n "$hz" ] && [ "$hz" -gt 0 ] 2>/dev/null; then GPU="$hz"
  elif [ -r /sys/kernel/ged/hal/current_freqency ]; then GPU=$(cat /sys/kernel/ged/hal/current_freqency 2>/dev/null)
  elif [ -r /proc/gpufreq/gpufreq_cur_freq ]; then GPU=$(cat /proc/gpufreq/gpufreq_cur_freq 2>/dev/null)
  fi
  CORES=$(for c in /sys/devices/system/cpu/cpu[0-9]*; do
    f=$(cat "$c/cpufreq/scaling_cur_freq" 2>/dev/null)
    printf '%s:' "${f:--}"
  done | sed 's/:$//')
}

tick=0
IDLE_TICKS=0
# Every published line carries a monotonic tick sequence and the uptime (ms) of the tick, in ONE file,
# so the app always reads a matching (seq, ts, line) triple. fps.txt is kept for older readers.
# Line format of fps.tick: "<seq> <uptime_ms> <line> <package-or-dash>"; package is bound atomically to this tick.
# Sequence base = uptime in ms, so a restarted daemon starts ABOVE every seq of the previous daemon in this boot.
# Use %.0f rather than %d: some awk implementations format %d through a signed 32-bit int,
# which can wrap after long uptimes and reset the sequence unexpectedly.
TICK_SEQ=$(awk 'NR==1 {printf "%.0f", $1 * 1000; exit}' /proc/uptime 2>/dev/null)
case "$TICK_SEQ" in ''|*[!0-9]*) TICK_SEQ=0 ;; esac
# Recover the maximum durable sequence from BOTH stores. A crash can occur after fps.tick
# is atomically published but before seq.state is replaced; preferring seq.state alone
# would then reuse an already-visible sequence on the next daemon start.
_PREV_SEQ_STATE=$(cat seq.state 2>/dev/null)
_PREV_SEQ_TICK=$(awk 'NR==1 {print $1; exit}' fps.tick 2>/dev/null)
for _candidate in "$_PREV_SEQ_STATE" "$_PREV_SEQ_TICK"; do
  case "$_candidate" in ''|*[!0-9]*) continue ;; esac
  if [ "$_candidate" -gt "$TICK_SEQ" ] 2>/dev/null; then TICK_SEQ=$_candidate; fi
done
TICK_PKG=-
# Heartbeat mtimes use wall-clock seconds (stat -c %Y), independent from Android elapsedRealtime.
beat_fresh() {
  [ -f "$1" ] || return 1
  _now=$(date +%s 2>/dev/null); _beat=$(stat -c %Y "$1" 2>/dev/null)
  case "$_now:$_beat" in *[!0-9:]*|:*) return 1 ;; esac
  [ $((_now - _beat)) -ge 0 ] && [ $((_now - _beat)) -le 30 ]
}
consumer_active() {
  beat_fresh "$IPC_DIR/battery.heartbeat" || beat_fresh "$IPC_DIR/fps.heartbeat" || beat_fresh "$IPC_DIR/perfmon.heartbeat"
}
publish_line() {
  TICK_SEQ=$((TICK_SEQ + 1))
  _pl_ts=$(awk 'NR==1 {printf "%.0f", $1 * 1000; exit}' /proc/uptime 2>/dev/null); [ -n "$_pl_ts" ] || _pl_ts=-1
  # Persist the sequence FIRST. If the process dies after publishing fps.tick,
  # the next daemon can recover the counter even if the tick/state pair was interrupted.
  printf '%s\n' "$TICK_SEQ" > seq.state.tmp && mv seq.state.tmp seq.state || return 1
  echo "$1" > fps.tmp && mv fps.tmp fps.txt
  # Package and FPS payload are published together, so a reader can never pair an old tick with a new pkg.txt.
  echo "$TICK_SEQ $_pl_ts $1 ${TICK_PKG:--}" > fps.tick.tmp && mv fps.tick.tmp fps.tick
}
# Read one sysfs attribute with shell builtins; no cat process is spawned per battery node.
BATTERY_SYSFS_ROOT="${ROG_BATTERY_SYSFS_ROOT:-/sys/class/power_supply/battery}"
read_node() {
  _rn_path="$1"
  _rn_value=""
  if [ -r "$_rn_path" ]; then IFS= read -r _rn_value < "$_rn_path" 2>/dev/null || true; fi
  printf '%s' "$_rn_value"
}
valid_number() {
  case "$1" in
    ''|+) return 1 ;;
    -*) _vn=${1#-}; [ -n "$_vn" ] || return 1; case "$_vn" in *[!0-9]*) return 1;; esac ;;
    +*) _vn=${1#+}; [ -n "$_vn" ] || return 1; case "$_vn" in *[!0-9]*) return 1;; esac ;;
    *) case "$1" in *[!0-9]*) return 1;; esac ;;
  esac
  return 0
}
# Add schema-v2 value and explicit validity/source/error metadata.
field() {
  _f_name="$1"; _f_value="$2"; _f_source="$3"; _f_valid="$4"; _f_error="$5"
  printf '%s.value=%s\n%s.valid=%s\n%s.source=%s\n%s.error=%s\n' \
    "$_f_name" "$_f_value" "$_f_name" "$_f_valid" "$_f_name" "$_f_source" "$_f_name" "$_f_error"
}
battery_telemetry() {
  # Prefer the battery class; fall back attribute-by-attribute to BMS. Some ROMs
  # expose current/temperature/counters only under /bms, while capacity/status
  # may remain under /battery.
  BMS_SYSFS_ROOT="${ROG_BMS_SYSFS_ROOT:-/sys/class/power_supply/bms}"
  B_LEVEL=$(read_node "$BATTERY_SYSFS_ROOT/capacity"); B_LEVEL_SRC=battery
  [ -n "$B_LEVEL" ] || { B_LEVEL=$(read_node "$BMS_SYSFS_ROOT/capacity"); B_LEVEL_SRC=bms; }
  B_CURRENT=$(read_node "$BATTERY_SYSFS_ROOT/current_now"); B_CURRENT_SRC=battery
  [ -n "$B_CURRENT" ] || { B_CURRENT=$(read_node "$BMS_SYSFS_ROOT/current_now"); B_CURRENT_SRC=bms; }
  B_AVG=$(read_node "$BATTERY_SYSFS_ROOT/current_avg"); B_AVG_SRC=battery
  [ -n "$B_AVG" ] || { B_AVG=$(read_node "$BMS_SYSFS_ROOT/current_avg"); B_AVG_SRC=bms; }
  B_VOLT=$(read_node "$BATTERY_SYSFS_ROOT/voltage_now"); B_VOLT_SRC=battery
  [ -n "$B_VOLT" ] || { B_VOLT=$(read_node "$BMS_SYSFS_ROOT/voltage_now"); B_VOLT_SRC=bms; }
  B_COUNTER=$(read_node "$BATTERY_SYSFS_ROOT/charge_counter"); B_COUNTER_SRC=battery
  [ -n "$B_COUNTER" ] || { B_COUNTER=$(read_node "$BMS_SYSFS_ROOT/charge_counter"); B_COUNTER_SRC=bms; }
  B_FULL=$(read_node "$BATTERY_SYSFS_ROOT/charge_full"); B_FULL_SRC=battery
  [ -n "$B_FULL" ] || { B_FULL=$(read_node "$BMS_SYSFS_ROOT/charge_full"); B_FULL_SRC=bms; }
  B_DESIGN=$(read_node "$BATTERY_SYSFS_ROOT/charge_full_design"); B_DESIGN_SRC=battery
  [ -n "$B_DESIGN" ] || { B_DESIGN=$(read_node "$BMS_SYSFS_ROOT/charge_full_design"); B_DESIGN_SRC=bms; }
  B_TEMP=$(read_node "$BATTERY_SYSFS_ROOT/temp"); B_TEMP_SRC=battery
  [ -n "$B_TEMP" ] || { B_TEMP=$(read_node "$BMS_SYSFS_ROOT/temp"); B_TEMP_SRC=bms; }
  B_STATUS=$(read_node "$BATTERY_SYSFS_ROOT/status"); B_STATUS_SRC=battery
  [ -n "$B_STATUS" ] || { B_STATUS=$(read_node "$BMS_SYSFS_ROOT/status"); B_STATUS_SRC=bms; }
  for _pair in "battery_level:$B_LEVEL" "battery_current_ua:$B_CURRENT" "battery_current_avg_ua:$B_AVG" "battery_voltage_uv:$B_VOLT" "battery_charge_counter_uah:$B_COUNTER" "battery_charge_full_uah:$B_FULL" "battery_charge_design_uah:$B_DESIGN" "battery_temp_deci_c:$B_TEMP"; do
    _name=${_pair%%:*}; _value=${_pair#*:}; _ok=0; _err=unavailable
    if valid_number "$_value"; then _ok=1; _err=; fi
    eval "BT_${_name}=\$_value"; eval "BV_${_name}=\$_ok"; eval "BE_${_name}=\$_err"
  done
  case "$B_STATUS" in Charging|Discharging|Full|Not\ charging) BS_OK=1; BS_ERR= ;; *) BS_OK=0; BS_ERR=unavailable ;; esac
}

publish_telemetry() {
  [ -n "$IPC_DIR" ] && [ -d "$IPC_DIR" ] || return 0
  _stats=""
  case "$TICK_SEQ" in ''|*[!0-9]*) ;; *)
    if [ -s "stats.$TICK_SEQ" ] && command -v base64 >/dev/null 2>&1; then
      _stats=$(base64 "stats.$TICK_SEQ" 2>/dev/null | tr -d '\n')
    fi;;
  esac
  battery_telemetry
  _tmp="$IPC_DIR/telemetry.state.tmp.$$"
  _uptime=$(awk '{printf "%d", $1 * 1000}' /proc/uptime 2>/dev/null); valid_number "$_uptime" || _uptime=0
  _timestamp=$(date +%s 2>/dev/null); if valid_number "$_timestamp" && [ "$_timestamp" -gt 0 ] 2>/dev/null; then _timestamp="${_timestamp}000"; else _timestamp=0; fi
  {
    printf 'schema=2\nseq=%s\nuptime_ms=%s\ntimestamp_ms=%s\n' "$TICK_SEQ" "$_uptime" "$_timestamp"
    printf 'fps_tick=%s %s %s %s\n' "$TICK_SEQ" "$_pl_ts" "$1" "${TICK_PKG:--}"
    printf 'fps_line=%s\nfps_pkg=%s\nfps_stats_b64=%s\n' "$1" "${TICK_PKG:--}" "$_stats"
    field fps_line "$1" daemon 1 ''
    field fps_pkg "${TICK_PKG:--}" daemon 1 ''
    field fps_stats_b64 "$_stats" surfaceflinger "$( [ -n "$_stats" ] && echo 1 || echo 0 )" "$( [ -n "$_stats" ] || echo unavailable )"
    field cpu_temp "$CPU_T" thermal  "$( [ "$CPU_T" != - ] && echo 1 || echo 0 )" "$( [ "$CPU_T" != - ] || echo unavailable )"
    field gpu_temp "$GPU_T" thermal "$( [ "$GPU_T" != - ] && echo 1 || echo 0 )" "$( [ "$GPU_T" != - ] || echo unavailable )"
    field gpu_mhz "$GPU" sysfs "$( [ "$GPU" != - ] && echo 1 || echo 0 )" "$( [ "$GPU" != - ] || echo unavailable )"
    field cpu_cores "$CORES" sysfs "$( [ "$CORES" != - ] && echo 1 || echo 0 )" "$( [ "$CORES" != - ] || echo unavailable )"
    field battery_level "$B_LEVEL" "sysfs:${B_LEVEL_SRC}" "$BV_battery_level" "$BE_battery_level"
    field battery_current_ua "$B_CURRENT" "sysfs:${B_CURRENT_SRC}" "$BV_battery_current_ua" "$BE_battery_current_ua"
    field battery_current_avg_ua "$B_AVG" "sysfs:${B_AVG_SRC}" "$BV_battery_current_avg_ua" "$BE_battery_current_avg_ua"
    field battery_voltage_uv "$B_VOLT" "sysfs:${B_VOLT_SRC}" "$BV_battery_voltage_uv" "$BE_battery_voltage_uv"
    field battery_charge_counter_uah "$B_COUNTER" "sysfs:${B_COUNTER_SRC}" "$BV_battery_charge_counter_uah" "$BE_battery_charge_counter_uah"
    field battery_charge_full_uah "$B_FULL" "sysfs:${B_FULL_SRC}" "$BV_battery_charge_full_uah" "$BE_battery_charge_full_uah"
    field battery_charge_design_uah "$B_DESIGN" "sysfs:${B_DESIGN_SRC}" "$BV_battery_charge_design_uah" "$BE_battery_charge_design_uah"
    field battery_temp_deci_c "$B_TEMP" "sysfs:${B_TEMP_SRC}" "$BV_battery_temp_deci_c" "$BE_battery_temp_deci_c"
    field battery_status "$B_STATUS" "sysfs:${B_STATUS_SRC}" "$BS_OK" "$BS_ERR"
    printf 'end_marker=ROG_TELEMETRY_END\n'
  } > "$_tmp" || return 0
  chmod 0644 "$_tmp" 2>/dev/null || true
  [ -z "$IPC_UID" ] || chown "$IPC_UID:$IPC_UID" "$_tmp" 2>/dev/null || true
  mv -f "$_tmp" "$IPC_DIR/telemetry.state" 2>/dev/null || rm -f "$_tmp"
}

while [ "$RUN" -eq 1 ] && [ -f running.flag ]; do
  touch heartbeat
  target=$(head -n 1 target_pkg.txt 2>/dev/null | tr -d '\r')
  if ! consumer_active; then
    # No telemetry consumer has renewed its lease. Give services a short restart grace period.
    sf_disable_owned
    rm -f target_pkg.txt fps_target.heartbeat stats.[0-9]* stats.tmp
    IDLE_TICKS=$((IDLE_TICKS + 1))
    [ "$IDLE_TICKS" -ge 30 ] && break
    sleep 1
    continue
  fi
  IDLE_TICKS=0

  if [ -z "$target" ]; then
    # Telemetry-only consumers: publish low-frequency system telemetry without dumpsys/FPS target work.
    sf_disable_owned
    rm -f stats.[0-9]* stats.tmp
    if [ "$MODE" = "FULL" ] && [ $((tick % 4)) -eq 0 ]; then telemetry; fi
    TICK_PKG=-
    line="bg|$CPU_T|$GPU|$CORES|$GPU_T"
    publish_line "$line"
    publish_telemetry "$line"
    tick=$((tick + 1))
    sleep 1
    continue
  fi

  # FPS target lease is separate from telemetry consumer leases; it is checked BEFORE any dumpsys work.
  if ! beat_fresh "$IPC_DIR/fps_target.heartbeat"; then
    # Expired FPS lease (HUD closed, no recording): drop the stale target and stop every FPS poll.
    # Never fall back to "auto". The next pass takes the battery-only path while a battery lease is valid.
    rm -f target_pkg.txt fps_target.heartbeat stats.[0-9]* stats.tmp
    sf_disable_owned
    [ -f target_pkg.txt ] && sleep 1   # guard against a hot loop if the stale target cannot be removed
    continue
  fi
  read_mode
  fgp=$(fg_pkg)
  if [ "$target" = "auto" ]; then
    # Follow the last game that came to the front. The ROG app and systemui never count as a game.
    case "$fgp" in
      ''|"$SELF"|com.android.systemui) ;;
      *) AUTO_PKG="$fgp" ;;
    esac
    track="$AUTO_PKG"
  else
    track="$target"
  fi

  if [ -z "$track" ] || [ "$fgp" != "$track" ]; then
    fps="bg"
    sf_disable_owned
    rm -f stats.[0-9]* stats.tmp
  else
    if [ "$TSTATS" -eq 0 ] && [ "$TSTATS_BROKEN" -eq 0 ]; then sf_enable_owned || true; fi
    if [ "$TSTATS" -eq 1 ]; then
      fps=$(fps_of "$track")
      fps_rc=$?
      if [ "$fps_rc" -ne 0 ]; then
        # A failed/unsupported dump or collector command is a real TimeStats failure.
        TSTATS_BROKEN=1
        sf_disable_owned
        fps=$(sf_latency_fallback "$track")
      else
        # Every successful dump closes exactly one collection window, even when
        # this tick has no matching game layer. Otherwise an empty/transient tick
        # would accumulate into a later FPS sample and distort its time interval.
        if ! sf_run_bounded "$D/sf-clear.out" -clear; then
          TSTATS_BROKEN=1
          sf_disable_owned
        fi
        if [ "$fps" = "nofps" ] || [ -z "$fps" ]; then
          # No valid frame layer in this window is not proof that TimeStats is broken.
          # Try the independent latency source for this tick without disabling the
          # primary collector, so a layer appearing on the next tick is still captured.
          fps=$(sf_latency_fallback "$track")
        fi
      fi
    else
      fps=$(sf_latency_fallback "$track")
    fi
    [ -n "$fps" ] || fps="nofps"
  fi
  echo "$track" > pkg.tmp && mv pkg.tmp pkg.txt

  if [ -n "$track" ]; then TICK_PKG="$track"; else TICK_PKG=-; fi
  # PerfMon and Battery Monitor are independent telemetry consumers. Refresh hardware
  # sensors on the FULL cadence even when the auto FPS target is in the background;
  # previously `fps != bg` suppressed CPU/GPU/SoC telemetry whenever no game was active.
  if [ $((tick % 4)) -eq 0 ] && [ "$MODE" = "FULL" ]; then telemetry; fi

  if [ "$MODE" = "MINIMAL" ]; then
    line="$fps"
  else
    line="$fps|$CPU_T|$GPU|$CORES|$GPU_T"
  fi
  publish_line "$line"
  publish_telemetry "$line"

  tick=$((tick + 1))
  sleep 1
done

cleanup
