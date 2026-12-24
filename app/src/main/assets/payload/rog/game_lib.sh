#!/system/bin/sh
# =============================================
# Kynos88 - shared config/runtime library
# Active configuration lives inside this module: $MODDIR/config
# Legacy /data/adb/anymore_rog is read only for one-time migration.
# =============================================

case "$0" in */*) _GL_CALLER_DIR="${0%/*}" ;; *) _GL_CALLER_DIR="." ;; esac
_GL_REQUESTED_MODDIR="${MODDIR:-$_GL_CALLER_DIR}"
# The APK bridge always edits /data/adb/rog_manager/rog/config/app_profiles.
# If that runtime exists, every watcher/backend copy must use the same runtime
# (including an older KernelSU module entry point that sources this library).
_GL_CANONICAL_MODDIR="${ROG_MANAGER_RUNTIME:-/data/adb/rog_manager/rog}"
if [ -s "$_GL_CANONICAL_MODDIR/game_lib.sh" ] && [ -s "$_GL_CANONICAL_MODDIR/backend.sh" ]; then
    MODDIR="$_GL_CANONICAL_MODDIR"
else
    MODDIR="$_GL_REQUESTED_MODDIR"
fi
# Ensure BusyBox/Toybox applets (sleep, tr, tail, rm, etc.) are resolvable in
# every daemon entry path, including the legacy pre-shim and direct helper calls.
[ -r "$MODDIR/util.sh" ] && . "$MODDIR/util.sh"
DATA="$MODDIR/config"
LANGF="$DATA/lang"
GLOG="$DATA/gamed.log"
PROF="$DATA/app_profiles"
LEGACY_DATA="${ANYMORE_DATA:-/data/adb/anymore_rog}"

# Migrate legacy external settings only when the module-local destination is absent.
# The root-level current_mode/mode_info from the installed module take precedence
# over older external copies, because they represent the last mode used by v2.31.4.
game_migrate_storage() {
    mkdir -p "$DATA" "$DATA/tuning" 2>/dev/null || return 1
    _MIG_LOCK="$DATA/.migration.lock"
    _MIG_OWN="$_MIG_LOCK/pid"
    _MIG_OK=0
    _MIG_TRY=0
    _MIG_EMPTY=0
    while [ "$_MIG_TRY" -lt 20 ]; do
        if mkdir "$_MIG_LOCK" 2>/dev/null; then
            printf '%s\n' "$$" > "$_MIG_OWN"
            _MIG_OK=1
            break
        fi
        _MIG_PID=$(cat "$_MIG_OWN" 2>/dev/null)
        case "$_MIG_PID" in
            ''|*[!0-9]*)
                _MIG_EMPTY=$((_MIG_EMPTY + 1))
                if [ "$_MIG_EMPTY" -ge 3 ]; then
                    rm -f "$_MIG_OWN" 2>/dev/null
                    rmdir "$_MIG_LOCK" 2>/dev/null
                    _MIG_EMPTY=0
                fi
                ;;
            *)
                _MIG_EMPTY=0
                if [ ! -d "/proc/$_MIG_PID" ]; then
                    rm -f "$_MIG_OWN" 2>/dev/null
                    rmdir "$_MIG_LOCK" 2>/dev/null
                fi
                ;;
        esac
        sleep 1
        _MIG_TRY=$((_MIG_TRY + 1))
    done
    [ "$_MIG_OK" = "1" ] || return 1
    [ -d "$LEGACY_DATA" ] || LEGACY_DATA=""
    if [ -n "$LEGACY_DATA" ]; then
        for f in app_profiles spoof_cfg spoof_apps lang gamed.log integrity.log wm_on; do
            if [ "$f" = app_profiles ]; then
                # A shipped empty template must not block migration of a real
                # user profile from the legacy data directory.
                [ -s "$DATA/$f" ] || [ ! -s "$LEGACY_DATA/$f" ] || cp -p "$LEGACY_DATA/$f" "$DATA/$f" 2>/dev/null
            else
                [ -e "$DATA/$f" ] || [ ! -e "$LEGACY_DATA/$f" ] || cp -p "$LEGACY_DATA/$f" "$DATA/$f" 2>/dev/null
            fi
        done
        # Current state: module-root state wins, then legacy state, then legacy root.
        if [ ! -s "$DATA/current_mode" ]; then
            if [ -s "$MODDIR/current_mode" ]; then cp -p "$MODDIR/current_mode" "$DATA/current_mode" 2>/dev/null
            elif [ -s "$LEGACY_DATA/state/current_mode" ]; then cp -p "$LEGACY_DATA/state/current_mode" "$DATA/current_mode" 2>/dev/null
            elif [ -s "$LEGACY_DATA/current_mode" ]; then cp -p "$LEGACY_DATA/current_mode" "$DATA/current_mode" 2>/dev/null
            fi
        fi
        if [ ! -s "$DATA/mode_info" ]; then
            if [ -s "$MODDIR/mode_info" ]; then cp -p "$MODDIR/mode_info" "$DATA/mode_info" 2>/dev/null
            elif [ -s "$LEGACY_DATA/state/mode_info" ]; then cp -p "$LEGACY_DATA/state/mode_info" "$DATA/mode_info" 2>/dev/null
            fi
        fi
        # Preserve old Manual CPU/GPU profiles without overwriting module-local copies.
        if [ -d "$LEGACY_DATA/tuning" ]; then
            mkdir -p "$DATA/tuning" 2>/dev/null
            for _tf in "$LEGACY_DATA"/tuning/*; do
                [ -e "$_tf" ] || continue
                [ -e "$DATA/tuning/${_tf##*/}" ] || cp -p "$_tf" "$DATA/tuning/" 2>/dev/null
            done
        fi
        # Preserve old helper backups if present; these are user recovery artifacts.
        [ -d "$DATA/backup-toast-helper" ] || [ ! -d "$LEGACY_DATA/backup-toast-helper" ] || cp -R "$LEGACY_DATA/backup-toast-helper" "$DATA/" 2>/dev/null
    else
        [ -s "$DATA/current_mode" ] || { [ -s "$MODDIR/current_mode" ] && cp -p "$MODDIR/current_mode" "$DATA/current_mode" 2>/dev/null; }
        [ -s "$DATA/mode_info" ] || { [ -s "$MODDIR/mode_info" ] && cp -p "$MODDIR/mode_info" "$DATA/mode_info" 2>/dev/null; }
    fi
    # Purge persisted settings belonging to features removed in v2.32.19.
    if [ -f "$PROF" ]; then
        _clean_tmp="$PROF.clean.$$"
        rm -f "$_clean_tmp" 2>/dev/null
        if sed '/^AUTO_GAME=/d; /^AUTO_GAME_PKG=/d' "$PROF" > "$_clean_tmp" 2>/dev/null && [ -f "$_clean_tmp" ]; then
            mv -f "$_clean_tmp" "$PROF" 2>/dev/null || rm -f "$_clean_tmp" 2>/dev/null
        else
            rm -f "$_clean_tmp" 2>/dev/null
        fi
    fi
    _retired="$DATA/.retired-v2.32.19"
    for _rf in sound_control auto_game_state; do
        [ -e "$DATA/$_rf" ] || continue
        mkdir -p "$_retired" 2>/dev/null && mv "$DATA/$_rf" "$_retired/${_rf}.$(date +%s 2>/dev/null || echo 0)" 2>/dev/null
    done
    [ -s "$DATA/current_mode" ] || echo balance > "$DATA/current_mode"
    case "$(tr -d '\r\n ' < "$DATA/current_mode" 2>/dev/null)" in gaming|balance|battery) ;; *) echo balance > "$DATA/current_mode" ;; esac
    [ -s "$DATA/lang" ] || echo en > "$DATA/lang"
    [ -f "$DATA/app_profiles" ] || : > "$DATA/app_profiles"
    # Keep configuration defaults idempotent. Seed the bundled MLBB profile
    # only once; never recreate a profile that the user intentionally removed.
    _prof_tmp="$PROF.defaults.$$"
    cp -p "$PROF" "$_prof_tmp" 2>/dev/null || : > "$_prof_tmp"
    grep -q '^ON=' "$_prof_tmp" 2>/dev/null || echo 'ON=1' >> "$_prof_tmp"
    grep -q '^DEFAULT=' "$_prof_tmp" 2>/dev/null || echo 'DEFAULT=off' >> "$_prof_tmp"
    if ! grep -q '^RESTORE=' "$_prof_tmp" 2>/dev/null; then
        _legacy_restore=$(sed -n 's/^SYS=//p' "$_prof_tmp" 2>/dev/null | tail -n 1 | tr -d '\r\n ')
        case "$_legacy_restore" in battery|balance|gaming) echo "RESTORE=$_legacy_restore" >> "$_prof_tmp" ;; *) echo 'RESTORE=balance' >> "$_prof_tmp" ;; esac
    fi
    grep -q '^TOAST=' "$_prof_tmp" 2>/dev/null || echo 'TOAST=1' >> "$_prof_tmp"
    if [ ! -e "$DATA/.profile_defaults_initialized" ]; then
        grep -q '^com\.mobile\.legends=' "$_prof_tmp" 2>/dev/null || echo 'com.mobile.legends=gaming' >> "$_prof_tmp"
        : > "$DATA/.profile_defaults_initialized"
    fi
    mv "$_prof_tmp" "$PROF" 2>/dev/null
    chmod 600 "$PROF" 2>/dev/null
    _MIG_PID=$(cat "$_MIG_OWN" 2>/dev/null)
    if [ "$_MIG_PID" = "$$" ]; then
        rm -f "$_MIG_OWN" 2>/dev/null
        rmdir "$_MIG_LOCK" 2>/dev/null
    fi
    return 0
}

