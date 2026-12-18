#!/system/bin/sh
# Persistent FC restore recovery. Kept outside the removable KernelSU module until restore + app cleanup succeed.
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
FC="$ROOT/fc"
HOOK="${ROG_RECOVERY_HOOK:-/data/adb/service.d/rogmanager-fc-recovery.sh}"
SERVICE_D_DIR="${ROG_SERVICE_D_DIR:-/data/adb/service.d}"
BACKUP_ROOT="${ROG_BACKUP_ROOT:-/data/adb/rog_manager-backups}"
PENDING="$FC/uninstall.pending"
APK_PKG="${ROG_APK_PKG:-com.kynos88.rog}"
LOG="${ROG_RECOVERY_LOG:-$ROOT/logs/fc-recovery.log}"
FPS_TMP="${ROG_FPS_TMP:-/data/local/tmp/rogmanager_fps}"
PM="${ROG_PM:-/system/bin/pm}"
LOCK="$FC/recovery.lock"
mkdir -p "${LOG%/*}" "$FC" 2>/dev/null
log() { echo "[$(date "+%F %T" 2>/dev/null || echo recovery)] $*" >> "$LOG" 2>/dev/null; /system/bin/log -p i -t ROG-AIO-UNINSTALL "$*" 2>/dev/null || true; }
[ -f "$PENDING" ] || exit 0

# Atomic single-run lock; stale lock is removed only when its recorded PID is not alive.
if ! mkdir "$LOCK" 2>/dev/null; then
  _pid=$(cat "$LOCK/pid" 2>/dev/null)
  case "$_pid" in ''|*[!0-9]*) _pid= ;; esac
  if [ -n "$_pid" ] && kill -0 "$_pid" 2>/dev/null; then
    _cmd=$(tr '\000' ' ' < "/proc/$_pid/cmdline" 2>/dev/null)
    case "$_cmd" in *rogmanager-fc-recovery.sh*) log "RECOVERY_SKIP another instance pid=$_pid"; exit 0 ;; esac
  fi
  # PID may have been reused after reboot; remove only the stale lock directory.
  rm -f "$LOCK/pid" 2>/dev/null
  rmdir "$LOCK" 2>/dev/null || { log "RECOVERY_SKIP lock busy"; exit 0; }
  mkdir "$LOCK" 2>/dev/null || exit 0
fi
echo $$ > "$LOCK/pid"
cleanup_lock() { rm -f "$LOCK/pid"; rmdir "$LOCK" 2>/dev/null || true; }
trap cleanup_lock EXIT INT TERM HUP

