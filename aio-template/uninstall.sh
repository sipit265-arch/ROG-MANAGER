#!/system/bin/sh
# ROG MANAGER Beta 1.0 AIO uninstall hook. Idempotent: safe to run twice or after an interrupted run.
# Order matters:
#   1. mark the uninstall so the ROG supervisor and game daemon exit instead of restarting
#   2. stop the daemons that could re-apply charging controls
#   3. restore ROG-owned charging controls through the ownership journals (fc/backend.sh shutdown_restore)
#   4. only then clean temporary files and remove the app
# Final purge is permitted only when restore, Net Switcher/Device Faker cleanup and app removal are ALL verified; it removes the
# app and its data (no -k), $ROOT, the AIO-only backups and temp files. Any failure before that point keeps the journals,
# backups and recovery hook so the next boot can finish; nothing is ever deleted "blindly".
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
FPS_TMP="${ROG_FPS_TMP:-/data/local/tmp/rogmanager_fps}"
APK_PKG="${ROG_APK_PKG:-com.kynos88.rog}"
PM="${ROG_PM:-pm}"
MODDIR="${0%/*}"
RECOVERY_HOOK="${ROG_RECOVERY_HOOK:-/data/adb/service.d/rogmanager-fc-recovery.sh}"
SERVICE_D_DIR="${ROG_SERVICE_D_DIR:-/data/adb/service.d}"
BACKUP_ROOT="${ROG_BACKUP_ROOT:-/data/adb/rog_manager-backups}"
PENDING="$ROOT/fc/uninstall.pending"
LOG_DIR="$ROOT/logs"
LOG="$LOG_DIR/aio-uninstall.log"
mkdir -p "$LOG_DIR" 2>/dev/null
log() { echo "[$(date '+%F %T' 2>/dev/null || echo uninstall)] $*" >> "$LOG" 2>/dev/null; /system/bin/log -p i -t ROG-AIO-UNINSTALL "$*" 2>/dev/null || true; }
install_recovery_hook() {
  mkdir -p "${RECOVERY_HOOK%/*}" "$ROOT/fc" 2>/dev/null
  [ -f "$PENDING" ] || printf '%s\n' "apk_pkg=$APK_PKG" "requested_at=$(date +%s 2>/dev/null || echo 0)" > "$PENDING" 2>/dev/null
  if [ -s "$MODDIR/fc-recovery.sh" ] && cp -f "$MODDIR/fc-recovery.sh" "$RECOVERY_HOOK" 2>/dev/null && chmod 0755 "$RECOVERY_HOOK" 2>/dev/null; then
    log "RECOVERY_HOOK_INSTALLED $RECOVERY_HOOK"
    return 0
  fi
  log "RECOVERY_HOOK_INSTALL_FAILED; APK and pending marker preserved"
  return 1
}

log "UNINSTALL_BEGIN root=$ROOT"
mkdir -p "$ROOT/fc" 2>/dev/null
: > "$PENDING" 2>/dev/null || log "UNINSTALL_PENDING_MARKER_CREATE_FAILED"

# 1. Marker first. rog/service.sh and rog/gamed.sh check "$MODDIR/.uninstalling" in their loops.
mkdir -p "$ROOT/rog" 2>/dev/null
: > "$ROOT/rog/.uninstalling" 2>/dev/null && log "MARKER_CREATED $ROOT/rog/.uninstalling" || log "MARKER_FAILED"

# 2. Stop daemons. TERM first so they can clean up, wait, then KILL what is left.
STOP_PATTERNS="$ROOT/fc/service.sh|$ROOT/rog/service.sh|$ROOT/rog/gamed.sh|fps_daemon.sh"
stop_all() {
  _old_ifs=$IFS; IFS='|'
  for _pat in $STOP_PATTERNS; do pkill -"$1" -f "$_pat" 2>/dev/null; done
  IFS=$_old_ifs
}
any_alive() {
  _old_ifs=$IFS; IFS='|'
  for _pat in $STOP_PATTERNS; do
    if pgrep -f "$_pat" >/dev/null 2>&1; then IFS=$_old_ifs; return 0; fi
  done
  IFS=$_old_ifs; return 1
}
stop_all TERM
_i=0
while any_alive && [ "$_i" -lt 10 ]; do sleep 1; _i=$((_i + 1)); done
if any_alive; then
  log "DAEMONS_STILL_ALIVE_AFTER_TERM waited=${_i}s; sending KILL"
  stop_all KILL
  sleep 1
