#!/system/bin/sh
set -eu
SRC=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
UN="$SRC/aio-template/uninstall.sh"
REC="$SRC/aio-template/fc-recovery.sh"
MAIN="$SRC/app/src/main/java/com/kynos88/rog/MainActivity.kt"
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-complete-uninstall.XXXXXX")
trap 'rm -rf "$T"' EXIT INT TERM
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ex(){ [ -e "$1" ] || [ -L "$1" ] && echo present || echo gone; }

# A single public uninstall route: KernelSU AIO module removal.
ok no_standalone_uninstall_button "$(grep -c 'REMOVE STANDALONE ROOT ENGINE' "$MAIN" || true)" 0
ok settings_explains_aio_complete_removal "$(grep -c 'COMPLETE REMOVAL: uninstall the ROG MANAGER AIO module' "$MAIN")" 0
ok obsolete_kotlin_uninstaller_absent "$([ -e "$SRC/app/src/main/java/com/kynos88/rog/RootEngineUninstaller.kt" ] && echo present || echo gone)" gone
ok obsolete_standalone_uninstall_payload_absent "$([ -e "$SRC/app/src/main/assets/payload/standalone-uninstall.sh" ] && echo present || echo gone)" gone
ok build_runs_complete_uninstall_test "$(grep -c 'tests/aio-complete-uninstall-test.sh' "$SRC/scripts/build.sh")" 1

# AIO early phase must restore every tracked ROG-owned system category before PM removal.
for token in 'shutdown_restore' 'thermal_set off' 'tuning_engine.sh" restore_all' 'tuning.sh" restore_all' 'restore_defaults.sh" restore_all' 'app_freezer.sh" restore_all' 'display_restore' 'spoof.sh" cleanup' 'NET_BACKEND="$ROOT/rog/net_switcher.sh"' 'sh "$NET_BACKEND" cleanup'; do
  if grep -Fq "$token" "$UN"; then ok "early_restore_$token" yes yes; else ok "early_restore_$token" no yes; fi
done
ok early_uninstall_defers_package_manager "$(grep -c 'UNINSTALL_DEFERRED_TO_SERVICE_D_COMPLETE_REMOVAL' "$UN")" 1
ok recovery_removes_old_standalone_hook "$(grep -c 'remove_prior_standalone_hook ||' "$REC")" 1
ok recovery_runs_final_purge "$(grep -c 'purge_all ||' "$REC")" 1
ok recovery_uninstalls_app_after_restore "$(grep -c '"$PM" uninstall "$APK_PKG"' "$REC")" 1
ok provider_directory_is_preserved "$(grep -c 'PURGE_DEVICE_FAKER_PROVIDER_DIRECTORY_PRESERVED' "$REC")" 1
sh -n "$UN" && sh -n "$REC" && ok shell_syntax yes yes || ok shell_syntax no yes

# Extract helper functions and test against a sandbox filesystem.
sed -n '/^purge_safe_path() {/,/^# No hot retry loop/p' "$REC" | sed '$d' > "$T/helpers.sh"
run_remove_hook() {
  ( ROOT="$T/root" SERVICE_D_DIR="$T/service.d" BACKUP_ROOT="$T/backups"
    log(){ echo "$*" >> "$T/helper.log"; }
    . "$T/helpers.sh"
    remove_prior_standalone_hook )
}
run_purge() {
  ( ROOT="$T/data/adb/rog_manager" BACKUP_ROOT="$T/data/adb/rog_manager-backups"
    FPS_TMP="$T/data/local/tmp/rogmanager_fps"
    log(){ echo "$*" >> "$T/helper.log"; }
    . "$T/helpers.sh"
    purge_all )
}

