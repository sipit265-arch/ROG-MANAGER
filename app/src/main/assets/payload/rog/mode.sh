#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# =============================================
# Kynos88 — ROG MANAGER mode engine.
# ROG MANAGER (Kynos88)
# POCO X3 Pro (vayu) - Anymore ROG Kernel
# CPU/GPU tuning source: preset.sh (dynamic OPP/governor detection and adaptive modes).
# Dipanggil oleh ROG MANAGER native bridge, gamed.sh, dan service.sh saat boot.
# mode_info/current_mode are committed only after GPU and at least one CPU policy verify; isolated CPU limits are recorded as partial.
# =============================================

MODDIR="$(dirname "$0")"
. "$MODDIR/game_lib.sh"
game_ensure_data
MODE_FILE="$DATA/current_mode"
INFO_FILE="$DATA/mode_info"
LOCK="$MODDIR/.applying"
SYS_ROOT="${ROG_SYS_ROOT:-/sys}"
[ -r "$MODDIR/tuning_common.sh" ] && . "$MODDIR/tuning_common.sh"
[ -r "$MODDIR/restore_defaults.sh" ] && . "$MODDIR/restore_defaults.sh"
command -v tc_skip_if_manual >/dev/null 2>&1 || tc_skip_if_manual() { return 1; }

