#!/system/bin/sh
# ROG MANAGER — Clean-room per-app CPU & GPU Spoofer helper.
# Manages per-app entries in $DATA/cpu_gpu_spoof.conf:
#   package|cpu_preset|gpu_preset|novk|enabled
#
# CPU spoofing uses a per-app /proc/cpuinfo template bind-mounted into the target
# app's mount namespace (with best-effort SELinux relabelling). Disabling cleanly
# unmounts the override.
#
# GPU spoofing config is consumed by the companion C++/NDK Zygisk module
# (native/cpu_gpu_spoof). Inline GPU hooks are detectable and must not be used on
# competitive/anti-cheat games.

set -eu

_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
. "$_ROG_SCRIPT_DIR/game_lib.sh"
game_ensure_data

CONF="$DATA/cpu_gpu_spoof.conf"
TPL_DIR="$DATA/cpuinfo_templates"
mkdir -p "$TPL_DIR" 2>/dev/null || true
[ -f "$CONF" ] || : > "$CONF"

valid_pkg() { 
mount_in_global_ns() {
    _src="$1"; _dst="$2"
    [ -r "$_src" ] && [ -e "$_dst" ] || return 1
    if command -v nsenter >/dev/null 2>&1; then
        if nsenter -t 1 -m -- grep -q " $_dst " /proc/1/mountinfo 2>/dev/null; then
            return 0
        fi
        nsenter -t 1 -m -- mount --bind "$_src" "$_dst" 2>/dev/null && return 0
    fi
    if ! grep -q " $_dst " /proc/self/mountinfo 2>/dev/null; then
        mount --bind "$_src" "$_dst" 2>/dev/null && return 0
    else
        return 0
    fi
    return 1
}

umount_in_global_ns() {
    _dst="$1"
    if command -v nsenter >/dev/null 2>&1; then
        nsenter -t 1 -m -- umount -l "$_dst" 2>/dev/null || true
    fi
    umount -l "$_dst" 2>/dev/null || true
}

apply_global_spoof_mounts() {
    _preset="${1:-}"
    if [ -z "$_preset" ] && [ -f "$CONF" ]; then
        _preset="$(awk -F'|' 'NF >= 5 && $5 == "1" && $2 != "" && $2 != "stock" { print $2; exit }' "$CONF" 2>/dev/null)"
    fi
    [ -n "$_preset" ] && [ "$_preset" != "stock" ] || return 0
    _tpl="$(ensure_cpuinfo_template "$_preset")" || true
    ensure_soc0_templates "$_preset" >/dev/null 2>&1 || true
    if [ -n "${_tpl:-}" ] && [ -r "$_tpl" ]; then
        mount_in_global_ns "$_tpl" /proc/cpuinfo || true
    fi
    for _pair in "$_preset.soc0_machine:/sys/devices/soc0/machine"                  "$_preset.soc0_soc_id:/sys/devices/soc0/soc_id"                  "$_preset.soc0_family:/sys/devices/soc0/family"; do
        _s="$TPL_DIR/${_pair%%:*}"
        _d="${_pair##*:}"
        mount_in_global_ns "$_s" "$_d" || true
    done
    echo "OK|GLOBAL_MOUNTS_APPLIED|$_preset"
}

unmount_global_spoof_mounts_if_unused() {
    if [ -f "$CONF" ]; then
        _still="$(awk -F'|' 'NF >= 5 && $5 == "1" && $2 != "" && $2 != "stock" { print $2; exit }' "$CONF" 2>/dev/null)"
        [ -z "$_still" ] || return 0
    fi
    umount_in_global_ns /sys/devices/soc0/machine
    umount_in_global_ns /sys/devices/soc0/soc_id
    umount_in_global_ns /sys/devices/soc0/family
    umount_in_global_ns /proc/cpuinfo
}

case "${1:-}" in ''|*[!A-Za-z0-9_.]*) return 1 ;; esac; }
valid_id()  { case "${1:-}" in ''|*[!A-Za-z0-9_-]*) return 1 ;; esac; }

