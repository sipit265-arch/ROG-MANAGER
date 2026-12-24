#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# Kynos88 - Adaptive three-mode preset engine.
# All frequency targets are reference ceilings; actual OPPs/governors are
# discovered from the running kernel at apply time.
MODDIR=${0%/*}; [ "$MODDIR" = "$0" ] && MODDIR=.
SYS=${ROG_SYS_ROOT:-${TUNE_SYS_ROOT:-/sys}}
[ -r "$MODDIR/tuning_common.sh" ] && . "$MODDIR/tuning_common.sh"
[ -r "$MODDIR/restore_defaults.sh" ] && . "$MODDIR/restore_defaults.sh"
TUNE_SYS=$SYS
command -v tc_skip_if_manual >/dev/null 2>&1 || tc_skip_if_manual() { return 1; }
# True when a Manual profile owns this physical node. Unlike tc_skip_if_manual it
# neither logs nor writes; apply_cpu uses it to build the EXPECTED end state.
node_manual() { command -v tc_owner >/dev/null 2>&1 && command -v tc_logical >/dev/null 2>&1 || return 1; [ "$(tc_owner "$(tc_logical "$1")")" = MANUAL ]; }
CR=$(printf '\r')
rd() { [ -r "$1" ] || return 0; IFS= read -r _v < "$1" 2>/dev/null; _v=${_v%"$CR"}; printf '%s' "$_v"; }
all() { [ -r "$1" ] || return 0; tr '\r\n\t' '   ' < "$1" 2>/dev/null | sed 's/[ ][ ]*/ /g; s/^ //; s/ $//'; }
valid_mode() { case "$1" in battery|balance|gaming) return 0;; *) return 1;; esac; }
policies() { _ids=$(for _p in "$SYS"/devices/system/cpu/cpufreq/policy[0-9]*; do [ -d "$_p" ] && echo "${_p##*policy}"; done | sort -n); for _i in $_ids; do echo "$SYS/devices/system/cpu/cpufreq/policy$_i"; done; }
# Pick an OPP no higher than the requested ceiling; if below the lowest OPP,
# clamp to the lowest supported value. Inputs and outputs are in sysfs units.
pick_down() { _list=$1 _target=$2; _v=$(printf '%s\n' "$_list" | tr ' ,' '\n\n' | awk -v t="$_target" '$1 ~ /^[0-9]+$/ {if (!n || $1<n) n=$1; if ($1<=t && $1>m) m=$1} END {if(m) print m; else if(n) print n}'); [ -n "$_v" ] && printf '%s' "$_v"; }
# Pick an OPP no lower than the requested floor; clamp to highest if necessary.
pick_up() { _list=$1 _target=$2; _v=$(printf '%s\n' "$_list" | tr ' ,' '\n\n' | awk -v t="$_target" '$1 ~ /^[0-9]+$/ {if (!h || $1>h) h=$1; if ($1>=t && (!m || $1<m)) m=$1} END {if(m) print m; else if(h) print h}'); [ -n "$_v" ] && printf '%s' "$_v"; }
max_of() { printf '%s\n' "$1" | tr ' ,' '\n\n' | awk '$1~/^[0-9]+$/ && $1>m {m=$1} END{if(m)print m}'; }
min_of() { printf '%s\n' "$1" | tr ' ,' '\n\n' | awk '$1~/^[0-9]+$/ && (!m || $1<m) {m=$1} END{if(m)print m}'; }
# Check a live sysfs value against the OPP table without assuming a fixed OPP.
opp_has() { case " $1 " in *" $2 "*) return 0;; *) return 1;; esac; }
cluster() {
  _policy=$1; set -- $(policies); [ "$#" -eq 1 ] && { echo ALL; return; }
  _cpus=$(rd "$_policy/related_cpus"); _first=$(printf '%s' "$_cpus" | awk '{print $1}' | cut -d, -f1 | cut -d- -f1)
  case "$_first" in ''|*[!0-9]*) _id=${_policy##*/policy}; case "$_id" in 0|1|2|3) echo LITTLE;; 4|5|6) echo BIG;; *) echo PRIME;; esac;; 0|1|2|3) echo LITTLE;; 4|5|6) echo BIG;; *) echo PRIME;; esac
}
cpu_targets() { case "$1:$2" in battery:LITTLE) echo 1036800;; battery:BIG) echo 1401600;; battery:PRIME) echo 1708800;; battery:ALL|battery:*) echo 1401600;; balance:LITTLE) echo 1478400;; balance:BIG) echo 1920000;; balance:PRIME) echo 2323200;; balance:ALL|balance:*) echo 1920000;; gaming:*) echo MAX;; *) echo 1920000;; esac; }
# CPU intentionally stays schedutil in Battery; only Gaming prefers schedhorizon.
cpu_gov_want() { case "$1" in gaming) echo schedhorizon;; *) echo schedutil;; esac; }
# Results are returned through globals: no delimiter parsing or command-substitution
# subshell. An empty fallback means the requested governor is mandatory.
choose_gov() {
  _cg_want=$1 _cg_avail=$2 _cg_fallback=$3
  GOV_SELECTED= GOV_NOTE=
  case " $_cg_avail " in
    *" $_cg_want "*) GOV_SELECTED=$_cg_want; GOV_NOTE=exact; return 0;;
  esac
  if [ "$_cg_fallback" = AUTO ]; then
    # Resolve against this policy's live governor list. Prefer the preset's
    # normal adaptive fallback, then other known schedulers actually exposed
    # by this kernel. Never assume a governor merely because it is common.
    if [ "$_cg_want" = schedhorizon ]; then
      _cg_candidates="schedutil walt interactive ondemand"
    else
      _cg_candidates="schedutil walt schedhorizon interactive ondemand"
    fi
    for _cg_candidate in $_cg_candidates; do
      case " $_cg_avail " in
        *" $_cg_candidate "*) GOV_SELECTED=$_cg_candidate; GOV_NOTE="fallback:$_cg_want→$_cg_candidate"; return 0;;
      esac
    done
  elif [ -n "$_cg_fallback" ]; then
    case " $_cg_avail " in
      *" $_cg_fallback "*) GOV_SELECTED=$_cg_fallback; GOV_NOTE="fallback:$_cg_want→$_cg_fallback"; return 0;;
    esac
  fi
  GOV_NOTE="unavailable:$_cg_want;available=${_cg_avail:-unknown}"
  return 1
}
ROG_LOCK_FILE="${ROG_DATA_DIR:-/data/adb/rog_manager/rog/config}/tuning/rog_locked_nodes"
# ROG reversible frequency lock:
# Always unlock (0644) before writing/rolling back; only lock (0444) verified
# max_freq nodes in battery/gaming modes when not using a fake ROG_SYS_ROOT.
rog_is_live_sys() { [ "$SYS" = "/sys" ]; }
rog_unlock_node() {
  _nl_f=$1
  [ -e "$_nl_f" ] || return 0
  chmod 644 "$_nl_f" 2>/dev/null || :
}
rog_record_lock() {
  _nl_f=$1
  mkdir -p "${ROG_LOCK_FILE%/*}" 2>/dev/null || :
  touch "$ROG_LOCK_FILE" 2>/dev/null || :
  grep -qxF "$_nl_f" "$ROG_LOCK_FILE" 2>/dev/null || printf '%s\n' "$_nl_f" >> "$ROG_LOCK_FILE" 2>/dev/null || :
}
rog_lock_node() {
  _nl_f=$1
  rog_is_live_sys || return 0
  [ -e "$_nl_f" ] || return 0
  tc_skip_if_manual "$_nl_f" && return 0
  if chmod 444 "$_nl_f" 2>/dev/null; then
    rog_record_lock "$_nl_f"
    echo "ROG_LOCK|locked|$_nl_f|0444"
  fi
}
rog_unlock_all() {
  [ -f "$ROG_LOCK_FILE" ] || return 0
  while IFS= read -r _nl_f; do
    [ -n "$_nl_f" ] && [ -e "$_nl_f" ] && chmod 644 "$_nl_f" 2>/dev/null || :
  done < "$ROG_LOCK_FILE"
  : > "$ROG_LOCK_FILE" 2>/dev/null || :
}
write_node() { _f=$1 _v=$2; tc_skip_if_manual "$_f" && return 0; [ -e "$_f" ] || return 1; [ "$(rd "$_f")" = "$_v" ] && return 0; rog_track_before "$_f" || return 1; printf '%s' "$_v" > "$_f" 2>/dev/null || return 1; [ "$(rd "$_f")" = "$_v" ] || return 1; rog_track_after "$_f"; }
# Qualcomm cpufreq stores may settle after the write returns. Retry only the
# requested node, with bounded readback; never infer success from the write rc.
write_node_retry() {
  _wr_f=$1 _wr_v=$2 _wr_tries=${3:-3} _wr_i=0 _wr_seen=
  tc_skip_if_manual "$_wr_f" && return 0
  [ -e "$_wr_f" ] || return 1
  rog_unlock_node "$_wr_f"
  rog_track_before "$_wr_f" || return 1
  while [ "$_wr_i" -lt "$_wr_tries" ]; do
    _wr_seen=$(rd "$_wr_f")
    [ "$_wr_seen" = "$_wr_v" ] && return 0
    tc_skip_if_manual "$_wr_f" && return 0
    { printf '%s' "$_wr_v" > "$_wr_f"; } 2>/dev/null || :
    _wr_wait=0
    while [ "$_wr_wait" -lt 8 ]; do
      _wr_seen=$(rd "$_wr_f")
      [ "$_wr_seen" = "$_wr_v" ] && { rog_track_after "$_wr_f"; return 0; }
      _wr_wait=$((_wr_wait + 1)); sleep 0.1
    done
    _wr_i=$((_wr_i + 1))
  done
  return 1
}
# KGSL devfreq governor/min/max stores on some vendor kernels require the
# newline emitted by echo. Keep CPU cpufreq writes unchanged; use this helper
# for every GPU node write, including transactional rollback.
write_gpu_node() { _f=$1 _v=$2; tc_skip_if_manual "$_f" && return 0; [ -e "$_f" ] || return 1; [ "$(rd "$_f")" = "$_v" ] && return 0; printf '%s\n' "$_v" > "$_f" 2>/dev/null || return 1; [ "$(rd "$_f")" = "$_v" ]; }
write_gpu_node_retry() {
  _wr_f=$1 _wr_v=$2 _wr_tries=${3:-3} _wr_i=0 _wr_seen=
  tc_skip_if_manual "$_wr_f" && return 0
  [ -e "$_wr_f" ] || return 1
  rog_unlock_node "$_wr_f"
  while [ "$_wr_i" -lt "$_wr_tries" ]; do
    _wr_seen=$(rd "$_wr_f")
    [ "$_wr_seen" = "$_wr_v" ] && return 0
    tc_skip_if_manual "$_wr_f" && return 0
    { printf '%s\n' "$_wr_v" > "$_wr_f"; } 2>/dev/null || :
    _wr_wait=0
    while [ "$_wr_wait" -lt 8 ]; do
      _wr_seen=$(rd "$_wr_f")
      [ "$_wr_seen" = "$_wr_v" ] && return 0
      _wr_wait=$((_wr_wait + 1)); sleep 0.1
    done
    _wr_i=$((_wr_i + 1))
  done
  return 1
}
# Governor attachment can be asynchronous on KGSL. Issue one store, then
# observe readback for up to 5 seconds. Do not spam repeated governor stores:
# some devfreq drivers treat a second attachment while the first is settling
# as EINVAL. A non-zero store result is not final until readback has settled.
write_gpu_governor_wait() {
  _gw_f=$1 _gw_v=$2 _gw_seen= _gw_i=0 _gw_store_rc=0
  if tc_skip_if_manual "$_gw_f"; then GW_WRITE_RC=0; return 0; fi
  GW_WRITE_ERROR=
  [ -e "$_gw_f" ] || { _gw_store_rc=2; GW_WRITE_ERROR=node-missing; GW_WRITE_RC=$_gw_store_rc; return 1; }
  _gw_seen=$(rd "$_gw_f")
  [ "$_gw_seen" = "$_gw_v" ] && { GW_WRITE_RC=0; return 0; }
  # Capture shell/sysfs write diagnostics in a regular file. Redirecting
  # stderr to stdout here would send the diagnostic back into the sysfs node.
  _gw_err_file="${TMPDIR:-/dev}/rog-gov-write-err-$$"
  : > "$_gw_err_file" 2>/dev/null
  if printf '%s\n' "$_gw_v" > "$_gw_f" 2>"$_gw_err_file"; then
    _gw_store_rc=0
  else
    _gw_store_rc=$?
    GW_WRITE_ERROR=$(tr '\r\n|' '   ' < "$_gw_err_file" 2>/dev/null | cut -c1-180)
  fi
  rm -f "$_gw_err_file" 2>/dev/null
  GW_WRITE_RC=$_gw_store_rc
  while [ "$_gw_i" -lt 50 ]; do
    _gw_seen=$(rd "$_gw_f")
    [ "$_gw_seen" = "$_gw_v" ] && return 0
    _gw_i=$((_gw_i + 1))
    sleep 0.1
  done
  return 1
}
apply_cpu() {
  _mode=$1 _p=$2 _c=$(cluster "$2") _id=${2##*/}
  _freqs=$(all "$_p/scaling_available_frequencies"); _lo=$(min_of "$_freqs"); [ -n "$_lo" ] || _lo=$(rd "$_p/cpuinfo_min_freq"); [ -n "$_lo" ] || _lo=$(rd "$_p/scaling_min_freq")
  _hi=$(max_of "$_freqs"); [ -n "$_hi" ] || _hi=$(rd "$_p/cpuinfo_max_freq"); [ -n "$_hi" ] || _hi=$(rd "$_p/scaling_max_freq")
  case "$_lo:$_hi" in *[!0-9:]*) echo "CPU|$_id|$_c|ERROR|limits-unavailable"; return 1;; esac
  _target=$(cpu_targets "$_mode" "$_c"); [ "$_target" = MAX ] && _target=$_hi
  if [ -n "$(min_of "$_freqs")" ]; then
    _max=$(pick_down "$_freqs" "$_target"); [ -n "$_max" ] || _max=$_hi
    [ "$_max" -gt "$_hi" ] 2>/dev/null && _max=$_hi
    [ "$_max" -lt "$_lo" ] 2>/dev/null && _max=$_lo
    _min=$_lo; _opp_note=OPP-validated
  else
    # Without an OPP table, keep the kernel's already-active limits unchanged.
    _min=$(rd "$_p/scaling_min_freq"); _max=$(rd "$_p/scaling_max_freq")
    case "$_min:$_max" in *[!0-9:]*) echo "CPU|$_id|$_c|ERROR|current-limits-unavailable"; return 1;; esac
    _opp_note=OPP-table-unavailable-kept-current-limits
    # Never leave a policy pinned (min >= max): release the floor to the hardware
    # minimum (cpuinfo_min_freq) when that value is valid and strictly below max.
    if [ "$_min" -ge "$_max" ] 2>/dev/null; then
      _hwmin=$(rd "$_p/cpuinfo_min_freq")
      case "$_hwmin" in ''|*[!0-9]*) ;; *) [ "$_hwmin" -gt 0 ] && [ "$_hwmin" -lt "$_max" ] && { _min=$_hwmin; _opp_note=OPP-table-unavailable-released-pinned-floor; };; esac
    fi
  fi
  _want=$(cpu_gov_want "$_mode"); _agov=$(rd "$_p/scaling_governor"); _av=$(all "$_p/scaling_available_governors")
  choose_gov "$_want" "$_av" AUTO; _gov=$GOV_SELECTED; _gnote=$GOV_NOTE
  [ -n "$_gov" ] || { echo "CPU|$_id|$_c|${_agov:-N/A}|ERROR|$_gnote;available=${_av:-unknown}"; return 1; }
  _ok=1
  _curmin=$(rd "$_p/scaling_min_freq"); _curmax=$(rd "$_p/scaling_max_freq")
  # Manual ownership: a node owned by a Manual profile is never written (write_node_retry
  # skips it). Build the EXPECTED end state from the live value of such a node, otherwise the
  # final readback compares against a value we deliberately did not write, the policy is
  # reported failed, rolled back (undoing the min/governor that WERE applied) and, when every
  # policy is Manual-owned, the whole mode apply fails.
  _kept=
  if node_manual "$_p/scaling_min_freq" && [ -n "$_curmin" ]; then _min=$_curmin; _kept="$_kept min"; fi
  if node_manual "$_p/scaling_max_freq" && [ -n "$_curmax" ]; then _max=$_curmax; _kept="$_kept max"; fi
  # A Manual floor above this mode's ceiling raises the ceiling to it; never write min > max.
  if [ "$_min" -gt "$_max" ] 2>/dev/null && ! node_manual "$_p/scaling_max_freq"; then _max=$_min; _kept="$_kept max-raised-to-manual-min"; fi
  if node_manual "$_p/scaling_governor" && [ -n "$_agov" ]; then _gov=$_agov; _kept="$_kept governor"; fi
  echo "GOV_SELECT|cpu|$_id|want=$_want|selected=$_gov|reason=$_gnote"
  # Lower floor first when switching from a higher minimum; otherwise max first.
  if [ "${_curmin:-0}" -gt "$_max" ] 2>/dev/null; then
    write_node_retry "$_p/scaling_min_freq" "$_min" 3 || _ok=0
    write_node_retry "$_p/scaling_max_freq" "$_max" 3 || _ok=0
  else
    write_node_retry "$_p/scaling_max_freq" "$_max" 3 || _ok=0
    write_node_retry "$_p/scaling_min_freq" "$_min" 3 || _ok=0
  fi
  [ -n "$_gov" ] && [ "$_agov" = "$_gov" ] || { [ -n "$_gov" ] && write_node_retry "$_p/scaling_governor" "$_gov" 3 || _ok=0; }
  if [ -e "$_p/schedhorizon/game_mode" ]; then
    if [ "$_mode" = gaming ] && [ "$_gov" = schedhorizon ]; then write_node "$_p/schedhorizon/game_mode" 1 || :
    else write_node "$_p/schedhorizon/game_mode" 0 || :; fi
  fi
  _amin=$(rd "$_p/scaling_min_freq"); _amax=$(rd "$_p/scaling_max_freq"); _agov=$(rd "$_p/scaling_governor"); _cur=$(rd "$_p/scaling_cur_freq")
  # Sysfs write return codes are not authoritative on every vendor cpufreq
  # driver: a store may report non-zero even though the requested state is
  # committed. Final readback is the transaction's source of truth.
  _ok=1
  [ "$_amin" = "$_min" ] && [ "$_amax" = "$_max" ] && [ "$_agov" = "$_gov" ] || _ok=0
  _note="$_gnote;$_opp_note;available-governors=${_av:-unknown};readback-verified"; [ "$_target" = "$_max" ] || _note="$_note;OPP-adjusted"; [ -z "$_kept" ] || _note="$_note;manual-owned-kept:${_kept# }"
  { [ "$_amin" = "$_min" ] && [ "$_amax" = "$_max" ] && [ "$_agov" = "$_gov" ]; } || _note="$_note;kernel-limited-or-write-denied"
  if [ "$_ok" = 1 ] && { [ "$_mode" = battery ] || [ "$_mode" = gaming ]; } && ! node_manual "$_p/scaling_max_freq"; then
    rog_lock_node "$_p/scaling_max_freq"
  fi
  echo "CPU|$_id|$_c|${_agov:-N/A}|${_amin:-0}|${_amax:-0}|${_cur:-0}|$_gov|$_min|$_max|$_note"
  [ "$_ok" = 1 ]
}
gpu_node() { for _p in "$SYS/class/kgsl/kgsl-3d0/devfreq" "$SYS/class/devfreq"/*; do [ -d "$_p" ] || continue; [ -r "$_p/governor" ] && [ -r "$_p/min_freq" ] && [ -r "$_p/max_freq" ] || continue; _n=$(rd "$_p/name"); case "$_p:$_n" in *busmon*|*bus-*|*ufs*|*memlat*) continue;; esac; case "$_p:$_n" in *kgsl-3d0*|*gpu*|*GPU*|*adreno*|*mali*) echo "$_p"; return 0;; esac; done; return 1; }
gpu_gov_want() { case "$1" in battery) echo powersave;; *) echo msm-adreno-tz;; esac; }
# GPU minimum is always the lowest OPP detected from this kernel. Only the
# mode ceiling varies; Gaming deliberately uses the kernel's highest OPP.
gpu_max_target() { case "$1" in battery) echo 427000000;; balance) echo 585000000;; gaming) echo MAX;; esac; }
# KGSL on this kernel can refuse a direct powersave -> msm-adreno-tz attach
# (EINVAL, readback timeout). Step through a driver-accepted intermediate
# governor and retry the target once. If the target still fails, the caller
# reports it and the GPU snapshot is restored; CPU policies are untouched.
gpu_attach_governor() {
  _ga_f=$1 _ga_v=$2 _ga_av=$3
  write_gpu_governor_wait "$_ga_f" "$_ga_v" && return 0
  [ "$(rd "$_ga_f")" = powersave ] || return 1
  for _ga_mid in performance simple_ondemand; do
    case " $_ga_av " in *" $_ga_mid "*) ;; *) continue;; esac
    sleep 2
    write_gpu_governor_wait "$_ga_f" "$_ga_mid" || continue
    echo "ATTACH|gpu-governor|via=$_ga_mid"
    sleep 2
    write_gpu_governor_wait "$_ga_f" "$_ga_v" && return 0
    return 1
  done
  return 1
}
# Entering powersave from msm-adreno-tz is rejected directly (EINVAL) on this
# kernel, but tz -> performance -> powersave is accepted. Try direct first.
gpu_enter_powersave() {
  _ep_f=$1 _ep_av=$2 _ep_try=0
  # Observed on-device: powersave writes are accepted only intermittently
  # (EINVAL on some attempts, success on a later one). Retry with settle pauses.
  while [ "$_ep_try" -lt 3 ]; do
    _ep_try=$((_ep_try + 1))
    write_gpu_governor_wait "$_ep_f" powersave && return 0
    sleep 2
  done
  case " $_ep_av " in *" performance "*) ;; *) return 1;; esac
  write_gpu_governor_wait "$_ep_f" performance || return 1
  echo "ATTACH|gpu-governor|via=performance|to=powersave"
  sleep 2
  _ep_try=0
  while [ "$_ep_try" -lt 3 ]; do
    _ep_try=$((_ep_try + 1))
    write_gpu_governor_wait "$_ep_f" powersave && return 0
    sleep 2
  done
  return 1
}
apply_gpu() {
  _mode=$1; _g=$(gpu_node) || { echo 'GPU|none|N/A|0|0|0|N/A|GPU-interface-unavailable'; return 1; }
  _wantmax=$(gpu_max_target "$_mode")
  _freqs=$(all "$_g/available_frequencies"); [ -n "$_freqs" ] || _freqs=$(all "${_g%/devfreq}/gpu_available_frequencies"); [ -n "$_freqs" ] || _freqs=$(all "${_g%/devfreq}/available_frequencies")
  _lo=$(min_of "$_freqs"); _hi=$(max_of "$_freqs"); _wantmin=$_lo
  [ "$_wantmax" = MAX ] && _wantmax=$_hi
  case "$_lo:$_hi" in *[!0-9:]*) echo 'GPU|none|N/A|0|0|0|N/A|GPU-OPP-table-unavailable'; return 1;; esac
  _min=$_lo
  _max=$(pick_down "$_freqs" "$_wantmax"); [ -n "$_max" ] || _max=$_hi
  [ "$_min" -lt "$_lo" ] 2>/dev/null && _min=$_lo; [ "$_max" -gt "$_hi" ] 2>/dev/null && _max=$_hi
  [ "$_min" -gt "$_max" ] 2>/dev/null && _min=$_max
  _want=$(gpu_gov_want "$_mode"); _agov=$(rd "$_g/governor"); _av=$(all "$_g/available_governors")
  choose_gov "$_want" "$_av" ""; _gov=$GOV_SELECTED; _gnote=$GOV_NOTE
  echo "GOV_SELECT|gpu|${_g##*/}|want=$_want|selected=${_gov:-NONE}|reason=$_gnote"
  _curmin=$(rd "$_g/min_freq"); _curmax=$(rd "$_g/max_freq")
  # Battery is intentionally strict: a driver-managed msm-adreno-tz governor
  # is acceptable for Balance/Gaming, but must never masquerade as Battery's
  # requested powersave governor. Fail before touching GPU limits if absent.
  if [ -z "$_gov" ]; then
    echo "GPU|${_g#"$SYS"}|${_agov:-N/A}|${_curmin:-0}|${_curmax:-0}|$(rd "$_g/cur_freq")|$_want|$_min|$_max|ERROR|required-governor-unavailable;available=${_av:-unknown};current=${_agov:-unknown}"
    return 1
  fi
  _ok=1
  # KGSL vayu has direction-sensitive governor attachment constraints:
  # - entering powersave must happen BEFORE lowering max_freq (585 -> 427 MHz)
  # - leaving powersave for msm-adreno-tz must happen AFTER raising max_freq
  #   to the destination ceiling. Manual sysfs tests confirmed both paths.
  # Keep a single governor store and verify its readback before continuing.
  if [ "$_gov" = powersave ]; then
    if [ "$_agov" != "$_gov" ]; then
      # On-device tests: lowering max_freq under msm-adreno-tz is accepted, and
      # tz -> performance -> powersave is accepted at 427 MHz. Lower the ceiling first.
      write_gpu_node_retry "$_g/max_freq" "$_max" 3 >/dev/null 2>&1 || :
      if ! gpu_enter_powersave "$_g/governor" "$_av"; then
        _aftergov=$(rd "$_g/governor")
        # Some vayu KGSL builds advertise powersave but reject attaching it
        # with EINVAL. If the already-active msm-adreno-tz remains attached,
        # retain that driver-managed governor and apply Battery's lower OPP
        # ceiling instead of aborting the complete CPU/GPU mode transaction.
        # Never claim powersave: final readback below verifies the fallback.
        case " $_av " in
          *" msm-adreno-tz "*)
            if [ "$_aftergov" = "msm-adreno-tz" ]; then
              _gov=msm-adreno-tz
              _gnote="$_gnote;fallback=msm-adreno-tz;reason=powersave-attach-rejected;store-result=${GW_WRITE_RC:-unknown};store-error=${GW_WRITE_ERROR:-none}"
            else
              echo "GPU|${_g#"$SYS"}|${_aftergov:-N/A}|${_curmin:-0}|${_curmax:-0}|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|governor-switch-readback-timeout-5s;previous=$_agov;store-result=${GW_WRITE_RC:-unknown};store-error=${GW_WRITE_ERROR:-none};available=${_av:-unknown}"
              return 1
            fi
            ;;
          *)
            echo "GPU|${_g#"$SYS"}|${_aftergov:-N/A}|${_curmin:-0}|${_curmax:-0}|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|governor-switch-readback-timeout-5s;previous=$_agov;store-result=${GW_WRITE_RC:-unknown};store-error=${GW_WRITE_ERROR:-none};available=${_av:-unknown}"
            return 1
            ;;
        esac
      fi
    fi
    if ! write_gpu_node_retry "$_g/max_freq" "$_max" 3; then
      echo "GPU|${_g#"$SYS"}|$(rd "$_g/governor")|${_curmin:-0}|$(rd "$_g/max_freq")|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|max-frequency-write-or-readback-failed"
      return 1
    fi
  else
    # On-device test: powersave -> msm-adreno-tz is accepted at the current
    # 427 MHz ceiling, but rejected with EINVAL after max_freq is raised first.
    # So leave powersave first, then raise the ceiling to the mode target.
    if [ "$_agov" = powersave ] && [ "$_agov" != "$_gov" ]; then
      if ! gpu_attach_governor "$_g/governor" "$_gov" "$_av"; then
        _aftergov=$(rd "$_g/governor")
        echo "GPU|${_g#"$SYS"}|${_aftergov:-N/A}|${_curmin:-0}|$(rd "$_g/max_freq")|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|governor-switch-readback-timeout-5s;previous=$_agov;store-result=${GW_WRITE_RC:-unknown};store-error=${GW_WRITE_ERROR:-none};available=${_av:-unknown}"
        return 1
      fi
      _agov=$_gov
    fi
    if ! write_gpu_node_retry "$_g/max_freq" "$_max" 3; then
      echo "GPU|${_g#"$SYS"}|$_agov|${_curmin:-0}|${_curmax:-0}|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|max-frequency-write-or-readback-failed"
      return 1
    fi
    if [ "$_agov" != "$_gov" ]; then
      if ! gpu_attach_governor "$_g/governor" "$_gov" "$_av"; then
        _aftergov=$(rd "$_g/governor")
        echo "GPU|${_g#"$SYS"}|${_aftergov:-N/A}|${_curmin:-0}|$(rd "$_g/max_freq")|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|governor-switch-readback-timeout-5s;previous=$_agov;store-result=${GW_WRITE_RC:-unknown};store-error=${GW_WRITE_ERROR:-none};available=${_av:-unknown}"
        return 1
      fi
    fi
  fi
  if ! write_gpu_node_retry "$_g/min_freq" "$_min" 3; then
    echo "GPU|${_g#"$SYS"}|$(rd "$_g/governor")|$(rd "$_g/min_freq")|$(rd "$_g/max_freq")|$(rd "$_g/cur_freq")|$_gov|$_min|$_max|ERROR|min-frequency-write-or-readback-failed"
    return 1
  fi
  _amin=$(rd "$_g/min_freq"); _amax=$(rd "$_g/max_freq"); _agov=$(rd "$_g/governor"); _cur=$(rd "$_g/cur_freq")
  # Validate the final driver state, not intermediate sysfs write return codes.
  _ok=1
  if [ "$_gov" = "msm-adreno-tz" ] && [ "$_mode" != battery ]; then
    # msm-adreno-tz is a runtime governor in Balance/Gaming: accept driver-managed OPP changes.
    # Do not treat a valid live min/max adjustment as a failed preset and roll
    # back the whole CPU/GPU transaction. The values must remain numeric OPPs
    # and preserve min <= max; governor identity must still match.
    case "$_amin:$_amax" in ''|*[!0-9:]*) _ok=0;; esac
    opp_has "$_freqs" "$_amin" || _ok=0
    opp_has "$_freqs" "$_amax" || _ok=0
    [ "$_amin" -le "$_amax" ] 2>/dev/null || _ok=0
    [ "$_agov" = "$_gov" ] || _ok=0
    _note="$_gnote;driver-managed-dynamic-OPP;available-governors=${_av:-unknown}"
  else
    [ "$_amin" = "$_min" ] && [ "$_amax" = "$_max" ] && [ "$_agov" = "$_gov" ] || _ok=0
    _note="$_gnote;available-governors=${_av:-unknown}"
    { [ "$_amin" = "$_min" ] && [ "$_amax" = "$_max" ] && [ "$_agov" = "$_gov" ]; } || _note="$_note;kernel-limited-or-write-denied"
  fi
  [ "$_min" = "$_lo" ] || _note="$_note;minimum-not-lowest-OPP"
  [ "$_wantmax" = "$_max" ] || _note="$_note;OPP-adjusted-max"
  _pwr=$(rd "${_g%/devfreq}/default_pwrlevel"); [ -n "$_pwr" ] || _pwr=N/A
  if [ "$_ok" = 1 ] && { [ "$_mode" = battery ] || [ "$_mode" = gaming ]; }; then
    rog_lock_node "$_g/max_freq"
  fi
  echo "GPU|${_g#"$SYS"}|${_agov:-N/A}|${_amin:-0}|${_amax:-0}|${_cur:-0}|$_gov|$_min|$_max|$_note|$_pwr"
  [ "$_ok" = 1 ]
}

