#!/system/bin/sh
# ROG MANAGER standalone root payload installer.
# Phase 1 is deliberately non-destructive: snapshot legacy state, install app-owned
# backend files, but DO NOT disable legacy modules or start competing boot daemons.
set -eu
SRC="${1:-}"
ROOT=/data/adb/rog_manager
LEGACY_ROOT=/data/adb/rogbattery
BACKUP_BASE=/data/adb/rog_manager-backups
VERSION=018

[ -n "$SRC" ] && [ -d "$SRC/rog" ] && [ -f "$SRC/fc/backend.sh" ] || { echo 'ERR|payload_source_invalid'; exit 20; }
for f in app_freezer.sh restore_defaults.sh backend.sh mode.sh gamed.sh gamed.pre-shim.sh game_lib.sh util.sh spoof.sh preset.sh tuning.sh tuning_common.sh tuning_engine.sh net_switcher.sh service.sh; do
  [ -s "$SRC/rog/$f" ] || { echo "ERR|rog_payload_missing:$f"; exit 21; }
done
[ -s "$SRC/fc/backend.sh" ] && [ -s "$SRC/fc/service.sh" ] && [ -s "$SRC/boot-service.sh" ] || { echo 'ERR|fc_or_boot_payload_missing'; exit 22; }

# Refuse when the AIO KernelSU module owns the runtime. Its service.sh is the single
# owner of ROG/FC daemons; a second installer here would overwrite its scripts.
if [ -d /data/adb/modules/rog_manager ] || [ -d /data/adb/modules/rog_manager_aio ] || [ -f "$ROOT/.aio-module-version" ]; then
  echo 'BLOCKED|aio_module_present_refusing_standalone_install'
  exit 40
fi

CURRENT=$(cat "$ROOT/.payload-version" 2>/dev/null || true)
BACKUP=""
if [ "$CURRENT" != "$VERSION" ]; then
  mkdir -p "$BACKUP_BASE"
  STAMP=$(date +%Y%m%d-%H%M%S 2>/dev/null || echo unknown)
  BACKUP="$BACKUP_BASE/pre-v042-$STAMP"
  N=0
  while [ -e "$BACKUP" ]; do N=$((N+1)); BACKUP="$BACKUP_BASE/pre-v042-$STAMP-$N"; done
  mkdir -p "$BACKUP"
  snapshot() {
    name="$1" path="$2"
    if [ -e "$path" ]; then
      echo yes > "$BACKUP/.had-$name"
      mkdir -p "$BACKUP/$name"
      cp -pR "$path"/. "$BACKUP/$name/" 2>/dev/null || { echo "ERR|backup_failed:$name"; exit 30; }
    else
      echo no > "$BACKUP/.had-$name"
    fi
  }
  snapshot root "$ROOT"
  snapshot old-rog /data/adb/modules/mode_switcher_kernel_anymore_rog
  snapshot old-fc-data /data/adb/fastcharging
  snapshot old-fc-module /data/adb/modules/fastcharging
  snapshot old-devicefaker /data/adb/modules/rogbattery_devicefaker
  if [ -f /data/adb/service.d/rogbattery.sh ]; then
    echo yes > "$BACKUP/.had-service.d_rogbattery.sh"
    mkdir -p "$BACKUP/service.d"
    cp -p /data/adb/service.d/rogbattery.sh "$BACKUP/service.d/rogbattery.sh"
  else
    echo no > "$BACKUP/.had-service.d_rogbattery.sh"
  fi
  chmod 700 "$BACKUP"
  # If any later copy/permission step fails, restore the complete pre-migration snapshot.
  trap 'rc=$?; if [ "$rc" -ne 0 ] && [ -n "$BACKUP" ]; then sh "$SRC/rollback-root.sh" "$BACKUP" >/dev/null 2>&1 || true; fi' EXIT
fi

# Snapshot the true pre-install canonical root BEFORE copying any legacy runtime.
# This ensures rollback can remove /data/adb/rog_manager when it did not exist before install.
# Only after the snapshot is safely recorded do we perform the non-destructive legacy copy.
if [ -d "$LEGACY_ROOT" ]; then
  mkdir -p "$ROOT"
  cp -pnR "$LEGACY_ROOT"/. "$ROOT"/ 2>/dev/null || { echo 'ERR|legacy_runtime_copy_failed'; exit 24; }
fi

