#!/system/bin/sh
# AIO full purge must preserve provider-owned Device Faker data while removing ROG-owned state.
set -eu
SRC=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
UN="$SRC/aio-template/uninstall.sh"; REC="$SRC/aio-template/fc-recovery.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-purge.XXXXXX"); trap 'rm -rf "$T"' EXIT INT TERM
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ex(){ [ -e "$1" ] || [ -L "$1" ] && echo present || echo gone; }
for forbidden in 'wait_pm_ready' 'probe_package' 'pm uninstall' 'restore_standalone_hook' 'purge_all'; do
  if grep -Fq "$forbidden" "$UN"; then echo "FAIL early_uninstall_contains_$forbidden"; FAIL=$((FAIL+1)); else echo "PASS early_uninstall_omits_$forbidden"; PASS=$((PASS+1)); fi
done
grep -q 'UNINSTALL_DEFERRED_TO_SERVICE_D' "$UN" && pass=1 || pass=0
ok deferred_service_d_handoff "$pass" 1
sh -n "$UN" && sh -n "$REC" && pass=1 || pass=0
ok shell_syntax "$pass" 1
grep -q 'probe_package' "$REC" && grep -q 'RECOVERY_APP_ALREADY_ABSENT' "$REC" && pass=1 || pass=0
ok recovery_owns_pm_probe "$pass" 1
grep -q 'restore_standalone_hook' "$REC" && grep -q 'purge_all' "$REC" && pass=1 || pass=0
ok recovery_owns_restore_and_final_purge "$pass" 1
grep -q 'PURGE_DEVICE_FAKER_PROVIDER_DIRECTORY_PRESERVED' "$REC" && ! grep -q 'PURGE_DEVICE_FAKER_DIRECTORY_REMOVED' "$REC" && pass=1 || pass=0
ok recovery_preserves_device_faker_provider_directory "$pass" 1
grep -q 'APP_FREEZER_RESTORE_VERIFIED' "$REC" && grep -q 'APP_FREEZER_RESTORE_OK' "$UN" && pass=1 || pass=0
ok uninstall_restores_app_freezer_ledger_before_purge "$pass" 1
grep -q 'ROG_TUNING_RESTORE_OK' "$UN" && grep -q 'RECOVERY_ROG_TUNING_RESTORE_VERIFIED' "$REC" && pass=1 || pass=0
ok uninstall_restores_manual_tuning_originals_before_purge "$pass" 1
grep -q 'ROG_MODE_BASELINE_RESTORE_OK' "$UN" && grep -q 'RECOVERY_ROG_MODE_BASELINE_RESTORE_VERIFIED' "$REC" && pass=1 || pass=0
ok uninstall_restores_adaptive_cpu_gpu_baseline_before_purge "$pass" 1
grep -q 'ROG_MODE_DEFAULTS_RESTORE_OK' "$UN" && grep -q 'RECOVERY_ROG_MODE_DEFAULTS_RESTORE_VERIFIED' "$REC" && pass=1 || pass=0
ok uninstall_restores_adaptive_non_cpu_gpu_nodes_before_purge "$pass" 1
grep -q 'DISPLAY_DEFAULTS_RESTORE_OK' "$UN" && grep -q 'RECOVERY_DISPLAY_RESTORE_VERIFIED' "$REC" && pass=1 || pass=0
ok uninstall_restores_user_display_overrides_before_purge "$pass" 1
# Isolate purge_all and run it against a sandbox path.
sed -n '/^HOOK_RESTORED=0/,/^# Restore a standalone/p' "$REC" | sed '$d' > "$T/purge.sh"
mkdir -p "$T/data/adb/rog_manager/fc" "$T/data/adb/rog_manager-backups/aio-stage-x" "$T/data/adb/device_faker/config" "$T/data/local/tmp/rogmanager_fps"
echo provider > "$T/data/adb/device_faker/config/config.toml"
echo backup > "$T/data/adb/device_faker/config/config.toml.anymore.bak"
echo stage > "$T/data/adb/rog_manager-backups/aio-stage-x/file"
echo fps > "$T/data/local/tmp/rogmanager_fps/file"
( ROOT="$T/data/adb/rog_manager"; BACKUP_ROOT="$T/data/adb/rog_manager-backups"; FPS_TMP="$T/data/local/tmp/rogmanager_fps"; PENDING="$ROOT/fc/uninstall.pending"; FAKER_DIR="$T/data/adb/device_faker"; log(){ :; }; . "$T/purge.sh"; HOOK_RESTORED=0; purge_all )
ok recovery_purge_removes_aio_root "$(ex "$T/data/adb/rog_manager")" gone
ok recovery_purge_removes_aio_backups "$(ex "$T/data/adb/rog_manager-backups/aio-stage-x")" gone
ok recovery_purge_removes_fps_tmp "$(ex "$T/data/local/tmp/rogmanager_fps")" gone
ok provider_directory_preserved "$(ex "$T/data/adb/device_faker")" present
ok provider_config_preserved "$(cat "$T/data/adb/device_faker/config/config.toml")" provider
ok provider_backup_preserved "$(cat "$T/data/adb/device_faker/config/config.toml.anymore.bak")" backup
echo "RESULT PASS=$PASS FAIL=$FAIL"; [ "$FAIL" -eq 0 ]
