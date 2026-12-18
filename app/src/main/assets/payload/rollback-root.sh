#!/system/bin/sh
# Restore the pre-install root payload/module snapshot. Reboot after rollback.
set -eu
BACKUP="${1:-}"
[ -n "$BACKUP" ] && [ -d "$BACKUP" ] || { echo 'USAGE|rollback-root.sh /data/adb/rog_manager-backups/pre-v041-TIMESTAMP'; exit 2; }
ROOT=/data/adb/rog_manager
restore_dir() {
    _name="$1" _dst="$2"
    if [ "$(cat "$BACKUP/.had-$_name" 2>/dev/null || echo no)" = yes ]; then
        rm -rf "$_dst"
        mkdir -p "$_dst"
        cp -pR "$BACKUP/$_name/." "$_dst/"
    else
        rm -rf "$_dst"
    fi
}
# Restore ROG-owned nodes from cap/hold journals BEFORE deleting the root folder.
# Tanpa langkah ini, nilai plafon/restricted_* yang ditulis ROG tetap tertinggal dan jurnal nilai awal ikut hilang.
if [ -f "$ROOT/fc/backend.sh" ]; then
    sh "$ROOT/fc/backend.sh" reset >/dev/null 2>&1 || true
    if [ -s "$ROOT/fc/restore_fail" ] || [ -s "$ROOT/fc/cap.journal" ] || [ -s "$ROOT/fc/qcom_cur.journal" ] || [ -s "$ROOT/fc/qcom_enable.journal" ] || [ -s "$ROOT/fc/hold.journal" ]; then
        echo 'ROLLBACK_ABORTED|fc_node_restore_incomplete=1|backup_journal_kept=1'
        exit 3
    fi
fi
restore_dir root "$ROOT"
restore_dir old-rog /data/adb/modules/mode_switcher_kernel_anymore_rog
restore_dir old-fc-data /data/adb/fastcharging
restore_dir old-fc-module /data/adb/modules/fastcharging
restore_dir old-devicefaker /data/adb/modules/rogbattery_devicefaker
if [ "$(cat "$BACKUP/.had-service.d_rogbattery.sh" 2>/dev/null || echo no)" = yes ]; then
    mkdir -p /data/adb/service.d
    cp -p "$BACKUP/service.d/rogbattery.sh" /data/adb/service.d/rogbattery.sh
else
    rm -f /data/adb/service.d/rogbattery.sh
fi
echo 'ROLLBACK_RESTORED|reboot_required=1'
