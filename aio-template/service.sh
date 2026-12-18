#!/system/bin/sh
# Alat dasar lewat busybox KernelSU (cadangan toybox): /system/bin/sleep, tr, tail, wc
# pernah failed (ENOENT) di lingkungan service/daemon.
_BB=/data/adb/ksu/bin/busybox
[ -x "$_BB" ] || _BB=/system/bin/toybox
for _c in cat cut date grep head sed sleep tail tr wc; do
    eval "$_c() { \"\$_BB\" $_c \"\$@\"; }"
done
# Kynos88 - single owner for ROG and Fast Charging root daemons.
MODDIR=${0%/*}
ROOT=/data/adb/rog_manager
LEGACY_ROOT=/data/adb/rogbattery
LOG="$ROOT/logs/aio-service.log"
mkdir -p "$ROOT/logs" 2>/dev/null
if [ -d "$LEGACY_ROOT" ] && [ ! -f "$ROOT/.legacy-runtime-copied" ]; then
  mkdir -p "$ROOT"
  if cp -pnR "$LEGACY_ROOT"/. "$ROOT"/ 2>/dev/null; then
    : > "$ROOT/.legacy-runtime-copied"
  else
    echo "[$(date '+%F %T' 2>/dev/null)] LEGACY_RUNTIME_MIGRATION_FAILED; engines not started" >> "$LOG"
    exit 1
  fi
fi
log() { echo "[$(date '+%F %T' 2>/dev/null)] $*" >> "$LOG"; }
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
sleep 5

# Install/update the launcher APK in a background worker. Retries, waits and verification never
# delay the staging or the ROG/FC engines; a failed APK leaves the old APK file and app data untouched.
APK="$MODDIR/rog-manager.apk"
apk_want() { tr -cd '0-9' < "$MODDIR/rog-manager.versionCode" 2>/dev/null; }
apk_have() { dumpsys package com.kynos88.rog 2>/dev/null | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -n 1; }
apk_installed_path() {
  _p=$(/system/bin/pm path com.kynos88.rog </dev/null 2>/dev/null | sed -n 's/^package://p' | head -n 1)
  [ -n "$_p" ] && [ -r "$_p" ] && { echo "$_p"; return 0; }
  _cp=$(dumpsys package com.kynos88.rog 2>/dev/null | sed -n 's/^[[:space:]]*codePath=//p' | head -n 1)
  [ -n "$_cp" ] && [ -r "$_cp/base.apk" ] && { echo "$_cp/base.apk"; return 0; }
  return 1
}
apk_hash() {
  [ -s "$1" ] || return 1
  command -v sha256sum >/dev/null 2>&1 || return 1
  sha256sum "$1" 2>/dev/null | cut -d' ' -f1
}
apk_verified() {
  # Require the new package to be visible through PackageManager, readable on disk,
  # and at the exact expected version before the legacy package can be removed.
  _want_code=$(apk_want)
  _path=$(/system/bin/pm path "$CURRENT_PKG" </dev/null 2>/dev/null | sed -n 's/^package://p' | head -n 1)
  [ -n "$_path" ] && [ -r "$_path" ] || return 1
  _have_code=$(apk_have)
  [ -n "$_want_code" ] && [ "$_have_code" = "$_want_code" ] || return 1
  _want_hash=$(apk_hash "$APK")
  _have_hash=$(apk_hash "$_path")
  [ -n "$_want_hash" ] && [ -n "$_have_hash" ] && [ "$_have_hash" = "$_want_hash" ]
}
apk_up_to_date() { apk_verified; }
grant_main_overlay() {
  _APP_OPS=$(command -v appops 2>/dev/null)
  [ -n "$_APP_OPS" ] || [ ! -x /system/bin/appops ] || _APP_OPS=/system/bin/appops
  [ -n "$_APP_OPS" ] || { log "TOAST_OVERLAY_PERMISSION_PENDING appops_unavailable package=$CURRENT_PKG"; return 1; }
  "$_APP_OPS" set "$CURRENT_PKG" SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 || true
  _overlay_state=$("$_APP_OPS" get "$CURRENT_PKG" SYSTEM_ALERT_WINDOW 2>/dev/null)
  case "$_overlay_state" in
    *allow*) log "TOAST_OVERLAY_PERMISSION_VERIFIED package=$CURRENT_PKG"; return 0 ;;
    *) log "TOAST_OVERLAY_PERMISSION_NOT_VERIFIED package=$CURRENT_PKG state=${_overlay_state:-unknown}"; return 1 ;;
  esac
}
run_pm_install() {
  # Verified on Android 16 (u:r:ksu:s0): both the staged APK and the stdout/stderr
  # capture file must live in /data/local/tmp labeled u:object_r:shell_data_file:s0,
  # with stdin bound to /dev/null so Binder FD transfer to system_server succeeds.
  TMP_APK=/data/local/tmp/rog-manager-aio.apk
  TMP_OUT=/data/local/tmp/rog-manager-pm.out
  rm -f "$TMP_APK" "$TMP_OUT"
  cp -f "$APK" "$TMP_APK" 2>/dev/null || return 1
  chown 2000:2000 "$TMP_APK" 2>/dev/null
  chmod 0644 "$TMP_APK" 2>/dev/null
  chcon u:object_r:shell_data_file:s0 "$TMP_APK" 2>/dev/null

  : > "$TMP_OUT" 2>/dev/null
  chown 2000:2000 "$TMP_OUT" 2>/dev/null
  chmod 0666 "$TMP_OUT" 2>/dev/null
  chcon u:object_r:shell_data_file:s0 "$TMP_OUT" 2>/dev/null

  _rc=1
  if /system/bin/pm install -r "$TMP_APK" </dev/null >"$TMP_OUT" 2>&1; then
    _rc=0
  fi

  [ -s "$TMP_OUT" ] && cat "$TMP_OUT" >> "$LOG" 2>/dev/null
  rm -f "$TMP_APK" "$TMP_OUT"
  return $_rc
}
# PackageManager can answer "not installed" (or fail) long before it is ready after boot. Wait until the
# framework itself answers; bounded (12 x 5 s) so nothing here can hang.
wait_pm_ready() {
  _w=0
  while [ "$_w" -lt 12 ]; do
    if /system/bin/pm path android </dev/null >/dev/null 2>&1 || dumpsys package android >/dev/null 2>&1; then return 0; fi
    _w=$((_w+1)); sleep 5
  done
  return 1
}
# Migration: the app id changed from com.kynos88.rog to com.kynos88.rog. Remove the old package once, only
# after PackageManager is ready. Never touches the current package; retried a few times; runs in the background worker.
LEGACY_PKG=com.kynos88.rogbattery
CURRENT_PKG=com.kynos88.rog
legacy_toast_helper_cleanup() {
  _old_helper_pkg=com.kynos88.rogtoast
  wait_pm_ready || { log "LEGACY_TOAST_HELPER_CLEANUP_SKIPPED package_manager_not_ready"; return 1; }
  apk_verified || { log "LEGACY_TOAST_HELPER_CLEANUP_SKIPPED main_app_not_verified"; return 1; }
  _helper_path_out=$(/system/bin/pm path "$_old_helper_pkg" </dev/null 2>&1)
  _helper_path_rc=$?
  case "$_helper_path_out" in
    *Failure*|*Exception*|*"Failed transaction"*) log "LEGACY_TOAST_HELPER_PM_UNKNOWN output=$_helper_path_out"; return 1 ;;
    package:*) ;;
    *)
      if [ "$_helper_path_rc" -eq 0 ]; then
        log "LEGACY_TOAST_HELPER_ABSENT package=$_old_helper_pkg"
        return 0
      fi
      log "LEGACY_TOAST_HELPER_PM_UNKNOWN rc=$_helper_path_rc output=$_helper_path_out"
      return 1
      ;;
  esac
  if command -v pidof >/dev/null 2>&1 && pidof "$_old_helper_pkg" >/dev/null 2>&1; then
    log "LEGACY_TOAST_HELPER_CLEANUP_DEFERRED active_process=$_old_helper_pkg"
    return 1
  fi
  # Exact legacy package only; -k preserves its data directory for recoverability.
  _remove_out=$(/system/bin/pm uninstall -k "$_old_helper_pkg" </dev/null 2>&1)
  log "LEGACY_TOAST_HELPER_UNINSTALL output=${_remove_out:-no_output}"
  _helper_path_out=$(/system/bin/pm path "$_old_helper_pkg" </dev/null 2>&1)
  _helper_path_rc=$?
  case "$_helper_path_out" in
    package:*) log "LEGACY_TOAST_HELPER_REMOVE_FAILED package=$_old_helper_pkg"; return 1 ;;
    *Failure*|*Exception*|*"Failed transaction"*) log "LEGACY_TOAST_HELPER_REMOVE_UNKNOWN output=$_helper_path_out"; return 1 ;;
  esac
  [ "$_helper_path_rc" -eq 0 ] || { log "LEGACY_TOAST_HELPER_REMOVE_UNKNOWN rc=$_helper_path_rc"; return 1; }
  return 0
}
legacy_pkg_cleanup() {
  [ "$LEGACY_PKG" != "$CURRENT_PKG" ] || return 0
  # Defense in depth: this function is called only after apk_install_worker succeeds,
  # and independently verifies the new package before touching the legacy one.
  wait_pm_ready || { log "LEGACY_PKG_CLEANUP_SKIPPED package manager not ready; retry next boot"; return 1; }
  apk_verified || { log "LEGACY_PKG_CLEANUP_SKIPPED new APK not verified; legacy package retained"; return 1; }
  _t=1
  while [ "$_t" -le 3 ]; do
    if ! /system/bin/pm path "$LEGACY_PKG" </dev/null >/dev/null 2>&1; then
      log "LEGACY_PKG_ABSENT $LEGACY_PKG"
      return 0
    fi
    # Do not remove an old package while one of its processes is still active.
    if command -v pidof >/dev/null 2>&1 && pidof "$LEGACY_PKG" >/dev/null 2>&1; then
      log "LEGACY_PKG_CLEANUP_DEFERRED active_process=$LEGACY_PKG"
      return 1
    fi
    /system/bin/pm uninstall -k "$LEGACY_PKG" </dev/null >/dev/null 2>&1 || true
    _t=$((_t+1)); sleep 3
  done
  /system/bin/pm path "$LEGACY_PKG" </dev/null >/dev/null 2>&1 && { log "LEGACY_PKG_REMOVE_FAILED $LEGACY_PKG; retry next boot"; return 1; }
  return 0
}
apk_install_worker() {
  if [ ! -s "$APK" ]; then
    log "APK_MISSING; legacy package retained; module engines continue"
    return 1
  fi
  TRY=0
  while [ "$TRY" -lt 12 ]; do
    if /system/bin/pm path android </dev/null >/dev/null 2>&1 || dumpsys package android >/dev/null 2>&1; then
      break
    fi
    TRY=$((TRY+1)); sleep 5
  done
  if [ "$TRY" -ge 12 ]; then
    log "APK_INSTALL_BLOCKED PackageManager not ready; legacy package retained"
    return 1
  fi
  if apk_verified; then
    log "APK_UP_TO_DATE_VERIFIED package=$CURRENT_PKG have=$(apk_have) want=$(apk_want)"
    grant_main_overlay || true
    return 0
  fi
  _try=1
  while [ "$_try" -le 12 ]; do
    if run_pm_install; then
      if apk_verified; then
        log "APK_INSTALL_OK try=$_try/12 package=$CURRENT_PKG have=$(apk_have) want=$(apk_want)"
        grant_main_overlay || true
        return 0
      fi
      log "APK_VERIFY_FAILED try=$_try/12 package=$CURRENT_PKG have=$(apk_have) want=$(apk_want)"
    else
      log "APK_INSTALL_RETRY try=$_try/12; old package and app data kept"
    fi
    _try=$((_try+1))
    [ "$_try" -le 12 ] && sleep 10
  done
  log "APK_INSTALL_FAILED after 12 tries; legacy package retained; engines continue"
  return 1
}
# Refuse duplicate legacy engines instead of silently racing their sysfs writers.
# Disabled/removed modules are ignored. User data and legacy modules are never modified here.
LEGACY_IDS="mode_switcher_kernel_anymore_rog fastcharging rogbattery_devicefaker smooth_thermals rog_battery_companion rogbattery_toasthelper ultimatum_engine"
CONFLICTS=""
for _id in $LEGACY_IDS; do
  _dir="/data/adb/modules/$_id"
  if [ -d "$_dir" ] && [ ! -f "$_dir/disable" ] && [ ! -f "$_dir/remove" ]; then
    CONFLICTS="$CONFLICTS $_id"
  fi
done
if [ -n "$CONFLICTS" ]; then
  log "ENGINES_NOT_STARTED|legacy_module_conflict:$CONFLICTS"
  exit 1
fi

# Critical order: install and verify the new APK first. Never remove the old package on
# missing APK, PackageManager failure, install failure, or package/version verification failure.
(
  if apk_install_worker; then
    legacy_pkg_cleanup || log "LEGACY_PKG_CLEANUP_PENDING; retry next boot"
    legacy_toast_helper_cleanup || log "LEGACY_TOAST_HELPER_CLEANUP_PENDING; retry next boot"
  else
    log "PACKAGE_MIGRATION_DEFERRED; legacy package untouched"
  fi
) &
log "APK_WORKER_STARTED pid=$!"

# --- AIO-owned runtime staging (replaces the APK installer copy path, which is now
# blocked while this module exists). Atomic per-file replace keeps running shells on
# their old inode; config/history directories are never overwritten; a backup is taken first.
STAGE_VERSION=50
mkdir -p "$ROOT" "$ROOT/logs" 2>/dev/null
[ -s "$ROOT/.aio-module-id" ] || echo rog_manager > "$ROOT/.aio-module-id"
_mver=$(sed -n 's/^versionCode=//p' "$MODDIR/module.prop" 2>/dev/null | head -n 1)
[ -n "$_mver" ] && echo "$_mver" > "$ROOT/.aio-module-version"

stage_file() { # src dst mode ; cp to temp then mv (atomic replace)
  cp "$1" "$2.tmp.$$" && chmod "$3" "$2.tmp.$$" && mv -f "$2.tmp.$$" "$2"
}

stage_runtime() {
  _cur=$(cat "$ROOT/.payload-version" 2>/dev/null)
  if [ "$_cur" = "$STAGE_VERSION" ]; then log "STAGE_UP_TO_DATE version=$STAGE_VERSION"; return 0; fi
  _src="$MODDIR/payload"
  _list="rog/app_freezer.sh rog/restore_defaults.sh rog/backend.sh rog/mode.sh rog/gamed.sh rog/gamed.pre-shim.sh rog/game_lib.sh rog/util.sh rog/spoof.sh rog/preset.sh rog/tuning.sh rog/tuning_common.sh rog/tuning_engine.sh rog/customize.sh rog/net_switcher.sh rog/service.sh rog/module.prop rog/NOTICE.txt fc/backend.sh fc/service.sh fc/integrity.sha256"
  for _f in $_list rog/zygisk/arm64-v8a.so; do
    [ -s "$_src/$_f" ] || { log "STAGE_FAILED|payload_missing:$_f"; return 1; }
  done
  _backup_root="/data/adb/rog_manager-backups"
  mkdir -p "$_backup_root" 2>/dev/null || { log "STAGE_FAILED|backup_parent_mkdir"; return 1; }
  chmod 0700 "$_backup_root" 2>/dev/null || { log "STAGE_FAILED|backup_parent_permissions"; return 1; }
  _bk_base="$_backup_root/aio-stage-$STAGE_VERSION-$(date +%Y%m%d-%H%M%S 2>/dev/null)"
  _bk="$_bk_base"; _n=0
  while [ -e "$_bk" ]; do _n=$((_n+1)); _bk="$_bk_base-$_n"; done
  mkdir "$_bk" 2>/dev/null || { log "STAGE_FAILED|backup_mkdir"; return 1; }
  for _d in rog fc; do
    [ -d "$ROOT/$_d" ] || continue
    cp -pR "$ROOT/$_d" "$_bk/" 2>/dev/null || { log "STAGE_FAILED|backup_failed:$_d"; return 1; }
  done
  mkdir -p "$ROOT/rog/config" "$ROOT/rog/zygisk" "$ROOT/fc" "$ROOT/logs" 2>/dev/null || { log "STAGE_FAILED|mkdir_runtime"; return 1; }
  for _f in $_list; do
    stage_file "$_src/$_f" "$ROOT/$_f" 700 || { log "STAGE_FAILED|copy:$_f"; return 1; }
  done
  mkdir -p "$ROOT/rog/zygisk" 2>/dev/null
  stage_file "$_src/rog/zygisk/arm64-v8a.so" "$ROOT/rog/zygisk/arm64-v8a.so" 644 || { log "STAGE_FAILED|copy:zygisk"; return 1; }
  echo "$STAGE_VERSION" > "$ROOT/.payload-version.tmp" && mv -f "$ROOT/.payload-version.tmp" "$ROOT/.payload-version"
  log "STAGED version=$STAGE_VERSION backup=$_bk"
}

# The standalone boot hook must not coexist with this module's boot coordinator.
# Persist the recovery pointer before moving the hook, so an interrupted move can be retried.
if [ -f /data/adb/service.d/rogbattery.sh ]; then
  _hk="/data/adb/rog_manager-backups/aio-hook-$(date +%Y%m%d-%H%M%S 2>/dev/null)"
  if ! mkdir -p "$_hk/service.d" 2>/dev/null || ! printf '%s\n' "$_hk" > "$ROOT/.aio-backup-path.tmp" || ! mv -f "$ROOT/.aio-backup-path.tmp" "$ROOT/.aio-backup-path"; then
    rm -f "$ROOT/.aio-backup-path.tmp" 2>/dev/null
    log "SERVICE_D_HOOK_RETIRE_FAILED pointer_not_committed; engines not started"
    exit 1
  fi
  if mv -n /data/adb/service.d/rogbattery.sh "$_hk/service.d/rogbattery.sh" && [ ! -e /data/adb/service.d/rogbattery.sh ]; then
    log "SERVICE_D_HOOK_RETIRED backup=$_hk/service.d/rogbattery.sh"
  else
    rm -f "$ROOT/.aio-backup-path" "$ROOT/.aio-backup-path.tmp" 2>/dev/null
    log "SERVICE_D_HOOK_RETIRE_FAILED move_not_verified; engines not started"
    exit 1
  fi
fi

stage_runtime || { log "ENGINES_NOT_STARTED|staging_failed"; exit 1; }
[ -s "$ROOT/.aio-module-id" ] || { log "ERROR runtime marker missing; engines not started"; exit 1; }
# Retire old ROG-only thermal reason markers. Charge Limit is recomputed by the
# FC daemon from current SOC and its persisted stop/resume settings.
rm -f "$ROOT/fc/reasons/thermal" "$ROOT/fc/reasons/hard" "$ROOT/fc/thermal_state" "$ROOT/fc/hardcap" 2>/dev/null

# Start exactly one ROG service and one FC service. Their own singleton guards remain active.
if [ -s "$ROOT/rog/service.sh" ]; then
  # Clear the persistent stop marker only when AIO is starting its ROG engine.
  rm -f "$ROOT/rog/.uninstalling"
  nohup sh "$ROOT/rog/service.sh" >> "$ROOT/logs/rog-service.log" 2>&1 &
  log "ROG_SERVICE_LAUNCHED pid=$!"
else log "ERROR ROG service missing"; fi
if [ -s "$ROOT/fc/service.sh" ]; then
  nohup sh "$ROOT/fc/service.sh" >> "$ROOT/logs/fc-service.log" 2>&1 &
  log "FC_SERVICE_LAUNCHED pid=$!"
else log "ERROR FC service missing"; fi

# Keep a small health marker for the APK; actual engine status is read from each backend.
echo "$(date +%s)" > "$ROOT/.aio-service-started"
