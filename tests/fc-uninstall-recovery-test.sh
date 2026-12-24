#!/system/bin/sh
# Regression tests for deferred FC restore + persistent uninstall recovery.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
UN="$ROOT/aio-template/uninstall.sh"
HOOK_SRC="$ROOT/aio-template/fc-recovery.sh"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT INT TERM
R="$T/root"; M="$T/module"; H="$T/service.d/rogmanager-fc-recovery.sh"; BIN="$T/bin"
mkdir -p "$R/fc" "$R/rog" "$R/logs" "$M" "$T/service.d" "$BIN"
: > "$T/app-installed"
echo 451 > "$R/.aio-module-version"; echo rog_manager > "$R/.aio-module-id"
echo ce > "$R/fc/hold"; echo '/fake/node|1|0' > "$R/fc/hold.journal"
echo '/fake/cap|5000000|3000000' > "$R/fc/cap.journal"
echo /fake/cap-node > "$R/fc/cap.active"; echo 1 > "$R/fc/forced"
echo foreign-value > "$T/foreign-node"
cp "$HOOK_SRC" "$M/fc-recovery.sh"
cat > "$R/fc/backend.sh" <<'EOF'
#!/bin/sh
if [ -f "$ROG_TEST_RESTORE_FAIL" ]; then echo 'ERR|simulated restore failure'; exit 1; fi
# Simulated verified restore clears only ROG-owned markers/journals. Foreign node is external.
rm -f "$ROG_ROOT/fc/hold" "$ROG_ROOT/fc/hold.journal" "$ROG_ROOT/fc/cap.journal" "$ROG_ROOT/fc/cap.active" "$ROG_ROOT/fc/forced" "$ROG_ROOT/fc/restore_fail"
echo 'OK|mock restore verified'
EOF
chmod 0755 "$R/fc/backend.sh"
cat > "$BIN/pm" <<'EOF'
#!/bin/sh
case "$1" in
  path)
    case "$2" in
      android) [ "${ROG_TEST_PM_READY:-1}" = 1 ] && exit 0 || exit 1 ;;
      com.kynos88.rog)
        [ "${ROG_TEST_PM_ERROR:-0}" = 1 ] && { echo 'Failed transaction (2147483646)' >&2; exit 1; }
        [ -f "$ROG_TEST_APP" ] && { echo 'package:/data/app/mock/base.apk'; exit 0; }
        echo 'Error: package not found' >&2; exit 1
        ;;
    esac
    exit 1
    ;;
  list)
    if [ "$2" = packages ]; then
      [ "${ROG_TEST_PM_ERROR:-0}" = 1 ] && { echo 'Failed transaction (2147483646)' >&2; exit 1; }
      [ -f "$ROG_TEST_APP" ] && echo "package:$4" 2>/dev/null
      exit 0
    fi
    ;;
  uninstall)
    echo "$*" >> "$ROG_TEST_PM_LOG"
    rm -f "$ROG_TEST_APP"
    echo Success
    exit 0
    ;;