# ---- Verified ROG MANAGER AIO full purge -------------------------------------------------------------------------------------
# Runs ONLY after: daemons stopped, FC restored+runtime cleaned, Net Switcher and Device Faker cleaned, the app
# confirmed absent and the standalone hook restore verified. Removes ROG-AIO-owned leftovers and nothing else:
#   - $BACKUP_ROOT/aio-stage-* and aio-hook-* (this module's own backups; other names are never touched)
#   - temporary APK/PM capture files and the FPS runtime directory
#   - $ROOT (runtime, config, logs, cache). Provider-owned Device Faker directory/config/backups are preserved.
#     When a previous standalone hook was just restored, $ROOT is kept for
#     that hook and only logs/cache/AIO markers are removed.
# Failure returns 1 so the caller keeps the recovery hook and the next boot retries.
HOOK_RESTORED=0
purge_safe_path() {
  case "$1" in
    ''|/|/data|/data/adb|/data/local|/data/local/tmp|/system*|/vendor*|/product*|/sdcard*|/storage*) return 1 ;;
    /*/*) return 0 ;;
    *) return 1 ;;
  esac
}
purge_remove() {
  # $1 = path; refuses unsafe paths, removes symlinks as links only, verifies absence.
  purge_safe_path "$1" || { log "PURGE_REFUSED_UNSAFE_PATH $1"; return 1; }
  if [ -L "$1" ]; then rm -f "$1" 2>/dev/null; elif [ -e "$1" ]; then rm -rf "$1" 2>/dev/null; fi
  if [ -e "$1" ] || [ -L "$1" ]; then log "PURGE_FAILED $1"; return 1; fi
  return 0
}
purge_all() {
  _pg_fail=0
  if [ -d "$BACKUP_ROOT" ] && [ ! -L "$BACKUP_ROOT" ]; then
    for _pg_b in "$BACKUP_ROOT"/aio-stage-* "$BACKUP_ROOT"/aio-hook-*; do
      [ -e "$_pg_b" ] || [ -L "$_pg_b" ] || continue
      purge_remove "$_pg_b" || _pg_fail=1
    done
    rmdir "$BACKUP_ROOT" 2>/dev/null && log "PURGE_BACKUP_ROOT_REMOVED_EMPTY" || log "PURGE_BACKUP_ROOT_KEPT other_content_or_absent"
  fi
  for _pg_t in /data/local/tmp/rog-manager-aio.apk /data/local/tmp/rog-manager-pm.out "${FPS_TMP:-/data/local/tmp/rogmanager_fps}"; do
    [ -e "$_pg_t" ] || continue
    purge_remove "$_pg_t" || _pg_fail=1
  done
  # The Device Faker provider owns its directory, unrelated config, logs and backups.
  # ROG's generated config block was removed above; never delete the provider directory.
  log "PURGE_DEVICE_FAKER_PROVIDER_DIRECTORY_PRESERVED"
  if [ "$_pg_fail" -ne 0 ]; then return 1; fi
  if [ "$HOOK_RESTORED" = 1 ]; then
    for _pg_k in "$ROOT/logs" "$ROOT/cache" "$ROOT/.aio-module-version" "$ROOT/.aio-module-id" "$ROOT/.payload-version" "$ROOT/rog/.uninstalling" "$PENDING"; do
      [ -e "$_pg_k" ] || continue
      purge_remove "$_pg_k" || return 1
    done
    log "PURGE_ROOT_RETAINED standalone_hook_restored=1"
    return 0
  fi
  if [ -e "$ROOT" ] || [ -L "$ROOT" ]; then
    purge_remove "$ROOT" || return 1
  fi
  # ROOT (and this script's log) is gone; the result stays visible in logcat only.
  /system/bin/log -p i -t ROG-AIO-UNINSTALL "PURGE_COMPLETE root_removed=1 backups_removed=1" 2>/dev/null || true
  return 0
}

# Restore a standalone service.d hook only when AIO had retired one previously.
# The backup pointer is constrained to our own backup namespace and is removed only
# after a byte-for-byte verified, no-clobber restore.
restore_standalone_hook() {
  _hook_marker="$ROOT/.aio-backup-path"
  [ -f "$_hook_marker" ] || { log "STANDALONE_HOOK_RESTORE_SKIPPED no_prior_hook"; return 0; }
  _hook_backup=$(cat "$_hook_marker" 2>/dev/null)
  case "$_hook_backup" in
    "$BACKUP_ROOT"/aio-hook-*)
      _hook_suffix=${_hook_backup#"$BACKUP_ROOT"/aio-hook-}
      case "$_hook_suffix" in ''|*/*|*..*|*[!0-9-]*) log "STANDALONE_HOOK_RESTORE_FAILED invalid_backup_path"; return 1 ;; esac
      ;;
    *) log "STANDALONE_HOOK_RESTORE_FAILED invalid_backup_path"; return 1 ;;
  esac
  [ -d "$_hook_backup" ] && [ ! -L "$_hook_backup" ] || { log "STANDALONE_HOOK_RESTORE_FAILED backup_directory_invalid"; return 1; }
  _hook_src="$_hook_backup/service.d/rogbattery.sh"
  [ -s "$_hook_src" ] && [ ! -L "$_hook_src" ] || { log "STANDALONE_HOOK_RESTORE_FAILED backup_missing"; return 1; }
  _hook_dst="$SERVICE_D_DIR/rogbattery.sh"
  if [ -e "$_hook_dst" ] || [ -L "$_hook_dst" ]; then
    if cmp -s "$_hook_src" "$_hook_dst"; then
      rm -f "$_hook_marker" || return 1
      HOOK_RESTORED=1
      log "STANDALONE_HOOK_RESTORE_ALREADY_PRESENT verified=1"
      return 0
    fi
    log "STANDALONE_HOOK_RESTORE_FAILED destination_conflict"
    return 1
  fi
  mkdir -p "$SERVICE_D_DIR" || { log "STANDALONE_HOOK_RESTORE_FAILED service_d_mkdir"; return 1; }
  _hook_tmp="$_hook_dst.tmp.$$"
  cp -p "$_hook_src" "$_hook_tmp" || { rm -f "$_hook_tmp"; log "STANDALONE_HOOK_RESTORE_FAILED copy"; return 1; }
  chmod 0700 "$_hook_tmp" || { rm -f "$_hook_tmp"; log "STANDALONE_HOOK_RESTORE_FAILED chmod"; return 1; }
  mv -n "$_hook_tmp" "$_hook_dst" 2>/dev/null || true
  if [ -e "$_hook_tmp" ] || ! cmp -s "$_hook_src" "$_hook_dst"; then
    rm -f "$_hook_tmp"
    log "STANDALONE_HOOK_RESTORE_FAILED publish_or_verify"
    return 1
  fi
  rm -f "$_hook_marker" || { log "STANDALONE_HOOK_RESTORE_FAILED marker_cleanup"; return 1; }
  HOOK_RESTORED=1
  log "STANDALONE_HOOK_RESTORED path=$_hook_dst verified=1"
  return 0
}