cpu_spec() {
    # Returns: hardware|implementer|little_part|big_part|variant|revision
    case "$1" in
        sd8e_g5)      echo "Qualcomm Technologies, Inc SM8850|0x51|0x801|0x800|0xa|4" ;;
        sd8e)         echo "Qualcomm Technologies, Inc SM8750-AB|0x51|0x801|0x800|0xa|4" ;;
        sd8g3)        echo "Qualcomm Technologies, Inc SM8650|0x41|0xd80|0xd82|0x0|1" ;;
        sd8g2)        echo "Qualcomm Technologies, Inc SM8550|0x41|0xd46|0xd4e|0x1|0" ;;
        d9400p)       echo "Mediatek MT6991+|0x41|0xd82|0xd85|0x0|1" ;;
        d9400)        echo "Mediatek MT6991|0x41|0xd82|0xd85|0x0|0" ;;
        d9300)        echo "Mediatek MT6989|0x41|0xd81|0xd82|0x0|0" ;;
        d8350)        echo "Mediatek MT6897|0x41|0xd46|0xd4d|0x1|0" ;;
        kirin9030pro) echo "HiSilicon Kirin 9030 Pro|0x48|0xd40|0xd45|0x0|1" ;;
        kirin9020)    echo "HiSilicon Kirin 9020|0x48|0xd40|0xd44|0x0|1" ;;
        kirin9000s)   echo "HiSilicon Kirin 9000S|0x48|0xd06|0xd42|0x0|0" ;;
        kirin9000)    echo "HiSilicon Kirin 9000|0x41|0xd05|0xd41|0x2|0" ;;
        xring_o1)     echo "Xiaomi Xring O1|0x41|0xd81|0xd85|0x0|1" ;;
        xring_o3)     echo "Xiaomi Xring O3|0x41|0xd82|0xd85|0x0|2" ;;
        ex2400)       echo "Samsung Electronics Exynos 2400|0x41|0xd80|0xd82|0x0|1" ;;
        a18pro)       echo "Apple A18 Pro|0x61|0x038|0x039|0x1|0" ;;
        stock|"")     echo "" ;;
        *)            echo "$1|0x41|0xd05|0xd41|0x0|0" ;;
    esac
}

ensure_cpuinfo_template() {
    _preset="$1"
    _spec="$(cpu_spec "$_preset")"
    [ -n "$_spec" ] || return 1
    _hw="$(printf '%s' "$_spec" | cut -d'|' -f1)"
    _imp="$(printf '%s' "$_spec" | cut -d'|' -f2)"
    _lpart="$(printf '%s' "$_spec" | cut -d'|' -f3)"
    _bpart="$(printf '%s' "$_spec" | cut -d'|' -f4)"
    _var="$(printf '%s' "$_spec" | cut -d'|' -f5)"
    _rev="$(printf '%s' "$_spec" | cut -d'|' -f6)"
    _out="$TPL_DIR/$_preset.cpuinfo"
    {
        printf 'Processor\t: AArch64 Processor rev %s (aarch64)\n' "$_rev"
        _i=0
        while [ "$_i" -le 7 ]; do
            _part="$_lpart"
            [ "$_i" -ge 4 ] && _part="$_bpart"
            printf 'processor\t: %s\n' "$_i"
            printf 'BogoMIPS\t: 38.40\n'
            printf 'Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32\n'
            printf 'CPU implementer\t: %s\n' "$_imp"
            printf 'CPU architecture: 8\n'
            printf 'CPU variant\t: %s\n' "$_var"
            printf 'CPU part\t: %s\n' "$_part"
            printf 'CPU revision\t: %s\n\n' "$_rev"
            _i=$((_i + 1))
        done
        printf 'Hardware\t: %s\n' "$_hw"
    } > "$_out.tmp" 2>/dev/null || return 1
    chmod 0444 "$_out.tmp" 2>/dev/null || true
    mv -f "$_out.tmp" "$_out"
    # Best-effort SELinux relabelling so restricted apps do not see a blank /proc/cpuinfo.
    chcon u:object_r:proc_cpuinfo:s0 "$_out" 2>/dev/null || chcon u:object_r:system_file:s0 "$_out" 2>/dev/null || true
    printf '%s\n' "$_out"
}


soc0_spec() {
    case "$1" in
        sd8e_g5)      echo "SM8850|660|Snapdragon" ;;
        sd8e)         echo "SM8750-AB|618|Snapdragon" ;;
        sd8g3)        echo "SM8650|557|Snapdragon" ;;
        sd8g2)        echo "SM8550|519|Snapdragon" ;;
        d9400p)       echo "MT6991+|6991|Dimensity" ;;
        d9400)        echo "MT6991|6991|Dimensity" ;;
        d9300)        echo "MT6989|6989|Dimensity" ;;
        d8350)        echo "MT6897|6897|Dimensity" ;;
        kirin9030pro) echo "Kirin 9030 Pro|9030|Kirin" ;;
        kirin9020)    echo "Kirin 9020|9020|Kirin" ;;
        kirin9000s)   echo "Kirin 9000S|9000|Kirin" ;;
        kirin9000)    echo "Kirin 9000|9000|Kirin" ;;
        xring_o1)     echo "Xring O1|101|Xring" ;;
        xring_o3)     echo "Xring O3|103|Xring" ;;
        ex2400)       echo "Exynos 2400|2400|Exynos" ;;
        a18pro)       echo "Apple A18 Pro|8140|Apple" ;;
        *)            echo "" ;;
    esac
}

