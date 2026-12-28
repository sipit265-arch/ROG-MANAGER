# Kynos88 — preserve user state on in-place updates across Magisk-compatible installers.
if ! type ui_print >/dev/null 2>&1; then ui_print() { echo "$@"; }; fi
ui_print " "
ui_print "ROG_K Switcher v2.32.47"
ui_print "Adaptive CPU/GPU · per-app profiles · safe state restore · EN/ID"

MODID="mode_switcher_kernel_anymore_rog"
OLDMOD="${ANYMORE_OLDMOD:-/data/adb/modules/$MODID}"
[ -n "$MODPATH" ] || { ui_print "ERROR: MODPATH is not set by the module installer."; return 1; }

# Stop only this module's old daemon before the module directory is replaced.
if [ -d "$OLDMOD" ] && [ "$OLDMOD" != "$MODPATH" ]; then
    # Stop the old module service and its managed children before replacing
    # files. PID values are trusted only after checking their exact cmdline.
    _stop_pid() {
        _pid="$1" _needle="$2"
        case "$_pid" in ''|*[!0-9]*) return 0;; esac
        [ -r "/proc/$_pid/cmdline" ] || return 0
        _cmd="$(tr '\000' ' ' < "/proc/$_pid/cmdline" 2>/dev/null)"
        case "$_cmd" in *"$OLDMOD"*"$_needle"*) kill "$_pid" 2>/dev/null;; esac
    }
    _stop_pid "$(cat "$OLDMOD/.service.lock/pid" 2>/dev/null)" service.sh
    _stop_pid "$(cat "$OLDMOD/.service.lock/supervisor.pid" 2>/dev/null)" service.sh
    _stop_pid "$(cat "$OLDMOD/.service.lock/tuning-watch.pid" 2>/dev/null)" service.sh
    _stop_pid "$(cat "$OLDMOD/config/gamed.pid" 2>/dev/null)" gamed.sh
    sleep 1
    ui_print "Stopped previous Anymore ROG service/profile processes where verified."

    # Preserve existing user configuration over packaged defaults. New files
    # shipped by this build remain available when no previous copy exists.
    # Runtime PID files are deliberately not migrated.
    if [ -d "$OLDMOD/config" ]; then
        mkdir -p "$MODPATH/config"
        find "$OLDMOD/config" -type f 2>/dev/null | while IFS= read -r _src; do
            case "${_src##*/}" in gamed.pid) continue ;; esac
            _rel="${_src#"$OLDMOD/config/"}"
            _dst="$MODPATH/config/$_rel"
            mkdir -p "${_dst%/*}" 2>/dev/null
            cp -p "$_src" "$_dst" 2>/dev/null || ui_print "WARNING: could not preserve config file $_rel"
        done
    fi

    # Migrate state from pre-v2.31.5 module-root storage when needed.
    for _f in current_mode mode_info; do
        if [ ! -s "$MODPATH/config/$_f" ] && [ -s "$OLDMOD/$_f" ]; then
            cp -p "$OLDMOD/$_f" "$MODPATH/config/$_f" 2>/dev/null
        fi
    done
fi

mkdir -p "$MODPATH/config/tuning" 2>/dev/null
# Leave runtime state files absent on a fresh install so game_lib.sh can
# migrate legacy /data/adb/anymore_rog data before creating any defaults.

# Executable permissions for runtime scripts; runtime assets remain readable.
for _f in service.sh uninstall.sh backend.sh mode.sh gamed.sh game_lib.sh spoof.sh tuning.sh preset.sh tuning_common.sh tuning_engine.sh; do
    [ -f "$MODPATH/$_f" ] && chmod 0755 "$MODPATH/$_f"
done
[ -f "$MODPATH/META-INF/com/google/android/update-binary" ] && chmod 0755 "$MODPATH/META-INF/com/google/android/update-binary"
[ -f "$MODPATH/zygisk/arm64-v8a.so" ] && chmod 0644 "$MODPATH/zygisk/arm64-v8a.so"
[ -f "$MODPATH/zygisk/armeabi-v7a.so" ] && chmod 0644 "$MODPATH/zygisk/armeabi-v7a.so"

ui_print "Existing settings were copied where present; remaining defaults initialize on first boot."
ui_print "Per-app automatic profiles are retained. Legacy Game List data is not migrated; existing app_profiles settings are preserved."
ui_print "Reboot after installation to start the updated daemon."
