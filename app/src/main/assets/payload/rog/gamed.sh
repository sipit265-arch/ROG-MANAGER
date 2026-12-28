#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# =============================================
# Kynos88 — per-app profile and kernel self-heal daemon.
# ROG MANAGER (Kynos88) - background daemon
#
# - Profil mode per app (app_profiles): saat app berprofil di layar,
#   mode berganti ke profilnya; saat app tanpa profil tampil, kembali
#   sesuai DEFAULT. Launcher, UI sistem, dan root manager diabaikan:
#   mode aktif dipertahankan tanpa menerapkan SYS atau memulihkan base.
# - Mode CPU/GPU diterapkan oleh preset.sh saat perpindahan mode dan saat boot.
#   Daemon ini tidak lagi memaksakan profil tuning Manual.
#
# dumpsys window hanya dipanggil saat profil per-app aktif (ON=1) DAN layar menyala.
# =============================================

case "$0" in */*) MODDIR="${0%/*}" ;; *) MODDIR="." ;; esac

. "$MODDIR/game_lib.sh"
[ -d "$DATA" ] || exit 1

IDLE_SLEEP="${GAMED_IDLE:-1}"
_ROG_CR=$(printf '\r')

# ---- global single instance (shared by every module/service entry point) ----
PIDF="$DATA/gamed.pid"
LOCKDIR="$DATA/.gamed.lock"
LOCKPID="$LOCKDIR/pid"
if ! mkdir "$LOCKDIR" 2>/dev/null; then
    # A newly-created lock may not have published its PID yet. Give its owner
    # a moment before considering the directory stale.
    OLD_LOCK_PID="$(cat "$LOCKPID" 2>/dev/null)"
    case "$OLD_LOCK_PID" in ''|*[!0-9]*) sleep 1; OLD_LOCK_PID="$(cat "$LOCKPID" 2>/dev/null)" ;; esac
    case "$OLD_LOCK_PID" in ''|*[!0-9]*) OLD_LOCK_PID="" ;; esac
    if [ -n "$OLD_LOCK_PID" ] && [ -r "/proc/$OLD_LOCK_PID/cmdline" ] && tr '\000' ' ' < "/proc/$OLD_LOCK_PID/cmdline" 2>/dev/null | grep -q 'gamed.sh'; then
        exit 0
    fi
    rm -f "$LOCKPID" 2>/dev/null
    rmdir "$LOCKDIR" 2>/dev/null
    mkdir "$LOCKDIR" 2>/dev/null || exit 0
fi
printf '%s\n' "$$" > "$LOCKPID"
if [ -f "$PIDF" ]; then
    OLD="$(cat "$PIDF" 2>/dev/null)"
    if [ -n "$OLD" ] && [ "$OLD" != "$$" ] && [ -r "/proc/$OLD/cmdline" ] && tr '\000' ' ' < "/proc/$OLD/cmdline" 2>/dev/null | grep -q 'gamed.sh'; then
        rm -f "$LOCKPID" 2>/dev/null; rmdir "$LOCKDIR" 2>/dev/null
        exit 0
    fi
fi
echo "$$" > "$PIDF"
cleanup_gamed_pid() {
    _pid_now=$(cat "$PIDF" 2>/dev/null)
    if [ "$_pid_now" = "$$" ]; then
        rm -f "$PIDF" 2>/dev/null
        if [ -n "$QS_PROFILE_STATE" ] && [ -d "$DATA" ]; then
            _qs_exit_mode="$(cur_mode 2>/dev/null)"
            case "$_qs_exit_mode" in battery|balance|gaming) ;; *) _qs_exit_mode=unknown ;; esac
            printf 'active=0\npackage=\nmode=%s\n' "$_qs_exit_mode" > "$QS_PROFILE_STATE.tmp.$$" 2>/dev/null && mv -f "$QS_PROFILE_STATE.tmp.$$" "$QS_PROFILE_STATE" 2>/dev/null || rm -f "$QS_PROFILE_STATE.tmp.$$" 2>/dev/null
        fi
    fi
    _lock_now=$(cat "$LOCKPID" 2>/dev/null)
    if [ "$_lock_now" = "$$" ]; then rm -f "$LOCKPID" 2>/dev/null; rmdir "$LOCKDIR" 2>/dev/null; fi
}
trap cleanup_gamed_pid EXIT
trap 'exit 0' INT TERM HUP

cur_mode() { tr -d '\r\n' < "$DATA/current_mode" 2>/dev/null; }
set_mode() { ROG_TOAST=0 sh "$MODDIR/mode.sh" "$1"; }
restore_configured_mode() {
    _rcm=$(prof_get RESTORE "")
    case "$_rcm" in battery|balance|gaming) echo "$_rcm"; return 0 ;; esac
    _rcm=$(prof_get SYS "")
    case "$_rcm" in battery|balance|gaming) echo "$_rcm"; return 0 ;; esac
    return 1
}

# ---- publish authoritative App Profile state for the Quick Settings tile ----
# Atomically replace only when content changes, then ask Android to refresh QS.
QS_PROFILE_STATE="$DATA/profile_qs_state"
_QS_LAST_STATE=""
publish_qs_profile_state() {
    _qs_active=0
    [ -n "$PROF_BASE" ] && [ -n "$PROF_PKG" ] && _qs_active=1
    _qs_mode="$(cur_mode)"
    case "$_qs_mode" in battery|balance|gaming) ;; *) _qs_mode=unknown ;; esac
    _qs_pkg="$PROF_PKG"
    case "$_qs_pkg" in *[!A-Za-z0-9_.]*) _qs_pkg="$(printf '%s' "$_qs_pkg" | tr -cd 'A-Za-z0-9_.')" ;; esac
    _qs_sig="${_qs_active}|${_qs_pkg}|${_qs_mode}"
    if [ "$_qs_sig" = "$_QS_LAST_STATE" ] && [ -f "$QS_PROFILE_STATE" ]; then
        return 0
    fi
    _qs_tmp="$QS_PROFILE_STATE.tmp.$$"
    {
        printf 'active=%s\n' "$_qs_active"
        printf 'package=%s\n' "$_qs_pkg"
        printf 'mode=%s\n' "$_qs_mode"
    } > "$_qs_tmp" || { rm -f "$_qs_tmp"; return 1; }
    chmod 0600 "$_qs_tmp" 2>/dev/null || :
    if ! cmp -s "$_qs_tmp" "$QS_PROFILE_STATE" 2>/dev/null; then
        mv -f "$_qs_tmp" "$QS_PROFILE_STATE" || { rm -f "$_qs_tmp"; return 1; }
        _am_bin="$(command -v am 2>/dev/null)"
        if [ -n "$_am_bin" ]; then
            "$_am_bin" broadcast -a com.kynos88.rog.action.PROFILE_TILE_REFRESH \
                -n com.kynos88.rog/com.kynos88.rog.ProfileTileRefreshReceiver >/dev/null 2>&1 || :
        fi
    else
        rm -f "$_qs_tmp"
    fi
    _QS_LAST_STATE="$_qs_sig"
}

# ---- deteksi app di layar ----
# Dipanggil hanya saat profil aktif. dumpsys window = yang paling akurat.
get_fg() {
    L=$(dumpsys window 2>/dev/null | grep -m2 -E 'mCurrentFocus|mFocusedApp')
    P=$(echo "$L" | sed -n 's/.*[ {]\([A-Za-z][A-Za-z0-9_.]*\)\/[A-Za-z0-9_.$]*.*/\1/p' | head -n 1)
    if [ -z "$P" ]; then
        L=$(dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity')
        P=$(echo "$L" | sed -n 's/.*[ {]\([A-Za-z][A-Za-z0-9_.]*\)\/[A-Za-z0-9_.$]*.*/\1/p' | head -n 1)
    fi
    echo "$P"
}