ensure_soc0_templates() {
    _preset="$1"
    _spec="$(soc0_spec "$_preset")"
    [ -n "$_spec" ] || return 0
    _mach="$(printf '%s' "$_spec" | cut -d'|' -f1)"
    _id="$(printf '%s' "$_spec" | cut -d'|' -f2)"
    _fam="$(printf '%s' "$_spec" | cut -d'|' -f3)"
    printf '%s\n' "$_mach" > "$TPL_DIR/$_preset.soc0_machine" 2>/dev/null || true
    printf '%s\n' "$_id" > "$TPL_DIR/$_preset.soc0_soc_id" 2>/dev/null || true
    printf '%s\n' "$_fam" > "$TPL_DIR/$_preset.soc0_family" 2>/dev/null || true
    chmod 0444 "$TPL_DIR/$_preset.soc0_machine" "$TPL_DIR/$_preset.soc0_soc_id" "$TPL_DIR/$_preset.soc0_family" 2>/dev/null || true
    chcon u:object_r:system_file:s0 "$TPL_DIR/$_preset.soc0_machine" "$TPL_DIR/$_preset.soc0_soc_id" "$TPL_DIR/$_preset.soc0_family" 2>/dev/null || true
}

save_entry() {
    _pkg="$1"; _cpu="$2"; _gpu="$3"; _novk="$4"; _en="$5"
    _tmp="$CONF.tmp.$$"
    awk -F'|' -v p="$_pkg" 'NF && $1 != p' "$CONF" > "$_tmp" 2>/dev/null || : > "$_tmp"
    printf '%s|%s|%s|%s|%s\n' "$_pkg" "$_cpu" "$_gpu" "$_novk" "$_en" >> "$_tmp"
    chmod 0600 "$_tmp" 2>/dev/null || true
    mv -f "$_tmp" "$CONF"
}

mount_cpu_for_pkg() {
    _pkg="$1"
    valid_pkg "$_pkg" || { echo "ERR|invalid_package"; return 1; }
    _line="$(awk -F'|' -v p="$_pkg" '$1==p {print; exit}' "$CONF" 2>/dev/null)"
    [ -n "$_line" ] || { echo "ERR|not_configured|$_pkg"; return 1; }
    _cpu="$(printf '%s' "$_line" | cut -d'|' -f2)"
    _en="$(printf '%s' "$_line" | cut -d'|' -f5)"
    [ "$_en" = "1" ] || { echo "ERR|disabled|$_pkg"; return 1; }
    [ -n "$_cpu" ] && [ "$_cpu" != "stock" ] || { echo "OK|CPU_STOCK|$_pkg"; return 0; }
    _tpl="$(ensure_cpuinfo_template "$_cpu")" || { echo "ERR|template_failed|$_pkg"; return 1; }
    _pid="$(pidof "$_pkg" 2>/dev/null | awk '{print $1}')"
    [ -n "$_pid" ] || { echo "OK|QUEUED_FOR_NEXT_LAUNCH|$_pkg|$_cpu"; return 0; }
    if command -v nsenter >/dev/null 2>&1; then
        nsenter -t "$_pid" -m -- mount --bind "$_tpl" /proc/cpuinfo 2>/dev/null && {
            echo "OK|CPU_MOUNTED|$_pkg|$_pid|$_cpu"
            return 0
        }
    fi
    echo "OK|TEMPLATE_READY_RELAUNCH|$_pkg|$_cpu"
}

unmount_cpu_for_pkg() {
    _pkg="$1"
    valid_pkg "$_pkg" || { echo "ERR|invalid_package"; return 1; }
    _pid="$(pidof "$_pkg" 2>/dev/null | awk '{print $1}')"
    if [ -n "$_pid" ] && command -v nsenter >/dev/null 2>&1; then
        nsenter -t "$_pid" -m -- umount -l /proc/cpuinfo 2>/dev/null || true
    fi
    echo "OK|CPU_UNMOUNTED|$_pkg"
}