# Preserve app-owned settings/history when refreshing runtime scripts.
mkdir -p "$ROOT/rog/config" "$ROOT/rog/zygisk" "$ROOT/fc" "$ROOT/logs"
for f in app_freezer.sh restore_defaults.sh backend.sh mode.sh gamed.sh gamed.pre-shim.sh game_lib.sh util.sh spoof.sh preset.sh tuning.sh tuning_common.sh tuning_engine.sh customize.sh net_switcher.sh service.sh module.prop NOTICE.txt banner.png; do
  [ ! -f "$SRC/rog/$f" ] || cp -p "$SRC/rog/$f" "$ROOT/rog/$f"
done
rm -rf "$ROOT/rog/webroot"
cp -p "$SRC/rog/zygisk/arm64-v8a.so" "$ROOT/rog/zygisk/arm64-v8a.so"
[ ! -f "$SRC/rog/zygisk/armeabi-v7a.so" ] || cp -p "$SRC/rog/zygisk/armeabi-v7a.so" "$ROOT/rog/zygisk/armeabi-v7a.so"
if [ -f "$ROOT/rog/config/gamed.pid" ]; then
  _rog_gamed_old=$(cat "$ROOT/rog/config/gamed.pid" 2>/dev/null || true)
  case "$_rog_gamed_old" in
    ''|*[!0-9]*) ;;
    *)
      if [ -r "/proc/$_rog_gamed_old/cmdline" ] && tr '\000' ' ' < "/proc/$_rog_gamed_old/cmdline" 2>/dev/null | grep -q 'gamed\.sh'; then
        kill "$_rog_gamed_old" 2>/dev/null || true
        sleep 0.3 2>/dev/null || sleep 1
      fi
      ;;
  esac
fi
# Stop running FC daemon before replacing backend/service scripts atomically so sh never reads a half-written file.
if [ -f "$ROOT/fc/daemon.pid" ]; then
  _fc_old_pid=$(cat "$ROOT/fc/daemon.pid" 2>/dev/null || true)
  case "$_fc_old_pid" in
    ''|*[!0-9]*) ;;
    *) kill "$_fc_old_pid" 2>/dev/null || true; sleep 0.3 2>/dev/null || sleep 1 ;;
  esac
fi
cp -p "$SRC/fc/backend.sh" "$ROOT/fc/backend.sh.tmp.$$" && mv -f "$ROOT/fc/backend.sh.tmp.$$" "$ROOT/fc/backend.sh"
cp -p "$SRC/fc/service.sh" "$ROOT/fc/service.sh.tmp.$$" && mv -f "$ROOT/fc/service.sh.tmp.$$" "$ROOT/fc/service.sh"
# manifest integritas dibuat dari payload final (lihat fc/integrity.sha256). Wajib ikut disalin.
[ -s "$SRC/fc/integrity.sha256" ] && cp -p "$SRC/fc/integrity.sha256" "$ROOT/fc/integrity.sha256"
cp -p "$SRC/boot-service.sh" "$ROOT/boot-service.sh"
cp -p "$SRC/rollback-root.sh" "$ROOT/rollback-root.sh"
# Remove obsolete CPU/GPU spoof script if left behind by an older payload.
rm -f "$ROOT/rog/cpu_gpu_spoof.sh" 2>/dev/null || true
[ ! -f "$SRC/standalone-cleanup.sh" ] || cp -p "$SRC/standalone-cleanup.sh" "$ROOT/standalone-cleanup.sh"

# Copy legacy settings/history only when the standalone destination is absent.
# Never overwrite an app-owned setting on a later repair/update.
OLD_ROG=/data/adb/modules/mode_switcher_kernel_anymore_rog
if [ -d "$OLD_ROG/config" ]; then
  for f in "$OLD_ROG"/config/*; do
    [ -e "$f" ] || continue
    [ -e "$ROOT/rog/config/${f##*/}" ] || cp -pR "$f" "$ROOT/rog/config/" 2>/dev/null || true
  done
fi
if [ -d /data/adb/anymore_rog ]; then
  for f in app_profiles spoof_cfg spoof_apps lang current_mode mode_info; do
    [ -e "$ROOT/rog/config/$f" ] || [ ! -e "/data/adb/anymore_rog/$f" ] || cp -p "/data/adb/anymore_rog/$f" "$ROOT/rog/config/" 2>/dev/null || true
  done
fi
OLD_FC=/data/adb/fastcharging
if [ -d "$OLD_FC" ]; then
  for f in config session power_range fastcharge.log; do
    [ -e "$ROOT/fc/$f" ] || [ ! -e "$OLD_FC/$f" ] || cp -p "$OLD_FC/$f" "$ROOT/fc/$f" 2>/dev/null || true
  done
