#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# Kynos88 - Legacy Manual CPU/GPU Tuning Engine (not used by adaptive presets)
# Per-mode profiles; dynamic CPU policy and GPU-node discovery.
MODDIR=${0%/*}; [ "$MODDIR" = "$0" ] && MODDIR=.
SYS=${TUNE_SYS_ROOT:-/sys}
DATA=${ANYMORE_DATA:-$MODDIR/config}
TDIR="$DATA/tuning"
CR=$(printf '\r')
mkdir -p "$TDIR" 2>/dev/null
rd() { [ -r "$1" ] || return 0; IFS= read -r _v < "$1" 2>/dev/null; _v=${_v%"$CR"}; printf '%s' "$_v"; }
# Read complete sysfs lists: several GPU/CPU drivers expose OPPs over multiple lines.
read_all() { [ -r "$1" ] || return 0; tr '\r\n\t' '   ' < "$1" 2>/dev/null | sed 's/[ ][ ]*/ /g; s/^ //; s/ $//'; }
opp_contains() { _list=$1 _want=$2; [ -n "$(printf '%s\n' "$_list" | tr ', ' '\n\n' | awk -v w="$_want" '$1 ~ /^[0-9]+$/ && $1==w {print 1; exit}')" ]; }
valid_mode() { case "$1" in gaming|balance|battery) return 0;; *) return 1;; esac; }
valid_num() { case "$1" in ''|*[!0-9]*) return 1;; esac; [ "$1" -gt 0 ] 2>/dev/null; }
valid_token() { case "$1" in ''|*[!A-Za-z0-9_.-]*) return 1;; esac; return 0; }
policies() {
  _ids=$(for p in "$SYS"/devices/system/cpu/cpufreq/policy[0-9]*; do [ -d "$p" ] && echo "${p##*policy}"; done | sort -n)
  _seen=" "
  for _id in $_ids; do
    _p="$SYS/devices/system/cpu/cpufreq/policy$_id"
    [ -d "$_p" ] || continue
    _rel=$(rd "$_p/related_cpus")
    [ -n "$_rel" ] || _rel=$(rd "$_p/affected_cpus")
    _key=$(printf '%s' "$_rel" | tr ', ' '--')
    if [ -n "$_key" ]; then
      case "$_seen" in *" $_key "*) continue;; esac
      _seen="$_seen$_key "
    fi
    echo "$_p"
  done
}
cluster_for_policy() {
  _target="$1"; set -- $(policies); _total=$#; _index=0; _last=0
  for _item in "$@"; do
    _index=$((_index + 1))
    [ "$_item" = "$_target" ] && break
  done
  case "$_total:$_index" in
    1:1|2:1|3:1|*:1) echo LITTLE ;;
    2:2|3:2) echo BIG ;;
    3:3) echo PRIME ;;
    *:*)
      [ "$_index" -eq "$_total" ] && echo PRIME || echo BIG
      ;;
  esac
}
gpu_node() {
  for p in "$SYS/class/kgsl/kgsl-3d0/devfreq" "$SYS/class/devfreq"/*; do
    [ -d "$p" ] || continue
    [ -r "$p/governor" ] && [ -r "$p/min_freq" ] && [ -r "$p/max_freq" ] || continue
    n=$(rd "$p/name")
    case "$p:$n" in *busmon*|*bus-*|*ufs*|*memlat*) continue ;; esac
    case "$p" in *kgsl-3d0*|*gpu*|*adreno*|*mali*) echo "$p"; return 0;; esac
    case "$n" in *gpu*|*GPU*|*adreno*|*mali*|*kgsl-3d0*) echo "$p"; return 0;; esac
  done
  return 1
}
pwrlevel_choices() {
  _kgsl=$1 _current=$2
  [ -e "$_kgsl/default_pwrlevel" ] || return 0
  # num_pwrlevels is the authoritative count. max_pwrlevel can be a
  # runtime thermal cap, so it must not truncate the selectable OPP index list.
  _count=$(rd "$_kgsl/num_pwrlevels")
  case "$_count" in ''|*[!0-9]*|0)
    _count=
    ;;
  esac
  if [ -z "$_count" ]; then
    _last=$(rd "$_kgsl/max_pwrlevel")
    case "$_last" in ''|*[!0-9]*)
      _freqs=$(read_all "$_kgsl/devfreq/available_frequencies")
      [ -n "$_freqs" ] || _freqs=$(read_all "$_kgsl/gpu_available_frequencies")
      [ -n "$_freqs" ] || _freqs=$(read_all "$_kgsl/available_frequencies")
      _count=$(printf '%s\n' "$_freqs" | awk '{print NF}')
      case "$_count" in ''|*[!0-9]*|0) _count=;; *) _last=$((_count - 1));; esac
      ;;
    esac
    [ -n "$_count" ] || { case "$_last" in ''|*[!0-9]*) _last=$_current;; esac; }
  else
    _last=$((_count - 1))
  fi
  case "$_last" in ''|*[!0-9]*) return 0;; esac
  [ "$_last" -le 64 ] 2>/dev/null || return 0
  _i=0 _out=
  while [ "$_i" -le "$_last" ] 2>/dev/null; do
    _out="$_out${_out:+,}$_i"
    _i=$((_i + 1))
  done
  [ -n "$_out" ] && printf '%s' "$_out"
}

profile() { echo "$TDIR/$1.conf"; }
get_cpu_cfg() { awk -F= -v k="CPU_$1" '$1==k {print substr($0,index($0,"=")+1); exit}' "$(profile "$2")" 2>/dev/null; }
get_gpu_cfg() { sed -n 's/^GPU=//p' "$(profile "$1")" 2>/dev/null | head -n 1; }
thermal_hot() {
  # Only enabled, plausible CPU/GPU/SoC/skin sensors may hold a tuning request.
  # Ignore disabled zones and vendor sentinel values (e.g. 274000 / -274000).
  for _z in "$SYS"/class/thermal/thermal_zone*; do
    [ -r "$_z/temp" ] || continue
    _mode=$(rd "$_z/mode")
    [ -z "$_mode" ] || [ "$_mode" = enabled ] || continue
    _type=$(rd "$_z/type" | tr 'A-Z' 'a-z')
    case "$_type" in *cpu*|*gpu*|*soc*|*skin*|*tsens*|*thermal*) ;; *) continue;; esac
    _temp=$(rd "$_z/temp")
    case "$_temp" in ''|*[!0-9]*) continue;; esac
    [ "$_temp" -gt 0 ] 2>/dev/null && [ "$_temp" -lt 150000 ] 2>/dev/null || continue
    # Sysfs temperatures are normally millidegrees; accept centi/Celsius formats too.
    if [ "$_temp" -ge 65000 ] 2>/dev/null || { [ "$_temp" -ge 650 ] 2>/dev/null && [ "$_temp" -le 1000 ] 2>/dev/null; } || { [ "$_temp" -ge 65 ] 2>/dev/null && [ "$_temp" -lt 100 ] 2>/dev/null; }; then
      return 0
    fi
  done
  return 1
}
set_cfg() {
  _file=$1 _key=$2 _value=$3 _tmp="$_file.tmp.$$"
  [ -f "$_file" ] || : > "$_file"
  awk -F= -v k="$_key" '$1!=k {print}' "$_file" > "$_tmp" 2>/dev/null
  printf '%s=%s\n' "$_key" "$_value" >> "$_tmp"
  chmod 600 "$_tmp" 2>/dev/null
  mv "$_tmp" "$_file"
}
delete_cfg() {
  _file=$1 _key=$2 _tmp="$_file.tmp.$$"
  [ -f "$_file" ] || return 0
  awk -F= -v k="$_key" '$1!=k {print}' "$_file" > "$_tmp" 2>/dev/null || return 1
  if [ -s "$_tmp" ]; then chmod 600 "$_tmp" 2>/dev/null; mv "$_tmp" "$_file"; else rm -f "$_tmp" "$_file"; fi
}
backup_stale_profile() {
  _file=$1
  [ -f "$_file" ] || return 0
  [ -f "$_file.stale" ] || cp -p "$_file" "$_file.stale" 2>/dev/null
}
validate_cpu_cfg() {
  _policy=$1 _gov=$2 _min=$3 _max=$4
  _path="$SYS/devices/system/cpu/cpufreq/$_policy"
  [ -d "$_path" ] || { echo "ERR|policy_missing|$_policy"; return 1; }
  valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo "ERR|bad_values|$_policy"; return 1; }
  _avail=" $(read_all "$_path/scaling_available_governors") "
  if [ -n "$(printf '%s' "$_avail" | tr -d ' ')" ]; then
    case "$_avail" in *" $_gov "*) ;; *) echo "ERR|governor_unsupported|$_policy|$_gov"; return 1;; esac
  else
    [ "$_gov" = "$(rd "$_path/scaling_governor")" ] || { echo "ERR|governor_list_unavailable|$_policy"; return 1; }
  fi
  _lo=$(rd "$_path/cpuinfo_min_freq"); _hi=$(rd "$_path/cpuinfo_max_freq")
  valid_num "$_lo" && valid_num "$_hi" || { echo "ERR|limits_unavailable|$_policy"; return 1; }
  _freqs=$(read_all "$_path/scaling_available_frequencies")
  if [ -n "$_freqs" ]; then
    opp_contains "$_freqs" "$_min" && opp_contains "$_freqs" "$_max" || { echo "ERR|frequency_unsupported|$_policy|$_min|$_max"; return 1; }
  else
    [ "$_min" -ge "$_lo" ] 2>/dev/null && [ "$_max" -le "$_hi" ] 2>/dev/null || { echo "ERR|frequency_out_of_range|$_policy"; return 1; }
  fi
  valid_num "$_min" && valid_num "$_max" && [ "$_min" -le "$_max" ] || { echo "ERR|min_gt_max|$_policy"; return 1; }
  printf '%s|%s|%s' "$_gov" "$_min" "$_max"
}
validate_gpu_cfg() {
  _gov=$1 _min=$2 _max=$3 _pwr=$4 _pwr_set=${5:-0}
  _path=$(gpu_node) || { echo 'ERR|gpu_missing'; return 1; }
  valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo 'ERR|gpu_bad_values'; return 1; }
  _avail=" $(read_all "$_path/available_governors") "
  if [ -n "$(printf '%s' "$_avail" | tr -d ' ')" ]; then
    case "$_avail" in *" $_gov "*) ;; *) echo "ERR|gpu_governor_unsupported|$_gov"; return 1;; esac
  else
    [ "$_gov" = "$(rd "$_path/governor")" ] || { echo 'ERR|gpu_governor_list_unavailable'; return 1; }
  fi
  _table=$(read_all "$_path/available_frequencies"); _kgsl=${_path%/devfreq}
  [ -n "$_table" ] || _table=$(read_all "$_kgsl/gpu_available_frequencies")
  [ -n "$_table" ] || _table=$(read_all "$_kgsl/available_frequencies")
  if [ -n "$_table" ]; then
    opp_contains "$_table" "$_min" && opp_contains "$_table" "$_max" || { echo "ERR|gpu_frequency_unsupported|$_min|$_max"; return 1; }
  else
    _lo=$(rd "$_path/min_freq"); _hi=$(rd "$_path/max_freq")
    case "$_min:$_max:$_lo:$_hi" in *[!0-9:]*) echo 'ERR|gpu_limits_unavailable'; return 1;; esac
    [ "$_min" -ge "$_lo" ] 2>/dev/null && [ "$_max" -le "$_hi" ] 2>/dev/null || { echo 'ERR|gpu_opp_table_unavailable'; return 1; }
  fi
  valid_num "$_min" && valid_num "$_max" && [ "$_min" -le "$_max" ] || { echo 'ERR|gpu_min_gt_max'; return 1; }
  case "$_pwr_set" in 0|1) ;; *) echo 'ERR|gpu_bad_pwrlevel_flag'; return 1;; esac
  case "$_pwr" in ''|*[!0-9]*) _pwr=0;; esac
  if [ "$_pwr_set" = 1 ]; then
    [ -e "$_kgsl/default_pwrlevel" ] || { echo 'ERR|gpu_pwrlevel_unavailable'; return 1; }
    _choices=$(pwrlevel_choices "$_kgsl" "$(rd "$_kgsl/default_pwrlevel")")
    case ",$_choices," in *,"$_pwr",*) ;; *) echo "ERR|gpu_pwrlevel_unsupported|$_pwr|$_choices"; return 1;; esac
  fi
  printf '%s|%s|%s|%s|%s' "$_gov" "$_min" "$_max" "$_pwr" "$_pwr_set"
}

# For limits, round min UP and max DOWN to supported OPPs. This preserves
# the requested floor/ceiling instead of accidentally rounding max upward.
apply_cpu() {
  _mode=$1 _policy=$2 _cfg=$3
  IFS='|' read -r _gov _min _max _lock <<EOF_CFG
$_cfg
EOF_CFG
  _path="$SYS/devices/system/cpu/cpufreq/$_policy"
  [ -d "$_path" ] || { echo "ERR|policy_missing|$_policy"; return 1; }
  valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo "ERR|bad_values|$_policy"; return 1; }
  _avail=" $(read_all "$_path/scaling_available_governors") "
  if [ -n "$(printf '%s' "$_avail" | tr -d ' ')" ]; then
    case "$_avail" in *" $_gov "*) ;; *) echo "ERR|governor_unsupported|$_policy|$_gov"; return 1;; esac
  else
    [ "$_gov" = "$(rd "$_path/scaling_governor")" ] || { echo "ERR|governor_list_unavailable|$_policy"; return 1; }
  fi
  _lo=$(rd "$_path/cpuinfo_min_freq"); _hi=$(rd "$_path/cpuinfo_max_freq")
  [ -n "$_lo" ] || _lo=$(rd "$_path/scaling_min_freq"); [ -n "$_hi" ] || _hi=$(rd "$_path/scaling_max_freq")
  valid_num "$_lo" && valid_num "$_hi" || { echo "ERR|limits_unavailable|$_policy"; return 1; }
  _freqs=$(read_all "$_path/scaling_available_frequencies")
  if [ -n "$_freqs" ]; then
    opp_contains "$_freqs" "$_min" && opp_contains "$_freqs" "$_max" || { echo "ERR|frequency_unsupported|$_policy|$_min|$_max"; return 1; }
  else
    [ "$_min" -ge "$_lo" ] 2>/dev/null && [ "$_max" -le "$_hi" ] 2>/dev/null || { echo "ERR|frequency_out_of_range|$_policy"; return 1; }
  fi
  valid_num "$_min" && valid_num "$_max" || { echo "ERR|frequency_invalid|$_policy"; return 1; }
  [ "$_min" -le "$_max" ] || { echo "ERR|min_gt_max|$_policy"; return 1; }
  # Persist only exact OPP values accepted by the kernel; never rewrite user choices silently.
  [ "${TUNE_NO_SAVE:-0}" = "1" ] || set_cfg "$(profile "$_mode")" "CPU_$_policy" "$_gov|$_min|$_max|${_lock:-0}"
  _limited=0
  _curmax=$(rd "$_path/scaling_max_freq")
  if thermal_hot && [ "$_max" -gt "$_curmax" ] 2>/dev/null; then
    _max=$_curmax; [ "$_min" -le "$_max" ] 2>/dev/null || _min=$_max; _limited=1
  fi
  # A read-only governor must not block independent frequency tuning.
  # Avoid needless writes when the requested governor is already active.
  _gov_locked=0
  _ag=$(rd "$_path/scaling_governor")
  if [ "$_ag" != "$_gov" ]; then
    _perm=$(stat -c '%a' "$_path/scaling_governor" 2>/dev/null)
    case "$_perm" in *2*|*3*|*6*|*7*) _gov_can_write=1;; *) _gov_can_write=0;; esac
    if [ "$_gov_can_write" = "1" ]; then
      printf '%s\n' "$_gov" > "$_path/scaling_governor" 2>/dev/null || {
        _ag=$(rd "$_path/scaling_governor")
        [ "$_ag" = "$_gov" ] || { echo "ERR|write_governor|$_policy"; return 1; }
      }
      _ag=$(rd "$_path/scaling_governor")
      [ "$_ag" = "$_gov" ] || { echo "ERR|governor_rejected|$_policy|$_gov|$_ag"; return 1; }
    else
      _gov_locked=1
    fi
  fi
  # Lower min first only when needed; otherwise raise/adjust max first.
  _curmin=$(rd "$_path/scaling_min_freq")
  if [ "$_min" -lt "$_curmin" ] 2>/dev/null; then
    printf '%s\n' "$_min" > "$_path/scaling_min_freq" 2>/dev/null || { echo "ERR|write_min|$_policy"; return 1; }
  fi
  printf '%s\n' "$_max" > "$_path/scaling_max_freq" 2>/dev/null || { echo "ERR|write_max|$_policy"; return 1; }
  printf '%s\n' "$_min" > "$_path/scaling_min_freq" 2>/dev/null || { echo "ERR|write_min|$_policy"; return 1; }
  _ag=$(rd "$_path/scaling_governor"); _amin=$(rd "$_path/scaling_min_freq"); _amax=$(rd "$_path/scaling_max_freq")
  if [ "$_ag" != "$_gov" ] || [ "$_amin" != "$_min" ] || [ "$_amax" != "$_max" ]; then
    _reason=kernel_limit
    [ "$_gov_locked" = "1" ] && _reason=governor_locked
    thermal_hot && [ "$_gov_locked" != "1" ] && _reason=thermal
    echo "LIMITED|$_policy|$_ag|$_amin|$_amax|$_reason|requested=$_gov,$_min,$_max"; return 1
  fi
  [ "$_limited" = "0" ] || { echo "LIMITED|$_policy|$_ag|$_amin|$_amax|thermal"; return 1; }
  [ "$_gov_locked" = "0" ] || { echo "LIMITED|$_policy|$_ag|$_amin|$_amax|governor_locked|requested=$_gov,$_min,$_max"; return 1; }
  echo "OK|$_policy|$_ag|$_amin|$_amax|${_lock:-0}"
}
apply_gpu() {
  _mode=$1 _cfg=$2; [ -n "$_cfg" ] || return 0
  IFS='|' read -r _gov _min _max _pwr _lock _pwr_set <<EOF_CFG
$_cfg
EOF_CFG
  _path=$(gpu_node) || { echo 'ERR|gpu_missing'; return 1; }
  valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo 'ERR|gpu_bad_values'; return 1; }
  _avail=" $(read_all "$_path/available_governors") "
  if [ -n "$(printf '%s' "$_avail" | tr -d ' ')" ]; then
    case "$_avail" in *" $_gov "*) ;; *) echo "ERR|gpu_governor_unsupported|$_gov"; return 1;; esac
  else
    [ "$_gov" = "$(rd "$_path/governor")" ] || { echo 'ERR|gpu_governor_list_unavailable'; return 1; }
  fi
  _lo=$(rd "$_path/min_freq"); _hi=$(rd "$_path/max_freq"); _kgsl=${_path%/devfreq}
  _table=$(read_all "$_path/available_frequencies")
  [ -n "$_table" ] || _table=$(read_all "$_kgsl/gpu_available_frequencies")
  [ -n "$_table" ] || _table=$(read_all "$_kgsl/available_frequencies")
  if [ -z "$_table" ]; then
    case "$_min:$_max:$_lo:$_hi" in *[!0-9:]*) echo 'ERR|gpu_limits_unavailable'; return 1;; esac
    [ "$_min" -ge "$_lo" ] 2>/dev/null && [ "$_max" -le "$_hi" ] 2>/dev/null || { echo 'ERR|gpu_opp_table_unavailable'; return 1; }
  else
    opp_contains "$_table" "$_min" && opp_contains "$_table" "$_max" || { echo "ERR|gpu_frequency_unsupported|$_min|$_max"; return 1; }
  fi
  [ "$_min" -le "$_max" ] 2>/dev/null || { echo 'ERR|gpu_min_gt_max'; return 1; }
  case "$_pwr_set" in 1) ;; *) _pwr_set=0;; esac
  case "$_pwr" in ''|*[!0-9]*) _pwr=0;; esac
  if [ "$_pwr_set" = 1 ]; then
    [ -e "$_kgsl/default_pwrlevel" ] || { echo 'ERR|gpu_pwrlevel_unavailable'; return 1; }
    _choices=$(pwrlevel_choices "$_kgsl" "$(rd "$_kgsl/default_pwrlevel")")
    case ",$_choices," in *,"$_pwr",*) ;; *) echo "ERR|gpu_pwrlevel_unsupported|$_pwr|$_choices"; return 1;; esac
  elif [ "$_pwr" != 0 ]; then
    # Backward compatibility for profiles written before the pwr_set flag existed.
    _pwr_set=1
  fi
  [ "${TUNE_NO_SAVE:-0}" = "1" ] || set_cfg "$(profile "$_mode")" GPU "$_gov|$_min|$_max|$_pwr|${_lock:-0}|$_pwr_set"
  _limited=0; _curmax=$(rd "$_path/max_freq")
  if thermal_hot && [ "$_max" -gt "$_curmax" ] 2>/dev/null; then
    _max=$_curmax; [ "$_min" -le "$_max" ] 2>/dev/null || _min=$_max; _limited=1
  fi
  # Change governor before limits; many devfreq drivers reset limits on governor switch.
  if ! printf '%s\n' "$_gov" > "$_path/governor" 2>/dev/null; then
    [ -e "$_path/governor" ] || { echo 'ERR|gpu_governor_node_missing'; return 1; }
    [ -w "$_path/governor" ] || { echo 'ERR|gpu_governor_not_writable'; return 1; }
    echo 'ERR|gpu_write_governor'; return 1
  fi
  _ag=$(rd "$_path/governor")
  [ "$_ag" = "$_gov" ] || { echo "ERR|gpu_governor_rejected|$_gov|$_ag"; return 1; }
  _curmin=$(rd "$_path/min_freq")
  if [ "$_min" -lt "$_curmin" ] 2>/dev/null; then
    printf '%s\n' "$_min" > "$_path/min_freq" 2>/dev/null || { echo 'ERR|gpu_write_min'; return 1; }
  fi
  printf '%s\n' "$_max" > "$_path/max_freq" 2>/dev/null || { echo 'ERR|gpu_write_max'; return 1; }
  printf '%s\n' "$_min" > "$_path/min_freq" 2>/dev/null || { echo 'ERR|gpu_write_min'; return 1; }
  if [ "$_pwr_set" = 1 ]; then
    if ! printf '%s\n' "$_pwr" > "$_kgsl/default_pwrlevel" 2>/dev/null; then
      [ -e "$_kgsl/default_pwrlevel" ] || { echo 'ERR|gpu_pwrlevel_node_missing'; return 1; }
      [ -w "$_kgsl/default_pwrlevel" ] || { echo 'ERR|gpu_pwrlevel_not_writable'; return 1; }
      echo "ERR|gpu_write_pwrlevel|$_pwr"; return 1
    fi
  fi
  _ag=$(rd "$_path/governor"); _amin=$(rd "$_path/min_freq"); _amax=$(rd "$_path/max_freq")
  _min_ok=0
  if [ "$_ag" = "msm-adreno-tz" ]; then
    case "$_amin:$_amax" in *[!0-9:]*) ;; *)
      [ "$_amin" -le "$_amax" ] 2>/dev/null && [ "$_amax" = "$_max" ] && _min_ok=1
      [ -z "$_table" ] || { opp_contains "$_table" "$_amin" || _min_ok=0; }
    esac
  else
    [ "$_amin" = "$_min" ] && [ "$_amax" = "$_max" ] && _min_ok=1
  fi
  if [ "$_ag" != "$_gov" ] || [ "$_amax" != "$_max" ] || [ "$_min_ok" != 1 ]; then
    _reason=kernel_limit; thermal_hot && _reason=thermal
    echo "LIMITED|GPU|$_ag|$_amin|$_amax|$_reason|requested=$_gov,$_min,$_max"; return 1
  fi
  _actualpwr=$(rd "$_kgsl/default_pwrlevel")
  if [ "$_pwr_set" = 1 ] && [ "$_actualpwr" != "$_pwr" ]; then echo "LIMITED|GPU_PWR|$_actualpwr|$_pwr|kernel_limit"; return 1; fi
  [ "$_limited" = "0" ] || { echo "LIMITED|GPU|$_ag|$_amin|$_amax|thermal"; return 1; }
  echo "OK|GPU|$_ag|$_amin|$_amax|$_actualpwr|${_lock:-0}"
}

boot_token() {
  _b=$(rd "$SYS/kernel/random/boot_id")
  [ -n "$_b" ] || _b=$(rd /proc/sys/kernel/random/boot_id)
  [ -n "$_b" ] || _b=$(awk '$1=="btime" {print $2; exit}' /proc/stat 2>/dev/null)
  [ -n "$_b" ] || _b=$(awk '{print int($1)}' /proc/uptime 2>/dev/null)
  echo "$_b"
}
snapshot_file="$TDIR/kernel-defaults.conf"
# Per-apply transaction snapshot: manual profiles must not leave half-applied
# CPU/GPU state when one requested node is rejected by the kernel.
snapshot_live() {
  _out=$1; : > "$_out" || return 1
  _count=0
  for _p in $(policies); do
    _g=$(rd "$_p/scaling_governor"); _mn=$(rd "$_p/scaling_min_freq"); _mx=$(rd "$_p/scaling_max_freq")
    [ -n "$_g" ] && valid_num "$_mn" && valid_num "$_mx" || return 1
    printf 'CPU|%s|%s|%s|%s\n' "$_p" "$_g" "$_mn" "$_mx" >> "$_out" || return 1
    _count=$((_count+1))
  done
  _gpath=$(gpu_node)
  if [ -n "$_gpath" ]; then
    _gg=$(rd "$_gpath/governor"); _gmn=$(rd "$_gpath/min_freq"); _gmx=$(rd "$_gpath/max_freq"); _kgsl=${_gpath%/devfreq}; _gp=$(rd "$_kgsl/default_pwrlevel")
    [ -n "$_gg" ] && valid_num "$_gmn" && valid_num "$_gmx" || return 1
    printf 'GPU|%s|%s|%s|%s|%s\n' "$_gpath" "$_gg" "$_gmn" "$_gmx" "$_gp" >> "$_out" || return 1
  fi
  [ "$_count" -gt 0 ]
}
rollback_live() {
  _in=$1; _bad=0
  while IFS='|' read -r _type _path _gov _min _max _pwr; do
    case "$_type" in
      CPU)
        _curmin=$(rd "$_path/scaling_min_freq")
        if [ "${_curmin:-0}" -gt "$_max" ] 2>/dev/null; then
          printf '%s\n' "$_min" > "$_path/scaling_min_freq" 2>/dev/null || _bad=1
          printf '%s\n' "$_max" > "$_path/scaling_max_freq" 2>/dev/null || _bad=1
        else
          printf '%s\n' "$_max" > "$_path/scaling_max_freq" 2>/dev/null || _bad=1
          printf '%s\n' "$_min" > "$_path/scaling_min_freq" 2>/dev/null || _bad=1
        fi
        [ "$(rd "$_path/scaling_governor")" = "$_gov" ] || printf '%s\n' "$_gov" > "$_path/scaling_governor" 2>/dev/null || :
        [ "$(rd "$_path/scaling_min_freq")" = "$_min" ] && [ "$(rd "$_path/scaling_max_freq")" = "$_max" ] && [ "$(rd "$_path/scaling_governor")" = "$_gov" ] || _bad=1
        ;;
      GPU)
        [ "$(rd "$_path/governor")" = "$_gov" ] || printf '%s\n' "$_gov" > "$_path/governor" 2>/dev/null || _bad=1
        _curmin=$(rd "$_path/min_freq")
        if [ "${_curmin:-0}" -gt "$_max" ] 2>/dev/null; then
          printf '%s\n' "$_min" > "$_path/min_freq" 2>/dev/null || _bad=1
          printf '%s\n' "$_max" > "$_path/max_freq" 2>/dev/null || _bad=1
        else
          printf '%s\n' "$_max" > "$_path/max_freq" 2>/dev/null || _bad=1
          printf '%s\n' "$_min" > "$_path/min_freq" 2>/dev/null || _bad=1
        fi
        _kgsl=${_path%/devfreq}
        [ -z "$_pwr" ] || [ ! -e "$_kgsl/default_pwrlevel" ] || printf '%s\n' "$_pwr" > "$_kgsl/default_pwrlevel" 2>/dev/null || :
        [ "$(rd "$_path/governor")" = "$_gov" ] && [ "$(rd "$_path/max_freq")" = "$_max" ] || _bad=1
        if [ "$_gov" != msm-adreno-tz ]; then [ "$(rd "$_path/min_freq")" = "$_min" ] || _bad=1; fi
        ;;
    esac
  done < "$_in"
  [ "$_bad" = 0 ]
}
capture_snapshot() {
  _boot=$(boot_token); [ -n "$_boot" ] || _boot=unknown
  _old=$(sed -n 's/^BOOT=//p' "$snapshot_file" 2>/dev/null | head -n 1)
  [ -s "$snapshot_file" ] && [ "$_old" = "$_boot" ] && return 0
  _tmp="$snapshot_file.tmp.$$"; : > "$_tmp"
  echo "BOOT=$_boot" >> "$_tmp"
  for _p in $(policies); do
    _id=${_p##*/}; _g=$(rd "$_p/scaling_governor"); _mn=$(rd "$_p/scaling_min_freq"); _mx=$(rd "$_p/scaling_max_freq")
    [ -n "$_g" ] && valid_num "$_mn" && valid_num "$_mx" && echo "CPU|$_id|$_g|$_mn|$_mx" >> "$_tmp"
  done
  _gpath=$(gpu_node)
  if [ -n "$_gpath" ]; then
    _kgsl=${_gpath%/devfreq}; _gg=$(rd "$_gpath/governor"); _gmn=$(rd "$_gpath/min_freq"); _gmx=$(rd "$_gpath/max_freq"); _gp=$(rd "$_kgsl/default_pwrlevel")
    [ -n "$_gg" ] && valid_num "$_gmn" && valid_num "$_gmx" && echo "GPU|$_gpath|$_gg|$_gmn|$_gmx|$_gp" >> "$_tmp"
  fi
  chmod 600 "$_tmp" 2>/dev/null; mv "$_tmp" "$snapshot_file"
}
restore_cpu_default() {
  _id=$1; _line=$(awk -F'|' -v id="$_id" '$1=="CPU" && $2==id {print; exit}' "$snapshot_file" 2>/dev/null)
  [ -n "$_line" ] || { echo "ERR|snapshot_cpu_missing|$_id"; return 1; }
  _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs
  _p="$SYS/devices/system/cpu/cpufreq/$2"; _gov=$3; _min=$4; _max=$5
  [ -d "$_p" ] || { echo "ERR|policy_missing|$_id"; return 1; }
  _actual_gov=$(rd "$_p/scaling_governor")
  if [ "$_actual_gov" != "$_gov" ]; then
    _perm=$(stat -c '%a' "$_p/scaling_governor" 2>/dev/null)
    case "$_perm" in *2*|*3*|*6*|*7*)
      echo "$_gov" > "$_p/scaling_governor" 2>/dev/null || :
      ;;
      *) : ;;
    esac
  fi
  _curmin=$(rd "$_p/scaling_min_freq")
  if [ "$_min" -lt "$_curmin" ] 2>/dev/null; then echo "$_min" > "$_p/scaling_min_freq" 2>/dev/null; fi
  echo "$_max" > "$_p/scaling_max_freq" 2>/dev/null || return 1
  echo "$_min" > "$_p/scaling_min_freq" 2>/dev/null || return 1
  [ "$(rd "$_p/scaling_governor")" = "$_gov" ] && [ "$(rd "$_p/scaling_min_freq")" = "$_min" ] && [ "$(rd "$_p/scaling_max_freq")" = "$_max" ]
}
restore_gpu_default() {
  _line=$(awk -F'|' '$1=="GPU" {print; exit}' "$snapshot_file" 2>/dev/null)
  [ -n "$_line" ] || { echo 'ERR|snapshot_gpu_missing'; return 1; }
  _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs
  _p=$2; _gov=$3; _min=$4; _max=$5; _pwr=$6
  [ -d "$_p" ] || { echo 'ERR|gpu_snapshot_node_changed'; return 1; }
  echo "$_gov" > "$_p/governor" 2>/dev/null || return 1
  [ "$(rd "$_p/governor")" = "$_gov" ] || return 1
  _curmin=$(rd "$_p/min_freq")
  if [ "$_min" -lt "$_curmin" ] 2>/dev/null; then echo "$_min" > "$_p/min_freq" 2>/dev/null; fi
  echo "$_max" > "$_p/max_freq" 2>/dev/null || return 1
  echo "$_min" > "$_p/min_freq" 2>/dev/null || return 1
  _kgsl=${_p%/devfreq}
  [ -z "$_pwr" ] || [ ! -e "$_kgsl/default_pwrlevel" ] || echo "$_pwr" > "$_kgsl/default_pwrlevel" 2>/dev/null
  _actualmin=$(rd "$_p/min_freq"); _actualpwr=$(rd "$_kgsl/default_pwrlevel")
  [ "$(rd "$_p/governor")" = "$_gov" ] && [ "$(rd "$_p/max_freq")" = "$_max" ] || return 1
  if [ "$_gov" = "msm-adreno-tz" ]; then
    case "$_actualmin" in ''|*[!0-9]*) return 1;; esac
    [ "$_actualmin" -le "$_max" ] 2>/dev/null || return 1
  else [ "$_actualmin" = "$_min" ] || return 1; fi
  [ -z "$_pwr" ] || [ ! -e "$_kgsl/default_pwrlevel" ] || [ "$_actualpwr" = "$_pwr" ]
}
case "$1" in
  snapshot) capture_snapshot && echo OK\|snapshot || echo ERR\|snapshot_failed ;;
  restore_all)
    [ -s "$snapshot_file" ] || { echo 'ERR|snapshot_missing'; exit 0; }
    _snapshot_boot=$(sed -n 's/^BOOT=//p' "$snapshot_file" 2>/dev/null | head -n 1); _current_boot=$(boot_token)
    [ -n "$_snapshot_boot" ] && [ "$_snapshot_boot" = "$_current_boot" ] || { echo 'ERR|snapshot_boot_mismatch'; exit 0; }
    _failed=0
    for _p in $(policies); do _id=${_p##*/}; restore_cpu_default "$_id" || _failed=1; done
    [ -z "$(gpu_node)" ] || restore_gpu_default || _failed=1
    [ "$_failed" = 0 ] && echo 'OK|restore_all' || echo 'PARTIAL|restore_all'
    ;;
  thermal)
    thermal_hot && echo 1 || echo 0
    ;;
  detect)
    _mode=$2; valid_mode "$_mode" || _mode=balance
    _active=$(rd "${TUNE_MODE_FILE:-$DATA/current_mode}")
    echo "MODE|$_mode"
    for _p in $(policies); do echo "CLUSTER|${_p##*/}|$(cluster_for_policy "$_p")"; done
    for _p in $(policies); do
      _id=${_p##*/}; _rel=$(rd "$_p/related_cpus" | tr ' ' ',')
      _agov=$(rd "$_p/scaling_governor"); _amin=$(rd "$_p/scaling_min_freq"); _amax=$(rd "$_p/scaling_max_freq")
      _gov=$_agov; _min=$_amin; _max=$_amax; _lock=0
      _avail=$(read_all "$_p/scaling_available_governors" | tr ' ' ',')
      _freq=$(read_all "$_p/scaling_available_frequencies" | tr ' ' ',')
      _cfg=$(get_cpu_cfg "$_id" "$_mode")
      if [ -n "$_cfg" ]; then IFS='|' read -r _gov _min _max _lock <<EOF_CFG
$_cfg
EOF_CFG
      elif grep -q "^RESET_CPU_$_id=1$" "$(profile "$_mode")" 2>/dev/null; then
        _line=$(awk -F'|' -v id="$_id" '$1=="CPU" && $2==id {print; exit}' "$snapshot_file" 2>/dev/null)
        if [ -n "$_line" ]; then _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs; _gov=$3; _min=$4; _max=$5; fi
      fi
      echo "CPU|$_id|$_rel|$_gov|$_min|$_max|$_avail|$_freq|$(rd "$_p/scaling_cur_freq")|$_agov|$_amin|$_amax|$_lock"
      # Expose governor tunables only after the CPU record so the native UI can display them.
      _paramgov=$_gov
      for _pf in "$_p/$_paramgov"/* "$SYS/devices/system/cpu/cpufreq/$_paramgov"/*; do
        [ -f "$_pf" ] && [ -r "$_pf" ] || continue
        _pv=$(rd "$_pf")
        [ -n "$_pv" ] || continue
        case "$_pv" in *'|'*) continue;; esac
        echo "PARAM|$_id|${_pf##*/}|$_pv"
      done
    done
    _g=$(gpu_node)
    if [ -n "$_g" ]; then
      _name=$(rd "${_g%/devfreq}/name"); _agov=$(rd "$_g/governor"); _amin=$(rd "$_g/min_freq"); _amax=$(rd "$_g/max_freq"); _gov=$_agov; _min=$_amin; _max=$_amax; _avail=$(read_all "$_g/available_governors" | tr ' ' ','); _freq=$(read_all "$_g/available_frequencies" | tr ' ' ',')
      _lock=0; _actualpwr=$(rd "${_g%/devfreq}/default_pwrlevel"); _pwr=$_actualpwr; _pwr_set=0; _pwr_choices=$(pwrlevel_choices "${_g%/devfreq}" "$_actualpwr"); _cfg=$(get_gpu_cfg "$_mode");
      if [ -z "$_cfg" ] && grep -q '^RESET_GPU=1$' "$(profile "$_mode")" 2>/dev/null; then
        _line=$(awk -F'|' '$1=="GPU" {print; exit}' "$snapshot_file" 2>/dev/null)
        if [ -n "$_line" ]; then _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs; _gov=$3; _min=$4; _max=$5; _pwr=$6; fi
      fi
      if [ -n "$_cfg" ]; then IFS='|' read -r _gov _min _max _pwr _lock _pwr_set <<EOF_CFG
