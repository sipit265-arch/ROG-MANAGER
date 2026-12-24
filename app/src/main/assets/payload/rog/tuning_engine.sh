#!/system/bin/sh
# ROG MANAGER tuning engine (Manual profiles, per-parameter ownership, original restore).
# Usage: tuning_engine.sh <command> [args]
#   owner <logical>                      AUTO | MANUAL
#   validate <logical> <value>           OK | REJECT <reason>
#   apply <mode> <logical> <value>       validate, capture original, write+readback when mode is active,
#                                        store profile value and take ownership only after success
#   apply_mode <mode>                    write every MANUAL-owned profile value of <mode>, with readback and rollback
#   restore <logical>                    write the recorded original (fails closed if kernel/build changed)
#   restore_category <logical-prefix>    restore every recorded original under the prefix
#   restore_all                          restore every recorded original
#   reset_profile <mode> [logical]       reset stored profile values to their first stored value (no live write)
#   show <mode>                          profile entries with owner
#   registry                             registry of stage-1 nodes
# Logical paths are /sys/... or /proc/...; physical roots come from ROG_SYS_ROOT / ROG_PROC_ROOT.
MODDIR=${MODDIR:-$(cd "${0%/*}" 2>/dev/null && pwd)}
. "$MODDIR/tuning_common.sh"

valid_mode() { case "$1" in battery|balance|gaming) return 0 ;; *) return 1 ;; esac; }
actual() { tc_rd "$(tc_phys "$1")"; }
stage1_nodes() { # prints logical paths of stage-1 parameters that exist on this device
  for _p in "$TUNE_SYS"/devices/system/cpu/cpufreq/policy[0-9]*; do
    [ -d "$_p" ] || continue
    _id=${_p##*policy}
    for _f in scaling_min_freq scaling_max_freq scaling_governor; do echo "/sys/devices/system/cpu/cpufreq/policy$_id/$_f"; done
  done
  for _f in min_freq max_freq governor; do
    [ -e "$TUNE_SYS/class/kgsl/kgsl-3d0/devfreq/$_f" ] && echo "/sys/class/kgsl/kgsl-3d0/devfreq/$_f"
  done
  for _q in "$TUNE_SYS"/block/*/queue/read_ahead_kb; do
    [ -e "$_q" ] || continue
    _d=${_q%/queue/read_ahead_kb}; _d=${_d##*/}
    case "$_d" in loop*|ram*|zram*|dm-*) continue ;; esac
    echo "/sys/block/$_d/queue/read_ahead_kb"
  done
  [ -e "$TUNE_PROC/sys/vm/swappiness" ] && echo "/proc/sys/vm/swappiness"
}
kernel_build_matches() { # logical -> 0 if the recorded original belongs to this kernel and build
  _rec=$(awk -F'|' -v p="$1" '$1==p {print $3"|"$4; exit}' "$TUNE_DIR/originals.conf" 2>/dev/null)
  _k=$(uname -r 2>/dev/null); [ -n "$_k" ] || _k=unknown
  _fp=$(getprop ro.build.fingerprint 2>/dev/null); [ -n "$_fp" ] || _fp=unknown
  _now="$_k|$_fp"
  [ "$_rec" = "$_now" ]
}