fi
touch "$ROOT/.legacy-migrated"

# Keep the old Device Faker module intact. Its Zygisk binary has not yet been
# independently validated, so this phase must not install/enable a replacement.
chmod 700 "$ROOT" "$ROOT/rog" "$ROOT/fc" "$ROOT"/*.sh "$ROOT/rog"/*.sh "$ROOT/fc"/*.sh
chmod 600 "$ROOT/.payload-version.tmp" 2>/dev/null || true
echo "$VERSION" > "$ROOT/.payload-version.tmp"
mv "$ROOT/.payload-version.tmp" "$ROOT/.payload-version"

# Install a minimal boot hook. boot-service.sh checks legacy module state and
# holds standalone daemons while the original module is still enabled.
mkdir -p /data/adb/service.d
rm -f /data/adb/service.d/rogbattery.sh
cat > /data/adb/service.d/rog_manager.sh <<'EOF'
#!/system/bin/sh
sh /data/adb/rog_manager/boot-service.sh
EOF
chmod 700 /data/adb/service.d/rog_manager.sh

# Record the exact pre-install snapshot for a later safe standalone uninstall.
# Never guess a backup during uninstall; the path is explicit and bounded to BACKUP_BASE.
if [ -n "$BACKUP" ]; then
  printf '%s\n' "$BACKUP" > "$ROOT/.standalone-backup-path.tmp"
  chmod 600 "$ROOT/.standalone-backup-path.tmp"
  mv "$ROOT/.standalone-backup-path.tmp" "$ROOT/.standalone-backup-path"
  # Retain only the latest pre-upgrade snapshot so /data/adb/rog_manager-backups does not accumulate old copies.
  if [ -d "$BACKUP_BASE" ]; then
    for old_bak in "$BACKUP_BASE"/pre-v042-*; do
      [ -d "$old_bak" ] || continue
      [ "$old_bak" = "$BACKUP" ] && continue
      rm -rf "$old_bak" 2>/dev/null || true
    done
  fi
fi

# No legacy module disable markers are written in this phase.
# Cutover is a separate, explicitly validated operation after on-device tests.
# Provision minimal Zygisk-only bridge so per-app Device Faker works without flashing full AIO ZIP.
ZYGISK_BRIDGE=/data/adb/modules/rog_manager_zygisk
ZYGISK_STATE=skipped
REBOOT_REQ=0
if [ -d /data/adb/modules/device_faker ] && [ ! -f /data/adb/modules/device_faker/disable ] && [ ! -f /data/adb/modules/device_faker/remove ]; then
  ZYGISK_STATE=external_present
elif [ -d /data/adb/modules/rogbattery_devicefaker ] && [ ! -f /data/adb/modules/rogbattery_devicefaker/disable ] && [ ! -f /data/adb/modules/rogbattery_devicefaker/remove ]; then
  ZYGISK_STATE=external_present
elif [ -s "$SRC/rog/zygisk/arm64-v8a.so" ]; then
  _need_bridge=1
  if [ -f "$ZYGISK_BRIDGE/module.prop" ] && [ -s "$ZYGISK_BRIDGE/zygisk/arm64-v8a.so" ]; then
    if cmp -s "$SRC/rog/zygisk/arm64-v8a.so" "$ZYGISK_BRIDGE/zygisk/arm64-v8a.so" 2>/dev/null; then
      if [ ! -s "$SRC/rog/zygisk/armeabi-v7a.so" ] || ( [ -s "$ZYGISK_BRIDGE/zygisk/armeabi-v7a.so" ] && cmp -s "$SRC/rog/zygisk/armeabi-v7a.so" "$ZYGISK_BRIDGE/zygisk/armeabi-v7a.so" 2>/dev/null ); then
        _need_bridge=0
        ZYGISK_STATE=present
      fi
    fi
  fi
  if [ "$_need_bridge" -eq 1 ]; then
    _existed=0; [ -d "$ZYGISK_BRIDGE" ] && _existed=1
    mkdir -p "$ZYGISK_BRIDGE/zygisk"
    cp -f "$SRC/rog/zygisk/arm64-v8a.so" "$ZYGISK_BRIDGE/zygisk/arm64-v8a.so"
    chmod 0644 "$ZYGISK_BRIDGE/zygisk/arm64-v8a.so"
    if [ -s "$SRC/rog/zygisk/armeabi-v7a.so" ]; then
      cp -f "$SRC/rog/zygisk/armeabi-v7a.so" "$ZYGISK_BRIDGE/zygisk/armeabi-v7a.so"
      chmod 0644 "$ZYGISK_BRIDGE/zygisk/armeabi-v7a.so"
    fi
    if [ -f "$SRC/rog/banner.png" ]; then
      cp -f "$SRC/rog/banner.png" "$ZYGISK_BRIDGE/banner.png"
      chmod 0644 "$ZYGISK_BRIDGE/banner.png"
    fi
    cat > "$ZYGISK_BRIDGE/module.prop" <<MODPROP
id=rog_manager_zygisk
name=ROG MANAGER Zygisk Bridge
version=Release 1.0
versionCode=1
author=Kynos88
description=Companion module for ROG MANAGER
owner=com.kynos88.rog
payloadVersion=$VERSION
banner=banner.png
MODPROP
    chmod 0644 "$ZYGISK_BRIDGE/module.prop"
    rm -f "$ZYGISK_BRIDGE/disable" "$ZYGISK_BRIDGE/remove"
    REBOOT_REQ=1
    [ "$_existed" -eq 1 ] && ZYGISK_STATE=updated || ZYGISK_STATE=created
  else
    # Keep bridge banner in sync on existing installs without forcing a reboot.
    if [ -f "$SRC/rog/banner.png" ]; then
      if [ ! -f "$ZYGISK_BRIDGE/banner.png" ] || ! cmp -s "$SRC/rog/banner.png" "$ZYGISK_BRIDGE/banner.png" 2>/dev/null; then
        cp -f "$SRC/rog/banner.png" "$ZYGISK_BRIDGE/banner.png"
        chmod 0644 "$ZYGISK_BRIDGE/banner.png"
      fi
    fi
    _prop_tmp="$ZYGISK_BRIDGE/.module.prop.tmp.$$"
    cat > "$_prop_tmp" <<MODPROP
id=rog_manager_zygisk
name=ROG MANAGER Zygisk Bridge
version=Release 1.0
versionCode=1
author=Kynos88
description=Companion module for ROG MANAGER
owner=com.kynos88.rog
payloadVersion=$VERSION
banner=banner.png
MODPROP
    if [ ! -f "$ZYGISK_BRIDGE/module.prop" ] || ! cmp -s "$_prop_tmp" "$ZYGISK_BRIDGE/module.prop" 2>/dev/null; then
      mv -f "$_prop_tmp" "$ZYGISK_BRIDGE/module.prop"
      chmod 0644 "$ZYGISK_BRIDGE/module.prop"
    else
      rm -f "$_prop_tmp"
    fi
  fi
fi

# Retire separate rog_cpu_gpu_spoof module once unified rog_manager_zygisk bridge is installed.
OLD_CPU_GPU_BRIDGE=/data/adb/modules/rog_cpu_gpu_spoof
CPU_GPU_ZYGISK_STATE=merged
if [ -d "$OLD_CPU_GPU_BRIDGE" ] && [ -f "$OLD_CPU_GPU_BRIDGE/module.prop" ]; then
  if grep -Fxq "id=rog_cpu_gpu_spoof" "$OLD_CPU_GPU_BRIDGE/module.prop" 2>/dev/null; then
    touch "$OLD_CPU_GPU_BRIDGE/remove" 2>/dev/null || true
    REBOOT_REQ=1
    CPU_GPU_ZYGISK_STATE=retired_on_reboot
  fi
fi

# Start standalone daemons immediately when no conflicting legacy/AIO module owns them.
if [ -f "$ROOT/boot-service.sh" ]; then
  nohup sh "$ROOT/boot-service.sh" >/dev/null 2>&1 &
fi

if [ -n "$BACKUP" ]; then
  echo "INSTALLED|version=$VERSION|backup=$BACKUP|legacy_modules=kept_active|boot_service=activated|zygisk_bridge=$ZYGISK_STATE|cpu_gpu_zygisk=$CPU_GPU_ZYGISK_STATE|reboot_required=$REBOOT_REQ"
else
  echo "INSTALLED|version=$VERSION|backup=existing|legacy_modules=kept_active|boot_service=activated|zygisk_bridge=$ZYGISK_STATE|cpu_gpu_zygisk=$CPU_GPU_ZYGISK_STATE|reboot_required=$REBOOT_REQ"
fi