case "${1:-}" in
    list)
        if [ -f "$CONF" ]; then
            awk -F'|' 'NF >= 5 && $1 != "" { print "ENTRY|" $1 "|" $2 "|" $3 "|" $4 "|" $5 }' "$CONF"
        fi
        ;;
    set)
        [ "$#" -eq 5 ] || { echo "ERR|usage"; exit 2; }
        _pkg="$2"; _cpu="$3"; _gpu="$4"; _novk="$5"
        valid_pkg "$_pkg" || { echo "ERR|invalid_package"; exit 1; }
        valid_id "$_cpu" || { echo "ERR|invalid_cpu_preset"; exit 1; }
        valid_id "$_gpu" || { echo "ERR|invalid_gpu_preset"; exit 1; }
        case "$_novk" in 0|1) ;; *) echo "ERR|invalid_novk"; exit 1 ;; esac
        if [ "$_cpu" != "stock" ]; then
            ensure_cpuinfo_template "$_cpu" >/dev/null || true
            ensure_soc0_templates "$_cpu" >/dev/null 2>&1 || true
        fi
        save_entry "$_pkg" "$_cpu" "$_gpu" "$_novk" "1"
        [ "$_cpu" != "stock" ] && apply_global_spoof_mounts "$_cpu" >/dev/null 2>&1 || true
        am force-stop "$_pkg" >/dev/null 2>&1 || true
        echo "OK|SAVED|$_pkg|$_cpu|$_gpu|$_novk|1"
        ;;
    del)
        [ "$#" -eq 2 ] || { echo "ERR|usage"; exit 2; }
        _pkg="$2"; valid_pkg "$_pkg" || { echo "ERR|invalid_package"; exit 1; }
        unmount_cpu_for_pkg "$_pkg" >/dev/null 2>&1 || true
        am force-stop "$_pkg" >/dev/null 2>&1 || true
        _tmp="$CONF.tmp.$$"
        awk -F'|' -v p="$_pkg" 'NF && $1 != p' "$CONF" > "$_tmp" 2>/dev/null || : > "$_tmp"
        mv -f "$_tmp" "$CONF"
        unmount_global_spoof_mounts_if_unused >/dev/null 2>&1 || true
        echo "OK|DELETED|$_pkg"
        ;;
    enable)
        [ "$#" -eq 2 ] || { echo "ERR|usage"; exit 2; }
        _pkg="$2"; valid_pkg "$_pkg" || { echo "ERR|invalid_package"; exit 1; }
        _line="$(awk -F'|' -v p="$_pkg" '$1==p {print; exit}' "$CONF" 2>/dev/null)"
        [ -n "$_line" ] || { echo "ERR|not_configured|$_pkg"; exit 1; }
        _cpu="$(printf '%s' "$_line" | cut -d'|' -f2)"
        _gpu="$(printf '%s' "$_line" | cut -d'|' -f3)"
        _novk="$(printf '%s' "$_line" | cut -d'|' -f4)"
        save_entry "$_pkg" "$_cpu" "$_gpu" "$_novk" "1"
        [ "$_cpu" != "stock" ] && apply_global_spoof_mounts "$_cpu" >/dev/null 2>&1 || true
        am force-stop "$_pkg" >/dev/null 2>&1 || true
        echo "OK|ENABLED|$_pkg"
        ;;
    disable)
        [ "$#" -eq 2 ] || { echo "ERR|usage"; exit 2; }
        _pkg="$2"; valid_pkg "$_pkg" || { echo "ERR|invalid_package"; exit 1; }
        _line="$(awk -F'|' -v p="$_pkg" '$1==p {print; exit}' "$CONF" 2>/dev/null)"
        [ -n "$_line" ] || { echo "ERR|not_configured|$_pkg"; exit 1; }
        _cpu="$(printf '%s' "$_line" | cut -d'|' -f2)"
        _gpu="$(printf '%s' "$_line" | cut -d'|' -f3)"
        _novk="$(printf '%s' "$_line" | cut -d'|' -f4)"
        save_entry "$_pkg" "$_cpu" "$_gpu" "$_novk" "0"
        unmount_global_spoof_mounts_if_unused >/dev/null 2>&1 || true
        am force-stop "$_pkg" >/dev/null 2>&1 || true
        echo "OK|DISABLED|$_pkg"
        ;;
    mount_cpu)
        [ "$#" -eq 2 ] || { echo "ERR|usage"; exit 2; }
        mount_cpu_for_pkg "$2"
        ;;
    unmount_cpu)
        [ "$#" -eq 2 ] || { echo "ERR|usage"; exit 2; }
        unmount_cpu_for_pkg "$2"
        ;;
    unmount_all)
        if [ -f "$CONF" ]; then
            while IFS='|' read -r _pkg _rest || [ -n "$_pkg" ]; do
                [ -n "$_pkg" ] || continue
                valid_pkg "$_pkg" && unmount_cpu_for_pkg "$_pkg" >/dev/null 2>&1 || true
            done < "$CONF"
        fi
        umount_in_global_ns /sys/devices/soc0/machine
        umount_in_global_ns /sys/devices/soc0/soc_id
        umount_in_global_ns /sys/devices/soc0/family
        umount_in_global_ns /proc/cpuinfo
        echo "OK|UNMOUNTED_ALL"
        ;;
    apply_boot_mounts)
        apply_global_spoof_mounts "" || true
        ;;
    *)
        echo "ERR|unknown_action"
        exit 2
        ;;
esac
