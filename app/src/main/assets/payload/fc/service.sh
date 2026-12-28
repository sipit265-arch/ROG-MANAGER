#!/system/bin/sh
# Prefer a known multicall applet provider. Android system applet paths may be
# broken in vendor linker namespaces; do not execute /system/bin/rm/tr/cut.
unset LD_LIBRARY_PATH
FC_BIN="${CONF_DIR:-/data/adb/rog_manager/fc}/.bin"
FC_BB=/data/adb/ksu/bin/busybox
[ -x "$FC_BB" ] || FC_BB=/system/bin/toybox
if [ -x "$FC_BB" ]; then
    mkdir -p "$FC_BIN" 2>/dev/null
    for _a in cat chmod chown cp cut date dirname grep head ln ls mkdir mv rm rmdir sed sleep sort stat tail touch tr wc; do
        "$FC_BB" ln -sf "$FC_BB" "$FC_BIN/$_a" 2>/dev/null
    done
    PATH="$FC_BIN:/system/bin:/system/xbin:$PATH"
    export PATH
fi
# Kynos88 — ROG MANAGER Fast Charging daemon (build sandykinos)
# ROG MANAGER FC daemon - hardened single-instance startup
# Charging policy remains in backend.sh; this file only supervises it.

FC_PAYLOAD_VERSION=42
MODPATH=/data/adb/rog_manager/fc
CONF_DIR=/data/adb/rog_manager/fc
CONF="$CONF_DIR/config"
PID_FILE="$CONF_DIR/daemon.pid"
LOCK_DIR="$CONF_DIR/daemon.lock"
LOG_FILE="$CONF_DIR/daemon.log"

mkdir -p "$CONF_DIR" 2>/dev/null || exit 1
# A persistent uninstall marker blocks daemon restart until ownership restoration is verified.
[ -f "$CONF_DIR/uninstall.pending" ] && exit 0

log_msg() {
    if [ -f "$LOG_FILE" ]; then
        _lines=$(wc -l < "$LOG_FILE" 2>/dev/null | tr -d ' ')
        if [ -n "$_lines" ] && [ "$_lines" -gt 2000 ] 2>/dev/null; then
            tail -n 800 "$LOG_FILE" > "$LOG_FILE.tmp" 2>/dev/null && mv "$LOG_FILE.tmp" "$LOG_FILE" 2>/dev/null
        fi
    fi
    _line="[$(date +%s)] [FC-DAEMON pid=$$ payload=$FC_PAYLOAD_VERSION] $1"
    if ! echo "$_line" >> "$LOG_FILE" 2>/dev/null; then
        echo "$_line" >> /data/local/tmp/rog-manager-fc-daemon.log 2>/dev/null || true
    fi
}

proc_start() {
    [ -r "/proc/$1/stat" ] || return 1
    sed 's/.*) //' "/proc/$1/stat" 2>/dev/null | cut -d' ' -f20
}

proc_is_fc() {
    P=$1
    S=$2
    [ -n "$P" ] && [ -n "$S" ] || return 1
    [ "$(proc_start "$P")" = "$S" ] || return 1
    tr '\000' ' ' < "/proc/$P/cmdline" 2>/dev/null | grep -Fq "$MODPATH/service.sh"
}

# Reset before reading so a missing or unreadable file never keeps an old identity.
read_identity() {
    ID_PID=""; ID_START=""
    [ -r "$1" ] || return 0
    read -r ID_PID ID_START < "$1" 2>/dev/null || true
}

# Wait for Android boot completion, but do not block forever.
WAIT=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ] && [ "$WAIT" -lt 120 ]; do
    sleep 2
    WAIT=$((WAIT + 2))
done
sleep 10

MY_START=$(proc_start "$$")
[ -n "$MY_START" ] || { log_msg "START_FAILED: cannot read own proc starttime"; exit 1; }

# Fail visibly if an external command is unreachable in this process namespace.
for _cmd in cat cut date grep sed sleep tr rm; do
    command -v "$_cmd" >/dev/null 2>&1 || { log_msg "START_FAILED: command not found: $_cmd PATH=$PATH"; exit 1; }
done

# Fast path: a valid daemon from this or a previous startup is already running.
read_identity "$PID_FILE"
if proc_is_fc "$ID_PID" "$ID_START" && [ "$ID_PID" != "$$" ]; then
    exit 0
fi

