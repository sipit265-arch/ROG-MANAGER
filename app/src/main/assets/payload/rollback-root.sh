#!/system/bin/sh
# Restore the pre-install root payload/module snapshot. Reboot after rollback.
set -eu
BACKUP="${1:-}"
[ -n "$BACKUP" ] && [ -d "$BACKUP" ] && [ ! -L "$BACKUP" ] || {
    echo 'USAGE|rollback-root.sh /data/adb/rog_manager-backups/pre-v041-TIMESTAMP'
    exit 2
}
ROOT=/data/adb/rog_manager

restore_dir() {
    _name="$1" _dst="$2"
    if [ "$(cat "$BACKUP/.had-$_name" 2>/dev/null || echo no)" = yes ]; then
        [ -d "$BACKUP/$_name" ] && [ ! -L "$BACKUP/$_name" ] || return 1
        rm -rf "$_dst"
        mkdir -p "$_dst"
        cp -pR "$BACKUP/$_name/." "$_dst/"
    else
        rm -rf "$_dst"
    fi
}

# Restore ALL Fast Charging ownership through the same verified shutdown path
# used by AIO uninstall. Never ignore a restore error and never delete the
# backup/runtime journals while any ownership record remains unresolved.
if [ -f "$ROOT/fc/backend.sh" ]; then
    _fc_out=$(sh "$ROOT/fc/backend.sh" shutdown_restore 2>&1) || {
        echo "ROLLBACK_ABORTED|fc_restore_failed=1|ownership_data_preserved=1|detail=$_fc_out"
        exit 3
    }
    case "$_fc_out" in
        OK\|*) ;;
        *)
            echo "ROLLBACK_ABORTED|fc_restore_unverified=1|ownership_data_preserved=1|detail=$_fc_out"
            exit 3
            ;;
    esac

    for _j in hold hold.journal cap.journal qcom_cur.journal qcom_enable.journal \
        fc_flags.journal fc_therm.journal smooth-values.journal smooth-permissions.journal \
        mode.journal legacy-fc.journal restore_fail; do
        if [ -s "$ROOT/fc/$_j" ]; then
            echo "ROLLBACK_ABORTED|fc_ownership_remains=$_j|backup_journal_kept=1"
            exit 3
        fi
    done
    for _j in cap.active forced ultimate.journal ultimate.state ult.state ult.yield; do
        if [ -s "$ROOT/fc/$_j" ]; then
            echo "ROLLBACK_ABORTED|fc_runtime_state_remains=$_j|backup_journal_kept=1"
            exit 3
        fi
    done
fi

restore_dir root "$ROOT" || {
    echo 'ROLLBACK_ABORTED|root_snapshot_restore_failed=1'
    exit 4
}
restore_dir old-rog /data/adb/modules/mode_switcher_kernel_anymore_rog || {
    echo 'ROLLBACK_ABORTED|old_rog_restore_failed=1'
    exit 4
}
restore_dir old-fc-data /data/adb/fastcharging || {
    echo 'ROLLBACK_ABORTED|old_fc_data_restore_failed=1'
    exit 4
}
restore_dir old-fc-module /data/adb/modules/fastcharging || {
    echo 'ROLLBACK_ABORTED|old_fc_module_restore_failed=1'
    exit 4
}
restore_dir old-devicefaker /data/adb/modules/rogbattery_devicefaker || {
    echo 'ROLLBACK_ABORTED|old_devicefaker_restore_failed=1'
    exit 4
}
if [ "$(cat "$BACKUP/.had-service.d_rogbattery.sh" 2>/dev/null || echo no)" = yes ]; then
    [ -s "$BACKUP/service.d/rogbattery.sh" ] && [ ! -L "$BACKUP/service.d/rogbattery.sh" ] || {
        echo 'ROLLBACK_ABORTED|service_hook_backup_invalid=1'
        exit 4
    }
    mkdir -p /data/adb/service.d
    cp -p "$BACKUP/service.d/rogbattery.sh" /data/adb/service.d/rogbattery.sh
else
    rm -f /data/adb/service.d/rogbattery.sh
fi
echo 'ROLLBACK_RESTORED|reboot_required=1'
