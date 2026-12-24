#!/system/bin/sh
# Kynos88 standalone app-managed root service
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
LEGACY_ROOT=/data/adb/rogbattery
ROG=$ROOT/rog
FC=$ROOT/fc
AIO_MOD="${ROG_AIO_MODULE_DIR:-/data/adb/modules/rog_manager}"
mkdir -p "$ROOT/logs" "$ROG/config" "$FC" 2>/dev/null
if [ -d "$LEGACY_ROOT" ] && [ ! -f "$ROOT/.legacy-runtime-copied" ]; then
  mkdir -p "$ROOT"
  if cp -pnR "$LEGACY_ROOT"/. "$ROOT"/ 2>/dev/null; then
    : > "$ROOT/.legacy-runtime-copied"
  else
    echo "$(date '+%F %T') LEGACY_RUNTIME_MIGRATION_FAILED; daemons not started" >> "$ROOT/logs/bootstrap.log"
    exit 1
  fi
fi
AIO_MOD=/data/adb/modules/rog_manager
if { [ -d "$AIO_MOD" ] && [ ! -f "$AIO_MOD/disable" ] && [ ! -f "$AIO_MOD/remove" ]; } || { [ ! -d "$AIO_MOD" ] && [ -f "$ROOT/.aio-module-version" ]; }; then
  echo "$(date '+%F %T') AIO module owns runtime; standalone boot hook skipped" >> "$ROOT/logs/bootstrap.log"
  exit 0
fi
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
# Auto-cleanup watchdog: if the user uninstalled com.kynos88.rog directly without pressing
# "Restore & Lepas Engine", safely restore system state and retire standalone hooks.
if [ -x /system/bin/pm ] && ! /system/bin/pm path com.kynos88.rog >/dev/null 2>&1; then
  if [ -f "$ROOT/standalone-cleanup.sh" ]; then
    echo "$(date '+%F %T') WATCHDOG: com.kynos88.rog absent; running standalone-cleanup.sh" >> "$ROOT/logs/bootstrap.log"
    sh "$ROOT/standalone-cleanup.sh" >> "$ROOT/logs/bootstrap.log" 2>&1 || true
    exit 0
  fi
fi
# One-time migration: preserve existing module settings/history without overwriting app-owned state later.
if [ ! -f "$ROOT/.legacy-migrated" ]; then
  OLD_ROG=/data/adb/modules/mode_switcher_kernel_anymore_rog
  if [ -d "$OLD_ROG/config" ]; then
    for f in "$OLD_ROG"/config/*; do
      [ -e "$f" ] || continue
      cp -pR "$f" "$ROG/config/" 2>/dev/null
    done
  fi
  if [ -d /data/adb/anymore_rog ]; then
    for f in app_profiles spoof_cfg spoof_apps lang current_mode mode_info; do
      [ -e "$ROG/config/$f" ] || [ ! -e "/data/adb/anymore_rog/$f" ] || cp -p "/data/adb/anymore_rog/$f" "$ROG/config/" 2>/dev/null
    done
  fi
  OLD_FC=/data/adb/fastcharging
  if [ -d "$OLD_FC" ]; then
    for f in config session power_range fastcharge.log; do
      [ -e "$FC/$f" ] || [ ! -e "$OLD_FC/$f" ] || cp -p "$OLD_FC/$f" "$FC/$f" 2>/dev/null
    done
  fi
  touch "$ROOT/.legacy-migrated"
fi
chmod 700 "$ROOT" "$ROG" "$FC" 2>/dev/null
# Start only engines whose legacy module has already been explicitly disabled.
# This bootstrap is safe to install before cutover: it never runs two competing daemons.
OLD_ROG=/data/adb/modules/mode_switcher_kernel_anymore_rog
OLD_FC=/data/adb/modules/fastcharging
if [ -d "$AIO_MOD" ] && [ ! -f "$AIO_MOD/disable" ] && [ ! -f "$AIO_MOD/remove" ]; then
    echo "$(date '+%F %T') AIO module owns ROG runtime; standalone ROG daemon held" >> "$ROOT/logs/bootstrap.log"
elif [ ! -d "$AIO_MOD" ] && [ -f "$ROOT/.aio-module-version" ]; then
    echo "$(date '+%F %T') AIO ownership marker remains; standalone ROG daemon held" >> "$ROOT/logs/bootstrap.log"
elif [ ! -d "$OLD_ROG" ] || [ -f "$OLD_ROG/disable" ]; then
    if [ -f "$ROG/cpu_gpu_spoof.sh" ]; then
        sh "$ROG/cpu_gpu_spoof.sh" apply_boot_mounts >> "$ROOT/logs/bootstrap.log" 2>&1 || true
    fi
    nohup sh "$ROG/service.sh" >> "$ROOT/logs/rog-service.log" 2>&1 &
else
    echo "$(date '+%F %T') legacy ROG module active; standalone ROG daemon held" >> "$ROOT/logs/bootstrap.log"
fi
if [ ! -d "$OLD_FC" ] || [ -f "$OLD_FC/disable" ]; then
    nohup sh "$FC/service.sh" >> "$ROOT/logs/fc-service.log" 2>&1 &
else
    echo "$(date '+%F %T') legacy Fast Charging module active; standalone FC daemon held" >> "$ROOT/logs/bootstrap.log"
fi