fi
DAEMON_STOP_FAILED=0
if any_alive; then
  DAEMON_STOP_FAILED=1
  log "DAEMONS_NOT_STOPPED; restoration deferred to persistent recovery hook"
else
  log "DAEMONS_STOPPED"
fi

# 3. Restore ROG-owned charging/thermal controls BEFORE anything is removed. Uses the ownership journals only:
#    values changed by the ROM or another service are never overwritten.
RESTORE=nothing
if [ "$DAEMON_STOP_FAILED" = 1 ]; then
  RESTORE=incomplete
  log "RESTORE_BLOCKED daemon still alive; no concurrent node writes permitted"
elif [ -f "$ROOT/fc/backend.sh" ]; then
  _out=$(sh "$ROOT/fc/backend.sh" shutdown_restore 2>&1)
  case "$_out" in
    OK\|*) RESTORE=ok; log "SHUTDOWN_RESTORE_OK $_out" ;;
    *)     RESTORE=incomplete; log "SHUTDOWN_RESTORE_INCOMPLETE $_out; ownership journals kept for a later retry" ;;
  esac
else
  # A missing backend is safe only when there is no evidence of FC ownership to restore.
  if [ -s "$ROOT/fc/hold" ] || [ -s "$ROOT/fc/hold.journal" ] || [ -s "$ROOT/fc/cap.journal" ] || [ -s "$ROOT/fc/qcom_cur.journal" ] || [ -s "$ROOT/fc/qcom_enable.journal" ] || [ -s "$ROOT/fc/smooth-values.journal" ] || [ -s "$ROOT/fc/smooth-permissions.journal" ] || [ -s "$ROOT/fc/mode.journal" ] || [ -s "$ROOT/fc/fc_flags.journal" ] || [ -s "$ROOT/fc/ultimate.journal" ] || [ -s "$ROOT/fc/ultimate.state" ] || [ -s "$ROOT/fc/cap.active" ] || [ -s "$ROOT/fc/forced" ] || [ -s "$ROOT/fc/restore_fail" ]; then
    RESTORE=incomplete
    log "FC_BACKEND_MISSING_WITH_OWNERSHIP; recovery required"
  else
    RESTORE=nothing
    log "FC_BACKEND_MISSING_NO_OWNERSHIP"
  fi
fi

# 3a. Restore the two Xiaomi userspace thermal daemons if Disable Thermal was ON.
# The thermal backend restores only services recorded as running before ON; HAL/kernel controls are untouched.
if [ -s "$ROOT/rog/config/thermal-services.state" ]; then
  if [ -s "$ROOT/rog/backend.sh" ]; then
    _thermal_out=$(sh "$ROOT/rog/backend.sh" thermal_set off 2>&1)
    _thermal_rc=$?
    case "$_thermal_out" in
      OK\|*) [ "$_thermal_rc" -eq 0 ] && log "THERMAL_SERVICE_RESTORE_OK $_thermal_out" || { RESTORE=incomplete; log "THERMAL_SERVICE_RESTORE_UNVERIFIED rc=$_thermal_rc output=$_thermal_out"; } ;;
      *) RESTORE=incomplete; log "THERMAL_SERVICE_RESTORE_FAILED rc=$_thermal_rc output=$_thermal_out" ;;
    esac
  else
    RESTORE=incomplete
    log "THERMAL_BACKEND_MISSING_WITH_SAVED_STATE; restore deferred"
  fi
fi