cmd_apply() { # mode logical value
  _m=$1; _l=$2; _v=$3
  valid_mode "$_m" || { echo "FAILED|$_l|bad_mode"; return 1; }
  tc_validate "$_l" "$_v" || { tc_log "REJECT|$_l|$_v|$TC_REASON"; echo "REJECT|$_l|$TC_REASON"; return 2; }
  tc_capture "$_l" || { echo "FAILED|$_l|original_capture_failed"; return 3; }
  _prev=$(actual "$_l")
  _active=$(tc_active_mode)
  if [ "$_active" = "$_m" ]; then
    if ! tc_write "$_l" "$_v"; then
      tc_write "$_l" "$_prev" >/dev/null 2>&1
      if [ "$(actual "$_l")" = "$_prev" ]; then echo "FAILED|$_l|write_or_readback|rolled_back"
      else echo "FAILED|$_l|write_or_readback|PARTIAL_check_device"; tc_log "PARTIAL|$_l"; fi
      return 4
    fi
  fi
  # A parameter taken by Manual needs a value for all three modes, or preset skipping would leave it unmanaged.
  if [ "$(tc_owner "$_l")" = AUTO ]; then
    for _o in $TUNE_MODES; do
      [ "$_o" = "$_m" ] && continue
      if [ -z "$(tc_profile_get "$_o" "$_l")" ]; then
        tc_initial_put "$_o" "$_l" "$_prev"; tc_profile_put "$_o" "$_l" "$_prev"
      fi
    done
  fi
  tc_initial_put "$_m" "$_l" "$_prev"
  if ! tc_profile_put "$_m" "$_l" "$_v"; then
    [ "$_active" = "$_m" ] && tc_write "$_l" "$_prev" >/dev/null 2>&1
    echo "FAILED|$_l|profile_store_failed"; return 5
  fi
  if ! tc_set_owner "$_l" MANUAL; then echo "FAILED|$_l|ownership_store_failed"; return 6; fi
  if [ "$_active" = "$_m" ]; then echo "APPLIED_LIVE|$_l|$_m|$_v"; else echo "SAVED_NOT_LIVE|$_l|$_m|$_v"; fi
  tc_log "APPLY|$_l|$_m|$_v|active=$_active"
}

cmd_apply_mode() { # mode: writes MANUAL-owned profile values; rolls back this run on any failure
  _m=$1
  valid_mode "$_m" || { echo "FAILED|-|bad_mode"; return 1; }
  [ -r "$TUNE_DIR/profiles/$_m.conf" ] || { echo "NOOP|-|no_profile"; return 0; }
  _txn="$TUNE_DIR/.txn.$$"; : > "$_txn"; _fail=0
  while IFS='|' read -r _l _v; do
    [ -n "$_l" ] || continue
    [ "$(tc_owner "$_l")" = MANUAL ] || { echo "SKIP_AUTO|$_l"; continue; }
    if ! tc_validate "$_l" "$_v"; then echo "FAILED|$_l|$TC_REASON"; _fail=1; break; fi
    tc_capture "$_l" || { echo "FAILED|$_l|original_capture_failed"; _fail=1; break; }
    _prev=$(actual "$_l")
    if ! tc_write "$_l" "$_v"; then echo "FAILED|$_l|write_or_readback"; _fail=1; break; fi
    printf '%s|%s\n' "$_l" "$_prev" >> "$_txn"
    echo "OK|$_l|$_v"
  done < "$TUNE_DIR/profiles/$_m.conf"
  if [ "$_fail" = 1 ]; then
    awk -F'|' '{a[NR]=$0} END{for(i=NR;i>0;i--) print a[i]}' "$_txn" | while IFS='|' read -r _l _p; do
      tc_write "$_l" "$_p" >/dev/null 2>&1 || echo "ROLLBACK_FAILED|$_l|check_device"
    done
    tc_log "APPLY_MODE_FAILED|$_m"
  fi
  rm -f "$_txn"
  tc_log "APPLY_MODE|$_m|fail=$_fail"
  return "$_fail"
}

cmd_restore() { # logical: write the recorded original and return ownership to preset
  _l=$1
  _orig=$(tc_original_get "$_l")
  [ -n "$_orig" ] || { echo "FAILED|$_l|no_original_recorded"; return 1; }
  kernel_build_matches "$_l" || { echo "NEEDS_VERIFY|$_l|kernel_or_build_changed"; tc_log "NEEDS_VERIFY|$_l"; return 2; }
  _p=$(tc_phys "$_l") || { echo "FAILED|$_l|bad_path"; return 1; }
  [ -e "$_p" ] || { echo "FAILED|$_l|node_missing"; return 1; }
  tc_write "$_l" "$_orig" || { echo "FAILED|$_l|write_or_readback"; tc_log "RESTORE_FAILED|$_l"; return 3; }
  tc_set_owner "$_l" AUTO || { echo "FAILED|$_l|ownership_store_failed"; return 4; }
  echo "RESTORED|$_l|$_orig"
  tc_log "RESTORE|$_l|$_orig"
}