# Nama singkat dari nama paket untuk toast (dipakai bila label sistem not found).
app_short_name() {
    _best=""
    for _seg in $(echo "$1" | tr '.' ' '); do
        case "$_seg" in com|org|net|io|android|app|apps|mobile|google|game|games) continue ;; esac
        _best="$_seg"
    done
    [ -n "$_best" ] || _best="$1"
    printf '%s%s' "$(echo "$_best" | cut -c1 | tr 'a-z' 'A-Z')" "$(echo "$_best" | cut -c2-)"
}

# ---- profil mode per app ----
# Paket yang merupakan launcher, UI sistem, atau aplikasi pengelola root.
# Ketika salah satunya foreground, jangan mengubah mode dan jangan restore
# PROF_BASE. Ini menjaga mode aplikasi terakhir tetap aktif saat kembali ke
# Home, membuka shade/notifikasi, atau masuk ke aplikasi root manager.
LAUNCHER_PKGS=" com.android.launcher com.android.launcher3 com.miui.home com.google.android.apps.nexuslauncher com.sec.android.app.launcher com.oneplus.launcher com.microsoft.launcher com.teslacoilsw.launcher com.actionlauncher.playstore com.smartlauncher com.nova.launcher com.teslacoilsw.launcher.prime "
SKIP_PKGS=" com.android.systemui com.android.launcher com.android.launcher3 com.miui.home com.google.android.apps.nexuslauncher com.sec.android.app.launcher com.oneplus.launcher com.microsoft.launcher com.teslacoilsw.launcher com.actionlauncher.playstore com.smartlauncher com.nova.launcher com.teslacoilsw.launcher.prime com.android.settings com.android.permissioncontroller com.google.android.permissioncontroller com.android.packageinstaller com.google.android.packageinstaller me.weishu.kernelsu com.rifsxd.ksunext com.rifsxd.privilegedapkmirror me.bmax.apatch com.topjohnwu.magisk com.dergoogler.mmrl com.kernelsu.manager com.kernelSU.manager com.sukisu.ultra com.sukisu.ultra.manager com.github.android com.android.shell com.kynos88.rog "
PROF_FG=""
PROF_PKG=""       # paket game yang sedang memegang profil
PROF_BASE=""      # mode sebelum profil aplikasi mengambil alih
PROF_IS_GAME=0    # hanya profil Gaming yang boleh memicu toast Game Ended
# Restore mode is read live from the canonical app_profiles file at exit.
FG_MISSING_SINCE=0
RECENT_MISSING_SINCE=0