# 3a.0 Restore every ROG-owned manual tuning node (CPU/GPU/IO/VM) to its captured ROM value.
# The tuning engine verifies kernel/build identity and read-back; a mismatch blocks final purge.
if [ -s "$ROOT/manual/originals.conf" ]; then
  if [ -s "$ROOT/rog/tuning_engine.sh" ]; then
    _tune_out=$(sh "$ROOT/rog/tuning_engine.sh" restore_all 2>&1)
    _tune_rc=$?
    if [ "$_tune_rc" -eq 0 ] && ! printf '%s\n' "$_tune_out" | grep -Eq '^(FAILED|NEEDS_VERIFY)\|'; then
      log "ROG_TUNING_RESTORE_OK $_tune_out"
    else
      RESTORE=incomplete
      log "ROG_TUNING_RESTORE_FAILED rc=$_tune_rc output=$_tune_out; originals retained"
    fi
  else
    RESTORE=incomplete
    log "ROG_TUNING_BACKEND_MISSING_WITH_ORIGINALS; restore deferred"
  fi
fi

# 3a.0.1 Restore the adaptive ROG Mode CPU/GPU baseline captured before the first mode write.
if [ -s "$ROOT/rog/config/tuning/kernel-defaults.conf" ]; then
  if [ -s "$ROOT/rog/tuning.sh" ]; then
    _baseline_out=$(sh "$ROOT/rog/tuning.sh" restore_all 2>&1)
    if printf '%s\n' "$_baseline_out" | grep -Eq '^(OK\|restore_all)$'; then
      log "ROG_MODE_BASELINE_RESTORE_OK $_baseline_out"
    else
      RESTORE=incomplete
      log "ROG_MODE_BASELINE_RESTORE_FAILED output=$_baseline_out; snapshot retained"
    fi
  else
    RESTORE=incomplete
    log "ROG_MODE_BASELINE_BACKEND_MISSING_WITH_SNAPSHOT"
  fi
fi

# 3a.0.2 Restore ROG-owned non-CPU/GPU mode nodes (I/O scheduler, VM, net and stune).
if [ -s "$ROOT/rom_restore/owned_nodes.tsv" ]; then
  if [ -s "$ROOT/rog/restore_defaults.sh" ]; then
    _defaults_out=$(sh "$ROOT/rog/restore_defaults.sh" restore_all 2>&1); _defaults_rc=$?
    case "$_defaults_out" in
      OK\|RESTORE_ALL\|*) [ "$_defaults_rc" -eq 0 ] && log "ROG_MODE_DEFAULTS_RESTORE_OK $_defaults_out" || { RESTORE=incomplete; log "ROG_MODE_DEFAULTS_RESTORE_FAILED rc=$_defaults_rc output=$_defaults_out"; } ;;
      *) RESTORE=incomplete; log "ROG_MODE_DEFAULTS_RESTORE_FAILED rc=$_defaults_rc output=$_defaults_out" ;;
    esac
  else
    RESTORE=incomplete
    log "ROG_MODE_DEFAULTS_BACKEND_MISSING_WITH_JOURNAL"
  fi
fi

# 3a.1 Restore every package explicitly disabled by ROG App Freezer before APK/data removal.
# The ownership ledger lives under $ROOT, not in APK private storage, so it survives app uninstall.
if [ -s "$ROOT/rog/app_freezer_owned.list" ]; then
  if [ -s "$ROOT/rog/app_freezer.sh" ]; then
    _freezer_out=$(sh "$ROOT/rog/app_freezer.sh" restore_all 2>&1)
    _freezer_rc=$?
    case "$_freezer_out" in
      OK\|RESTORE_ALL\|*) [ "$_freezer_rc" -eq 0 ] && log "APP_FREEZER_RESTORE_OK $_freezer_out" || { RESTORE=incomplete; log "APP_FREEZER_RESTORE_UNVERIFIED rc=$_freezer_rc output=$_freezer_out"; } ;;
      *) RESTORE=incomplete; log "APP_FREEZER_RESTORE_FAILED rc=$_freezer_rc output=$_freezer_out" ;;
    esac
  else
    RESTORE=incomplete
    log "APP_FREEZER_BACKEND_MISSING_WITH_OWNERSHIP; restore deferred"
  fi