# Restore order matters for min/max pairs: the kernel rejects min > max and max < min.
# Pass 1 lowers floors (always safe), pass 2 restores every ceiling and all other nodes,
# pass 3 raises floors back (safe: the original floor never exceeds the restored ceiling).
# The recorded file order alone can fail, e.g. original max restored while a raised floor is
# still above it.
_restore_is_min() { case "$1" in */scaling_min_freq|*/devfreq/min_freq) return 0 ;; esac; return 1; }
cmd_restore_match() { # prefix or "*"
  _pfx=$1; _n=0; _bad=0
  [ -r "$TUNE_DIR/originals.conf" ] || { echo "NOOP|-|no_originals"; return 0; }
  for _pass in 1 2 3; do
    while IFS='|' read -r _l _ov _rest; do
      [ -n "$_l" ] || continue
      case "$_pfx" in "*") ;; *) case "$_l" in "$_pfx"*) ;; *) continue ;; esac ;; esac
      if _restore_is_min "$_l"; then
        _cv=$(actual "$_l"); _lower=0
        case "$_cv:$_ov" in *[!0-9:]*|:*|*:) _lower=1 ;; *) [ "$_ov" -le "$_cv" ] && _lower=1 ;; esac
        if [ "$_lower" = 1 ]; then _want=1; else _want=3; fi
      else _want=2; fi
      [ "$_want" = "$_pass" ] || continue
      _n=$((_n + 1))
      cmd_restore "$_l" || _bad=1
    done < "$TUNE_DIR/originals.conf"
  done
  [ "$_n" -gt 0 ] || echo "NOOP|$_pfx|no_match"
  return "$_bad"
}

cmd_reset_profile() { # mode [logical]
  _m=$1; _only=$2
  valid_mode "$_m" || { echo "FAILED|-|bad_mode"; return 1; }
  [ -r "$TUNE_DIR/profiles/$_m.initial" ] || { echo "NOOP|-|no_initial_values"; return 0; }
  while IFS='|' read -r _l _init; do
    [ -n "$_l" ] || continue
    [ -n "$_only" ] && [ "$_l" != "$_only" ] && continue
    tc_profile_put "$_m" "$_l" "$_init" && echo "RESET|$_m|$_l|$_init"
  done < "$TUNE_DIR/profiles/$_m.initial"
  tc_log "RESET_PROFILE|$_m|${_only:-all}"
}

cmd_show() { # mode
  valid_mode "$1" || { echo "FAILED|-|bad_mode"; return 1; }
  [ -r "$TUNE_DIR/profiles/$1.conf" ] || { echo "NOOP|-|no_profile"; return 0; }
  while IFS='|' read -r _l _v; do
    [ -n "$_l" ] && echo "$_l|$(tc_owner "$_l")|$_v"
  done < "$TUNE_DIR/profiles/$1.conf"
}

cmd_registry() {
  echo "path|category|available|writable|owner|original|battery|balance|gaming|actual"
  stage1_nodes | while read -r _l; do
    _p=$(tc_phys "$_l")
    case "$_l" in
      */cpufreq/*) _cat=CPU ;; */kgsl/*) _cat=GPU ;; */block/*) _cat=IO ;; *) _cat=VM ;;
    esac
    _av=0; [ -e "$_p" ] && _av=1
    _wr=0; [ -w "$_p" ] && _wr=1
    _orig=$(tc_original_get "$_l")
    _b=$(tc_profile_get battery "$_l"); _ba=$(tc_profile_get balance "$_l"); _g=$(tc_profile_get gaming "$_l")
    echo "$_l|$_cat|$_av|$_wr|$(tc_owner "$_l")|${_orig:--}|${_b:--}|${_ba:--}|${_g:--}|$(actual "$_l" 2>/dev/null)"
  done
}

case "$1" in
  owner) tc_owner "$2" ;;
  validate) if tc_validate "$2" "$3"; then echo OK; else echo "REJECT $TC_REASON"; fi ;;
  apply) cmd_apply "$2" "$3" "$4" ;;
  apply_mode) cmd_apply_mode "$2" ;;
  restore) cmd_restore "$2" ;;
  restore_category) cmd_restore_match "$2" ;;
  restore_all) cmd_restore_match "*" ;;
  reset_profile) cmd_reset_profile "$2" "$3" ;;
  show) cmd_show "$2" ;;
  registry) cmd_registry ;;
  *) echo "ERR|bad_command"; exit 1 ;;
esac
