#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# =============================================
# Vayu Mode Switcher - Boot Service
# Auto re-apply mode terakhir. CPU/GPU governor and OPP targets are
# detected dynamically by preset.sh; ensure_iosched configures I/O each boot,
# tanpa perlu pencet Action/tile manual dulu.
# =============================================

MODDIR="$(CDPATH= cd -- "$(dirname "$0")" 2>/dev/null && pwd)"
[ -n "$MODDIR" ] || MODDIR="$(dirname "$0")"
# Resolve the shared app-owned runtime before constructing locks or launching
# daemons. Legacy/module entry points converge on the same service owner.
. "$MODDIR/game_lib.sh"
game_ensure_data

# Kynos88 — atomic singleton guard for duplicate KernelSU service invocations.
# The directory creation is atomic; an owner is trusted only when its live
# cmdline still points to this exact module service.sh. Never kill another PID.
SERVICE_LOCK="$MODDIR/.service.lock"
SERVICE_OWNER="$SERVICE_LOCK/pid"
# Remove a stale lock and its recorded watchdog. Only signal the watchdog when
# its cmdline matches this service and its PPid is the stale owner PID.
service_lock_recover() {
    _stale_owner="$1"
    _stale_sup="$(cat "$SERVICE_LOCK/supervisor.pid" 2>/dev/null)"
    case "$_stale_sup" in
        ''|*[!0-9]*) ;;
        *)
            if [ -r "/proc/$_stale_sup/cmdline" ]; then
                _sup_cmd="$(tr '\000' ' ' < "/proc/$_stale_sup/cmdline" 2>/dev/null)"
                _sup_ppid="$(sed -n 's/^PPid:[[:space:]]*//p' "/proc/$_stale_sup/status" 2>/dev/null)"
                case "$_sup_cmd" in
                    *"$MODDIR/service.sh"*)
                        if [ -n "$_stale_owner" ] && [ "$_sup_ppid" = "$_stale_owner" ]; then
                            kill "$_stale_sup" 2>/dev/null
                        fi
                        ;;
                esac
            fi
            ;;
    esac
    rm -f "$SERVICE_OWNER" "$SERVICE_LOCK/supervisor.pid" 2>/dev/null
    rmdir "$SERVICE_LOCK" 2>/dev/null
}
_service_lock_ok=0
_service_try=0
while [ "$_service_try" -lt 10 ]; do
    if mkdir "$SERVICE_LOCK" 2>/dev/null; then
        printf '%s\n' "$$" > "$SERVICE_OWNER"
        _service_lock_ok=1
        break
    fi

    _service_old="$(cat "$SERVICE_OWNER" 2>/dev/null)"
    case "$_service_old" in
        ''|*[!0-9]*)
            # Allow a just-created lock owner time to publish its PID.
            sleep 1
            _service_old="$(cat "$SERVICE_OWNER" 2>/dev/null)"
            case "$_service_old" in
                ''|*[!0-9]*)
                    service_lock_recover "$_service_old"
                    ;;
                *)
                    if [ -r "/proc/$_service_old/cmdline" ] && tr '\000' ' ' < "/proc/$_service_old/cmdline" 2>/dev/null | grep -Fq "$MODDIR/service.sh"; then
                        exit 0
                    fi
                    service_lock_recover "$_service_old"
                    ;;
            esac
            ;;
        *)
            if [ -r "/proc/$_service_old/cmdline" ] && tr '\000' ' ' < "/proc/$_service_old/cmdline" 2>/dev/null | grep -Fq "$MODDIR/service.sh"; then
                exit 0
            fi
            # Stale owner: remove only our known lock directory, then retry.
            service_lock_recover "$_service_old"
            ;;
    esac
    _service_try=$((_service_try + 1))
done

if [ "$_service_lock_ok" != "1" ]; then
    # Fail closed: do not start a second set of watchers without ownership.
    exit 0
fi
cleanup_service_lock() {
    _owner="$(cat "$SERVICE_OWNER" 2>/dev/null)"
    if [ "$_owner" = "$$" ]; then
        rm -f "$SERVICE_OWNER" "$SERVICE_LOCK/supervisor.pid" 2>/dev/null
        rmdir "$SERVICE_LOCK" 2>/dev/null
    fi
}
trap cleanup_service_lock EXIT
trap 'exit 0' INT TERM HUP

# Kynos88