$_cfg
EOF_CFG
        [ -n "$_pwr_set" ] || { [ "$_pwr" = 0 ] && _pwr_set=0 || _pwr_set=1; }
      fi
      _freq=$(read_all "$_g/available_frequencies"); [ -n "$_freq" ] || _freq=$(read_all "${_g%/devfreq}/gpu_available_frequencies"); [ -n "$_freq" ] || _freq=$(read_all "${_g%/devfreq}/available_frequencies"); _freq=$(printf '%s' "$_freq" | tr ' ' ',')
      echo "GPU|${_g#"$SYS"}|${_name:-KGSL GPU}|$_gov|$_min|$_max|$_avail|$_freq|$(rd "$_g/cur_freq")|$_pwr|$([ -e "${_g%/devfreq}/default_pwrlevel" ] && echo 1 || echo 0)|$_agov|$_amin|$_amax|$_lock|$_actualpwr|$_pwr_set|$_pwr_choices"
    else echo 'GPU|none|GPU not detected||||||||0'; fi
    if grep -qE '^(CPU_policy[0-9]*|GPU|RESET_CPU_policy[0-9]*|RESET_GPU)=' "$(profile "$_mode")" 2>/dev/null; then echo 'PROFILE|saved'; else echo 'PROFILE|empty'; fi
    ;;
  setcpu_live)
    _mode=$2; _id=$3; _gov=$4; _min=$5; _max=$6
    valid_mode "$_mode" && valid_token "$_id" || { echo 'ERR|bad_input'; exit 0; }
    _validated=$(validate_cpu_cfg "$_id" "$_gov" "$_min" "$_max") || { echo "$_validated"; exit 0; }
    IFS='|' read -r _gov _min _max <<EOF_CFG
