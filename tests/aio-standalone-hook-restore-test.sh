#!/system/bin/sh
set -eu
ROOT_SRC=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
UN="$ROOT_SRC/aio-template/uninstall.sh"
REC="$ROOT_SRC/aio-template/fc-recovery.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-hook-restore.XXXXXX")
trap 'rm -rf "$T"' EXIT INT TERM
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }

sed -n '/^restore_standalone_hook() {/,/^}/p' "$REC" > "$T/recovery-helper.sh"
ok helper_absent_from_early_uninstall "$(grep -c '^restore_standalone_hook() {' "$UN" || true)" 0
ok helper_present_in_recovery "$(grep -c '^restore_standalone_hook() {' "$T/recovery-helper.sh")" 1

run_helper(){
  _helper="$1"
  ( ROOT="$T/root" SERVICE_D_DIR="$T/service.d" BACKUP_ROOT="$T/backups"
    log(){ echo "$*" >> "$T/helper.log"; }
    . "$_helper"
    restore_standalone_hook )
}

# No prior standalone hook: successful no-op.
mkdir -p "$T/root" "$T/service.d" "$T/backups"
run_helper "$T/recovery-helper.sh"
ok no_prior_hook_noop "$?" 0

# Valid backup: restore byte-identically, secure permissions, and remove pointer.
mkdir -p "$T/backups/aio-hook-1/service.d"
printf '#!/system/bin/sh\nsh /data/adb/rog_manager/boot-service.sh\n' > "$T/backups/aio-hook-1/service.d/rogbattery.sh"
chmod 0700 "$T/backups/aio-hook-1/service.d/rogbattery.sh"
printf '%s\n' "$T/backups/aio-hook-1" > "$T/root/.aio-backup-path"
run_helper "$T/recovery-helper.sh"
ok valid_backup_restored "$(cmp -s "$T/backups/aio-hook-1/service.d/rogbattery.sh" "$T/service.d/rogbattery.sh" && echo yes || echo no)" yes
ok restored_hook_mode "$(stat -c %a "$T/service.d/rogbattery.sh")" 700
ok backup_pointer_removed "$([ -e "$T/root/.aio-backup-path" ] && echo present || echo gone)" gone

# Idempotent retry when the exact hook is already present.
printf '%s\n' "$T/backups/aio-hook-1" > "$T/root/.aio-backup-path"
run_helper "$T/recovery-helper.sh"
ok identical_existing_hook_accepted "$?" 0
ok identical_existing_pointer_removed "$([ -e "$T/root/.aio-backup-path" ] && echo present || echo gone)" gone

# Never overwrite a different service.d hook.
printf '%s\n' "$T/backups/aio-hook-1" > "$T/root/.aio-backup-path"
printf 'other-hook\n' > "$T/service.d/rogbattery.sh"
if run_helper "$T/recovery-helper.sh"; then v=0; else v=$?; fi
ok conflicting_hook_fails_closed "$([ "$v" -ne 0 ] && echo yes || echo no)" yes
ok conflicting_hook_preserved "$(cat "$T/service.d/rogbattery.sh")" other-hook
ok conflict_keeps_backup_pointer "$([ -f "$T/root/.aio-backup-path" ] && echo kept || echo lost)" kept

# Invalid pointer and missing backup fail closed.
rm -f "$T/service.d/rogbattery.sh"
printf '%s\n' "$T/untrusted" > "$T/root/.aio-backup-path"
if run_helper "$T/recovery-helper.sh"; then v=0; else v=$?; fi
ok invalid_backup_path_rejected "$([ "$v" -ne 0 ] && echo yes || echo no)" yes
mkdir -p "$T/backups/aio-hook-../../evil/service.d"
printf 'outside\n' > "$T/backups/aio-hook-../../evil/service.d/rogbattery.sh"
printf '%s\n' "$T/backups/aio-hook-../../evil" > "$T/root/.aio-backup-path"
if run_helper "$T/recovery-helper.sh"; then v=0; else v=$?; fi
ok traversal_backup_path_rejected "$([ "$v" -ne 0 ] && echo yes || echo no)" yes
printf '%s\n' "$T/backups/aio-hook-missing" > "$T/root/.aio-backup-path"
if run_helper "$T/recovery-helper.sh"; then v=0; else v=$?; fi
ok missing_backup_rejected "$([ "$v" -ne 0 ] && echo yes || echo no)" yes
ok failed_restore_keeps_pointer "$([ -f "$T/root/.aio-backup-path" ] && echo kept || echo lost)" kept

# Boot hook must not launch standalone engine while active AIO owns the runtime.
BOOT="$ROOT_SRC/app/src/main/assets/payload/boot-service.sh"
ok boot_guard_detects_active_aio "$(grep -c 'AIO module owns runtime; standalone boot hook skipped' "$BOOT")" 1
ok boot_guard_checks_module_disable_state "$(grep -c 'AIO_MOD/disable' "$BOOT")" 2
AIO_SERVICE="$ROOT_SRC/aio-template/service.sh"
_hook_marker_line=$(grep -n 'printf.*_hk.*aio-backup-path.tmp' "$AIO_SERVICE" | head -n1 | cut -d: -f1)
_hook_move_line=$(grep -n 'mv -n /data/adb/service.d/rogbattery.sh' "$AIO_SERVICE" | head -n1 | cut -d: -f1)
if [ -n "$_hook_marker_line" ] && [ -n "$_hook_move_line" ] && [ "$_hook_marker_line" -lt "$_hook_move_line" ]; then v=yes; else v=no; fi
ok backup_pointer_committed_before_move "$v" yes
ok uninstall_installs_recovery_hook "$(grep -c 'install_recovery_hook' "$UN" | awk '{print ($1 > 0) ? 1 : 0}')" 1

printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