# No hot retry loop: one bounded attempt per boot, then retain the hook for the next boot.
_i=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ] && [ "$_i" -lt 15 ]; do sleep 2; _i=$((_i+1)); done
[ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ] || { log "RECOVERY_DEFER boot not completed; retry next boot"; exit 1; }

# Return tri-state package presence. A failed Binder/PM transaction is ERROR, never ABSENT.
# Output is stored in PKG_PROBE_OUT; return values: 0=PRESENT, 1=ABSENT, 2=ERROR.
probe_package() {
  PKG_PROBE_OUT=$("$PM" path "$APK_PKG" </dev/null 2>&1)
  _probe_rc=$?
  case "$PKG_PROBE_OUT" in
    package:*) [ "$_probe_rc" -eq 0 ] && return 0 ;;
    *"Unable to find package"*|*"Unknown package"*|*"package not found"*|*"Package not found"*) return 1 ;;
  esac
  # A nonzero path result is ambiguous: confirm using a second PM query.
  PKG_LIST_OUT=$("$PM" list packages --user 0 "$APK_PKG" </dev/null 2>&1)
  _list_rc=$?
  [ "$_list_rc" -eq 0 ] || return 2
  case "$PKG_LIST_OUT" in
    *"Failed transaction"*|*"Exception"*|*"Error:"*|*"Can't connect"*|*"not responding"*) return 2 ;;
  esac
  if printf '%s\n' "$PKG_LIST_OUT" | grep -F -x "package:$APK_PKG" >/dev/null 2>&1; then
    return 0
  fi
  return 1
}
has_owned_state() {
  for _f in hold hold.journal cap.journal qcom_cur.journal qcom_enable.journal smooth-values.journal smooth-permissions.journal mode.journal fc_flags.journal ultimate.journal ultimate.state ult.state ult.yield cap.active forced restore_fail; do
    [ ! -s "$FC/$_f" ] || return 0
  done
  return 1
}
if [ -s "$FC/backend.sh" ]; then
  _out=$(sh "$FC/backend.sh" shutdown_restore 2>&1); _rc=$?
  case "$_out" in OK\|*) [ "$_rc" -eq 0 ] || { log "RECOVERY_RESTORE_FAILED rc=$_rc output=$_out"; exit 1; } ;;
    *) log "RECOVERY_RESTORE_FAILED rc=$_rc output=$_out; HOLD/journals retained"; exit 1 ;;
  esac
elif has_owned_state; then
  log "RECOVERY_BACKEND_MISSING; ownership data retained"
  exit 1
fi
if has_owned_state; then
  log "RECOVERY_VERIFY_FAILED unresolved HOLD/journal remains"
  exit 1
fi
log "RECOVERY_RESTORE_VERIFIED"
if [ -s "$ROOT/rog/config/thermal-services.state" ]; then
  if [ -s "$ROOT/rog/backend.sh" ]; then
    _thermal_out=$(sh "$ROOT/rog/backend.sh" thermal_set off 2>&1); _thermal_rc=$?
    case "$_thermal_out" in
      OK\|*) [ "$_thermal_rc" -eq 0 ] || { log "RECOVERY_THERMAL_RESTORE_UNVERIFIED rc=$_thermal_rc output=$_thermal_out"; exit 1; } ;;
      *) log "RECOVERY_THERMAL_RESTORE_FAILED rc=$_thermal_rc output=$_thermal_out"; exit 1 ;;
    esac
    log "RECOVERY_THERMAL_RESTORE_VERIFIED $_thermal_out"
  else
    log "RECOVERY_THERMAL_BACKEND_MISSING_WITH_STATE; hook retained"
    exit 1
  fi
fi

# Restore ROG-owned manual tuning nodes before package removal/final purge.
if [ -s "$ROOT/manual/originals.conf" ]; then
  if [ -s "$ROOT/rog/tuning_engine.sh" ]; then
    _tune_out=$(sh "$ROOT/rog/tuning_engine.sh" restore_all 2>&1); _tune_rc=$?
    if [ "$_tune_rc" -ne 0 ] || printf '%s\n' "$_tune_out" | grep -Eq '^(FAILED|NEEDS_VERIFY)\|'; then
      log "RECOVERY_ROG_TUNING_RESTORE_FAILED rc=$_tune_rc output=$_tune_out; hook retained"
      exit 1
    fi
    log "RECOVERY_ROG_TUNING_RESTORE_VERIFIED $_tune_out"
  else
    log "RECOVERY_ROG_TUNING_BACKEND_MISSING_WITH_ORIGINALS; hook retained"
    exit 1
  fi