write() {
    _path=$1
    tc_skip_if_manual "$_path" && return 0
    case "$_path" in /sys/*) _path="$SYS_ROOT${_path#/sys}" ;; esac
    [ -w "$_path" ] || return 1
    rog_track_before "$_path" || return 1
    echo "$2" > "$_path" || return 1
    rog_track_after "$_path"
}
# info_set edits INFO_WORK (a private copy) while refresh_mode_info runs, so readers of
# mode_info never see a half-updated mix of old and new CPU/GPU values.
info_set() {
    _target=${INFO_WORK:-$INFO_FILE}
    _key=$1; _value=$2; _tmp="$_target.tmp.$$"
    [ -f "$_target" ] || : > "$_target"
    awk -F= -v k="$_key" '$1!=k {print}' "$_target" > "$_tmp" 2>/dev/null
    printf '%s="%s"\n' "$_key" "$_value" >> "$_tmp"
    chmod 600 "$_tmp" 2>/dev/null; mv "$_tmp" "$_target"
}
refresh_mode_info() {
    INFO_WORK="$INFO_FILE.new.$$"
    if [ -f "$INFO_FILE" ]; then cp "$INFO_FILE" "$INFO_WORK" 2>/dev/null || : > "$INFO_WORK"; else : > "$INFO_WORK"; fi
    _idx=0; _govs=""; _gov_seen=" "
    _ids=$(for _policy in "$SYS_ROOT"/devices/system/cpu/cpufreq/policy[0-9]*; do [ -d "$_policy" ] && echo "${_policy##*policy}"; done | sort -n)
    for _id in $_ids; do
        _policy="$SYS_ROOT/devices/system/cpu/cpufreq/policy$_id"; _idx=$((_idx + 1))
        _mx=$(cat "$_policy/scaling_max_freq" 2>/dev/null); case "$_mx" in ''|*[!0-9]*) _mx=0;; esac
        case "$_idx" in 1) info_set CPU_L $((_mx / 1000));; 2) info_set CPU_B $((_mx / 1000));; 3) info_set CPU_P $((_mx / 1000));; esac
        _g=$(cat "$_policy/scaling_governor" 2>/dev/null | tr -d '\r\n ')
        if [ -n "$_g" ]; then case "$_gov_seen" in *" $_g "*) ;; *) _govs="${_govs}${_govs:+,}$_g"; _gov_seen="$_gov_seen$_g " ;; esac; fi
    done
    _gpu=""
    if [ -n "${TUNE_RESULT:-}" ]; then
        _gpu=$(printf '%s\n' "$TUNE_RESULT" | awk -F'|' -v root="$SYS_ROOT" '$1=="GPU" && $2!="none" {print root $2; exit}')
    fi
    if [ -z "$_gpu" ]; then
        _gpu=$(ROG_SYS_ROOT="$SYS_ROOT" sh "$MODDIR/preset.sh" detect "$REQUESTED_MODE" 2>/dev/null | awk -F'|' -v root="$SYS_ROOT" '$1=="GPU" && $2!="none" {print root $2; exit}')
    fi
    if [ -n "$_gpu" ] && [ -r "$_gpu/max_freq" ]; then _mx=$(cat "$_gpu/max_freq" 2>/dev/null); case "$_mx" in ''|*[!0-9]*) _mx=0;; esac; info_set GPU_SET $((_mx / 1000000)); fi
    [ -n "$_govs" ] && info_set GOV_SUM "$_govs"
    chmod 600 "$INFO_WORK" 2>/dev/null
    if mv "$INFO_WORK" "$INFO_FILE"; then INFO_WORK=""; else rm -f "$INFO_WORK" 2>/dev/null; INFO_WORK=""; return 1; fi
}

# Satu apply memakan 3-6 detik di perangkat (mode-timing.log), jadi tunggu sampai
# sekitar 15 detik. Lock tidak pernah dicuri atau dihapus paksa; PID pemilik hanya
# dicatat agar lock yang tertinggal bisa dibuktikan stale atau valid saat diagnosis.
tries=0
while ! mkdir "$LOCK" 2>/dev/null; do
    tries=$((tries + 1))
    _lock_owner=$(cat "$LOCK/pid" 2>/dev/null)
    case "$_lock_owner" in
        ''|*[!0-9]*) ;;
        *)
            if ! kill -0 "$_lock_owner" 2>/dev/null; then
                rm -f "$LOCK/pid" 2>/dev/null
                rmdir "$LOCK" 2>/dev/null
                echo "LOCK_STALE|removed dead owner=$_lock_owner" >> "$DATA/mode-timing.log" 2>/dev/null || true
                continue
            fi
            ;;
    esac
    if [ "$tries" -ge 75 ]; then
        echo "ROG MANAGER: mode apply was cancelled; lock is still held ($LOCK; owner=${_lock_owner:-unknown}). Try again." >&2
        exit 1
    fi
    if ! sleep 0.2 2>/dev/null; then sleep 1; tries=$((tries + 4)); fi
done
printf '%s\n' "$$" > "$LOCK/pid" 2>/dev/null
cleanup_mode_lock() { rm -f "$LOCK/pid" 2>/dev/null; rmdir "$LOCK" 2>/dev/null; }
trap 'cleanup_mode_lock' EXIT
trap 'cleanup_mode_lock; exit 130' INT
trap 'cleanup_mode_lock; exit 143' TERM
trap 'cleanup_mode_lock; exit 129' HUP

# Kynos88 — select the highest-priority I/O scheduler actually exposed by each
# block device. Availability differs by device/kernel; never force an absent option.
ensure_io_scheduler() {
    for _q in "$SYS_ROOT"/block/*/queue/scheduler; do
        [ -r "$_q" ] || continue
        _dev=${_q%/queue/scheduler}; _dev=${_dev##*/}
        case "$_dev" in loop*|ram*|zram*|dm-*) continue ;; esac
        _raw=$(cat "$_q" 2>/dev/null)
        _avail=$(printf '%s\n' "$_raw" | tr '[]' ' ')
        _pick=""
        case "${REQUESTED_MODE:-balance}" in
            gaming) _io_order="cfq zen maple bfq mq-deadline deadline noop none" ;;
            *)      _io_order="maple zen cfq bfq mq-deadline deadline noop none" ;;
        esac
        for _candidate in $_io_order; do
            case " $_avail " in *" $_candidate "*) _pick=$_candidate; break ;; esac
        done
        [ -n "$_pick" ] || continue
        _current=$(printf '%s\n' "$_raw" | sed -n 's/.*\[\([^]]*\)\].*/\1/p')
        [ "$_current" = "$_pick" ] && continue
        tc_skip_if_manual "$_q" && continue
        rog_track_before "$_q" || continue
        printf '%s\n' "$_pick" > "$_q" 2>/dev/null || continue
        rog_track_after "$_q" || :
        _verify=$(cat "$_q" 2>/dev/null)
        case "$_verify" in
            *"[$_pick]"*) echo "IO_SCHED|$_dev|active=$_pick|verified" >> "$DATA/io-scheduler.log" 2>/dev/null ;;
            *) echo "IO_SCHED|$_dev|requested=$_pick|readback_failed" >> "$DATA/io-scheduler.log" 2>/dev/null ;;
        esac
    done
}