# ---- pemeriksaan penanda (hanya mencatat; tidak menghentikan modul) ----
# Penanda "Kynos88" harus ada di metadata, engine, daemon, spoof, installer, dan NOTICE.txt. Kalau ada yang hilang,
# nama file dicatat ke integrity.log di folder data modul.
INTEGRITY_DATA="$DATA"
INTEGRITY_LOG="$INTEGRITY_DATA/integrity.log"
check_integrity() {
    bad=""
    for f in module.prop backend.sh service.sh mode.sh gamed.sh game_lib.sh spoof.sh tuning.sh preset.sh customize.sh app_freezer.sh restore_defaults.sh NOTICE.txt; do
        grep -q "Kynos88" "$MODDIR/$f" 2>/dev/null || bad="$bad $f"
    done
    [ -z "$bad" ] && return 0
    mkdir -p "$INTEGRITY_DATA" 2>/dev/null
    echo "$(date '+%m-%d %H:%M:%S' 2>/dev/null) MISSING_MARK:$bad" >> "$INTEGRITY_LOG" 2>/dev/null
    tail -n 100 "$INTEGRITY_LOG" > "$INTEGRITY_LOG.tmp" 2>/dev/null && mv "$INTEGRITY_LOG.tmp" "$INTEGRITY_LOG" 2>/dev/null
}
check_integrity

# Tunggu boot selesai penuh dulu, baru kasih jeda tambahan -
# supaya tidak ketiban vendor/init service yang kadang nge-reset
# balik governor CPU atau scheduler I/O beberapa saat setelah boot_completed.
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 1
done
sleep 5

# Re-apply an explicitly persisted Disable Thermal ON state only after boot is complete.
# The backend restores the original service snapshot on OFF; HAL and kernel thermal controls stay untouched.
if [ ! -f "$MODDIR/.uninstalling" ] && [ -s "$DATA/thermal-services.state" ]; then
    _thermal_boot_out=$(sh "$MODDIR/backend.sh" thermal_set on 2>&1)
    _thermal_boot_rc=$?
    case "$_thermal_boot_out" in
        OK\|*) [ "$_thermal_boot_rc" -eq 0 ] && glog "DISABLE_THERMAL_BOOT_REAPPLY_OK $_thermal_boot_out" || glog "DISABLE_THERMAL_BOOT_REAPPLY_UNVERIFIED rc=$_thermal_boot_rc output=$_thermal_boot_out" ;;
        *) glog "DISABLE_THERMAL_BOOT_REAPPLY_FAILED rc=$_thermal_boot_rc output=$_thermal_boot_out; saved state retained" ;;
    esac
fi

# Restore persisted Native Net Switcher rules after boot. Never claim success when either family fails.
NET_STATE="$MODDIR/config/net_switcher/blocked_apps"
if [ ! -f "$MODDIR/.uninstalling" ] && [ -s "$NET_STATE" ]; then
    if [ -s "$MODDIR/net_switcher.sh" ]; then
        _net_restore_out=$(sh "$MODDIR/net_switcher.sh" restore 2>&1)
        _net_restore_rc=$?
        case "$_net_restore_out" in
            OK\|*) [ "$_net_restore_rc" -eq 0 ] && glog "NET_SWITCHER_BOOT_RESTORE_OK $_net_restore_out" || glog "NET_SWITCHER_BOOT_RESTORE_UNVERIFIED rc=$_net_restore_rc output=$_net_restore_out" ;;
            *) glog "NET_SWITCHER_BOOT_RESTORE_FAILED rc=$_net_restore_rc output=$_net_restore_out" ;;
        esac
    else
        glog "NET_SWITCHER_BOOT_RESTORE_FAILED backend_missing state_preserved=1"
    fi
fi

# Toast Liquid Glass is rendered by the main ROG app; grant its overlay app-op from the root engine.
_APP_OPS="$(command -v appops 2>/dev/null)"
[ -n "$_APP_OPS" ] || [ ! -x /system/bin/appops ] || _APP_OPS=/system/bin/appops
if [ -n "$_APP_OPS" ]; then
    "$_APP_OPS" set com.kynos88.rog SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 || true
    _OVERLAY_STATE=$("$_APP_OPS" get com.kynos88.rog SYSTEM_ALERT_WINDOW 2>/dev/null)
    case "$_OVERLAY_STATE" in *allow*) glog "TOAST_OVERLAY_PERMISSION_VERIFIED package=com.kynos88.rog";; *) glog "TOAST_OVERLAY_PERMISSION_NOT_VERIFIED state=${_OVERLAY_STATE:-unknown}";; esac
fi

MODE="$(cat "$DATA/current_mode" 2>/dev/null)"
case "$MODE" in
    gaming|balance|battery) ;;
    *) MODE="balance" ;;
esac

ROG_TOAST=0 sh "$MODDIR/mode.sh" "$MODE"

# Pastikan config engine spoof per-app selalu sinkron dengan daftar target
sh "$MODDIR/spoof.sh" sync >/dev/null 2>&1