mkdir -p "$T/root" "$T/service.d" "$T/backups/aio-hook-123/service.d"
printf '#!/system/bin/sh\nsh /data/adb/rog_manager/boot-service.sh\n' > "$T/backups/aio-hook-123/service.d/rogbattery.sh"
cp "$T/backups/aio-hook-123/service.d/rogbattery.sh" "$T/service.d/rogbattery.sh"
printf '%s\n' "$T/backups/aio-hook-123" > "$T/root/.aio-backup-path"
run_remove_hook
ok prior_standalone_hook_removed "$([ -e "$T/service.d/rogbattery.sh" ] && echo present || echo gone)" gone
ok hook_backup_pointer_removed "$([ -e "$T/root/.aio-backup-path" ] && echo present || echo gone)" gone

# Conflicting hook must not be deleted.
mkdir -p "$T/backups/aio-hook-124/service.d"
printf 'expected ROG hook\n' > "$T/backups/aio-hook-124/service.d/rogbattery.sh"
printf 'unrelated hook\n' > "$T/service.d/rogbattery.sh"
printf '%s\n' "$T/backups/aio-hook-124" > "$T/root/.aio-backup-path"
if run_remove_hook; then v=no; else v=yes; fi
ok conflicting_hook_blocks_cleanup "$v" yes
ok conflicting_hook_preserved "$(cat "$T/service.d/rogbattery.sh")" 'unrelated hook'
ok conflict_keeps_backup_pointer "$([ -f "$T/root/.aio-backup-path" ] && echo kept || echo lost)" kept

# Invalid backup pointer must fail closed.
printf '%s\n' "$T/escape" > "$T/root/.aio-backup-path"
if run_remove_hook; then v=no; else v=yes; fi
ok invalid_backup_pointer_rejected "$v" yes

# Full purge removes every recognized ROG backup generation, runtime and temp files.
rm -f "$T/service.d/rogbattery.sh"
rm -rf "$T/root" "$T/backups"
mkdir -p "$T/data/adb/rog_manager/logs" \
  "$T/data/adb/rog_manager-backups/aio-stage-1" \
  "$T/data/adb/rog_manager-backups/aio-hook-1" \
  "$T/data/adb/rog_manager-backups/pre-v041-1" \
  "$T/data/adb/device_faker/config" \
  "$T/data/local/tmp/rogmanager_fps"
echo runtime > "$T/data/adb/rog_manager/logs/runtime.log"
echo stage > "$T/data/adb/rog_manager-backups/aio-stage-1/file"
echo hook > "$T/data/adb/rog_manager-backups/aio-hook-1/file"
echo legacy > "$T/data/adb/rog_manager-backups/pre-v041-1/file"
echo provider > "$T/data/adb/device_faker/config/config.toml"
echo fps > "$T/data/local/tmp/rogmanager_fps/file"
run_purge
ok purge_removes_runtime "$(ex "$T/data/adb/rog_manager")" gone
ok purge_removes_backup_root "$(ex "$T/data/adb/rog_manager-backups")" gone
ok purge_removes_aio_stage_backup "$(ex "$T/data/adb/rog_manager-backups/aio-stage-1")" gone
ok purge_removes_aio_hook_backup "$(ex "$T/data/adb/rog_manager-backups/aio-hook-1")" gone
ok purge_removes_legacy_preinstall_backup "$(ex "$T/data/adb/rog_manager-backups/pre-v041-1")" gone
ok purge_removes_fps_temp "$(ex "$T/data/local/tmp/rogmanager_fps")" gone
ok provider_directory_preserved "$(ex "$T/data/adb/device_faker")" present
ok provider_data_preserved "$(cat "$T/data/adb/device_faker/config/config.toml")" provider

# Unknown backup data blocks destructive root purge and is retained for review.
mkdir -p "$T/data/adb/rog_manager/logs" "$T/data/adb/rog_manager-backups/unknown"
echo keep > "$T/data/adb/rog_manager-backups/unknown/keep"
if run_purge; then v=no; else v=yes; fi
ok unknown_backup_blocks_final_purge "$v" yes
ok runtime_preserved_when_backup_unknown "$(ex "$T/data/adb/rog_manager")" present
ok unknown_backup_preserved "$(cat "$T/data/adb/rog_manager-backups/unknown/keep")" keep

echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