# mkdir is the atomic lock primitive. A stale lock is removed only after its
# owner identity has been checked; a live owner always wins.
LOCK_TRIES=0
while ! mkdir "$LOCK_DIR" 2>/dev/null; do
    LOCK_TRIES=$((LOCK_TRIES + 1))
    read_identity "$LOCK_DIR/owner"
    if proc_is_fc "$ID_PID" "$ID_START"; then
        [ "$ID_PID" = "$$" ] && break
        exit 0
    fi
    if [ "$LOCK_TRIES" -ge 2 ]; then
        # Re-read immediately before removing a stale/incomplete lock.
        read_identity "$LOCK_DIR/owner"
        if ! proc_is_fc "$ID_PID" "$ID_START"; then
            rm -rf "$LOCK_DIR" 2>/dev/null
        fi
    fi
    [ "$LOCK_TRIES" -lt 8 ] || { log_msg "START_FAILED: daemon lock is busy"; exit 1; }
    sleep 1
done

printf '%s %s\n' "$$" "$MY_START" > "$LOCK_DIR/owner" || {
    rm -rf "$LOCK_DIR" 2>/dev/null
    log_msg "START_FAILED: cannot write lock owner"
    exit 1
}
# Atomic PID publication: recreate the directory if something removed it, write a temp file, then rename.
# A reader therefore never sees a partial pid file, and a missing directory is repaired instead of failing.
write_pid_atomic() {
    mkdir -p "$CONF_DIR" 2>/dev/null
    _pt="$PID_FILE.$$.tmp"
    printf '%s %s\n' "$$" "$MY_START" > "$_pt" 2>/dev/null && mv -f "$_pt" "$PID_FILE" 2>/dev/null
}
write_pid_atomic || { sleep 1; mkdir -p "$LOCK_DIR" 2>/dev/null; write_pid_atomic; } || {
    rm -f "$PID_FILE.$$.tmp" 2>/dev/null
    rm -rf "$LOCK_DIR" 2>/dev/null
    log_msg "START_FAILED: cannot write daemon pid"
    exit 1
}
[ -s "$PID_FILE" ] || { log_msg "START_FAILED: daemon pid file empty after write"; rm -rf "$LOCK_DIR" 2>/dev/null; exit 1; }

cleanup() {
    read_identity "$PID_FILE"
    if [ "$ID_PID" = "$$" ] && [ "$ID_START" = "$MY_START" ]; then
        rm -f "$PID_FILE"
    fi
    read_identity "$LOCK_DIR/owner"
    if [ "$ID_PID" = "$$" ] && [ "$ID_START" = "$MY_START" ]; then
        rm -rf "$LOCK_DIR" 2>/dev/null
    fi
}
trap cleanup EXIT
trap 'exit 0' INT TERM HUP

# Do not enter the tick loop until the coordinator is initialized. FCC may be
# unsupported while Charge Limit still needs to run independently. Smooth
# Thermals sysfs writes/permissions are handled by backend journals; no SELinux
# policy/label changes or unjournaled sysfs writes are performed here.
READY=0
while [ "$READY" != "1" ]; do
    if [ ! -f "$MODPATH/backend.sh" ]; then
        log_msg "BACKEND_MISSING: $MODPATH/backend.sh"
        sleep 30
        continue
    fi
    REAPPLY_OUT=$(sh "$MODPATH/backend.sh" reapply 2>&1)
    RC=$?
    if [ "$RC" -eq 0 ]; then
        READY=1
        case "$REAPPLY_OUT" in
            *WARN\|FCC*) log_msg "COORDINATOR_READY_FCC_PENDING: $REAPPLY_OUT" ;;
            *) log_msg "COORDINATOR_READY: $REAPPLY_OUT" ;;
        esac
    else
        log_msg "COORDINATOR_INIT_FAILED rc=$RC; retry in 30s"
        sleep 30
    fi
done

# Auxiliary checks are deliberately detached after the backend is ready.
(sh "$MODPATH/backend.sh" integrity >/dev/null 2>&1 &) 
(sh "$MODPATH/backend.sh" watermark >/dev/null 2>&1 &) 

while true; do
    sh "$MODPATH/backend.sh" tick
    TICK_RC=$?
    echo "$(date +%s) $TICK_RC" > "$CONF_DIR/last_tick" 2>/dev/null

    ST=$(cat /sys/class/power_supply/battery/status 2>/dev/null)
    USB_PRESENT=$(cat /sys/class/power_supply/usb/present 2>/dev/null)
    USB_ONLINE=$(cat /sys/class/power_supply/usb/online 2>/dev/null)
    if [ "$ST" = "Charging" ] || [ -f "$CONF_DIR/hold" ] || [ "$USB_PRESENT" = "1" ] || [ "$USB_ONLINE" = "1" ]; then
        sleep 5
    elif [ "$ST" = "Discharging" ]; then
        SCR=0
        for f in /sys/class/backlight/*/brightness; do
            [ -r "$f" ] || continue
            V=$(cat "$f" 2>/dev/null)
            [ "${V:-0}" -gt 0 ] 2>/dev/null && SCR=1
        done
        if [ "$SCR" = "1" ]; then sleep 2; else sleep 5; fi
    else
        sleep 20
    fi
done