profile_restore() {
    if [ -n "$PROF_BASE" ]; then
        _restore_mode="$(restore_configured_mode 2>/dev/null)"
        case "$_restore_mode" in gaming|balance|battery) ;; *) _restore_mode="$PROF_BASE" ;; esac
        glog "profil: restore config live=$(prof_get RESTORE unset); legacy_sys=$(prof_get SYS unset); resolved=$_restore_mode"
        _current_mode="$(cur_mode)"
        _restore_changed=0
        if [ "$_current_mode" = "$_restore_mode" ]; then
            glog "profil: restore no-op; mode sudah $_restore_mode (base=$PROF_BASE)"
            _restore_ok=1
        else
            glog "profil: kembali ke mode=$_restore_mode (base=$PROF_BASE; current=$_current_mode)"
            if set_mode "$_restore_mode"; then
                _after_mode="$(cur_mode)"
                if [ "$_after_mode" = "$_restore_mode" ]; then _restore_ok=1; _restore_changed=1; else _restore_ok=0; fi
            else
                _restore_ok=0
            fi
        fi
        if [ "$_restore_ok" = "1" ]; then
            PROF_BASE=""
            prof_session_clear
            _ended_pkg="$PROF_PKG"
            _was_game="$PROF_IS_GAME"
            PROF_PKG=""
            PROF_IS_GAME=0
            RECENT_MISSING_SINCE=0
            _tmode="$(prof_get TOAST_MODE "")"
            case "$_tmode" in
                off|perf|all) ;;
                *)
                    if [ "$(prof_get TOAST 0)" != "1" ]; then _tmode="off"
                    elif [ "$(prof_get TOAST_ALL 0)" = "1" ]; then _tmode="all"
                    else _tmode="perf"; fi
                    ;;
            esac
            if [ "$_restore_changed" = "1" ] && { [ "$_tmode" = "all" ] || { [ "$_tmode" = "perf" ] && [ "$_was_game" = "1" ]; }; }; then
                case "$_restore_mode" in
                    gaming) _restore_en="Performance Mode"; _restore_id="Mode Performance" ;;
                    battery) _restore_en="Battery Mode"; _restore_id="Mode Battery" ;;
                    balance) _restore_en="Balanced Mode"; _restore_id="Mode Seimbang" ;;
                    *) _restore_en=""; _restore_id="" ;;
                esac
                if [ -n "$_restore_en" ]; then
                    _restore_tpl="$(L "Profile Restored\n$_restore_en" "Profil dipulihkan\n$_restore_id")"
                    profile_toast "$(printf '%s' "$_restore_tpl" | sed "s/{app}/$(app_short_name "$_ended_pkg")/")" "$_restore_tpl" "$_ended_pkg"
                    glog "profil berakhir; restore berubah dan terverifikasi; toast diminta untuk ${_ended_pkg:-unknown} -> $_restore_mode (game=$_was_game, toast_mode=$_tmode)"
                else
                    glog "game ended; restore mode is unknown ($_restore_mode); toast skipped"
                fi
            elif [ "$_tmode" = "all" ] || { [ "$_tmode" = "perf" ] && [ "$_was_game" = "1" ]; }; then
                glog "profil berakhir; restore no-op; toast skipped untuk ${_ended_pkg:-unknown} -> $_restore_mode (game=$_was_game, toast_mode=$_tmode)"
            else
                glog "profil aplikasi berakhir; restore berhasil tanpa toast untuk ${_ended_pkg:-unknown} -> $_restore_mode (toast_mode=$_tmode)"
            fi
            return 0
        else
            glog "pemulihan mode failed; state dipertahankan untuk percobaan berikutnya"
            return 1
        fi
    fi
}