$_validated
EOF_CFG
    _current=$(tr -d '\r\n ' < "${TUNE_MODE_FILE:-$DATA/current_mode}" 2>/dev/null)
    if [ "$_current" = "$_mode" ]; then
      _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}
      mkdir "$_lock_dir" 2>/dev/null || { echo 'ERR|busy'; exit 0; }
      trap 'rmdir "$_lock_dir" 2>/dev/null' EXIT HUP INT TERM
      _result=$(TUNE_NO_SAVE=1 apply_cpu "$_mode" "$_id" "$_gov|$_min|$_max|0" 2>&1); _rc=$?
      rmdir "$_lock_dir" 2>/dev/null
      case "$_result" in
        ERR\|*) : ;; # Keep the previous saved profile intact on a rejected write.
        *) delete_cfg "$(profile "$_mode")" "RESET_CPU_$_id"; set_cfg "$(profile "$_mode")" "CPU_$_id" "$_gov|$_min|$_max|0" ;;
      esac
      printf '%s\n' "$_result"
      exit 0
    fi
    delete_cfg "$(profile "$_mode")" "RESET_CPU_$_id"
    set_cfg "$(profile "$_mode")" "CPU_$_id" "$_gov|$_min|$_max|0"
    echo "OK|saved_only|$_mode|$_id|$_gov|$_min|$_max"
    ;;
  setgpu_live)
    _mode=$2; _gov=$3; _min=$4; _max=$5; _pwr=$6; _pwr_set=${7:-0}
    valid_mode "$_mode" || { echo 'ERR|bad_mode'; exit 0; }
    _validated=$(validate_gpu_cfg "$_gov" "$_min" "$_max" "$_pwr" "$_pwr_set") || { echo "$_validated"; exit 0; }
    IFS='|' read -r _gov _min _max _pwr _pwr_set <<EOF_CFG