fi

# Restore adaptive ROG Mode CPU/GPU baseline captured before the first mode write.
if [ -s "$ROOT/rog/config/tuning/kernel-defaults.conf" ]; then
  if [ -s "$ROOT/rog/tuning.sh" ]; then
    _baseline_out=$(sh "$ROOT/rog/tuning.sh" restore_all 2>&1)
    printf '%s\n' "$_baseline_out" | grep -Eq '^(OK\|restore_all)$' || { log "RECOVERY_ROG_MODE_BASELINE_RESTORE_FAILED output=$_baseline_out"; exit 1; }
    log "RECOVERY_ROG_MODE_BASELINE_RESTORE_VERIFIED $_baseline_out"
  else
    log "RECOVERY_ROG_MODE_BASELINE_BACKEND_MISSING_WITH_SNAPSHOT"; exit 1
  fi
fi

# Restore ROG-owned non-CPU/GPU mode nodes (I/O scheduler, VM, net and stune).
if [ -s "$ROOT/rom_restore/owned_nodes.tsv" ]; then
  if [ -s "$ROOT/rog/restore_defaults.sh" ]; then
    _defaults_out=$(sh "$ROOT/rog/restore_defaults.sh" restore_all 2>&1); _defaults_rc=$?
    case "$_defaults_out" in
      OK\|RESTORE_ALL\|*) [ "$_defaults_rc" -eq 0 ] || { log "RECOVERY_ROG_MODE_DEFAULTS_RESTORE_FAILED rc=$_defaults_rc output=$_defaults_out"; exit 1; } ;;
      *) log "RECOVERY_ROG_MODE_DEFAULTS_RESTORE_FAILED rc=$_defaults_rc output=$_defaults_out"; exit 1 ;;
    esac
    log "RECOVERY_ROG_MODE_DEFAULTS_RESTORE_VERIFIED $_defaults_out"
  else
    log "RECOVERY_ROG_MODE_DEFAULTS_BACKEND_MISSING_WITH_JOURNAL"; exit 1
  fi
fi

# Restore ROG-owned frozen apps before removing the APK and its persistent ledger.
if [ -s "$ROOT/rog/app_freezer_owned.list" ]; then
  if [ -s "$ROOT/rog/app_freezer.sh" ]; then
    _freezer_out=$(sh "$ROOT/rog/app_freezer.sh" restore_all 2>&1); _freezer_rc=$?
    case "$_freezer_out" in
      OK\|RESTORE_ALL\|*) [ "$_freezer_rc" -eq 0 ] || { log "RECOVERY_APP_FREEZER_RESTORE_UNVERIFIED rc=$_freezer_rc output=$_freezer_out"; exit 1; } ;;
      *) log "RECOVERY_APP_FREEZER_RESTORE_FAILED rc=$_freezer_rc output=$_freezer_out"; exit 1 ;;
    esac
    log "RECOVERY_APP_FREEZER_RESTORE_VERIFIED $_freezer_out"
  else
    log "RECOVERY_APP_FREEZER_BACKEND_MISSING_WITH_OWNERSHIP; hook retained"
    exit 1
  fi
fi

if [ -s "$FC/backend.sh" ]; then
  _clean=$(sh "$FC/backend.sh" cleanup_runtime 2>&1); _clean_rc=$?
  case "$_clean" in OK\|*) [ "$_clean_rc" -eq 0 ] || { log "RECOVERY_RUNTIME_CLEANUP_FAILED rc=$_clean_rc output=$_clean"; exit 1; } ;;
    *) log "RECOVERY_RUNTIME_CLEANUP_FAILED rc=$_clean_rc output=$_clean; journals/config retained"; exit 1 ;;
  esac
fi
log "RECOVERY_RUNTIME_CLEANUP_VERIFIED"

# Retry Native Net Switcher cleanup before the app/module ownership is released.
if [ -s "$ROOT/rog/net_switcher.sh" ]; then
  _net_out=$(sh "$ROOT/rog/net_switcher.sh" cleanup 2>&1); _net_rc=$?
  case "$_net_out" in
    OK\|*) [ "$_net_rc" -eq 0 ] || { log "RECOVERY_NET_SWITCHER_CLEANUP_FAILED rc=$_net_rc output=$_net_out"; exit 1; } ;;
    *) log "RECOVERY_NET_SWITCHER_CLEANUP_FAILED rc=$_net_rc output=$_net_out"; exit 1 ;;
  esac
  log "RECOVERY_NET_SWITCHER_CLEANUP_VERIFIED $_net_out"