# Debounce per kombinasi paket|template. /proc/uptime provides centisecond
# precision without spawning a date process; fall back to whole seconds only
# if uptime is unavailable. Recents/SystemUI transitions use a 700 ms window.
TOAST_SEEN=""
TOAST_DEBOUNCE_MS=700
now_ms() {
    _uptime=""
    IFS=' ' read -r _uptime _uptime_rest < /proc/uptime 2>/dev/null
    case "$_uptime" in
        *.*)
            _up_sec=${_uptime%%.*}; _up_frac=${_uptime#*.}
            _up_frac=$(printf '%s00' "$_up_frac" | cut -c1-2)
            case "$_up_sec:$_up_frac" in *[!0-9:]*|'':*) _up_sec=0; _up_frac=0 ;; esac
            echo $((_up_sec * 1000 + _up_frac * 10))
            ;;
        *) _up_sec=$(date +%s 2>/dev/null); case "$_up_sec" in ''|*[!0-9]*) _up_sec=0 ;; esac; echo $((_up_sec * 1000)) ;;
    esac
}
profile_toast_mode() {
    _tm="$(prof_get TOAST_MODE "")"
    case "$_tm" in
        off|perf|all) printf '%s' "$_tm" ;;
        *)
            if [ "$(prof_get TOAST 0)" != "1" ]; then printf 'off'
            elif [ "$(prof_get TOAST_ALL 0)" = "1" ]; then printf 'all'
            else printf 'perf'; fi
            ;;
    esac
}
# profile_toast <pesan> [template] [pkg]
profile_toast() {
    [ "$(profile_toast_mode)" != "off" ] || return 0
    NOW="$(now_ms)"; case "$NOW" in ''|*[!0-9]*) NOW=0 ;; esac
    # Kunci hanya berisi [A-Za-z0-9._|] agar aman untuk tabel berbasis baris.
    _tpl_key="$(printf '%s' "$2" | tr -c 'A-Za-z0-9' '_')"
    _key="$3|$_tpl_key"
    _last=""; _keep=""
    while IFS=' ' read -r _k _t; do
        [ -n "$_k" ] || continue
        if [ "$_k" = "$_key" ]; then _last="$_t"; continue; fi
        if [ $((NOW - _t)) -lt 60000 ] 2>/dev/null; then _keep="$_keep$_k $_t
