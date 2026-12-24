#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
U="$ROOT/uninstall.sh"; H="$ROOT/fc-recovery.sh"
[ -f "$U" ] || U="$ROOT/aio-template/uninstall.sh"
[ -f "$H" ] || H="$ROOT/aio-template/fc-recovery.sh"
PASS=0
pass(){ echo "PASS $1"; PASS=$((PASS+1)); }
fail(){ echo "FAIL $1"; exit 1; }
grep -q 'UNINSTALL_DEFERRED_TO_SERVICE_D' "$U" && pass 'early uninstall delegates to persistent service.d recovery' || fail 'service.d handoff missing'
for token in wait_pm_ready probe_package 'pm uninstall' remove_prior_standalone_hook purge_all; do
  ! grep -Fq "$token" "$U" && pass "early uninstall has no $token" || fail "synchronous $token remains in uninstall"
done
grep -q 'probe_package()' "$H" && grep -q 'return 2' "$H" && pass 'recovery uses tri-state PM probe' || fail 'recovery PM probe missing'
grep -q 'RECOVERY_APP_STATUS_UNKNOWN' "$H" && pass 'recovery retains hook on PM error' || fail 'recovery does not retain hook on PM error'
grep -q 'RECOVERY_COMPLETE' "$H" && grep -q 'purge_all' "$H" && pass 'recovery owns final purge after app verification' || fail 'recovery final purge missing'
grep -q 'PURGE_DEVICE_FAKER_PROVIDER_DIRECTORY_PRESERVED' "$H" && ! grep -q 'PURGE_DEVICE_FAKER_DIRECTORY_REMOVED' "$H" && pass 'provider-owned Device Faker directory is preserved' || fail 'provider directory preservation missing'
grep -q 'APP_FREEZER_RESTORE_OK' "$U" && grep -q 'RECOVERY_APP_FREEZER_RESTORE_VERIFIED' "$H" && pass 'AIO uninstall restores all ROG-frozen apps before purge' || fail 'App Freezer uninstall restore missing'
grep -q 'ROG_TUNING_RESTORE_OK' "$U" && grep -q 'RECOVERY_ROG_TUNING_RESTORE_VERIFIED' "$H" && pass 'AIO uninstall restores manual tuning originals before purge' || fail 'manual tuning restore missing'
grep -q 'ROG_MODE_BASELINE_RESTORE_OK' "$U" && grep -q 'RECOVERY_ROG_MODE_BASELINE_RESTORE_VERIFIED' "$H" && pass 'AIO uninstall restores adaptive CPU/GPU baseline' || fail 'adaptive CPU/GPU restore missing'
grep -q 'ROG_MODE_DEFAULTS_RESTORE_OK' "$U" && grep -q 'RECOVERY_ROG_MODE_DEFAULTS_RESTORE_VERIFIED' "$H" && pass 'AIO uninstall restores other adaptive mode nodes' || fail 'adaptive mode node restore missing'
grep -q 'DISPLAY_DEFAULTS_RESTORE_OK' "$U" && grep -q 'RECOVERY_DISPLAY_RESTORE_VERIFIED' "$H" && pass 'AIO uninstall restores captured display overrides' || fail 'display restore missing'
grep -q 'payload/rog/spoof.sh.*cleanup' "$U" && pass 'early uninstall removes only ROG Device Faker block' || fail 'Device Faker cleanup hook missing'
grep -q 'NET_BACKEND=.*net_switcher.sh' "$U" && grep -q 'NET_BACKEND.*cleanup' "$U" && pass 'uninstall cleans Native Net Switcher' || fail 'Net Switcher cleanup missing'
sh -n "$U" && sh -n "$H" && pass 'POSIX shell syntax' || fail 'shell syntax'
echo "passed=$PASS failed=0"