apply_gaming() {
    write /proc/sys/vm/dirty_ratio 5
    write /proc/sys/vm/dirty_background_ratio 3
    write /proc/sys/vm/vfs_cache_pressure 50
    write /proc/sys/net/ipv4/tcp_congestion_control bbrplus
    for node in "$SYS_ROOT"/block/*/queue/iosched/mode; do [ -e "$node" ] || continue; case "${node%/queue/iosched/mode}" in */loop*|*/ram*|*/zram*|*/dm-*) continue ;; esac; write "/sys${node#"$SYS_ROOT"}" gaming; done
    write /proc/sys/kernel/sched_boost 1
    write /dev/stune/top-app/schedtune.boost 30
    write /dev/stune/foreground/schedtune.boost 15
    write /dev/stune/top-app/schedtune.prefer_idle 0
}
apply_balance() {
    write /proc/sys/vm/dirty_ratio 10
    write /proc/sys/vm/dirty_background_ratio 5
    write /proc/sys/vm/vfs_cache_pressure 80
    write /proc/sys/net/ipv4/tcp_congestion_control westwood
    for node in "$SYS_ROOT"/block/*/queue/iosched/mode; do [ -e "$node" ] || continue; case "${node%/queue/iosched/mode}" in */loop*|*/ram*|*/zram*|*/dm-*) continue ;; esac; write "/sys${node#"$SYS_ROOT"}" balance; done
    write /proc/sys/kernel/sched_boost 0
    write /dev/stune/top-app/schedtune.boost 10
    write /dev/stune/foreground/schedtune.boost 5
    write /dev/stune/top-app/schedtune.prefer_idle 1
}
apply_battery() {
    write /proc/sys/vm/dirty_ratio 20
    write /proc/sys/vm/dirty_background_ratio 10
    write /proc/sys/vm/vfs_cache_pressure 100
    write /proc/sys/net/ipv4/tcp_congestion_control westwood
    for node in "$SYS_ROOT"/block/*/queue/iosched/mode; do [ -e "$node" ] || continue; case "${node%/queue/iosched/mode}" in */loop*|*/ram*|*/zram*|*/dm-*) continue ;; esac; write "/sys${node#"$SYS_ROOT"}" powersave; done
    write /proc/sys/kernel/sched_boost 0
    write /dev/stune/top-app/schedtune.boost 0
    write /dev/stune/foreground/schedtune.boost 0
    write /dev/stune/top-app/schedtune.prefer_idle 1
}

REQUESTED_MODE="$1"
# Low-overhead phase timing for diagnosing slow mode changes; no tuning behavior is changed.
ROG_TIME_START=$(date +%s 2>/dev/null); [ -n "$ROG_TIME_START" ] || ROG_TIME_START=0
rog_time_mark() {
    _now=$(date +%s 2>/dev/null); [ -n "$_now" ] || _now="$ROG_TIME_START"
    _elapsed=$((_now - ROG_TIME_START))
    mkdir -p "$DATA/logs" 2>/dev/null
    printf 'MODE_TIME|mode=%s|phase=%s|elapsed_s=%s\n' "$REQUESTED_MODE" "$1" "$_elapsed" >> "$DATA/logs/mode-timing.log" 2>/dev/null
    chmod 600 "$DATA/logs/mode-timing.log" 2>/dev/null
    if [ -f "$DATA/logs/mode-timing.log" ] && [ "$(wc -c < "$DATA/logs/mode-timing.log" 2>/dev/null)" -gt 65536 ] 2>/dev/null; then tail -n 300 "$DATA/logs/mode-timing.log" > "$DATA/logs/mode-timing.log.tmp" 2>/dev/null && mv "$DATA/logs/mode-timing.log.tmp" "$DATA/logs/mode-timing.log"; fi
}
case "$1" in
    get) cat "$MODE_FILE" 2>/dev/null || echo "balance"; exit 0 ;;
    gaming|balance|battery) ;;
    *) echo 'ERR|bad_mode'; exit 1 ;;
esac