"; fi
    done <<TOASTEOF
$TOAST_SEEN
TOASTEOF
    if [ -n "$_last" ] && [ $((NOW - _last)) -lt "$TOAST_DEBOUNCE_MS" ] 2>/dev/null; then
        TOAST_SEEN="$_keep$_key $_last
"
        return 0
    fi
    TOAST_SEEN="$_keep$_key $NOW
"
    _AM="$(command -v am 2>/dev/null)"
    [ -n "$_AM" ] || _AM=/system/bin/am
    if [ ! -x "$_AM" ]; then
        glog "TOAST_FAILED: am command unavailable for pkg=$3"
        return 1
    fi
    _TOAST_OUT="$("$_AM" broadcast --user 0 --receiver-foreground --include-stopped-packages \
        -n com.kynos88.rog/com.kynos88.rog.ToastReceiver \
        -a com.kynos88.rogtoast.SHOW_TOAST --es message "$1" \
        --es template "$2" --es pkg "$3" --es mode "$(cur_mode)" 2>&1)"
    case "$_TOAST_OUT" in
        *"Broadcast completed"*|*"Broadcast finished"*) glog "TOAST_BROADCAST_OK: pkg=$3 template=$2 result=$_TOAST_OUT" ;;
        *) glog "TOAST_BROADCAST_FAILED: pkg=$3 template=$2 output=$_TOAST_OUT"; return 1 ;;
    esac
    return 0
}

# Swipe-away detection: Launcher/SystemUI never changes mode by itself.
# Restore only after the tracked game's task is absent from a readable Recents dump
# for a grace period. If Recents cannot be inspected, fail safe and keep the mode.
game_task_in_recents() {
    [ -n "$1" ] || return 2
    _recents="$(dumpsys activity recents 2>/dev/null)"
    [ -n "$_recents" ] || return 2
    # Only parse the actual Recent tasks section. The full dumpsys output also
    # contains mHiddenTasks, which can retain a swiped-away package and cause
    # a false positive that prevents Game Ended restoration indefinitely.
    _recent_list="$(printf '%s\n' "$_recents" | sed -n '/^[[:space:]]*Recent tasks:/,$p')"
    [ -n "$_recent_list" ] || return 2
    printf '%s\n' "$_recent_list" | awk -v wanted="$1" '
        /^[[:space:]]*\*?[[:space:]]*Recent #[0-9]+:/ {
            line = $0
            if (line !~ /A=[^:}[:space:]]+:[^}[:space:]]+/) next
            sub(/^.*A=[^:}[:space:]]+:/, "", line)
            sub(/[}[:space:]].*$/, "", line)
            if (line == wanted) found = 1
        }
        END { exit(found ? 0 : 1) }
    '
}