# CPU input boost is optional and mapped through this kernel's OPP tables.
# Keep the legacy intent: Battery/Balance boost one LITTLE core; Gaming boosts
# LITTLE cores plus the first BIG core. Missing cpu_boost nodes are harmless.
expand_cpus() {
  printf '%s\n' "$1" | awk '{
    for (x=1; x<=NF; x++) { n=split($x,a,","); for(j=1;j<=n;j++) {
      if (a[j] ~ /^[0-9]+-[0-9]+$/) { split(a[j],r,"-"); for(k=r[1];k<=r[2];k++) print k }
      else if (a[j] ~ /^[0-9]+$/) print a[j]
    }}
  }'
}
apply_boost() {
  _mode=$1; _node="$SYS/module/cpu_boost/parameters/input_boost_freq"
  [ -e "$_node" ] || { echo 'BOOST|kernel-managed|cpu_boost-unavailable'; return 0; }
  case "$_mode" in battery) _ms=0;; balance) _ms=120;; gaming) _ms=150;; esac
  _map= _little_first= _big_first= _badopp=0
  for _p in $(policies); do
    _c=$(cluster "$_p"); _cpus=$(expand_cpus "$(rd "$_p/related_cpus")")
    for _cpu in $_cpus; do
      case "$_c" in LITTLE) [ -n "$_little_first" ] || _little_first=$_cpu;; BIG) [ -n "$_big_first" ] || _big_first=$_cpu;; esac
    done
  done
  for _p in $(policies); do
    _c=$(cluster "$_p"); _freqs=$(all "$_p/scaling_available_frequencies")
    case "$_mode:$_c" in
      battery:*) _boost_target=0;;
      balance:LITTLE) _boost_target=1305600;;
      gaming:LITTLE) _boost_target=1305600;;
      gaming:BIG) _boost_target=1401600;;
      *) _boost_target=0;;
    esac
    if [ "$_boost_target" -gt 0 ] 2>/dev/null; then
      _boost=$(pick_down "$_freqs" "$_boost_target"); [ -n "$_boost" ] || _badopp=1
    else _boost=0; fi
    for _cpu in $(expand_cpus "$(rd "$_p/related_cpus")"); do
      _value=0
      case "$_mode:$_c:$_cpu" in
        balance:LITTLE:"$_little_first") _value=$_boost;;
        gaming:LITTLE:*) _value=$_boost;;
        gaming:BIG:"$_big_first") _value=$_boost;;
      esac
      _map="$_map${_map:+ }$_cpu:$_value"
    done
  done
  [ "$_badopp" = 0 ] || { echo 'BOOST|kernel-managed|boost-opp-unavailable'; return 0; }
  _oldmap=$(rd "$_node"); _ok=1
  rog_track_before "$_node" || _ok=0
  if [ "$_ok" = 1 ] && [ -w "$_node" ]; then
    { printf '%s' "$_map" > "$_node"; } 2>/dev/null || _ok=0
    _read=$(cat "$_node" 2>/dev/null | tr -s ' ' | sed 's/^ //;s/ $//')
    [ "$_read" = "$_map" ] || _ok=0
    [ "$_ok" = 1 ] && rog_track_after "$_node" || :
  else _ok=0; fi
  _msnode="$SYS/module/cpu_boost/parameters/input_boost_ms"; _oldms=$(rd "$_msnode")
  if [ -e "$_msnode" ]; then write_node "$_msnode" "$_ms" || _ok=0; fi
  if [ "$_ok" = 1 ]; then
    if [ -e "$_msnode" ]; then echo "BOOST|applied|${_ms}ms"; else echo 'BOOST|applied|duration-kernel-managed'; fi
  else
    [ -n "$_oldmap" ] && printf '%s' "$_oldmap" > "$_node" 2>/dev/null
    [ -e "$_msnode" ] && [ -n "$_oldms" ] && printf '%s' "$_oldms" > "$_msnode" 2>/dev/null
    echo 'BOOST|limited|input_boost-write-failed'
  fi
}
snapshot_all() {
  _snap=$1; : > "$_snap" || return 1
  _count=0
  for _p in $(policies); do
    for _n in scaling_min_freq scaling_max_freq scaling_governor; do
      [ -e "$_p/$_n" ] && [ -r "$_p/$_n" ] || { echo "ERR|cpu_node_unavailable|$_p/$_n"; return 1; }
    done
    _mn=$(rd "$_p/scaling_min_freq"); _mx=$(rd "$_p/scaling_max_freq"); _gv=$(rd "$_p/scaling_governor")
    case "$_mn:$_mx" in *[!0-9:]*) echo "ERR|cpu_limits_invalid|$_p"; return 1;; esac
    [ -n "$_gv" ] || { echo "ERR|cpu_governor_unavailable|$_p"; return 1; }
    printf 'CPU|%s|%s|%s|%s\n' "$_p" "$_mn" "$_mx" "$_gv" >> "$_snap"
    if [ -e "$_p/schedhorizon/game_mode" ] && [ -r "$_p/schedhorizon/game_mode" ]; then
      _gm=$(rd "$_p/schedhorizon/game_mode"); [ -n "$_gm" ] && printf 'NODE|%s|%s\n' "$_p/schedhorizon/game_mode" "$_gm" >> "$_snap"
    fi
    _count=$((_count+1))
  done
  [ "$_count" -gt 0 ] || { echo 'ERR|no_cpu_policies'; return 1; }
  _g=$(gpu_node) || { echo 'ERR|gpu_interface_unsupported'; return 1; }
  for _n in min_freq max_freq governor; do
    [ -e "$_g/$_n" ] && [ -r "$_g/$_n" ] || { echo "ERR|gpu_node_unavailable|$_g/$_n"; return 1; }
  done
  _mn=$(rd "$_g/min_freq"); _mx=$(rd "$_g/max_freq"); _gv=$(rd "$_g/governor")
  _freq=$(all "$_g/available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_g%/devfreq}/gpu_available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_g%/devfreq}/available_frequencies")
  case "$_mn:$_mx" in *[!0-9:]*) echo 'ERR|gpu_limits_invalid'; return 1;; esac
  [ -n "$_gv" ] && [ -n "$(min_of "$_freq")" ] || { echo 'ERR|gpu_governor_or_opp_unavailable'; return 1; }
  printf 'GPU|%s|%s|%s|%s\n' "$_g" "$_mn" "$_mx" "$_gv" >> "$_snap"
}
rollback_all() {
  _snap=$1; _bad=0
  rog_unlock_all
  while IFS='|' read -r _type _path _oldmin _oldmax _oldgov; do
    case "$_type" in
      CPU)
        _freq=$(all "$_path/scaling_available_frequencies"); _low=$(min_of "$_freq"); [ -n "$_low" ] || _low=$(rd "$_path/cpuinfo_min_freq"); [ -n "$_low" ] || _low=$_oldmin
        write_node_retry "$_path/scaling_min_freq" "$_low" 3 || _bad=1
        write_node_retry "$_path/scaling_max_freq" "$_oldmax" 3 || _bad=1
        write_node_retry "$_path/scaling_min_freq" "$_oldmin" 3 || _bad=1
        write_node_retry "$_path/scaling_governor" "$_oldgov" 3 || _bad=1
        [ "$(rd "$_path/scaling_min_freq")" = "$_oldmin" ] && [ "$(rd "$_path/scaling_max_freq")" = "$_oldmax" ] && [ "$(rd "$_path/scaling_governor")" = "$_oldgov" ] || _bad=1
        ;;
      GPU)
        _freq=$(all "$_path/available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_path%/devfreq}/gpu_available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_path%/devfreq}/available_frequencies"); _low=$(min_of "$_freq"); [ -n "$_low" ] || _low=$_oldmin
        _nowgov=$(rd "$_path/governor"); _nowmax=$(rd "$_path/max_freq")
        # Restore KGSL using the same direction-aware ordering as apply_gpu:
        # enter powersave before lowering the ceiling; leave powersave only
        # after the old ceiling has been raised. Never issue duplicate stores.
        if [ "$_oldgov" = powersave ]; then
          write_gpu_governor_wait "$_path/governor" "$_oldgov" || _bad=1
          write_gpu_node_retry "$_path/max_freq" "$_oldmax" 3 || _bad=1
        else
          write_gpu_node_retry "$_path/max_freq" "$_oldmax" 3 || _bad=1
          write_gpu_governor_wait "$_path/governor" "$_oldgov" || _bad=1
        fi
        write_gpu_node_retry "$_path/min_freq" "$_oldmin" 3 || _bad=1
        [ "$(rd "$_path/min_freq")" = "$_oldmin" ] && [ "$(rd "$_path/max_freq")" = "$_oldmax" ] && [ "$(rd "$_path/governor")" = "$_oldgov" ] || _bad=1
        ;;
      NODE) write_node "$_path" "$_oldmin" || _bad=1 ;;
    esac
  done < "$_snap"
  [ "$_bad" = 0 ]
}
rollback_cpu_policy() {
  _rp=$1 _snap=$2
  _saved=$(awk -F'|' -v p="$_rp" '$1=="CPU" && $2==p {print $3 "|" $4 "|" $5; exit}' "$_snap")
  [ -n "$_saved" ] || return 1
  IFS='|' read -r _oldmin _oldmax _oldgov <<EOF_SAVED
$_saved
EOF_SAVED
  _freq=$(all "$_rp/scaling_available_frequencies"); _low=$(min_of "$_freq"); [ -n "$_low" ] || _low=$(rd "$_rp/cpuinfo_min_freq"); [ -n "$_low" ] || _low=$_oldmin
  _bad=0
  write_node_retry "$_rp/scaling_min_freq" "$_low" 3 || _bad=1
  write_node_retry "$_rp/scaling_max_freq" "$_oldmax" 3 || _bad=1
  write_node_retry "$_rp/scaling_min_freq" "$_oldmin" 3 || _bad=1
  write_node_retry "$_rp/scaling_governor" "$_oldgov" 3 || _bad=1
  [ "$(rd "$_rp/scaling_min_freq")" = "$_oldmin" ] && [ "$(rd "$_rp/scaling_max_freq")" = "$_oldmax" ] && [ "$(rd "$_rp/scaling_governor")" = "$_oldgov" ] || _bad=1
  while IFS='|' read -r _type _path _value; do
    [ "$_type" = NODE ] && case "$_path" in "$_rp"/*) write_node_retry "$_path" "$_value" 3 || _bad=1;; esac
  done < "$_snap"
  [ "$_bad" = 0 ]
}
apply_mode() {
  _mode=$1; valid_mode "$_mode" || { echo 'ERR|bad_mode'; return 1; }
  rog_unlock_all
  echo "ENGINE|ROG-K-preset|2.32.47|schema=14|rog-3mode-lock-battery-powersave-rejection-safe-adreno-tz-fallback"
  _snap="${TMPDIR:-/dev}/rog_preset_snapshot_$$"
  snapshot_all "$_snap" || { _rc=$?; rm -f "$_snap"; return "$_rc"; }
  _cpu_total=0 _cpu_ok=0 _cpu_failed=0 _restore_failed=0
  for _p in $(policies); do
    _cpu_total=$((_cpu_total + 1))
    if apply_cpu "$_mode" "$_p"; then
      _cpu_ok=$((_cpu_ok + 1))
    else
      _cpu_failed=$((_cpu_failed + 1))
      echo "LIMITED|CPU|${_p##*/}|apply-failed;restoring-policy-snapshot"
      rollback_cpu_policy "$_p" "$_snap" || _restore_failed=1
    fi
  done
  if ! apply_gpu "$_mode"; then _gpu_failed=1; else _gpu_failed=0; fi
  # GPU is required for a mode commit. At least one CPU policy must also be
  # verified; a failed CPU policy is isolated and restored, not allowed to
  # erase successful sibling policies.
  # GPU governor/OPP attach can be rejected by some KGSL builds (EINVAL with
  # readback timeout). That must not discard verified CPU policies: restore only
  # the GPU snapshot lines and report the mode as partial with gpu=skipped.
  _gpu_state=verified
  if [ "$_gpu_failed" = 1 ]; then
    _gpu_state=skipped
    if [ "$_cpu_ok" -gt 0 ] && [ "$_restore_failed" = 0 ]; then
      grep '^GPU|' "$_snap" > "$_snap.gpu" 2>/dev/null
      if rollback_all "$_snap.gpu"; then echo "ROLLBACK|gpu-only|$_mode"; else _restore_failed=1; echo "ROLLBACK|gpu-only-failed|$_mode"; fi
      rm -f "$_snap.gpu"
    fi
  fi
  if [ "$_cpu_ok" -eq 0 ] || [ "$_restore_failed" = 1 ]; then
    if rollback_all "$_snap"; then echo "ROLLBACK|complete|$_mode"; else echo "ROLLBACK|failed|$_mode"; fi
    rm -f "$_snap"
    echo "ERR|adaptive_preset_failed|$_mode|cpu=$_cpu_ok/$_cpu_total|gpu=$_gpu_state"
    return 1
  fi
  # CPU Boost is optional and deliberately excluded from the CPU/GPU transaction.
  apply_boost "$_mode"
  rm -f "$_snap"
  if [ "$_cpu_failed" -gt 0 ] || [ "$_gpu_state" = skipped ]; then
    echo "STATUS|LIMITED|cpu=$_cpu_ok/$_cpu_total|failed_policies=$_cpu_failed|gpu=$_gpu_state"
    echo "OK|applied_partial|adaptive|$_mode|cpu=$_cpu_ok/$_cpu_total|gpu=$_gpu_state"
  else
    echo "OK|applied|adaptive|$_mode"
  fi
  return 0
}
detect_mode() {
  _mode=$1; valid_mode "$_mode" || _mode=balance
  echo "MODE|$_mode"
  for _p in $(policies); do
    _id=${_p##*/}; _c=$(cluster "$_p"); _ag=$(rd "$_p/scaling_governor"); _mn=$(rd "$_p/scaling_min_freq"); _mx=$(rd "$_p/scaling_max_freq"); _cu=$(rd "$_p/scaling_cur_freq"); _freq=$(all "$_p/scaling_available_frequencies"); _target=$(cpu_targets "$_mode" "$_c"); [ "$_target" = MAX ] && _target=$(max_of "$_freq"); [ -n "$_target" ] || _target=$(rd "$_p/cpuinfo_max_freq"); _want=$(cpu_gov_want "$_mode"); _av=$(all "$_p/scaling_available_governors"); choose_gov "$_want" "$_av" AUTO; _gov=$GOV_SELECTED; _gp_note=$GOV_NOTE; _min=$(min_of "$_freq"); [ -n "$_min" ] || _min=$(rd "$_p/cpuinfo_min_freq"); [ -n "$_min" ] || _min=$_mn; _max=$(pick_down "$_freq" "$_target"); [ -n "$_max" ] || _max=$_target; _note=$_gp_note; [ "$_target" = "$_max" ] || _note="$_note;OPP-adjusted"; echo "CPU|$_id|$_c|${_ag:-N/A}|${_mn:-0}|${_mx:-0}|${_cu:-0}|$_gov|${_min:-0}|${_max:-0}|$_note"
  done
  _g=$(gpu_node)
  if [ -n "$_g" ]; then
    _wantmax=$(gpu_max_target "$_mode")
    _freq=$(all "$_g/available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_g%/devfreq}/gpu_available_frequencies"); [ -n "$_freq" ] || _freq=$(all "${_g%/devfreq}/available_frequencies")
    _mn=$(min_of "$_freq"); [ -n "$_mn" ] || _mn=$(rd "$_g/min_freq")
    [ "$_wantmax" = MAX ] && _wantmax=$(max_of "$_freq")
    _mx=$(pick_down "$_freq" "$_wantmax"); [ -n "$_mx" ] || _mx=$(rd "$_g/max_freq")
    _ag=$(rd "$_g/governor"); _av=$(all "$_g/available_governors"); _want=$(gpu_gov_want "$_mode")
    choose_gov "$_want" "$_av" ""; _det_gov=$GOV_SELECTED; _note=$GOV_NOTE
    # On vayu, KGSL may advertise powersave but reject attaching it (EINVAL).
    # Report the already-active msm-adreno-tz as the verified Battery fallback
    # only when the Battery ceiling itself is currently read back. The ceiling may be the OPP picked at or below
    # the requested value (OPP-adjusted); a value above the request is accepted only when it is the lowest OPP.
    if [ "$_mode" = battery ] && [ "$_ag" = msm-adreno-tz ] && [ "$(rd "$_g/max_freq")" = "$_mx" ] && { [ "$_mx" -le "$_wantmax" ] 2>/dev/null || [ "$_mx" = "$_mn" ]; }; then
      _det_gov=msm-adreno-tz
      _note="fallback:powersave-rejected;Battery-ceiling-readback-verified"
    fi
    [ "$_wantmax" = "$_mx" ] || _note="$_note;OPP-adjusted-max"
    echo "GPU|${_g#"$SYS"}|${_ag:-N/A}|$(rd "$_g/min_freq")|$(rd "$_g/max_freq")|$(rd "$_g/cur_freq")|${_det_gov:-N/A}|${_mn:-0}|${_mx:-0}|$_note|$(rd "${_g%/devfreq}/default_pwrlevel")"
  else
    echo 'GPU|none|N/A|0|0|0|N/A|0|0|GPU-interface-unavailable|N/A'
  fi
}
case "$1" in
  apply) apply_mode "$2" ;;
  detect) detect_mode "$2" ;;
  *) echo 'ERR|bad_command'; exit 1;;
esac