fi

# 3b. Failed restore is a hard stop: preserve APK, HOLD, journals and ownership markers.
#     A persistent service.d hook retries once per boot, without a hot loop.
if [ "$RESTORE" = incomplete ]; then
  install_recovery_hook || log "MANUAL_RECOVERY_REQUIRED; APK/JOURNALS/HOLD/OWNERSHIP_MARKERS_PRESERVED"
  log "UNINSTALL_DEFERRED restore=incomplete; APK uninstall forbidden until recovery succeeds"
  exit 0
fi

# 3c. Clean volatile FC artifacts only after restore and ownership verification.
if [ ! -f "$ROOT/fc/backend.sh" ] && [ "$RESTORE" = nothing ]; then
  # Backend is absent and all ownership markers were confirmed absent above; daemons were stopped.
  rm -f "$ROOT/fc/daemon.pid" "$ROOT/fc/nodes" "$ROOT/fc/presign" "$ROOT/fc/effect" "$ROOT/fc/tick" "$ROOT/fc/last_tick" "$ROOT/fc/cap.active" "$ROOT/fc/cap_denied" "$ROOT/fc/cap_pre" "$ROOT/fc/ultimate.state" "$ROOT/fc/ult.state" "$ROOT/fc/ult.yield" 2>/dev/null
  if [ -d "$ROOT/fc/daemon.lock" ]; then rm -f "$ROOT/fc/daemon.lock/owner" 2>/dev/null; rmdir "$ROOT/fc/daemon.lock" 2>/dev/null || true; fi
  log "FC_RUNTIME_CLEANUP_OK backend_missing_no_ownership; volatile artifacts removed; user data retained"
fi
if [ -f "$ROOT/fc/backend.sh" ]; then
  _clean=$(sh "$ROOT/fc/backend.sh" cleanup_runtime 2>&1)
  case "$_clean" in
    OK\|*) log "FC_RUNTIME_CLEANUP_OK $_clean" ;;
    *) RESTORE=incomplete; log "FC_RUNTIME_CLEANUP_INCOMPLETE $_clean; recovery required"; install_recovery_hook || true; exit 0 ;;
  esac
fi

# Restore user-approved display overrides (WM size/density and font scale) when a snapshot exists.
if [ -s "$ROOT/rog/config/display_snapshot" ]; then
  if [ -s "$ROOT/rog/spoof.sh" ]; then
    _display_out=$(sh "$ROOT/rog/spoof.sh" display_restore 2>&1); _display_rc=$?
    case "$_display_out" in
      OK\|display_restored) [ "$_display_rc" -eq 0 ] && log "DISPLAY_DEFAULTS_RESTORE_OK" || { RESTORE=incomplete; log "DISPLAY_DEFAULTS_RESTORE_UNVERIFIED rc=$_display_rc output=$_display_out"; } ;;
      *) RESTORE=incomplete; log "DISPLAY_DEFAULTS_RESTORE_FAILED rc=$_display_rc output=$_display_out" ;;
    esac
  else
    RESTORE=incomplete
    log "DISPLAY_RESTORE_BACKEND_MISSING_WITH_SNAPSHOT"
  fi
fi
if [ "$RESTORE" = incomplete ]; then
  install_recovery_hook || log "DISPLAY_OR_ROM_RESTORE_RECOVERY_HOOK_FAILED"
  log "UNINSTALL_DEFERRED restore=incomplete; APK and ownership state retained"
  exit 0
fi