profile_tick() {
    PROFILE_ON="$(prof_get ON 0)"
    [ "$PROFILE_ON" = "1" ] || PROFILE_ON=0
    if [ "$PROFILE_ON" != "1" ]; then
        if [ -n "$PROF_BASE" ]; then profile_restore || return 1; fi
        PROF_FG=""
        return 0
    fi
    FG="$(get_fg)"
    if [ -z "$FG" ]; then
        _now_ms="$(now_ms)"; case "$_now_ms" in ''|*[!0-9]*) _now_ms=0;; esac
        if [ "$FG_MISSING_SINCE" -eq 0 ] 2>/dev/null; then FG_MISSING_SINCE="$_now_ms"; fi
        # A missing focus is transient until Recents confirms that the tracked
        # task is gone. Require a 700 ms stable absence; unreadable Recents fails safe.
        if [ -n "$PROF_BASE" ] && [ "$_now_ms" -gt 0 ] && [ "$FG_MISSING_SINCE" -gt 0 ] && [ $((_now_ms - FG_MISSING_SINCE)) -ge 700 ]; then
            if [ -n "$PROF_PKG" ] && game_task_in_recents "$PROF_PKG"; then
                glog "foreground missing but game task remains in Recents; preserve mode"
                FG_MISSING_SINCE=0
                RECENT_MISSING_SINCE=0
            else
                _fg_recents_rc=$?
                if [ "$_fg_recents_rc" -eq 1 ]; then
                    glog "foreground and Recents task absent for 700ms; restoring configured mode"
                    profile_restore || :
                    PROF_FG=""
                    FG_MISSING_SINCE=0
                else
                    glog "foreground missing; Recents unavailable; preserve current mode"
                    FG_MISSING_SINCE=0
                fi
            fi
        fi
        return 0
    fi
    FG_MISSING_SINCE=0
    [ "$FG" = "$PROF_FG" ] && case "$SKIP_PKGS" in *" $FG "*) : ;; *) return 0 ;; esac
    PROF_FG="$FG"
    case "$SKIP_PKGS" in *" $FG "*)
        # Launchers and ROG MANAGER are excluded from all three automatic profile
        # modes: do not switch or restore immediately when they enter foreground.
        # Only restore if the profiled task actually disappears from Recents for
        # the grace period below.
        if [ -n "$PROF_BASE" ] && [ -n "$PROF_PKG" ]; then
            if game_task_in_recents "$PROF_PKG"; then
                RECENT_MISSING_SINCE=0
            else
                _rc=$?
                if [ "$_rc" -eq 1 ]; then
                    _now_ms="$(now_ms)"; case "$_now_ms" in ''|*[!0-9]*) _now_ms=0;; esac
                    [ "$RECENT_MISSING_SINCE" -gt 0 ] 2>/dev/null || RECENT_MISSING_SINCE="$_now_ms"
                    if [ "$_now_ms" -gt 0 ] && [ "$RECENT_MISSING_SINCE" -gt 0 ] && [ $((_now_ms - RECENT_MISSING_SINCE)) -ge 700 ]; then
                        glog "game task absent from Recents for 700ms: $PROF_PKG; restoring configured mode"
                        profile_restore || :
                        PROF_FG=""
                        FG_MISSING_SINCE=0
                    fi
                else
                    RECENT_MISSING_SINCE=0
                    glog "Recents unavailable; preserve mode for $PROF_PKG"
                fi
            fi
        fi
        glog "ignored foreground=$FG; keep mode=$(cur_mode)"
        return 0 ;;
    esac
    OWN="$(prof_get "$FG" "")"
    T="$OWN"
    [ -n "$T" ] || T="$(prof_get DEFAULT off)"
    case "$T" in gaming|balance|battery) ;; *)
        [ -n "$PROF_BASE" ] && profile_restore || :
        return 0 ;;
    esac
    if [ -n "$PROF_BASE" ] && [ -z "$OWN" ]; then
        profile_restore || :
        return 0
    fi
    if [ -n "$OWN" ]; then
        # Record the pre-profile state even if the requested mode is already
        # active; only an explicit Gaming profile is treated as a game session.
        if [ -z "$PROF_BASE" ]; then
            PROF_BASE="$(cur_mode)"
            glog "profil: mulai sesi pkg=$FG base=$PROF_BASE restore_config=$(prof_get RESTORE unset)"
        fi
        PROF_PKG="$FG"
        prof_session_save "$PROF_BASE" "$PROF_PKG"
        [ "$T" = "gaming" ] && PROF_IS_GAME=1 || PROF_IS_GAME=0
    fi
    _MODE_CHANGED=0
    if [ "$(cur_mode)" != "$T" ]; then
        if [ -z "$PROF_BASE" ]; then
            PROF_BASE="$(cur_mode)"
            glog "profil: mulai sesi pkg=$FG base=$PROF_BASE restore_config=$(prof_get RESTORE unset)"
        fi
        PROF_PKG="$FG"
        prof_session_save "$PROF_BASE" "$PROF_PKG"
        [ "$T" = "gaming" ] && PROF_IS_GAME=1 || PROF_IS_GAME=0
        RECENT_MISSING_SINCE=0
        glog "profil fg=$FG -> mode=$T (base=$PROF_BASE)"
        # Commit mode first. A switching toast is emitted only after current_mode
        # confirms the requested mode, so UI never announces an unapplied profile.
        if ! set_mode "$T"; then
            glog "profil: failed menerapkan $T untuk $FG; toast skipped"
            return 1
        fi
        _after_profile_mode="$(cur_mode)"
        if [ "$_after_profile_mode" != "$T" ]; then
            glog "profile: committed mode does not match untuk $FG; requested=$T actual=$_after_profile_mode; toast skipped"
            return 1
        fi
        _MODE_CHANGED=1
        _enter_tmode="$(profile_toast_mode)"
        if [ -n "$OWN" ] && [ "$_MODE_CHANGED" = "1" ] && { [ "$_enter_tmode" = "all" ] || { [ "$_enter_tmode" = "perf" ] && [ "$T" = "gaming" ]; }; }; then
            case "$T" in
                gaming) _PENDING_EN="Performance Mode"; _PENDING_ID="Mode Performance" ;;
                battery) _PENDING_EN="Battery Mode"; _PENDING_ID="Mode Battery" ;;
                balance) _PENDING_EN="Balanced Mode"; _PENDING_ID="Mode Seimbang" ;;
            esac
            _PENDING_TPL="$(L "{app}\nSwitching to $_PENDING_EN…" "{app}\nBeralih ke $_PENDING_ID…")"
            profile_toast "$(printf '%s' "$_PENDING_TPL" | sed "s/{app}/$(app_short_name "$FG")/")" "$_PENDING_TPL" "$FG"
        fi
    fi
    # Toast proses sudah muncul sebelum apply; jangan menambahkan toast sukses
    # kedua yang tertunda setelah verifikasi preset selesai.
    if [ -n "$OWN" ] && [ "$_MODE_CHANGED" = "1" ]; then
        PROF_PKG="$FG"
    fi
}

