#!/system/bin/sh
# ROG MANAGER standalone safe restore & detach script.
# Called by Settings -> "RESTORE & DETACH ENGINE" and by boot-service.sh watchdog
# if com.kynos88.rog was uninstalled directly.
set -eu
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
HOOK="${ROG_SERVICE_HOOK:-/data/adb/service.d/rog_manager.sh}"
LEGACY_HOOK="/data/adb/service.d/rogbattery.sh"
BRIDGE="${ROG_ZYGISK_BRIDGE:-/data/adb/modules/rog_manager_zygisk}"
CPU_GPU_BRIDGE="${ROG_CPU_GPU_BRIDGE:-/data/adb/modules/rog_cpu_gpu_spoof}"
ISSUES=""

add_issue() {
  if [ -z "$ISSUES" ]; then ISSUES="$1"; else ISSUES="$ISSUES,$1"; fi
}

# 1. Stop standalone daemons cleanly if present.
pkill -TERM -f "$ROOT/rog/service.sh" >/dev/null 2>&1 || true
pkill -TERM -f "$ROOT/fc/service.sh" >/dev/null 2>&1 || true
sleep 1

# 2. Restore thermal userspace services only if ROG saved a snapshot.
if [ -f "$ROOT/rog/backend.sh" ] && [ -s "$ROOT/rog/data/thermal-services.state" ]; then
  if ! sh "$ROOT/rog/backend.sh" thermal_set off >/dev/null 2>&1; then
    add_issue "thermal_restore_failed"
  fi
fi

# 3. Restore apps frozen by ROG (only packages in app_freezer_owned.list).
if [ -f "$ROOT/rog/app_freezer.sh" ]; then
  if ! sh "$ROOT/rog/app_freezer.sh" restore_all >/dev/null 2>&1; then
    add_issue "app_freezer_restore_failed"
  fi
fi

# 4. Restore Fast Charging nodes owned by ROG.
if [ -f "$ROOT/fc/backend.sh" ]; then
  _fc_out=$(sh "$ROOT/fc/backend.sh" shutdown_restore 2>&1) || add_issue "fc_restore_failed"
  case "${_fc_out:-}" in OK\|*) ;; *) add_issue "fc_restore_unverified" ;; esac
  if [ -s "$ROOT/fc/restore_fail" ] || [ -s "$ROOT/fc/cap.journal" ] || [ -s "$ROOT/fc/qcom_cur.journal" ] || [ -s "$ROOT/fc/qcom_enable.journal" ] || [ -s "$ROOT/fc/hold.journal" ] || [ -s "$ROOT/fc/perm.journal" ] || [ -s "$ROOT/fc/fc-ccl.state" ] || [ -s "$ROOT/fc/fc-thermal.owner" ]; then
    add_issue "fc_restore_incomplete"
  fi
  if [ -z "$ISSUES" ]; then
    sh "$ROOT/fc/backend.sh" cleanup_runtime >/dev/null 2>&1 || add_issue "fc_runtime_cleanup_failed"
  fi
fi

# 5. Restore kernel defaults (CPU/GPU/ROG Mode) owned by ROG.
if [ -f "$ROOT/rog/restore_defaults.sh" ]; then
  if ! sh "$ROOT/rog/restore_defaults.sh" restore_all >/dev/null 2>&1; then
    add_issue "kernel_defaults_restore_failed"
  fi
fi

# 6. Restore display overrides and clean up Device Faker config.
if [ -f "$ROOT/rog/spoof.sh" ]; then
  if ! sh "$ROOT/rog/spoof.sh" display_restore >/dev/null 2>&1; then
    add_issue "display_restore_failed"
  fi
  if ! sh "$ROOT/rog/spoof.sh" cleanup >/dev/null 2>&1; then
    add_issue "device_faker_cleanup_failed"
  fi
fi

# 7. Clean up Net Switcher firewall rules (IPv4 & IPv6) owned by ROG.
if [ -f "$ROOT/rog/net_switcher.sh" ]; then
  _net_out=$(sh "$ROOT/rog/net_switcher.sh" cleanup 2>&1) || add_issue "net_switcher_cleanup_failed"
  case "${_net_out:-}" in
    OK\|*) ;;
    *) [ -n "${_net_out:-}" ] && add_issue "net_switcher_cleanup_unverified" ;;
  esac
fi

# 8. If any restore failed or could not be verified, retain hook/bridge/state for retry.
if [ -n "$ISSUES" ]; then
  echo "CLEANUP_INCOMPLETE|issues=$ISSUES"
  exit 1
fi

# 9. Retire boot hooks only after every restore has succeeded; retain them for retry otherwise.
if [ -f "$LEGACY_HOOK" ] && grep -Fq "/data/adb/rogbattery/boot-service.sh" "$LEGACY_HOOK" 2>/dev/null; then
  rm -f "$LEGACY_HOOK" || add_issue "legacy_hook_remove_failed"
fi
if [ -f "$HOOK" ]; then
  if grep -Fq "/data/adb/rog_manager/boot-service.sh" "$HOOK" 2>/dev/null; then
    rm -f "$HOOK" || add_issue "hook_remove_failed"
  fi
fi

# 10. Remove minimal Zygisk bridge only if its ownership marker matches.
if [ -d "$BRIDGE" ] && [ -f "$BRIDGE/module.prop" ]; then
  if grep -Fxq "id=rog_manager_zygisk" "$BRIDGE/module.prop" 2>/dev/null && grep -Fxq "owner=com.kynos88.rog" "$BRIDGE/module.prop" 2>/dev/null; then
    rm -rf "$BRIDGE" || add_issue "zygisk_bridge_remove_failed"
  fi
fi

# 10b. Remove CPU/GPU Spoof Zygisk bridge only if its ownership marker matches.
if [ -d "$CPU_GPU_BRIDGE" ] && [ -f "$CPU_GPU_BRIDGE/module.prop" ]; then
  if grep -Fxq "id=rog_cpu_gpu_spoof" "$CPU_GPU_BRIDGE/module.prop" 2>/dev/null && grep -Fxq "owner=com.kynos88.rog" "$CPU_GPU_BRIDGE/module.prop" 2>/dev/null; then
    rm -rf "$CPU_GPU_BRIDGE" || add_issue "cpu_gpu_zygisk_remove_failed"
  fi
fi

if [ -n "$ISSUES" ]; then
  echo "CLEANUP_INCOMPLETE|issues=$ISSUES"
  exit 1
fi
echo "CLEANUP_OK|safe_to_uninstall=1"
