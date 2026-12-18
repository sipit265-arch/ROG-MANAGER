#!/system/bin/sh
# ROG MANAGER standalone root payload installer.
# Phase 1 is deliberately non-destructive: snapshot legacy state, install app-owned
# backend files, but DO NOT disable legacy modules or start competing boot daemons.
set -eu
SRC="${1:-}"
ROOT=/data/adb/rog_manager
LEGACY_ROOT=/data/adb/rogbattery
BACKUP_BASE=/data/adb/rog_manager-backups
VERSION=38

[ -n "$SRC" ] && [ -d "$SRC/rog" ] && [ -f "$SRC/fc/backend.sh" ] || { echo 'ERR|payload_source_invalid'; exit 20; }
# Migrate the old runtime by copying only files absent from the canonical tree.
# The legacy directory is retained for rollback; no old service is deleted here.
if [ -d "$LEGACY_ROOT" ]; then
  mkdir -p "$ROOT"
  cp -pnR "$LEGACY_ROOT"/. "$ROOT"/ 2>/dev/null || { echo 'ERR|legacy_runtime_copy_failed'; exit 24; }
fi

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
  BACKUP="$BACKUP_BASE/pre-v041-$STAMP"
  N=0
  while [ -e "$BACKUP" ]; do N=$((N+1)); BACKUP="$BACKUP_BASE/pre-v041-$STAMP-$N"; done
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

# Preserve app-owned settings/history when refreshing runtime scripts.
mkdir -p "$ROOT/rog/config" "$ROOT/rog/zygisk" "$ROOT/fc" "$ROOT/logs"
for f in app_freezer.sh restore_defaults.sh backend.sh mode.sh gamed.sh gamed.pre-shim.sh game_lib.sh util.sh spoof.sh preset.sh tuning.sh tuning_common.sh tuning_engine.sh customize.sh net_switcher.sh service.sh module.prop NOTICE.txt; do
  [ ! -f "$SRC/rog/$f" ] || cp -p "$SRC/rog/$f" "$ROOT/rog/$f"
done
rm -rf "$ROOT/rog/webroot"
cp -p "$SRC/rog/zygisk/arm64-v8a.so" "$ROOT/rog/zygisk/arm64-v8a.so"
cp -p "$SRC/fc/backend.sh" "$ROOT/fc/backend.sh"
cp -p "$SRC/fc/service.sh" "$ROOT/fc/service.sh"
# manifest integritas dibuat dari payload final (lihat fc/integrity.sha256). Wajib ikut disalin.
[ -s "$SRC/fc/integrity.sha256" ] && cp -p "$SRC/fc/integrity.sha256" "$ROOT/fc/integrity.sha256"
cp -p "$SRC/boot-service.sh" "$ROOT/boot-service.sh"
cp -p "$SRC/rollback-root.sh" "$ROOT/rollback-root.sh"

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
cat > /data/adb/service.d/rogbattery.sh <<'EOF'
#!/system/bin/sh
sh /data/adb/rog_manager/boot-service.sh
EOF
chmod 700 /data/adb/service.d/rogbattery.sh

# No legacy module disable markers are written in this phase.
# Cutover is a separate, explicitly validated operation after on-device tests.
if [ -n "$BACKUP" ]; then
  echo "INSTALLED|version=$VERSION|backup=$BACKUP|legacy_modules=kept_active|boot_service=not_activated"
else
  echo "INSTALLED|version=$VERSION|backup=existing|legacy_modules=kept_active|boot_service=not_activated"
fi