# Validate and apply the CPU/GPU preset first. current_mode is not committed
# unless GPU and at least one CPU policy verify; failed CPU policies are restored individually and reported LIMITED.
# Preserve per-mode manual CPU/GPU tuning profiles. Mode changes must not
# truncate config/tuning/*.conf; tuning.sh owns these files.
mkdir -p "$DATA/tuning" 2>/dev/null
# Persist the original CPU/GPU state once per boot before the adaptive preset writes.
# This snapshot is distinct from per-transaction rollback and is consumed by AIO uninstall.
_cur_boot_id=""
if [ -r "$SYS_ROOT/kernel/random/boot_id" ]; then
    IFS= read -r _cur_boot_id < "$SYS_ROOT/kernel/random/boot_id" 2>/dev/null
elif [ -r /proc/sys/kernel/random/boot_id ]; then
    IFS= read -r _cur_boot_id < /proc/sys/kernel/random/boot_id 2>/dev/null
fi
_cr=$(printf '\r'); _cur_boot_id=${_cur_boot_id%"$_cr"}
_snap_ok=0
if [ -n "$_cur_boot_id" ] && [ -s "$DATA/tuning/kernel-defaults.conf" ]; then
    grep -qx "BOOT=$_cur_boot_id" "$DATA/tuning/kernel-defaults.conf" 2>/dev/null && _snap_ok=1
fi
if [ "$_snap_ok" != "1" ]; then
    _BASELINE_RESULT=$(ROG_SYS_ROOT="$SYS_ROOT" TUNE_SYS_ROOT="$SYS_ROOT" sh "$MODDIR/tuning.sh" snapshot 2>&1)
    case "$_BASELINE_RESULT" in
        OK\|snapshot) ;;
        *) echo "ERR|rom_baseline_snapshot_failed|$_BASELINE_RESULT" >&2; exit 1 ;;
    esac
fi
TUNE_RESULT=$(ROG_SYS_ROOT="$SYS_ROOT" sh "$MODDIR/preset.sh" apply "$REQUESTED_MODE" 2>&1)
_tune_rc=$?
rog_time_mark preset
printf '%s\n' "$TUNE_RESULT" > "$DATA/tuning/last_apply_detail.log" 2>/dev/null
printf '%s\n' "$TUNE_RESULT" | tail -n 1 > "$DATA/tuning/last_apply.log" 2>/dev/null
if [ "$_tune_rc" != 0 ]; then
    echo "ERR|mode_apply_failed|$REQUESTED_MODE|$TUNE_RESULT" >&2
    exit 1
fi

# CPU/GPU baseline verified; now apply the best available I/O scheduler per device.
ensure_io_scheduler
rog_time_mark io_scheduler

# Standalone app uses only the validated adaptive three-mode preset. Manual tuning is disabled.
# tuning_engine.sh apply_mode is intentionally NOT called: it could write legacy MANUAL profile values over the adaptive
# preset. tuning_engine.sh itself stays installed because restore/restore_all still depend on it.
MANUAL_RESULT="SKIPPED|adaptive_only"
mkdir -p "$DATA/manual" 2>/dev/null
printf '%s\n' "$MANUAL_RESULT" > "$DATA/manual/last_apply_mode.log" 2>/dev/null

# Apply the per-mode kernel writer. These are the only writers of mode state.
case "$REQUESTED_MODE" in
    gaming)  apply_gaming ;;
    balance) apply_balance ;;
    battery) apply_battery ;;
esac
rog_time_mark apply

# Commit order: mode_info is published first (atomic rename), current_mode last. current_mode is the
# commit marker, so a reader that sees the new mode always sees matching mode_info.
refresh_mode_info || echo "WARN|mode_info_refresh_failed|$REQUESTED_MODE" >&2
_mode_tmp="$MODE_FILE.tmp.$$"
if ! { printf '%s\n' "$REQUESTED_MODE" > "$_mode_tmp" && chmod 600 "$_mode_tmp" && mv "$_mode_tmp" "$MODE_FILE"; }; then
    rm -f "$_mode_tmp" 2>/dev/null
    echo "ERR|mode_commit_failed|$REQUESTED_MODE" >&2
    exit 1
fi
rog_time_mark commit
exit 0