# Per-app profile daemon — singleton process supervision.
# Lock dan PID file milik gamed.sh berada di $DATA (lihat gamed.sh: PIDF/LOCKDIR),
# BUKAN di $MODDIR. Hanya proses dengan argv tepat ke $MODDIR/gamed.sh yang
# dianggap daemon ini; not found PID lain yang pernah dibunuh.
# BEGIN gamed supervision
GAMED_LOCKDIR="$DATA/.gamed.lock"
GAMED_PIDF="$DATA/gamed.pid"
gamed_cmdline_is_exact() {
    _gce_pid="$1"
    [ -r "/proc/$_gce_pid/cmdline" ] || return 1
    _gce_cmd=$(tr '\000' ' ' < "/proc/$_gce_pid/cmdline" 2>/dev/null)
    # cmdline berakhir dengan NUL, sehingga hasil tr berakhir dengan satu spasi.
    _gce_cmd=${_gce_cmd% }
    case "$_gce_cmd" in
        "sh $MODDIR/gamed.sh"|"/system/bin/sh $MODDIR/gamed.sh"|"$MODDIR/gamed.sh") return 0 ;;
    esac
    return 1
}
# Daftar PID daemon (argv tepat). grep -l menyaring kandidat dalam satu proses
# agar tidak membaca ratusan /proc/PID/cmdline lewat subshell.
gamed_pids() {
    for _gp_file in $(grep -sl 'gamed\.sh' /proc/[0-9]*/cmdline 2>/dev/null); do
        _gp_pid=${_gp_file#/proc/}
        _gp_pid=${_gp_pid%/cmdline}
        gamed_cmdline_is_exact "$_gp_pid" && printf '%s\n' "$_gp_pid"
    done
}
gamed_lock_owner() {
    _glo=$(cat "$GAMED_LOCKDIR/pid" 2>/dev/null)
    case "$_glo" in ''|*[!0-9]*) return 1;; esac
    gamed_cmdline_is_exact "$_glo" || return 1
    printf '%s\n' "$_glo"
}
gamed_alive() {
    _ga_owner=$(gamed_lock_owner) || return 1
    [ "$(cat "$GAMED_PIDF" 2>/dev/null)" = "$_ga_owner" ] || printf '%s\n' "$_ga_owner" > "$GAMED_PIDF" 2>/dev/null
    return 0
}
stop_gamed_duplicates() {
    _sgd_keep="$1"
    for _sgd_pid in $(gamed_pids); do
        [ "$_sgd_pid" = "$_sgd_keep" ] && continue
        kill "$_sgd_pid" 2>/dev/null
        _sgd_wait=0
        while [ "$_sgd_wait" -lt 3 ] && gamed_cmdline_is_exact "$_sgd_pid"; do
            sleep 1
            _sgd_wait=$((_sgd_wait + 1))
        done
        if gamed_cmdline_is_exact "$_sgd_pid"; then
            kill -9 "$_sgd_pid" 2>/dev/null
        fi
    done
}
start_gamed() {
    [ ! -f "$MODDIR/.uninstalling" ] || return 1
    if gamed_alive; then
        stop_gamed_duplicates "$(gamed_lock_owner)"
        return 0
    fi
    # Proses gamed.sh bisa sedang menerbitkan lock-nya (mkdir lalu tulis PID).
    # Beri jeda sebelum menganggapnya orphan.
    if [ -n "$(gamed_pids)" ]; then
        sleep 2
        if gamed_alive; then
            stop_gamed_duplicates "$(gamed_lock_owner)"
            return 0
        fi
    fi
    # Tidak ada pemilik lock yang terverifikasi: bersihkan instance orphan dan lock stale saja.
    stop_gamed_duplicates ""
    rm -f "$GAMED_LOCKDIR/pid" 2>/dev/null
    rmdir "$GAMED_LOCKDIR" 2>/dev/null
    rm -f "$GAMED_PIDF" 2>/dev/null
    nohup sh "$MODDIR/gamed.sh" >> "$DATA/gamed-supervisor.log" 2>&1 &
    _try=0
    while [ "$_try" -lt 8 ]; do
        sleep 1
        if gamed_alive; then
            stop_gamed_duplicates "$(gamed_lock_owner)"
            return 0
        fi
        _try=$((_try + 1))
    done
    printf '[%s] ERROR|gamed_start_failed\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" >> "$DATA/gamed-supervisor.log" 2>/dev/null
    return 1
}
# END gamed supervision
start_gamed
(
    while [ ! -f "$MODDIR/.uninstalling" ]; do
        sleep 30
        [ ! -f "$MODDIR/.uninstalling" ] || break
        if ! gamed_alive; then
            printf '[%s] WARN|gamed_not_alive|restart\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" >> "$DATA/gamed-supervisor.log" 2>/dev/null
            start_gamed
        else
            stop_gamed_duplicates "$(gamed_lock_owner)"
        fi
    done
) >/dev/null 2>&1 &
_SUPERVISOR_PID=$!
printf '%s\n' "$_SUPERVISOR_PID" > "$SERVICE_LOCK/supervisor.pid" 2>/dev/null

# Manual tuning enforcement is intentionally removed; adaptive mode daemon remains active.
_TUNING_WATCH_PID=

# Keep the parent service alive so the EXIT trap retains the singleton lock.
# Background watchers are children; exiting here would release the lock and
# allow a second KernelSU invocation to start duplicate watchers.
while [ ! -f "$MODDIR/.uninstalling" ]; do
    sleep 10
done
# A stop marker is used only by the module's own uninstaller/upgrade path.
kill "$_SUPERVISOR_PID" 2>/dev/null