# 3c.0 Remove only ROG MANAGER-generated Device Faker configuration. The provider
# owns /data/adb/device_faker itself; never delete that directory or its backup.
# Run after ROG daemons stop and FC restoration succeeds. A malformed marker layout
# is left untouched and reported for manual review.
if [ -x "$MODDIR/payload/rog/spoof.sh" ] || [ -f "$MODDIR/payload/rog/spoof.sh" ]; then
  _faker_out=$(sh "$MODDIR/payload/rog/spoof.sh" cleanup 2>&1)
  case "$_faker_out" in
    OK\|device_faker_cleanup) log "DEVICE_FAKER_ROG_BLOCK_REMOVED backup_preserved=1 provider_directory_preserved=1" ;;
    *) log "DEVICE_FAKER_CLEANUP_DEFERRED output=$_faker_out; provider config left untouched"; install_recovery_hook || log "DEVICE_FAKER_RECOVERY_HOOK_FAILED"; log "UNINSTALL_DEFERRED device_faker_cleanup_incomplete; APK retained"; exit 0 ;;
  esac
else
  log "DEVICE_FAKER_CLEANUP_SKIPPED spoof_script_missing"
fi

# 3c.0 Native Net Switcher owns only ROG_NETSWITCH chains. Remove both families before the module
# ownership marker or APK is released. On failure, retain the app and install the persistent recovery hook.
NET_BACKEND="$ROOT/rog/net_switcher.sh"
[ -s "$NET_BACKEND" ] || NET_BACKEND="$MODDIR/payload/rog/net_switcher.sh"
if [ -s "$NET_BACKEND" ]; then
  _net_out=$(sh "$NET_BACKEND" cleanup 2>&1)
  _net_rc=$?
  case "$_net_out" in
    OK\|*) [ "$_net_rc" -eq 0 ] && log "NET_SWITCHER_CLEANUP_OK $_net_out" || { log "NET_SWITCHER_CLEANUP_UNVERIFIED rc=$_net_rc output=$_net_out"; install_recovery_hook || true; log "UNINSTALL_DEFERRED net_switcher_cleanup_incomplete; APK retained"; exit 0; } ;;
    *) log "NET_SWITCHER_CLEANUP_FAILED rc=$_net_rc output=$_net_out; app and ownership retained"; install_recovery_hook || true; log "UNINSTALL_DEFERRED net_switcher_cleanup_incomplete; APK retained"; exit 0 ;;
  esac
elif [ -s "$ROOT/rog/config/net_switcher/blocked_apps" ]; then
  log "NET_SWITCHER_BACKEND_MISSING_WITH_STATE; cleanup deferred"
  install_recovery_hook || true
  log "UNINSTALL_DEFERRED net_switcher_backend_missing; APK retained"
  exit 0
else
  log "NET_SWITCHER_CLEANUP_SKIPPED no_backend_no_state"
fi

# 3c.1 Temporary FPS files are safe to remove after restore and daemon stop; do this even if PackageManager
# is unavailable, so a deferred APK cleanup does not leave transient recording files behind.
if [ -n "$FPS_TMP" ] && [ -d "$FPS_TMP" ]; then
  rm -rf "$FPS_TMP" 2>/dev/null && log "FPS_TMP_REMOVED $FPS_TMP"
fi

# 3d. Release module ownership ONLY after a successful restore. The standalone installer refuses to run while
#     .aio-module-version exists, so a leftover marker would block the standalone engine after the module is gone.
rm -f "$ROOT/.aio-module-version" "$ROOT/.aio-module-id" 2>/dev/null && log "AIO_OWNERSHIP_MARKERS_REMOVED"
# PackageManager/Binder work is deliberately deferred. KernelSU may execute this
# hook during early boot, before system_server is ready. The persistent service.d
# recovery owns APK removal, standalone-hook restore and final purge.
if install_recovery_hook; then
  log "UNINSTALL_DEFERRED_TO_SERVICE_D hook=$RECOVERY_HOOK pending=$PENDING"
else
  log "UNINSTALL_RECOVERY_HOOK_INSTALL_FAILED; pending marker and ownership data preserved"
fi
log "UNINSTALL_EARLY_PHASE_COMPLETE restore=$RESTORE"
exit 0