esac
exit 1
EOF
cat > "$BIN/getprop" <<'EOF'
#!/bin/sh
[ "$1" = sys.boot_completed ] && { echo 1; exit 0; }
exit 0
EOF
cat > "$BIN/sleep" <<'EOF'
#!/bin/sh
exit 0
EOF
chmod 0755 "$BIN/pm" "$BIN/getprop" "$BIN/sleep"
export PATH="$BIN:$PATH" ROG_ROOT="$R" ROG_APK_PKG=com.kynos88.rog ROG_FPS_TMP="$T/fps" ROG_RECOVERY_HOOK="$H" ROG_RECOVERY_LOG="$R/logs/recovery.log" ROG_PM="$BIN/pm" ROG_TEST_APP="$T/app-installed" ROG_TEST_PM_LOG="$T/pm.log" ROG_TEST_RESTORE_FAIL="$T/restore.fail"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
run_un(){ ROG_RECOVERY_HOOK="$H" sh "$UN" >/dev/null 2>&1; }
# First uninstall: restore failure must defer APK removal and preserve all evidence.
: > "$ROG_TEST_RESTORE_FAIL"
run_un
ok failed_restore_keeps_apk "$([ -f "$ROG_TEST_APP" ] && echo yes || echo no)" yes
ok failed_restore_keeps_hold "$([ -f "$R/fc/hold" ] && echo yes || echo no)" yes
ok failed_restore_keeps_hold_journal "$([ -s "$R/fc/hold.journal" ] && echo yes || echo no)" yes
ok failed_restore_keeps_cap_journal "$([ -s "$R/fc/cap.journal" ] && echo yes || echo no)" yes
ok failed_restore_keeps_active_markers "$([ -s "$R/fc/cap.active" ] && [ -s "$R/fc/forced" ] && echo yes || echo no)" yes
ok failed_restore_keeps_aio_marker "$([ -f "$R/.aio-module-version" ] && echo yes || echo no)" yes
ok failed_restore_installs_hook "$([ -x "$H" ] && echo yes || echo no)" yes
ok failed_restore_persists_pending "$([ -f "$R/fc/uninstall.pending" ] && echo yes || echo no)" yes
ok failed_restore_does_not_uninstall_app "$([ -f "$T/pm.log" ] && wc -l < "$T/pm.log" | tr -d ' ' || echo 0)" 0
# Repeated uninstall call remains deferred and does not destroy the recovery hook.
run_un
ok repeated_uninstall_keeps_apk "$([ -f "$ROG_TEST_APP" ] && echo yes || echo no)" yes
ok repeated_uninstall_keeps_hook "$([ -x "$H" ] && echo yes || echo no)" yes
# Simulated reboot attempt with restore still failing: hook stays, app/journals stay.
sh "$H" >/dev/null 2>&1; rc=$?
ok reboot_restore_failure_nonzero "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok recovery_failure_keeps_hook "$([ -x "$H" ] && echo yes || echo no)" yes
ok recovery_failure_keeps_apk "$([ -f "$ROG_TEST_APP" ] && echo yes || echo no)" yes
ok recovery_failure_keeps_hold "$([ -f "$R/fc/hold" ] && echo yes || echo no)" yes
# Next simulated reboot: restore succeeds, then and only then remove ownership markers and APK.
rm -f "$ROG_TEST_RESTORE_FAIL"
sh "$H" >/dev/null 2>&1; rc=$?
ok reboot_restore_success_rc "$rc" 0
ok recovery_removed_hold "$([ -e "$R/fc/hold" ] && echo present || echo gone)" gone
ok recovery_removed_journals "$([ -e "$R/fc/hold.journal" ] || [ -e "$R/fc/cap.journal" ] && echo present || echo gone)" gone
ok recovery_removed_active_markers "$([ -e "$R/fc/cap.active" ] || [ -e "$R/fc/forced" ] && echo present || echo gone)" gone
ok recovery_removed_aio_marker "$([ -e "$R/.aio-module-version" ] || [ -e "$R/.aio-module-id" ] && echo present || echo gone)" gone
ok recovery_uninstalled_apk "$([ -f "$ROG_TEST_APP" ] && echo present || echo gone)" gone
ok recovery_removed_hook "$([ -e "$H" ] && echo present || echo gone)" gone
ok recovery_removed_pending "$([ -e "$R/fc/uninstall.pending" ] && echo present || echo gone)" gone
ok foreign_node_untouched "$(cat "$T/foreign-node")" foreign-value
ok app_uninstalled_once "$(wc -l < "$T/pm.log" | tr -d ' ')" 1
# If FC restore succeeds but PackageManager is not ready, defer APK removal and keep recovery hook.
R2="$T/root-pm-late"; H2="$T/service.d/rogmanager-fc-recovery-pm-late.sh"; APP2="$T/app-pm-late"
mkdir -p "$R2/fc" "$R2/rog" "$R2/logs"; : > "$APP2"
cat > "$R2/fc/backend.sh" <<'EOF'
#!/bin/sh
echo 'OK|restore complete'
exit 0
EOF
chmod 0755 "$R2/fc/backend.sh"
ROG_ROOT="$R2" ROG_APK_PKG=com.kynos88.rog ROG_FPS_TMP="$T/fps-pm-late" ROG_RECOVERY_HOOK="$H2" ROG_PM="$BIN/pm" ROG_RECOVERY_LOG="$R2/logs/recovery.log" ROG_TEST_APP="$APP2" ROG_TEST_PM_LOG="$T/pm-late.log" ROG_TEST_PM_READY=0 sh "$UN" >/dev/null 2>&1
ok pm_not_ready_after_restore_keeps_apk "$([ -f "$APP2" ] && echo yes || echo no)" yes
ok pm_not_ready_after_restore_keeps_hook "$([ -x "$H2" ] && echo yes || echo no)" yes
ok pm_not_ready_after_restore_keeps_pending "$([ -f "$R2/fc/uninstall.pending" ] && echo yes || echo no)" yes
ROG_ROOT="$R2" ROG_APK_PKG=com.kynos88.rog ROG_RECOVERY_HOOK="$H2" ROG_PM="$BIN/pm" ROG_RECOVERY_LOG="$R2/logs/recovery.log" ROG_TEST_APP="$APP2" ROG_TEST_PM_LOG="$T/pm-late.log" ROG_TEST_PM_READY=1 sh "$H2" >/dev/null 2>&1
ok pm_ready_recovery_finishes_app_uninstall "$([ -f "$APP2" ] && echo present || echo gone)" gone
ok pm_ready_recovery_removes_hook "$([ -e "$H2" ] && echo present || echo gone)" gone
# Idempotent second invocation after completion is a no-op.
sh "$H" >/dev/null 2>&1 || true
ok recovery_no_duplicate_uninstall "$(wc -l < "$T/pm.log" | tr -d ' ')" 1
sh -n "$UN" && sh -n "$HOOK_SRC"
ok shell_syntax ok ok
# A Binder/PackageManager transaction error must be UNKNOWN, never ABSENT; keep APK and recovery path.
R3="$T/root-pm-error"; H3="$T/service.d/rogmanager-fc-recovery-pm-error.sh"; APP3="$T/app-pm-error"
mkdir -p "$R3/fc" "$R3/rog" "$R3/logs"; : > "$APP3"
cat > "$R3/fc/backend.sh" <<'EOF'
#!/bin/sh
echo 'OK|restore complete'
exit 0
EOF
chmod 0755 "$R3/fc/backend.sh"
ROG_ROOT="$R3" ROG_APK_PKG=com.kynos88.rog ROG_FPS_TMP="$T/fps-pm-error" ROG_RECOVERY_HOOK="$H3" ROG_PM="$BIN/pm" ROG_RECOVERY_LOG="$R3/logs/recovery.log" ROG_TEST_APP="$APP3" ROG_TEST_PM_LOG="$T/pm-error.log" ROG_TEST_PM_ERROR=1 sh "$UN" >/dev/null 2>&1
ok pm_binder_error_keeps_apk "$( [ -f "$APP3" ] && echo yes || echo no )" yes
ok pm_binder_error_keeps_hook "$( [ -x "$H3" ] && echo yes || echo no )" yes
ok pm_binder_error_keeps_pending "$( [ -f "$R3/fc/uninstall.pending" ] && echo yes || echo no )" yes
ROG_ROOT="$R3" ROG_APK_PKG=com.kynos88.rog ROG_RECOVERY_HOOK="$H3" ROG_PM="$BIN/pm" ROG_RECOVERY_LOG="$R3/logs/recovery.log" ROG_TEST_APP="$APP3" ROG_TEST_PM_LOG="$T/pm-error.log" ROG_TEST_PM_ERROR=1 sh "$H3" >/dev/null 2>&1 || true
ok pm_binder_error_not_absence "$(grep -c 'RECOVERY_APP_STATUS_UNKNOWN' "$R3/logs/recovery.log" 2>/dev/null || true)" 1
# Missing FC backend with no ownership journal: volatile daemon artifacts are cleaned, user data is preserved.
R4="$T/root-no-backend"; H4="$T/service.d/rogmanager-fc-recovery-no-backend.sh"; APP4="$T/app-no-backend"
mkdir -p "$R4/fc" "$R4/rog" "$R4/logs" "$R4/fc/daemon.lock"; : > "$APP4"
echo '123456 1' > "$R4/fc/daemon.pid"; echo '123455 1' > "$R4/fc/daemon.lock/owner"
for f in nodes presign effect tick last_tick; do echo stale > "$R4/fc/$f"; done
echo 'capacity=6000' > "$R4/fc/config"; echo '1 2 3' > "$R4/fc/session"
ROG_ROOT="$R4" ROG_APK_PKG=com.kynos88.rog ROG_FPS_TMP="$T/fps-no-backend" ROG_RECOVERY_HOOK="$H4" ROG_PM="$BIN/pm" ROG_TEST_APP="$APP4" ROG_TEST_PM_LOG="$T/pm-no-backend.log" sh "$UN" >/dev/null 2>&1
ROG_ROOT="$R4" ROG_APK_PKG=com.kynos88.rog ROG_RECOVERY_HOOK="$H4" ROG_PM="$BIN/pm" ROG_TEST_APP="$APP4" ROG_TEST_PM_LOG="$T/pm-no-backend.log" sh "$H4" >/dev/null 2>&1
ok missing_backend_runtime_pid_cleaned "$( [ -e "$R4/fc/daemon.pid" ] && echo present || echo gone )" gone
ok missing_backend_lock_cleaned "$( [ -e "$R4/fc/daemon.lock" ] && echo present || echo gone )" gone
ok missing_backend_root_purged_after_verified_cleanup "$( [ -e "$R4" ] && echo present || echo gone )" gone
ok missing_backend_app_removed_without_keep_flag "$(grep -c 'uninstall -k' "$T/pm-no-backend.log" 2>/dev/null || true)" 0
# Runtime guard contract: service cannot restart FC and backend cannot mutate while pending.
FC_SERVICE="$ROOT/app/src/main/assets/payload/fc/service.sh"
FC_BACKEND="$ROOT/app/src/main/assets/payload/fc/backend.sh"
ok fc_service_honors_pending_marker "$(grep -c 'uninstall.pending' "$FC_SERVICE")" 1
ok fc_backend_blocks_non_restore_actions "$(grep -c 'FC uninstall/recovery is pending' "$FC_BACKEND")" 1
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
