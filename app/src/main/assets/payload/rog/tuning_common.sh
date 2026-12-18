# ROG MANAGER tuning helpers (ownership registry, original backup, profile store).
# Sourced by preset.sh, mode.sh and tuning_engine.sh. POSIX sh only.
# Ownership is per parameter node: a node marked MANUAL is skipped by preset.sh and mode.sh
# on every execution path. Nodes without an entry stay AUTO and follow the existing presets.

TUNE_SYS=${ROG_SYS_ROOT:-/sys}
TUNE_PROC=${ROG_PROC_ROOT:-/proc}
TUNE_DATA=${ROG_DATA_DIR:-/data/adb/rog_manager}
TUNE_DIR=${ROG_TUNE_DIR:-$TUNE_DATA/manual}
TUNE_MODES="battery balance gaming"
# Whitelists. A governor is offered only if the node also lists it as available.
TC_CPU_GOV_WHITELIST="schedutil schedhorizon performance powersave conservative ondemand"
TC_GPU_GOV_WHITELIST="msm-adreno-tz performance powersave simple_ondemand"
TC_RA_CANDIDATES="128 256 512 1024 2048"

tc_phys() { # logical path -> physical path under the configured roots
  case "$1" in
    /sys/*) printf '%s%s' "$TUNE_SYS" "${1#/sys}" ;;
    /proc/*) printf '%s%s' "$TUNE_PROC" "${1#/proc}" ;;
    *) return 1 ;;
  esac
}
tc_logical() { # physical path under TUNE_SYS -> logical /sys path (identity for other paths)
  case "$1" in "$TUNE_SYS"/*) printf '/sys%s' "${1#"$TUNE_SYS"}" ;; *) printf '%s' "$1" ;; esac
}
tc_rd() { [ -r "$1" ] || return 1; IFS= read -r _tc_v < "$1" 2>/dev/null; _tc_v=${_tc_v%"$(printf '\r')"}; printf '%s' "$_tc_v"; }
tc_list() { [ -r "$1" ] || return 1; tr '\r\n\t,[]' '      ' < "$1" 2>/dev/null | tr -s ' '; }
tc_in_list() { case " $2 " in *" $1 "*) return 0 ;; esac; return 1; }
tc_log() { # message to the diagnostic log (best effort)
  mkdir -p "$TUNE_DIR" 2>/dev/null
  printf '%s|%s\n' "$(date +%s 2>/dev/null || echo 0)" "$*" >> "$TUNE_DIR/tuning.log" 2>/dev/null
  return 0
}

# ---- ownership -------------------------------------------------------------
tc_owner() { # logical -> AUTO | MANUAL
  [ -r "$TUNE_DIR/ownership.conf" ] || { echo AUTO; return 0; }
  _tc_o=$(awk -F'|' -v p="$1" '$1==p {print $2; exit}' "$TUNE_DIR/ownership.conf" 2>/dev/null)
  [ "$_tc_o" = MANUAL ] && echo MANUAL || echo AUTO
}
tc_set_owner() { # logical AUTO|MANUAL
  mkdir -p "$TUNE_DIR" || return 1
  _tc_t="$TUNE_DIR/ownership.conf.tmp.$$"
  {
    if [ -r "$TUNE_DIR/ownership.conf" ]; then awk -F'|' -v p="$1" '$1!=p' "$TUNE_DIR/ownership.conf"; fi
    if [ "$2" = MANUAL ]; then printf '%s|MANUAL\n' "$1"; fi
    :
  } > "$_tc_t" 2>/dev/null || { rm -f "$_tc_t"; return 1; }
  mv "$_tc_t" "$TUNE_DIR/ownership.conf" 2>/dev/null || { rm -f "$_tc_t"; return 1; }
  tc_log "OWNER|$1|$2"
}
# Used by the preset and mode writers. Returns 0 (skip) when a Manual profile owns the physical node.
tc_skip_if_manual() {
  _tc_l=$(tc_logical "$1")
  if [ "$(tc_owner "$_tc_l")" = MANUAL ]; then
    tc_log "SKIP_MANUAL|$_tc_l"
    return 0
  fi
  return 1
}

# ---- original values --------------------------------------------------------
tc_original_get() { # logical -> recorded original value
  [ -r "$TUNE_DIR/originals.conf" ] || return 1
  awk -F'|' -v p="$1" '$1==p {print $2; exit}' "$TUNE_DIR/originals.conf" 2>/dev/null
}
tc_capture() { # logical: record the original value once, before the first write
  if [ -n "$(tc_original_get "$1")" ]; then return 0; fi
  _tc_p=$(tc_phys "$1") || return 1
  _tc_val=$(tc_rd "$_tc_p") || return 1
  [ -n "$_tc_val" ] || return 1
  _tc_k=$(uname -r 2>/dev/null); _tc_fp=$(getprop ro.build.fingerprint 2>/dev/null); [ -n "$_tc_fp" ] || _tc_fp=unknown
  mkdir -p "$TUNE_DIR" || return 1
  printf '%s|%s|%s|%s|%s\n' "$1" "$_tc_val" "${_tc_k:-unknown}" "$_tc_fp" "$(date +%s 2>/dev/null || echo 0)" >> "$TUNE_DIR/originals.conf"
  tc_log "ORIGINAL|$1|$_tc_val"
}

# ---- profiles (one value per parameter per mode) ----------------------------
tc_profile_get() { # mode logical
  [ -r "$TUNE_DIR/profiles/$1.conf" ] || return 1
  awk -F'|' -v p="$2" '$1==p {print $2; exit}' "$TUNE_DIR/profiles/$1.conf" 2>/dev/null
}
tc_profile_put() { # mode logical value : replace one entry atomically; other entries untouched
  mkdir -p "$TUNE_DIR/profiles" || return 1
  _tc_f="$TUNE_DIR/profiles/$1.conf"; _tc_t="$_tc_f.tmp.$$"
  { [ -r "$_tc_f" ] && awk -F'|' -v p="$2" '$1!=p' "$_tc_f"; printf '%s|%s\n' "$2" "$3"; } > "$_tc_t" 2>/dev/null \
    || { rm -f "$_tc_t"; return 1; }
  mv "$_tc_t" "$_tc_f" 2>/dev/null || { rm -f "$_tc_t"; return 1; }
}
tc_initial_put() { # mode logical value : first value ever stored for the profile entry
  mkdir -p "$TUNE_DIR/profiles" || return 1
  [ -n "$(tc_initial_get "$1" "$2")" ] && return 0
  printf '%s|%s\n' "$2" "$3" >> "$TUNE_DIR/profiles/$1.initial" 2>/dev/null
}
tc_initial_get() { [ -r "$TUNE_DIR/profiles/$1.initial" ] || return 1; awk -F'|' -v p="$2" '$1==p {print $2; exit}' "$TUNE_DIR/profiles/$1.initial" 2>/dev/null; }

tc_active_mode() { _tc_m=$(tc_rd "$TUNE_DATA/current_mode" 2>/dev/null); case "$_tc_m" in battery|balance|gaming) echo "$_tc_m" ;; *) echo balance ;; esac; }

# ---- validation -------------------------------------------------------------
# Sets TC_REASON on failure. Checks node presence, value type, allowed set and min/max ordering.
tc_validate() { # logical value
  TC_REASON=""
  _tc_p=$(tc_phys "$1") || { TC_REASON=bad_path; return 1; }
  _tc_d=${_tc_p%/*}; _tc_b=${_tc_p##*/}; _tc_v=$2
  case "$_tc_b" in
    scaling_min_freq|scaling_max_freq|min_freq|max_freq|scaling_governor|governor|swappiness|read_ahead_kb) ;;
    *) TC_REASON=unsupported_parameter; return 1 ;;
  esac
  [ -e "$_tc_p" ] || { TC_REASON=node_missing; return 1; }
  case "$_tc_b" in
    scaling_min_freq|scaling_max_freq|min_freq|max_freq)
      case "$_tc_v" in ''|*[!0-9]*) TC_REASON=not_integer; return 1 ;; esac
      case "$_tc_d" in
        *devfreq*) _tc_avail=$(tc_list "$_tc_d/available_frequencies") ;;
        *) _tc_avail=$(tc_list "$_tc_d/scaling_available_frequencies") ;;
      esac
      tc_in_list "$_tc_v" "$_tc_avail" || { TC_REASON=not_in_frequency_list; return 1; }
      case "$_tc_b" in
        *max_freq)
          _tc_mn=$(tc_rd "$_tc_d/${_tc_b%max_freq}min_freq")
          [ -z "$_tc_mn" ] || [ "$_tc_v" -ge "$_tc_mn" ] || { TC_REASON=below_current_min; return 1; } ;;
        *min_freq)
          _tc_mx=$(tc_rd "$_tc_d/${_tc_b%min_freq}max_freq")
          [ -z "$_tc_mx" ] || [ "$_tc_v" -le "$_tc_mx" ] || { TC_REASON=above_current_max; return 1; } ;;
      esac
      ;;
    scaling_governor)
      tc_in_list "$_tc_v" "$TC_CPU_GOV_WHITELIST" || { TC_REASON=governor_not_whitelisted; return 1; }
      tc_in_list "$_tc_v" "$(tc_list "$_tc_d/scaling_available_governors")" || { TC_REASON=governor_not_available; return 1; }
      ;;
    governor)
      case "$_tc_d" in *devfreq*) ;; *) TC_REASON=unsupported_parameter; return 1 ;; esac
      tc_in_list "$_tc_v" "$TC_GPU_GOV_WHITELIST" || { TC_REASON=governor_not_whitelisted; return 1; }
      tc_in_list "$_tc_v" "$(tc_list "$_tc_d/available_governors")" || { TC_REASON=governor_not_available; return 1; }
      ;;
    swappiness)
      case "$_tc_v" in ''|*[!0-9]*) TC_REASON=not_integer; return 1 ;; esac
      [ "$_tc_v" -le 200 ] || { TC_REASON=out_of_range_0_200; return 1; }
      ;;
    read_ahead_kb)
      tc_in_list "$_tc_v" "$TC_RA_CANDIDATES" || { TC_REASON=not_in_candidate_set; return 1; }
      ;;
    *) TC_REASON=unsupported_parameter; return 1 ;;
  esac
  return 0
}

# Writes one value and reads it back. Returns 0 only if the readback equals the requested value.
tc_write() { # logical value
  _tc_p=$(tc_phys "$1") || return 1
  { printf '%s\n' "$2" > "$_tc_p"; } 2>/dev/null || return 1
  [ "$(tc_rd "$_tc_p")" = "$2" ]
}