$_validated
EOF_CFG
    _current=$(tr -d '\r\n ' < "${TUNE_MODE_FILE:-$DATA/current_mode}" 2>/dev/null)
    if [ "$_current" = "$_mode" ]; then
      _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}
      mkdir "$_lock_dir" 2>/dev/null || { echo 'ERR|busy'; exit 0; }
      trap 'rmdir "$_lock_dir" 2>/dev/null' EXIT HUP INT TERM
      _result=$(TUNE_NO_SAVE=1 apply_gpu "$_mode" "$_gov|$_min|$_max|$_pwr|0|$_pwr_set" 2>&1); _rc=$?
      rmdir "$_lock_dir" 2>/dev/null
      case "$_result" in
        ERR\|*) : ;; # Preserve the previous GPU profile if the kernel rejects this edit.
        *) delete_cfg "$(profile "$_mode")" RESET_GPU; set_cfg "$(profile "$_mode")" GPU "$_gov|$_min|$_max|$_pwr|0|$_pwr_set" ;;
      esac
      printf '%s\n' "$_result"
      exit 0
    fi
    delete_cfg "$(profile "$_mode")" RESET_GPU
    set_cfg "$(profile "$_mode")" GPU "$_gov|$_min|$_max|$_pwr|0|$_pwr_set"
    echo "OK|saved_only|$_mode|GPU|$_gov|$_min|$_max|$_pwr|$_pwr_set"
    ;;
  resetcpu)
    _mode=$2; _id=$3
    valid_mode "$_mode" && valid_token "$_id" || { echo 'ERR|bad_input'; exit 0; }
    capture_snapshot || { echo 'ERR|snapshot_failed'; exit 0; }
    delete_cfg "$(profile "$_mode")" "CPU_$_id"
    set_cfg "$(profile "$_mode")" "RESET_CPU_$_id" 1
    _current_file=${TUNE_MODE_FILE:-$DATA/current_mode}
    _current=$(tr -d '\r\n ' < "$_current_file" 2>/dev/null)
    if [ "$_current" = "$_mode" ]; then
      _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}; mkdir "$_lock_dir" 2>/dev/null || { echo 'ERR|busy'; exit 0; }
      trap 'rmdir "$_lock_dir" 2>/dev/null' EXIT HUP INT TERM
      _result=$(restore_cpu_default "$_id" 2>&1); _rc=$?; rmdir "$_lock_dir" 2>/dev/null
      [ "$_rc" = 0 ] && echo "OK|reset_cpu|$_mode|$_id" || echo "PARTIAL|reset_cpu|$_mode|$_id|$_result"
    else echo "OK|reset_saved|$_mode|$_id"; fi
    ;;
  resetgpu)
    _mode=$2
    valid_mode "$_mode" || { echo 'ERR|bad_mode'; exit 0; }
    capture_snapshot || { echo 'ERR|snapshot_failed'; exit 0; }
    delete_cfg "$(profile "$_mode")" GPU
    set_cfg "$(profile "$_mode")" RESET_GPU 1
    _current_file=${TUNE_MODE_FILE:-$DATA/current_mode}
    _current=$(tr -d '\r\n ' < "$_current_file" 2>/dev/null)
    if [ "$_current" = "$_mode" ]; then
      _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}; mkdir "$_lock_dir" 2>/dev/null || { echo 'ERR|busy'; exit 0; }
      trap 'rmdir "$_lock_dir" 2>/dev/null' EXIT HUP INT TERM
      _result=$(restore_gpu_default 2>&1); _rc=$?; rmdir "$_lock_dir" 2>/dev/null
      [ "$_rc" = 0 ] && echo "OK|reset_gpu|$_mode|$_result" || echo "PARTIAL|reset_gpu|$_mode|$_result"
    else echo "OK|reset_saved|$_mode|GPU"; fi
    ;;
  setcpu)
    _mode=$2; _id=$3; _gov=$4; _min=$5; _max=$6; _lock=$7
    valid_mode "$_mode" && valid_token "$_id" && valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo 'ERR|bad_input'; exit 0; }
    case "$_id" in policy[0-9]*) ;; *) echo 'ERR|bad_policy'; exit 0;; esac
    [ "$_min" -le "$_max" ] || { echo 'ERR|min_gt_max'; exit 0; }
    case "$_lock" in 0|1) ;; *) _lock=0;; esac
    delete_cfg "$(profile "$_mode")" "RESET_CPU_$_id"
    set_cfg "$(profile "$_mode")" "CPU_$_id" "$_gov|$_min|$_max|$_lock"
    echo "OK|saved|$_mode|$_id"
    ;;
  setgpu)
    _mode=$2; _gov=$3; _min=$4; _max=$5; _pwr=$6; _lock=$7; _pwr_set=${8:-0}
    valid_mode "$_mode" && valid_token "$_gov" && valid_num "$_min" && valid_num "$_max" || { echo 'ERR|bad_input'; exit 0; }
    [ "$_min" -le "$_max" ] || { echo 'ERR|min_gt_max'; exit 0; }
    case "$_pwr" in ''|*[!0-9]*) _pwr=0;; esac; case "$_lock" in 0|1) ;; *) _lock=0;; esac; case "$_pwr_set" in 0|1) ;; *) _pwr_set=0;; esac
    delete_cfg "$(profile "$_mode")" RESET_GPU
    set_cfg "$(profile "$_mode")" GPU "$_gov|$_min|$_max|$_pwr|$_lock|$_pwr_set"
    echo "OK|saved|$_mode|GPU"
    ;;
  apply)
    _mode=$2; valid_mode "$_mode" || { echo 'ERR|bad_mode'; exit 0; }
    _file=$(profile "$_mode"); [ -f "$_file" ] || { echo "OK|empty_profile|$_mode"; exit 0; }
    if ! grep -qE '^(CPU_policy[0-9]*|GPU|RESET_CPU_policy[0-9]*|RESET_GPU)=' "$_file" 2>/dev/null; then
      echo "OK|empty_profile|$_mode"; exit 0
    fi
    _mode_file=${TUNE_MODE_FILE:-$DATA/current_mode}
    _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}
    _current=$(tr -d '\r\n ' < "$_mode_file" 2>/dev/null)
    if [ "${ROG_APPLY_LOCK:-0}" != "1" ]; then
      [ "$_current" = "$_mode" ] || { echo "ERR|mode_not_active|$_mode"; exit 0; }
      if ! mkdir "$_lock_dir" 2>/dev/null; then echo 'ERR|busy'; exit 0; fi
      _OWN_LOCK=1
    else _OWN_LOCK=0; fi
    _failed=0; _applied=0; _recovered=0
    capture_snapshot || { [ "${_OWN_LOCK:-0}" = "1" ] && rmdir "$_lock_dir" 2>/dev/null; echo 'ERR|snapshot_failed'; exit 0; }
    _live_snapshot="$TDIR/.apply-live-$$.snapshot"
    snapshot_live "$_live_snapshot" || { rm -f "$_live_snapshot"; [ "${_OWN_LOCK:-0}" = "1" ] && rmdir "$_lock_dir" 2>/dev/null; echo 'ERR|live_snapshot_failed'; exit 0; }
    # Drop policy IDs that disappeared after a kernel change; retain a .stale backup.
    while IFS='=' read -r _key _value; do
      case "$_key" in
        CPU_policy[0-9]*|RESET_CPU_policy[0-9]*)
          _id=${_key#*CPU_}; [ -d "$SYS/devices/system/cpu/cpufreq/$_id" ] || { backup_stale_profile "$_file"; delete_cfg "$_file" "$_key"; _recovered=1; }
          ;;
      esac
    done < "$_file"
    for _p in $(policies); do
      _id=${_p##*/}; _cfg=$(get_cpu_cfg "$_id" "$_mode"); _reset=$(grep -c "^RESET_CPU_$_id=1$" "$_file" 2>/dev/null)
      if [ -n "$_cfg" ]; then
        _applied=$((_applied + 1)); _result=$(apply_cpu "$_mode" "$_id" "$_cfg" 2>&1); _rc=$?
        case "$_result" in
          ERR\|*)
            # Keep the user's explicit setting for inspection/editing; never replace it with a preset.
            _failed=1
            ;;
          LIMITED\|*) _failed=1 ;;
        esac
      elif [ "$_reset" -gt 0 ] 2>/dev/null; then
        _applied=$((_applied + 1)); restore_cpu_default "$_id" || _failed=1
      fi
    done
    _cfg=$(get_gpu_cfg "$_mode"); _reset=$(grep -c '^RESET_GPU=1$' "$_file" 2>/dev/null)
    if [ -n "$_cfg" ]; then
      _applied=$((_applied + 1)); _result=$(apply_gpu "$_mode" "$_cfg" 2>&1); _rc=$?
      case "$_result" in
        ERR\|*)
          # Keep the user's explicit GPU setting; report the live failure without silent fallback.
          _failed=1
          ;;
        LIMITED\|*) _failed=1 ;;
      esac
    elif [ "$_reset" -gt 0 ] 2>/dev/null; then
      _applied=$((_applied + 1)); restore_gpu_default || _failed=1
    fi
    if [ "$_applied" -le 0 ] && [ "$_recovered" = "1" ]; then _applied=1; fi
    if [ "$_applied" -le 0 ]; then
      rm -f "$_live_snapshot"
      [ "${_OWN_LOCK:-0}" = "1" ] && rmdir "$_lock_dir" 2>/dev/null
      echo "ERR|no_supported_targets|$_mode"; exit 0
    fi
    if [ "$_failed" != 0 ]; then
      if rollback_live "$_live_snapshot"; then
        _result_status="ERR|manual_profile_failed_rolled_back|$_mode"
      else
        _result_status="PARTIAL|manual_profile_rollback_failed|$_mode"
      fi
    elif [ "$_recovered" = 1 ]; then _result_status="OK|applied_recovered|$_mode"
    else _result_status="OK|applied|$_mode"; fi
    rm -f "$_live_snapshot"
    [ "${_OWN_LOCK:-0}" = "1" ] && rmdir "$_lock_dir" 2>/dev/null
    echo "$_result_status"
    ;;
  enforce)
    _mode=$2; valid_mode "$_mode" || { echo 'ERR|bad_mode'; exit 0; }
    [ -f "$(profile "$_mode")" ] || { echo "OK|empty_profile|$_mode"; exit 0; }
    grep -qE '^(CPU_policy[0-9]*|GPU|RESET_CPU_policy[0-9]*|RESET_GPU)=' "$(profile "$_mode")" 2>/dev/null || { echo "OK|empty_profile|$_mode"; exit 0; }
    _current=$(tr -d '\r\n ' < "${TUNE_MODE_FILE:-$DATA/current_mode}" 2>/dev/null)
    [ "$_current" = "$_mode" ] || { echo 'OK|inactive'; exit 0; }
    [ -d "${TUNE_LOCK_DIR:-$MODDIR/.applying}" ] && { echo 'OK|busy'; exit 0; }
    # Thermal limits always win. Do not repeatedly push a stored maximum while hot.
    thermal_hot && { echo 'OK|thermal_hold'; exit 0; }
    _mismatch=0; _targets=0; _stale=0
    while IFS='=' read -r _key _value; do
      case "$_key" in CPU_policy[0-9]*|RESET_CPU_policy[0-9]*) _id=${_key#*policy}; _id="policy$_id"; [ -d "$SYS/devices/system/cpu/cpufreq/$_id" ] || _stale=1;; esac
    done < "$(profile "$_mode")"
    [ "$_stale" = "0" ] || { echo "ERR|policy_missing|$_mode"; exit 0; }
    for _p in $(policies); do
      _id=${_p##*/}; _cfg=$(get_cpu_cfg "$_id" "$_mode"); _reset=$(grep -c "^RESET_CPU_$_id=1$" "$(profile "$_mode")" 2>/dev/null)
      if [ -n "$_cfg" ]; then
        _targets=$((_targets + 1))
        IFS='|' read -r _gov _min _max _lock <<EOF_CFG
$_cfg
EOF_CFG
        if [ "$_lock" = "1" ]; then [ "$(rd "$_p/scaling_max_freq")" = "$_max" ] || _mismatch=1; fi
      elif [ "$_reset" -gt 0 ] 2>/dev/null; then
        _targets=$((_targets + 1)); _line=$(awk -F'|' -v id="$_id" '$1=="CPU" && $2==id {print; exit}' "$snapshot_file" 2>/dev/null)
        [ -n "$_line" ] || { echo "ERR|snapshot_cpu_missing|$_id"; exit 0; }
        _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs
        [ "$(rd "$_p/scaling_governor")" = "$3" ] && [ "$(rd "$_p/scaling_min_freq")" = "$4" ] && [ "$(rd "$_p/scaling_max_freq")" = "$5" ] || _mismatch=1
      fi
    done
    _cfg=$(get_gpu_cfg "$_mode"); _reset=$(grep -c '^RESET_GPU=1$' "$(profile "$_mode")" 2>/dev/null)
    if [ -n "$_cfg" ] || [ "$_reset" -gt 0 ] 2>/dev/null; then
      _targets=$((_targets + 1)); _g=$(gpu_node)
      [ -n "$_g" ] || { echo 'ERR|gpu_missing'; exit 0; }
      if [ -n "$_cfg" ]; then
        IFS='|' read -r _gov _min _max _pwr _lock _pwr_set <<EOF_CFG
$_cfg
EOF_CFG
        if [ "$_lock" = "1" ]; then [ "$(rd "$_g/max_freq")" = "$_max" ] || _mismatch=1; fi
      else
        _line=$(awk -F'|' '$1=="GPU" {print; exit}' "$snapshot_file" 2>/dev/null)
        [ -n "$_line" ] || { echo 'ERR|snapshot_gpu_missing'; exit 0; }
        _oldifs=$IFS; IFS='|'; set -- $_line; IFS=$_oldifs
        [ "$(rd "$_g/governor")" = "$3" ] && [ "$(rd "$_g/max_freq")" = "$5" ] && [ "$(rd "$_g/min_freq")" -le "$5" ] 2>/dev/null || _mismatch=1
      fi
    fi
    [ "$_targets" -gt 0 ] || { echo "ERR|no_supported_targets|$_mode"; exit 0; }
    if [ "$_mismatch" = "1" ]; then
      _lock_dir=${TUNE_LOCK_DIR:-$MODDIR/.applying}
      if ! mkdir "$_lock_dir" 2>/dev/null; then echo 'OK|busy'; exit 0; fi
      _failed=0
      for _p in $(policies); do
        _id=${_p##*/}; _cfg=$(get_cpu_cfg "$_id" "$_mode"); _reset=$(grep -c "^RESET_CPU_$_id=1$" "$(profile "$_mode")" 2>/dev/null)
        if [ -n "$_cfg" ]; then
          IFS='|' read -r _gov _min _max _lock <<EOF_CFG
$_cfg
EOF_CFG
          if [ "$_lock" = "1" ] && [ "$(rd "$_p/scaling_max_freq")" != "$_max" ]; then apply_cpu "$_mode" "$_id" "$_cfg" || _failed=1; fi
        elif [ "$_reset" -gt 0 ] 2>/dev/null; then restore_cpu_default "$_id" || _failed=1; fi
      done
      _cfg=$(get_gpu_cfg "$_mode"); _reset=$(grep -c '^RESET_GPU=1$' "$(profile "$_mode")" 2>/dev/null); _g=$(gpu_node)
      if [ -n "$_cfg" ]; then
        IFS='|' read -r _gov _min _max _pwr _lock _pwr_set <<EOF_CFG
$_cfg
EOF_CFG
        if [ "$_lock" = "1" ] && [ -n "$_g" ] && [ "$(rd "$_g/max_freq")" != "$_max" ]; then apply_gpu "$_mode" "$_cfg" || _failed=1; fi
      elif [ "$_reset" -gt 0 ] 2>/dev/null; then restore_gpu_default || _failed=1; fi
      rmdir "$_lock_dir" 2>/dev/null
      [ "$_failed" = "0" ] && echo "OK|enforced|$_mode" || echo "PARTIAL|enforce|$_mode"
    else echo "OK|unchanged|$_mode"; fi
    ;;
  exists)
    valid_mode "$2" && { grep -qE '^(CPU_policy[0-9]*|GPU|RESET_CPU_policy[0-9]*|RESET_GPU)=' "$(profile "$2")" 2>/dev/null; } && echo 1 || echo 0
    ;;
  hascpu)
    valid_mode "$2" && grep -qE '^(CPU_policy[0-9]*|RESET_CPU_policy[0-9]*)=' "$(profile "$2")" 2>/dev/null && echo 1 || echo 0
    ;;
  hasgpu)
    valid_mode "$2" && grep -qE '^(GPU|RESET_GPU)=' "$(profile "$2")" 2>/dev/null && echo 1 || echo 0
    ;;
  *) echo 'ERR|bad_command';;
esac
