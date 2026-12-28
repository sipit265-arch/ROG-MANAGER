#!/system/bin/sh
# Per-boot ownership journal for ROG mode nodes outside the CPU/GPU snapshot.
# Source this file to use rog_track_before/rog_track_after; execute restore_all at uninstall.
ROG_RESTORE_DATA="${ROG_DATA_DIR:-/data/adb/rog_manager}"
ROG_RESTORE_FILE="$ROG_RESTORE_DATA/rom_restore/owned_nodes.tsv"
rog_restore_boot_id() {
  _rr_b=$(cat "${ROG_PROC_ROOT:-/proc}/sys/kernel/random/boot_id" 2>/dev/null)
  [ -n "$_rr_b" ] || _rr_b=$(awk '$1=="btime" {print $2; exit}' "${ROG_PROC_ROOT:-/proc}/stat" 2>/dev/null)
  [ -n "$_rr_b" ] || _rr_b=unknown
  printf '%s' "$_rr_b"
}
rog_restore_read_value() {
  case "$1" in
    */queue/scheduler)
      _rr_sched=$(sed -n 's/.*\[\([^]]*\)\].*/\1/p' "$1" 2>/dev/null)
      if [ -n "$_rr_sched" ]; then printf '%s' "$_rr_sched"; else tr -d '\r\n' < "$1" 2>/dev/null; fi
      ;;
    *) cat "$1" 2>/dev/null ;;
  esac
}
rog_restore_write_value() {
  printf '%s\n' "$2" > "$1" 2>/dev/null
}
rog_restore_supported_path() {
  case "$1" in
    ''|*'|'*|*'..'*) return 1 ;;
    "${ROG_SYS_ROOT:-/sys}"/*|"${ROG_PROC_ROOT:-/proc}"/*|/dev/stune/*|/dev/cpuctl/*) return 0 ;;
    *) return 1 ;;
  esac
}
rog_restore_prepare_journal() {
  _rr_boot=$(rog_restore_boot_id)
  mkdir -p "${ROG_RESTORE_FILE%/*}" 2>/dev/null || return 1
  _rr_old=$(sed -n '1s/^#BOOT[[:space:]]//p' "$ROG_RESTORE_FILE" 2>/dev/null)
  if [ "$_rr_old" != "$_rr_boot" ]; then
    _rr_tmp="$ROG_RESTORE_FILE.tmp.$$"
    printf '#BOOT\t%s\n' "$_rr_boot" > "$_rr_tmp" || { rm -f "$_rr_tmp"; return 1; }
    chmod 0600 "$_rr_tmp" 2>/dev/null || true
    mv -f "$_rr_tmp" "$ROG_RESTORE_FILE" || { rm -f "$_rr_tmp"; return 1; }
  fi
}
rog_track_before() {
  _rr_path=$1
  rog_restore_supported_path "$_rr_path" || return 1
  # CPU cpufreq and KGSL devfreq nodes use the ordered tuning.sh snapshot restore.
  case "$_rr_path" in */cpufreq/*|*/kgsl/*/devfreq/*|*/devfreq/*) return 0 ;; esac
  [ -r "$_rr_path" ] || return 1
  rog_restore_prepare_journal || return 1
  if awk -F '\t' -v p="$_rr_path" '$1==p {found=1} END {exit !found}' "$ROG_RESTORE_FILE" 2>/dev/null; then return 0; fi
  _rr_value=$(rog_restore_read_value "$_rr_path") || return 1
  case "$_rr_value" in *'|'*|*'\n'*) return 1 ;; esac
  printf '%s\t%s\t%s\t%s\n' "$_rr_path" "$_rr_value" "$_rr_value" "$(rog_restore_boot_id)" >> "$ROG_RESTORE_FILE" || return 1
  return 0
}
rog_track_after() {
  _rr_path=$1
  case "$_rr_path" in */cpufreq/*|*/kgsl/*/devfreq/*|*/devfreq/*) return 0 ;; esac
  [ -s "$ROG_RESTORE_FILE" ] || return 1
  _rr_value=$(rog_restore_read_value "$_rr_path") || return 1
  _rr_tmp="$ROG_RESTORE_FILE.tmp.$$"
  awk -F '\t' -v OFS='\t' -v p="$_rr_path" -v v="$_rr_value" '$1==p {$3=v} {print}' "$ROG_RESTORE_FILE" > "$_rr_tmp" || { rm -f "$_rr_tmp"; return 1; }
  mv -f "$_rr_tmp" "$ROG_RESTORE_FILE" || { rm -f "$_rr_tmp"; return 1; }
}
rog_restore_all() {
  _rog_lock_file="${ROG_DATA_DIR:-/data/adb/rog_manager/rog/config}/tuning/rog_locked_nodes"
  if [ -f "$_rog_lock_file" ]; then
    _rl_tmp="$_rog_lock_file.remaining.$$"
    : > "$_rl_tmp" || { echo 'ERR|LOCKED_NODE_JOURNAL_UNAVAILABLE'; return 1; }
    while IFS= read -r _rl_f; do
      [ -n "$_rl_f" ] || continue
      if [ ! -e "$_rl_f" ] || ! chmod 644 "$_rl_f" 2>/dev/null; then
        printf '%s\n' "$_rl_f" >> "$_rl_tmp"
      fi
    done < "$_rog_lock_file"
    if [ -s "$_rl_tmp" ]; then
      mv -f "$_rl_tmp" "$_rog_lock_file" || return 1
      echo 'ERR|LOCKED_NODE_RESTORE_INCOMPLETE'
      return 1
    fi
    rm -f "$_rl_tmp" "$_rog_lock_file"
  fi
  [ -s "$ROG_RESTORE_FILE" ] || { echo 'OK|RESTORE_ALL|0|no_journal'; return 0; }
  _rr_boot=$(rog_restore_boot_id)
  _rr_saved=$(sed -n '1s/^#BOOT[[:space:]]//p' "$ROG_RESTORE_FILE" 2>/dev/null)
  if [ "$_rr_saved" != "$_rr_boot" ]; then
    rm -f "$ROG_RESTORE_FILE"
    echo 'OK|RESTORE_ALL|0|stale_previous_boot_journal_discarded'
    return 0
  fi
  _rr_tmp="$ROG_RESTORE_FILE.remaining.$$"
  printf '#BOOT\t%s\n' "$_rr_boot" > "$_rr_tmp" || return 1
  _rr_restored=0; _rr_external=0; _rr_failed=0
  while IFS="$(printf '\t')" read -r _rr_path _rr_orig _rr_last _rr_record_boot; do
    case "$_rr_path" in ''|'#BOOT') continue ;; esac
    if ! rog_restore_supported_path "$_rr_path" || [ "$_rr_record_boot" != "$_rr_boot" ] || [ ! -e "$_rr_path" ]; then
      printf '%s\t%s\t%s\t%s\n' "$_rr_path" "$_rr_orig" "$_rr_last" "$_rr_record_boot" >> "$_rr_tmp"
      _rr_failed=1
      continue
    fi
    _rr_now=$(rog_restore_read_value "$_rr_path") || _rr_now=__READ_FAILED__
    if [ "$_rr_now" = "__READ_FAILED__" ]; then
      printf '%s\t%s\t%s\t%s\n' "$_rr_path" "$_rr_orig" "$_rr_last" "$_rr_record_boot" >> "$_rr_tmp"
      _rr_failed=1
      continue
    fi
    if [ "$_rr_now" = "$_rr_orig" ]; then
      _rr_restored=$((_rr_restored+1))
      continue
    fi
    if [ "$_rr_now" != "$_rr_last" ]; then
      # Another actor changed this node after ROG; preserve the external value.
      _rr_external=$((_rr_external+1))
      continue
    fi
    rog_restore_write_value "$_rr_path" "$_rr_orig" || true
    _rr_check=$(rog_restore_read_value "$_rr_path") || _rr_check=__READ_FAILED__
    if [ "$_rr_check" = "$_rr_orig" ]; then
      _rr_restored=$((_rr_restored+1))
    else
      printf '%s\t%s\t%s\t%s\n' "$_rr_path" "$_rr_orig" "$_rr_last" "$_rr_record_boot" >> "$_rr_tmp"
      _rr_failed=1
    fi
  done < "$ROG_RESTORE_FILE"
  if [ "$_rr_failed" -ne 0 ]; then
    mv -f "$_rr_tmp" "$ROG_RESTORE_FILE"
    echo "ERR|RESTORE_ALL_INCOMPLETE|restored=$_rr_restored|external=$_rr_external"
    return 1
  fi
  rm -f "$_rr_tmp" "$ROG_RESTORE_FILE"
  echo "OK|RESTORE_ALL|$_rr_restored|external_changes_preserved=$_rr_external"
  return 0
}
if [ "${0##*/}" = "restore_defaults.sh" ]; then
  case "${1:-}" in
    restore_all) rog_restore_all ;;
    *) echo 'ERR|usage'; exit 2 ;;
  esac
fi