elif [ -s "$ROOT/rog/config/net_switcher/blocked_apps" ]; then
  log "RECOVERY_NET_SWITCHER_BACKEND_MISSING_WITH_STATE; hook retained"
  exit 1
fi

# Restore user-approved display overrides before removing the ROG-generated Device Faker block.
if [ -s "$ROOT/rog/config/display_snapshot" ]; then
  if [ -s "$ROOT/rog/spoof.sh" ]; then
    _display_out=$(sh "$ROOT/rog/spoof.sh" display_restore 2>&1); _display_rc=$?
    case "$_display_out" in
      OK\|display_restored) [ "$_display_rc" -eq 0 ] || { log "RECOVERY_DISPLAY_RESTORE_UNVERIFIED rc=$_display_rc output=$_display_out"; exit 1; } ;;
      *) log "RECOVERY_DISPLAY_RESTORE_FAILED rc=$_display_rc output=$_display_out"; exit 1 ;;
    esac
    log "RECOVERY_DISPLAY_RESTORE_VERIFIED"
  else
    log "RECOVERY_DISPLAY_BACKEND_MISSING_WITH_SNAPSHOT"; exit 1
  fi
fi

# Use the same ownership-aware cleanup routine as the early uninstall hook.
# It removes only ROG's generated config block; provider files/backups are preserved.
if [ -s "$ROOT/rog/spoof.sh" ]; then
  _faker_out=$(sh "$ROOT/rog/spoof.sh" cleanup 2>&1); _faker_rc=$?
  case "$_faker_out" in
    OK\|device_faker_cleanup) [ "$_faker_rc" -eq 0 ] || { log "RECOVERY_DEVICE_FAKER_CLEANUP_UNVERIFIED rc=$_faker_rc output=$_faker_out"; exit 1; } ;;
    *) log "RECOVERY_DEVICE_FAKER_CLEANUP_FAILED rc=$_faker_rc output=$_faker_out; hook retained"; exit 1 ;;
  esac
  log "RECOVERY_DEVICE_FAKER_ROG_BLOCK_REMOVED provider_directory_preserved=1 backup_preserved=1"
fi

# Release AIO ownership only after the FC backend has restored every owned record.
rm -f "$ROOT/.aio-module-version" "$ROOT/.aio-module-id" "$ROOT/rog/.uninstalling" 2>/dev/null

# PM is not required to restore sysfs. If it is not ready now, keep the hook and retry next boot.
_i=0
while [ "$_i" -lt 4 ]; do
  if "$PM" path android </dev/null >/dev/null 2>&1 || dumpsys package android >/dev/null 2>&1; then break; fi
  _i=$((_i+1)); sleep 5
done
[ "$_i" -lt 4 ] || { log "RECOVERY_RESTORE_VERIFIED_PM_NOT_READY; APK and hook retained for next boot"; exit 1; }

# Finish the deferred app uninstall. Keep this hook until PM positively confirms absence.
probe_package
_pkg_state=$?
case "$_pkg_state" in
  0)
    if ! "$PM" uninstall "$APK_PKG" </dev/null >/dev/null 2>&1; then
      log "RECOVERY_APP_UNINSTALL_FAILED package=$APK_PKG; retry next boot"
      exit 1
    fi
    ;;
  1) log "RECOVERY_APP_ALREADY_ABSENT package=$APK_PKG" ;;
  *) log "RECOVERY_APP_STATUS_UNKNOWN package=$APK_PKG output=$PKG_PROBE_OUT; retry next boot"; exit 1 ;;
esac
probe_package
_pkg_state=$?
case "$_pkg_state" in
  1) ;;
  0) log "RECOVERY_APP_STILL_PRESENT package=$APK_PKG; retry next boot"; exit 1 ;;
  *) log "RECOVERY_APP_VERIFY_UNKNOWN package=$APK_PKG output=$PKG_PROBE_OUT; retry next boot"; exit 1 ;;
esac
restore_standalone_hook || { log "RECOVERY_STANDALONE_HOOK_RESTORE_FAILED; backup pointer retained"; exit 1; }
purge_all || { log "RECOVERY_PURGE_FAILED; hook retained, retry next boot"; exit 1; }
rm -f "$PENDING" "$HOOK" 2>/dev/null
log "RECOVERY_COMPLETE package=$APK_PKG hook_removed=1 purged=1"
exit 0