# Layar mati -> dumpsys window TIDAK dipanggil. Status layar dibaca dari
# kecerahan panel (cat, murah). Tidak ada node kecerahan -> dianggap menyala,
# jadi perilakunya sama seperti sebelumnya.
BL_NODE=""
for _b in /sys/class/backlight/*/brightness; do
    [ -r "$_b" ] && { BL_NODE="$_b"; break; }
done
screen_on() {
    [ -n "$BL_NODE" ] || return 0
    _v=""
    IFS= read -r _v < "$BL_NODE" 2>/dev/null || return 0
    _v=${_v%"$_ROG_CR"}
    _v=${_v## }
    _v=${_v%% }
    case "$_v" in ''|*[!0-9]*) return 0 ;; esac
    [ "$_v" -gt 0 ]
}
# Re-adopt an app-profile session that outlived the previous daemon (crash, kill, reboot).
# PROF_IS_GAME stays 0: a recovered restore never emits a "Game Ended" toast.
if [ -z "$PROF_BASE" ] && prof_session_load; then
    PROF_BASE="$PS_BASE"; PROF_PKG="$PS_PKG"; PROF_IS_GAME=0
    glog "profil: sesi sebelumnya dipulihkan base=$PROF_BASE pkg=${PROF_PKG:-unknown}"
fi
glog "backlight node: ${BL_NODE:-not found (selalu dianggap menyala)}"
while [ ! -f "$MODDIR/.uninstalling" ]; do
    if screen_on; then
        profile_tick
        _next_sleep="$IDLE_SLEEP"
    else
        PROF_FG=""   # saat layar nyala lagi, app di layar dideteksi ulang
        _next_sleep=3
        case "$IDLE_SLEEP" in ''|*[!0-9]*) ;; *) [ "$IDLE_SLEEP" -gt 3 ] 2>/dev/null && _next_sleep="$IDLE_SLEEP" ;; esac
    fi
    publish_qs_profile_state || glog "QS profile state publish failed"
    [ -f "$MODDIR/.uninstalling" ] && break
    sleep "$_next_sleep"
done
glog "daemon stopped: uninstall marker detected"