game_ensure_data() {
    game_migrate_storage || return 1
    chmod 700 "$DATA" 2>/dev/null
}

# ---- log ----
glog() {
    mkdir -p "$DATA" 2>/dev/null
    echo "$(date '+%m-%d %H:%M:%S' 2>/dev/null) $*" >> "$GLOG" 2>/dev/null
    _glog_lines=$(wc -l < "$GLOG" 2>/dev/null | tr -d ' ')
    if [ "${_glog_lines:-0}" -gt 300 ] 2>/dev/null; then
        tail -n 150 "$GLOG" > "$GLOG.tmp" 2>/dev/null && mv "$GLOG.tmp" "$GLOG"
    fi
}

getlang() {
    l=$(tr -d '\r\n ' < "$LANGF" 2>/dev/null)
    case "$l" in id|en) echo "$l" ;; *) echo en ;; esac
}
L() { if [ "$(getlang)" = "id" ]; then echo "${2:-$1}"; else echo "$1"; fi; }

prof_get() {
    v=$(awk -F= -v key="$1" '$1 == key { value=substr($0, index($0, "=")+1) } END { if (value != "") print value }' "$PROF" 2>/dev/null | tr -d '\r\n ')
    [ -n "$v" ] && echo "$v" || echo "$2"
}
prof_set() {
    touch "$PROF" 2>/dev/null
    _prof_set_tmp="$PROF.tmp.$$"
    awk -F= -v key="$1" '$1 != key' "$PROF" 2>/dev/null > "$_prof_set_tmp" || return 1
    [ -n "$2" ] && printf '%s=%s\n' "$1" "$2" >> "$_prof_set_tmp"
    chmod 600 "$_prof_set_tmp" 2>/dev/null
    mv -f "$_prof_set_tmp" "$PROF"
}
# ---- per-app profile session (survives daemon restart / reboot) ----
# gamed.sh keeps the pre-profile mode (PROF_BASE) in memory. If the daemon is killed or the
# device reboots while an app profile (e.g. Gaming) is active, current_mode stays on the
# profile's mode and nothing would ever restore it. The base is therefore persisted here
# and re-adopted at the next daemon start.
PROF_SESSION_FILE="$DATA/.profile_session"
prof_session_save() { # base pkg
    case "$1" in gaming|balance|battery) ;; *) return 1 ;; esac
    _pss_tmp="$PROF_SESSION_FILE.tmp.$$"
    printf 'BASE=%s\nPKG=%s\n' "$1" "$2" > "$_pss_tmp" 2>/dev/null || { rm -f "$_pss_tmp"; return 1; }
    chmod 600 "$_pss_tmp" 2>/dev/null
    mv -f "$_pss_tmp" "$PROF_SESSION_FILE" 2>/dev/null || { rm -f "$_pss_tmp"; return 1; }
}
prof_session_clear() { rm -f "$PROF_SESSION_FILE" 2>/dev/null; return 0; }
# Sets PS_BASE / PS_PKG. Returns 1 when there is no valid persisted session.
prof_session_load() {
    PS_BASE=; PS_PKG=
    [ -r "$PROF_SESSION_FILE" ] || return 1
    PS_BASE=$(sed -n 's/^BASE=//p' "$PROF_SESSION_FILE" 2>/dev/null | tail -n 1 | tr -d '\r\n ')
    PS_PKG=$(sed -n 's/^PKG=//p' "$PROF_SESSION_FILE" 2>/dev/null | tail -n 1 | tr -d '\r\n ')
    case "$PS_BASE" in gaming|balance|battery) return 0 ;; esac
    PS_BASE=; PS_PKG=; return 1
}
valid_pkg() {
    case "$1" in ""|*[!A-Za-z0-9._]*) return 1 ;; *.*) return 0 ;; *) return 1 ;; esac
}

