#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# Kynos88
# Standalone ROG Switcher backend for ROG MANAGER
# Tidak menyimpan angka tuning: semua nilai mode tetap dari mode.sh / mode_info.

case "$0" in */*) MODDIR="${0%/*}" ;; *) MODDIR="." ;; esac
. "$MODDIR/game_lib.sh"
game_ensure_data
CR=$(printf '\r')
rd() { v=""; IFS= read -r v 2>/dev/null < "$1"; v=${v%"$CR"}; printf '%s' "$v"; }
mhz() { v=$(rd "$1"); [ -z "$v" ] && v=0; echo $((v / 1000)); }
# Current cluster frequency is the mean of valid per-core current readings.
# Policy scaling_cur_freq can be a stale/shared representative on vendor kernels
# (notably when LITTLE is idle), so never use it ahead of the per-core nodes.
CPU_SYS_ROOT=${ROG_SYS_ROOT:-/sys}
cluster_cur_mhz() {
    _cc_policy="$1"
    _cc_related=$(rd "$_cc_policy/related_cpus")
    [ -n "$_cc_related" ] || _cc_related=$(rd "$_cc_policy/affected_cpus")
    _cc_related=$(printf '%s' "$_cc_related" | tr ',' ' ')
    _cc_sum=0; _cc_count=0
    for _cc_token in $_cc_related; do
        case "$_cc_token" in
            *-*)
                _cc_first=${_cc_token%-*}; _cc_last=${_cc_token#*-}
                case "$_cc_first:$_cc_last" in *[!0-9:]*|:*) continue ;; esac
                [ "$_cc_last" -ge "$_cc_first" ] 2>/dev/null || continue
                [ $((_cc_last - _cc_first)) -le 63 ] 2>/dev/null || continue
                _cc_cpu=$_cc_first
                while [ "$_cc_cpu" -le "$_cc_last" ]; do
                    _cc_base="$CPU_SYS_ROOT/devices/system/cpu/cpu$_cc_cpu/cpufreq"
                    _cc_freq=$(rd "$_cc_base/scaling_cur_freq")
                    case "$_cc_freq" in ''|*[!0-9]*) _cc_freq=$(rd "$_cc_base/cpuinfo_cur_freq") ;; esac
                    case "$_cc_freq" in ''|*[!0-9]*) ;; *)
                        if [ "$_cc_freq" -gt 0 ] 2>/dev/null; then _cc_sum=$((_cc_sum + _cc_freq)); _cc_count=$((_cc_count + 1)); fi
                    esac
                    _cc_cpu=$((_cc_cpu + 1))
                done
                ;;
            ''|*[!0-9]*) ;;
            *)
                _cc_base="$CPU_SYS_ROOT/devices/system/cpu/cpu$_cc_token/cpufreq"
                _cc_freq=$(rd "$_cc_base/scaling_cur_freq")
                case "$_cc_freq" in ''|*[!0-9]*) _cc_freq=$(rd "$_cc_base/cpuinfo_cur_freq") ;; esac
                case "$_cc_freq" in ''|*[!0-9]*) ;; *)
                    if [ "$_cc_freq" -gt 0 ] 2>/dev/null; then _cc_sum=$((_cc_sum + _cc_freq)); _cc_count=$((_cc_count + 1)); fi
                esac
                ;;
        esac
    done
    if [ "$_cc_count" -gt 0 ]; then
        echo $((_cc_sum / _cc_count / 1000)); return 0
    fi
    # Compatibility fallback for kernels exposing policy nodes only.
    _cc_freq=$(rd "$_cc_policy/scaling_cur_freq")
    case "$_cc_freq" in ''|*[!0-9]*) _cc_freq=$(rd "$_cc_policy/cpuinfo_cur_freq") ;; esac
    case "$_cc_freq" in ''|*[!0-9]*) echo 0 ;; *) echo $((_cc_freq / 1000)) ;; esac
}

dec1() { v=$1; [ -z "$v" ] && v=0; echo "$((v / 10)).$((v % 10))"; }
DIAG="$DATA/logs/diagnostic.log"
diag_event() {
    mkdir -p "${DIAG%/*}" 2>/dev/null
    _ts=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null); [ -n "$_ts" ] || _ts=unknown-time
    _act=$(printf '%s' "$1" | tr '\n\r' '  ' | cut -c1-80)
    _args=$(printf '%s' "$2" | tr '\n\r' '  ' | cut -c1-240)
    _res=$(printf '%s' "$3" | tr '\n\r' '  ' | cut -c1-1500)
    { printf '[%s] ACTION=%s ARGS=%s RESULT=%s\n' "$_ts" "$_act" "$_args" "$_res"; } >> "$DIAG" 2>/dev/null
    chmod 600 "$DIAG" 2>/dev/null
    if [ -f "$DIAG" ] && [ "$(wc -c < "$DIAG" 2>/dev/null)" -gt 1048576 ] 2>/dev/null; then tail -n 500 "$DIAG" > "$DIAG.tmp" 2>/dev/null && mv "$DIAG.tmp" "$DIAG"; fi
}

# Disable Thermal controls Xiaomi userspace thermal daemons and optional temp_state.
# Thermal HAL, kernel thermal zones, trip points and cooling devices are NEVER touched.
THERMAL_STATE="$DATA/thermal-services.state"
thermal_temp_state_node() {
    printf '%s/class/thermal/thermal_message/temp_state' "${ROG_SYS_ROOT:-/sys}"
}
thermal_prop_state() {
    _svc="$1"
    _v=$(getprop "init.svc.$_svc" 2>/dev/null | tr -d '\r')
    case "$_v" in running|stopped) printf '%s' "$_v" ;; '') printf '%s' missing ;; *) printf '%s' transitioning ;; esac
}
thermal_opt_state_valid() {
    case "$1" in ''|running|stopped|missing) return 0 ;; *) return 1 ;; esac
}
thermal_snapshot_valid() {
    _mi_saved=$(sed -n 's/^mi_thermald=//p' "$THERMAL_STATE" | head -n 1)
    _ve_saved=$(sed -n 's/^vendor\.thermal-engine=//p' "$THERMAL_STATE" | head -n 1)
    _td_saved=$(sed -n 's/^thermald=//p' "$THERMAL_STATE" | head -n 1)
    _tf_saved=$(sed -n 's/^thermal_factory=//p' "$THERMAL_STATE" | head -n 1)
    _ts_saved=$(sed -n 's/^temp_state=//p' "$THERMAL_STATE" | head -n 1)
    _ts_perm=$(sed -n 's/^temp_state_perm=//p' "$THERMAL_STATE" | head -n 1)
    case "$_mi_saved:$_ve_saved" in
        running:running|running:stopped|running:missing|stopped:running|stopped:stopped|stopped:missing|missing:running|missing:stopped|missing:missing) ;;
        *) return 1 ;;
    esac
    thermal_opt_state_valid "$_td_saved" || return 1
    thermal_opt_state_valid "$_tf_saved" || return 1
    return 0
}
# ROG Manager thermal-zone classification. This is deliberately READ-ONLY:
# it identifies critical battery/charger/PMIC/BCL zones and candidate skin/CPU/GPU
# zones for diagnostics, but never writes thermal_zone*/mode, trip points or cooling devices.
thermal_zone_summary() {
    _total=0; _protected=0; _candidate=0; _unknown=0
    for _zdir in "${ROG_SYS_ROOT:-/sys}"/class/thermal/thermal_zone*; do
        [ -d "$_zdir" ] || continue
        _type=$(rd "$_zdir/type" | tr '[:upper:]' '[:lower:]' | tr -d '\r\n')
        [ -n "$_type" ] || _type=unknown
        _total=$((_total + 1))
        case "$_type" in
            *bcl*|*pm[0-9]*|*pmi*|*pmk*|*pmr*|*pmic*|*buck*|*vreg*|*batt*|*bms*|*chg*|*charger*|*usb*|*dc*|*vbat*|*ibatt*|*vph*|*xo*|*modem*|*mdm*|*mss*|*pa*|*wcn*|*wifi*|*socd*|*limits*|*lmh*|*critical*|*emerg*|*shutdown*|*jeita*|*alarm*|*ocp*|*ovp*|*uvlo*|*step*|*cam*|*flash*|*adc*|*tmu_bat*) _protected=$((_protected + 1)) ;;
            *cpu*|*gpu*|*skin*|*soc*) _candidate=$((_candidate + 1)) ;;
            *) _unknown=$((_unknown + 1)) ;;
        esac
    done
    printf 'thermal_zones_total=%s\n' "$_total"
    printf 'thermal_zones_protected=%s\n' "$_protected"
    printf 'thermal_zones_candidates_readonly=%s\n' "$_candidate"
    printf 'thermal_zones_unknown=%s\n' "$_unknown"
}
thermal_status() {
    _mi=$(thermal_prop_state mi_thermald)
    _ve=$(thermal_prop_state vendor.thermal-engine)
    _td=$(thermal_prop_state thermald)
    _tf=$(thermal_prop_state thermal_factory)
    _hal=$(thermal_prop_state vendor.thermal-hal)
    _ts_node=$(thermal_temp_state_node)
    _ts=missing; [ -f "$_ts_node" ] && _ts=$(rd "$_ts_node" | tr -d '\r\n')
    _saved=0; [ -s "$THERMAL_STATE" ] && _saved=1
    if [ "$_saved" = 1 ]; then
        case "$_mi:$_ve" in
            stopped:stopped|stopped:missing|missing:stopped|missing:missing) _state=on ;;
            *) _state=partial ;;
        esac
    else
        _state=off
    fi
    echo "state=$_state"
    echo "mi_thermald=$_mi"
    echo "vendor_thermal_engine=$_ve"
    echo "vendor_thermal_hal=$_hal"
    echo "thermald=$_td"
    echo "thermal_factory=$_tf"
    echo "temp_state=$_ts"
    _fc_owner=0; [ -s /data/adb/rog_manager/fc/fc-thermal.owner ] && _fc_owner=1
    echo "restore_snapshot=$_saved"
    echo "fc_thermal_owner=$_fc_owner"
    thermal_zone_summary
}
thermal_set() {
    _want="$1"
    case "$_want" in on|off) ;; *) echo 'ERR|thermal_bad_state'; return 2;; esac
    mkdir -p "$DATA" 2>/dev/null || { echo 'ERR|thermal_state_dir'; return 1; }
    _ts_node=$(thermal_temp_state_node)
    if [ "$_want" = on ]; then
        # Capture the original state exactly once. Repeated ON must never overwrite it.
        if [ ! -s "$THERMAL_STATE" ]; then
            _mi=$(thermal_prop_state mi_thermald)
            _ve=$(thermal_prop_state vendor.thermal-engine)
            _td=$(thermal_prop_state thermald)
            _tf=$(thermal_prop_state thermal_factory)
            case "$_mi:$_ve" in
                running:running|running:stopped|running:missing|stopped:running|stopped:stopped|stopped:missing|missing:running|missing:stopped|missing:missing) ;;
                *) echo "ERR|thermal_service_state_unreadable|mi=$_mi|engine=$_ve"; return 1 ;;
            esac
            _ts_val=""; _ts_perm=""
            if [ -f "$_ts_node" ]; then
                _ts_val=$(rd "$_ts_node" | tr -d '\r\n')
                _ts_perm=$(stat -c %a "$_ts_node" 2>/dev/null | tr -d '\r\n')
            fi
            _tmp="$THERMAL_STATE.tmp.$$"
            {
                printf 'mi_thermald=%s\n' "$_mi"
                printf 'vendor.thermal-engine=%s\n' "$_ve"
                printf 'thermald=%s\n' "$_td"
                printf 'thermal_factory=%s\n' "$_tf"
                if [ -n "$_ts_val" ]; then printf 'temp_state=%s\n' "$_ts_val"; fi
                if [ -n "$_ts_perm" ]; then printf 'temp_state_perm=%s\n' "$_ts_perm"; fi
            } > "$_tmp" || { rm -f "$_tmp"; echo 'ERR|thermal_snapshot_write'; return 1; }
            chmod 600 "$_tmp" 2>/dev/null
            mv -f "$_tmp" "$THERMAL_STATE" || { rm -f "$_tmp"; echo 'ERR|thermal_snapshot_commit'; return 1; }
        fi
        thermal_snapshot_valid || { echo 'ERR|thermal_snapshot_invalid'; return 1; }
        for _svc in mi_thermald vendor.thermal-engine thermald thermal_factory; do
            _cur=$(thermal_prop_state "$_svc")
            [ "$_cur" = running ] || continue
            setprop ctl.stop "$_svc" 2>/dev/null || { echo "ERR|thermal_stop_request:$_svc"; return 1; }
        done
        if [ -f "$_ts_node" ]; then
            chmod 644 "$_ts_node" 2>/dev/null || true
            { printf '0\n' > "$_ts_node"; } 2>/dev/null || true
        fi
        _try=0
        while [ "$_try" -lt 5 ]; do
            _mi=$(thermal_prop_state mi_thermald); _ve=$(thermal_prop_state vendor.thermal-engine)
            case "$_mi:$_ve" in stopped:stopped|stopped:missing|missing:stopped|missing:missing) break ;; esac
            sleep 1; _try=$((_try + 1))
        done
        case "$_mi:$_ve" in stopped:stopped|stopped:missing|missing:stopped|missing:missing) ;; *) echo "ERR|thermal_stop_unverified|mi=$_mi|engine=$_ve"; return 1 ;; esac
        echo 'OK|thermal=on|userspace_daemons=stopped|thermal_hal=untouched|kernel_protection=untouched'
        return 0
    fi
    # OFF restores only daemons recorded as running before ON. Never start services
    # that were originally stopped or absent; no snapshot means no speculative start.
    [ -s "$THERMAL_STATE" ] || { echo 'OK|thermal=off|restore=not_needed|snapshot=absent'; return 0; }
    thermal_snapshot_valid || { echo 'ERR|thermal_snapshot_invalid'; return 1; }
    if [ "$_mi_saved" = running ] && [ "$(thermal_prop_state mi_thermald)" != running ]; then
        setprop ctl.start mi_thermald 2>/dev/null || { echo 'ERR|thermal_start_request:mi_thermald'; return 1; }
    fi
    if [ "$_ve_saved" = running ] && [ "$(thermal_prop_state vendor.thermal-engine)" != running ]; then
        setprop ctl.start vendor.thermal-engine 2>/dev/null || { echo 'ERR|thermal_start_request:vendor.thermal-engine'; return 1; }
    fi
    if [ "$_td_saved" = running ] && [ "$(thermal_prop_state thermald)" != running ]; then
        setprop ctl.start thermald 2>/dev/null || true
    fi
    if [ "$_tf_saved" = running ] && [ "$(thermal_prop_state thermal_factory)" != running ]; then
        setprop ctl.start thermal_factory 2>/dev/null || true
    fi
    if [ -f "$_ts_node" ] && [ -n "$_ts_saved" ]; then
        chmod 644 "$_ts_node" 2>/dev/null || true
        { printf '%s\n' "$_ts_saved" > "$_ts_node"; } 2>/dev/null || true
        [ -n "$_ts_perm" ] && chmod "$_ts_perm" "$_ts_node" 2>/dev/null || true
    fi
    _try=0
    while [ "$_try" -lt 5 ]; do
        _mi=$(thermal_prop_state mi_thermald); _ve=$(thermal_prop_state vendor.thermal-engine)
        _ok=1
        [ "$_mi_saved" != running ] || [ "$_mi" = running ] || _ok=0
        [ "$_ve_saved" != running ] || [ "$_ve" = running ] || _ok=0
        [ "$_ok" = 1 ] && break
        sleep 1; _try=$((_try + 1))
    done
    [ "$_mi_saved" != running ] || [ "$_mi" = running ] || { echo "ERR|thermal_restore_unverified|mi=$_mi"; return 1; }
    [ "$_ve_saved" != running ] || [ "$_ve" = running ] || { echo "ERR|thermal_restore_unverified|engine=$_ve"; return 1; }
    rm -f "$THERMAL_STATE"
    echo 'OK|thermal=off|original_running_services_restored|thermal_hal=untouched|kernel_protection=untouched'
}

case "$1" in
    thermal_status)
        thermal_status
        ;;
    thermal_set)
        thermal_set "$2"
        ;;
    preset_detect)
        PRESET_RESULT=$(ROG_SYS_ROOT="${ROG_SYS_ROOT:-/sys}" sh "$MODDIR/preset.sh" detect "$2" 2>&1)
        diag_event "preset_detect" "$2" "$PRESET_RESULT"
        printf '%s\n' "$PRESET_RESULT"
        ;;
    tune_detect)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_setcpu)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_setgpu)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_setcpu_live)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_setgpu_live)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_resetcpu)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_resetgpu)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_apply)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    tune_exists)
        echo "ERR|manual_tuning_removed_adaptive_presets_only"
        ;;
    version)
        # Read the installed standalone engine metadata.
        V="$(sed -n 's/^version=//p' "$MODDIR/module.prop" 2>/dev/null | head -n 1 | tr -d "\r")"
        case "$V" in ''|*[!0-9A-Za-z._+-]*) V="unknown" ;; esac
        echo "$V"
        ;;
    status)
        game_ensure_data
        MODE=$(rd "$DATA/current_mode")
        case "$MODE" in gaming|balance|battery) ;; *) MODE="balance" ;; esac

        NAME=""; DESC=""; CPU_L=0; CPU_B=0; CPU_P=0; GPU_SET=0; TCP="-"; BOOST="-"; GOV_SUM="-"
        [ -f "$DATA/mode_info" ] && . "$DATA/mode_info"

        P="$CPU_SYS_ROOT/devices/system/cpu/cpufreq"
        # GPU path is supplied only by the live detector; never fall back to a
        # device-specific KGSL path when this kernel exposes another GPU node.
        G=/nonexistent
        GPU_NODE=$(ROG_SYS_ROOT=/sys sh "$MODDIR/preset.sh" detect "$MODE" 2>/dev/null | awk -F'|' '$1=="GPU" && $2!="none" {print "/sys" $2; exit}')
        [ -n "$GPU_NODE" ] && { case "$GPU_NODE" in */devfreq) G=${GPU_NODE%/devfreq} ;; *) G=$GPU_NODE ;; esac; }
        B=/sys/class/power_supply/battery
        _policy_ids=$(for _policy in "$P"/policy[0-9]*; do [ -d "$_policy" ] && echo "${_policy##*policy}"; done | sort -n)
        set --; for _id in $_policy_ids; do set -- "$@" "$P/policy$_id"; done
        PL=${1:-/nonexistent}; PB=${2:-/nonexistent}; PP=${3:-/nonexistent}

        echo "mode=$MODE"
        echo "tuning_profile=Adaptive"
        TUNE_LAST="Adaptive preset active"
        echo "tuning_status=$TUNE_LAST"
        echo "name=$NAME"
        echo "desc=$DESC"
        echo "cpu_max_l=$(mhz $PL/scaling_max_freq)"; echo "cpu_max_b=$(mhz $PB/scaling_max_freq)"; echo "cpu_max_p=$(mhz $PP/scaling_max_freq)"
        echo "tcp=$TCP"; echo "boost=$BOOST"; echo "gov_sum=$GOV_SUM"

        echo "min_l=$(mhz $PL/scaling_min_freq)"; echo "cur_l=$(cluster_cur_mhz "$PL")"
        echo "min_b=$(mhz $PB/scaling_min_freq)"; echo "cur_b=$(cluster_cur_mhz "$PB")"
        echo "min_p=$(mhz $PP/scaling_min_freq)"; echo "cur_p=$(cluster_cur_mhz "$PP")"
        echo "gov_l=$(rd $PL/scaling_governor)"
        echo "gov_b=$(rd $PB/scaling_governor)"
        echo "gov_p=$(rd $PP/scaling_governor)"
        echo "game_mode=$(rd $PL/schedhorizon/game_mode)"
        SCHEDHORIZON_AVAILABLE=0
        for _sp in "$P"/policy[0-9]*; do
            [ -r "$_sp/scaling_available_governors" ] || continue
            _sg=$(cat "$_sp/scaling_available_governors" 2>/dev/null)
            case " $_sg " in *" schedhorizon "*) SCHEDHORIZON_AVAILABLE=1; break;; esac
        done
        echo "schedhorizon_available=$SCHEDHORIZON_AVAILABLE"

        GD="$GPU_NODE"; [ -d "$GD" ] || GD=/nonexistent
        GM=$(rd $GD/min_freq); [ -z "$GM" ] && GM=0
        GX=$(rd $GD/max_freq); [ -z "$GX" ] && GX=0
        echo "gpu_gov=$(rd $GD/governor)"
        GC=$(rd $GD/cur_freq); [ -z "$GC" ] && GC=0
        echo "gpu_cur=$((GC / 1000000))"
        echo "gpu_min=$((GM / 1000000))"; echo "gpu_max=$((GX / 1000000))"; echo "gpu_set=$((GX / 1000000))"
        echo "gpu_pwr=$(rd $G/default_pwrlevel)"

        # GPU temperature: use available GPU subsystem thermal sensors only.
        # On vayu, gpuss-0-usr / gpuss-1-usr are reported in millidegrees C.
        # When both exist, expose the highest valid reading as a conservative GPU SS temperature.
        GPU_TEMP_RAW=0
        GPU_TEMP_SENSOR=""
        for z in /sys/class/thermal/thermal_zone*; do
            ZTYPE=""; IFS= read -r ZTYPE 2>/dev/null < "$z/type" || continue
            ZTYPE=${ZTYPE%"$CR"}
            ZMODE=$(rd "$z/mode")
            [ -z "$ZMODE" ] || [ "$ZMODE" = enabled ] || continue
            case "$ZTYPE" in gpuss-[0-9]*-usr|gpuss-[0-9]*-lowf|gpuss-max-step|gpu_tmu*) ;; *) continue ;; esac
            ZTEMP=""; IFS= read -r ZTEMP 2>/dev/null < "$z/temp" || continue
            ZTEMP=${ZTEMP%"$CR"}
            case "$ZTEMP" in ''|*[!0-9]*) continue ;; esac
            [ "$ZTEMP" -gt 0 ] 2>/dev/null && [ "$ZTEMP" -lt 150000 ] 2>/dev/null || continue
            if [ "$ZTEMP" -gt "$GPU_TEMP_RAW" ] 2>/dev/null; then
                GPU_TEMP_RAW=$ZTEMP
                GPU_TEMP_SENSOR=$ZTYPE
            fi
        done
        if [ "$GPU_TEMP_RAW" -gt 0 ] 2>/dev/null; then
            echo "gpu_temp=$(dec1 $((GPU_TEMP_RAW / 100)))"
            echo "gpu_temp_sensor=$GPU_TEMP_SENSOR"
        else
            echo "gpu_temp="
            echo "gpu_temp_sensor="
        fi

        T=$(rd $B/temp); [ -z "$T" ] && T=0
        echo "bat_temp=$(dec1 $T)"
        echo "bat_level=$(rd $B/capacity)"
        echo "bat_status=$(rd $B/status)"
        C=$(rd $B/current_now); C=${C#-}; [ -z "$C" ] && C=0
        [ "$C" -gt 20000 ] 2>/dev/null && C=$((C / 1000))
        echo "bat_ma=$C"
        V=$(rd $B/voltage_now); [ -z "$V" ] && V=0
        [ "$V" -gt 100000 ] 2>/dev/null && V=$((V / 1000))
        echo "bat_mv=$V"

        CT=0; CT_CORE=0; CT_SUB=0; GT=0
        for z in /sys/class/thermal/thermal_zone*; do
          [ -r "$z/type" ] && [ -r "$z/temp" ] || continue
          zm=$(rd "$z/mode")
          [ -z "$zm" ] || [ "$zm" = enabled ] || continue
          t=$(rd "$z/type"); v=$(rd "$z/temp")
          case "$v" in ''|*[!0-9]*) continue;; esac
          [ "$v" -gt 0 ] 2>/dev/null && [ "$v" -lt 150000 ] 2>/dev/null || continue
          case "$t" in
            cpu-1-[0-7]-usr|cpu-[0-9]-[0-9]-usr|cpu-[0-9][0-9]-[0-9]-usr) [ "$v" -gt "$CT_CORE" ] && CT_CORE=$v;;
            cpuss-[0-9]*-usr) [ "$v" -gt "$CT_SUB" ] && CT_SUB=$v;;
            gpuss-[0-9]-usr|gpuss-[0-9][0-9]-usr|gpuss-[0-9]-lowf|gpuss-[0-9][0-9]-lowf|gpuss-max-step|gpu_tmu*) [ "$v" -gt "$GT" ] && GT=$v;;
          esac
        done
        [ "$CT_CORE" -gt 0 ] && CT=$CT_CORE || CT=$CT_SUB
        echo "cpu_temp=$(dec1 $((CT / 100)))"

        RAM=0; RT=0; SWAPT=0; SWAPF=0; ZT=0; ZU=0
        while read -r k v u; do
            case "$k" in
                MemTotal:) RT=$((v / 1024)) ;;
                MemAvailable:) RAM=$((v / 1024)) ;;
                SwapTotal:) SWAPT=$((v / 1024)) ;;
                SwapFree:) SWAPF=$((v / 1024)) ;;
            esac
        done < /proc/meminfo
        # Prefer real zram block-device capacity and physical memory use.
        # mm_stat field 3 is mem_used_total in bytes; fallback to swap accounting.
        for ZD in /sys/block/zram*; do
            [ -d "$ZD" ] || continue
            ZB=$(rd "$ZD/disksize"); case "$ZB" in ''|*[!0-9]*) ZB=0;; esac
            ZT=$((ZT + ZB / 1048576))
            ZM=$(rd "$ZD/mm_stat"); ZPH=$(printf '%s\n' "$ZM" | awk '{print $3}')
            case "$ZPH" in ''|*[!0-9]*) ZPH=$(rd "$ZD/mem_used_total");; esac
            case "$ZPH" in ''|*[!0-9]*) ZPH=0;; esac
            ZU=$((ZU + ZPH / 1048576))
        done
        if [ "$ZT" -le 0 ]; then ZT=$SWAPT; ZU=$((SWAPT - SWAPF)); fi
        [ "$ZU" -le "$ZT" ] || ZU=$ZT
        echo "ram_total=$RT"; echo "ram_free=$RAM"; echo "zram_total=$ZT"; echo "zram_used=$ZU"; echo "zram_free=$((ZT - ZU))"

        # I/O scheduler is per block device. Enumerate real storage devices instead of
        # assuming /dev/sda; ignore loop, ram, zram and virtual device-mapper nodes.
        IOS=""; IO_SEEN=0
        for Q in /sys/block/*/queue/scheduler; do
            [ -r "$Q" ] || continue
            DEV=${Q%/queue/scheduler}; DEV=${DEV##*/}
            case "$DEV" in loop*|ram*|zram*|dm-*) continue ;; esac
            RAW=$(cat "$Q" 2>/dev/null)
            ACTIVE=$(printf '%s\n' "$RAW" | sed -n 's/.*\[\([^]]*\)\].*/\1/p' | head -n 1)
            [ -n "$ACTIVE" ] || ACTIVE="?"
            IOS="${IOS}${IOS:+; }${DEV}:${ACTIVE}"
            IO_SEEN=$((IO_SEEN + 1))
        done
        echo "io_sched=${IOS:-Not detected}"
        echo "io_mode=-"

        echo "kernel=$(uname -r)"
        read -r UP _ < /proc/uptime; UP=${UP%.*}
        echo "uptime=$((UP / 3600))h $(((UP % 3600) / 60))m"
        echo "root=$([ "$(id -u 2>/dev/null)" = "0" ] && echo 1 || echo 0)"
        # Detect only known Zygisk Next provider module IDs. Do not use HMA-OSS
        # or arbitrary companion modules as a fallback for the provider version.
        # Provider Zygisk: satu kali baca module.prop. Prioritas: zygisksu > zygisk_next > zygisknext.
        ZY_VER=""; ZY_NAME=""; ZY_ID=""; ZY_RANK=9
        for mp in /data/adb/modules/*/module.prop; do
            [ -f "$mp" ] || continue
            moddir=${mp%/module.prop}
            # Abaikan modul yang nonaktif atau sedang dihapus.
            if [ -e "$moddir/disable" ] || [ -e "$moddir/remove" ]; then continue; fi
            mid=""; mname=""; mver=""; mvc=""
            while IFS= read -r line || [ -n "$line" ]; do
                case "$line" in
                    id=*) mid=${line#id=} ;;
                    name=*) mname=${line#name=} ;;
                    version=*) mver=${line#version=} ;;
                    versionCode=*) mvc=${line#versionCode=} ;;
                esac
            done < "$mp"
            mid=${mid%"$CR"}; mname=${mname%"$CR"}; mver=${mver%"$CR"}; mvc=${mvc%"$CR"}
            case "$mid" in
                zygisksu) rank=0 ;;
                zygisk_next) rank=1 ;;
                zygisknext) rank=2 ;;
                *) continue ;;
            esac
            [ "$rank" -lt "$ZY_RANK" ] || continue
            ZY_RANK=$rank; ZY_ID=$mid; ZY_NAME=$mname; ZY_VER=$mver
            [ -n "$ZY_VER" ] || ZY_VER=$mvc
            [ -n "$ZY_NAME" ] || ZY_NAME=$mid
        done
        if [ -n "$ZY_ID" ]; then
            echo "zygisk_version=${ZY_NAME}${ZY_VER:+ ($ZY_VER)}"
        else
            echo "zygisk_version=Not detected"
        fi

        # ---- kernel build detection ----
        KFULL="$(cat /proc/version 2>/dev/null | tr -d '\r\n')"
        KREL="$(uname -r 2>/dev/null)"
        KBUILD="$(uname -v 2>/dev/null)"
        KLOCAL="$(cat /proc/sys/kernel/osrelease 2>/dev/null)"
        KLOW="$(printf '%s %s %s %s' "$KFULL" "$KREL" "$KBUILD" "$KLOCAL" | tr 'A-Z' 'a-z')"
        GAVAIL=""
        for _kp in "$P"/policy[0-9]*; do
            [ -r "$_kp/scaling_available_governors" ] || continue
            GAVAIL="$GAVAIL $(cat "$_kp/scaling_available_governors" 2>/dev/null)"
        done
        SCHEDS="$(for _q in /sys/block/*/queue/scheduler; do [ -r "$_q" ] || continue; _d=${_q%/queue/scheduler}; _d=${_d##*/}; case "$_d" in loop*|ram*|zram*|dm-*) continue;; esac; cat "$_q" 2>/dev/null; done)"
        K_GOV=0; case "$GAVAIL" in *schedhorizon*) K_GOV=1 ;; esac
        K_ZEN=0; case "$SCHEDS" in *zen*) K_ZEN=1 ;; esac
        K_GM=0; [ -e $PL/schedhorizon/game_mode ] && K_GM=1
        case "$KLOW" in
            *anymore*) KNAME="Anymore ROG" ;;
            *e404*|*re404*) KNAME="RE404" ;;
            *)
                if [ "$K_GOV" = "1" ]; then KNAME="Anymore-based kernel ($KREL)"
                elif [ -n "$KREL" ]; then KNAME="Linux kernel ($KREL)"
                else KNAME="Linux kernel"; fi
                ;;
        esac
        echo "kernel_name=$KNAME"
        echo "kernel_build=$KBUILD"
        echo "kernel_arch=$(uname -m 2>/dev/null)"
        echo "kernel_cc=$(printf '%s' "$KFULL" | grep -oE '(clang|gcc) version [0-9][^ ,)]*' | head -n 1)"
        echo "k_gov=$K_GOV"; echo "k_zen=$K_ZEN"; echo "k_gm=$K_GM"

        game_ensure_data
        echo "lang=$(getlang)"
        echo "wm=$([ -f "$DATA/wm_on" ] && echo 1 || echo 0)"
        ;;

    wm)
        # Integrity marker for ROG MANAGER native UI: "wm on" menampilkan, "wm off" menyembunyikan,
        # "wm check" memastikan penanda Kynos88 masih ada di file inti.
        case "$2" in
            on) mkdir -p "$DATA" 2>/dev/null; : > "$DATA/wm_on"; echo "OK|wm=on" ;;
            off) rm -f "$DATA/wm_on"; echo "OK|wm=off" ;;
            check)
                bad=""
                for f in module.prop backend.sh service.sh mode.sh gamed.sh game_lib.sh spoof.sh tuning.sh preset.sh customize.sh NOTICE.txt; do
                    grep -q Kynos88 "$MODDIR/$f" 2>/dev/null || bad="$bad $f"
                done
                if [ -z "$bad" ]; then
                    MV=$(sed -n 's/^version=//p' "$MODDIR/module.prop" | head -n 1 | tr -d '\r')
                    echo "OK|Kynos88 $MV intact"
                else
                    echo "MISSING|$bad"
                fi
                ;;
            *) echo "ERR|bad_arg" ;;
        esac
        ;;

    conflicts)
        # Pemeriksaan konflik eksternal sengaja dinonaktifkan: daftar ini dapat
        # menimbulkan peringatan yang tidak relevan untuk komponen sistem.
        ;;

    apps)
        pm list packages -3 2>/dev/null | sed 's/^package://' | tr -d '\r' | sort
        ;;

    spoof_list)
        # Device Faker dialog lists every returned line as an identity. Return only
        # per-app entries; engine/zygisk/status lines are not identities.
        sh "$MODDIR/spoof.sh" list | grep -E '^(app|appcustom|appprofile)=' || :
        ;;

    display_snapshot|display_status|display_restore)
        # Explicit, user-initiated only. Theme/identity operations never call these.
        sh "$MODDIR/spoof.sh" "$1" 2>&1
        ;;

    spoof_add)
        TUNE_RESULT=$(sh "$MODDIR/spoof.sh" add "$2" "$3" 2>&1); diag_event spoof_add "$2 $3" "$TUNE_RESULT"; printf '%s\n' "$TUNE_RESULT"
        ;;

    spoof_del)
        TUNE_RESULT=$(sh "$MODDIR/spoof.sh" del "$2" 2>&1); diag_event spoof_del "$2" "$TUNE_RESULT"; printf '%s\n' "$TUNE_RESULT"
        ;;

    lang_get)
        getlang
        ;;

    lang_set)
        NL="$2"
        case "$NL" in id|en) ;; *) NL=en ;; esac
        mkdir -p "$DATA" 2>/dev/null
        printf '%s\n' "$NL" > "$LANGF" 2>/dev/null
        echo "OK|$NL"
        ;;

    game_log)
        tail -n 15 "$GLOG" 2>/dev/null
        ;;
    diag_export)
        [ -f "$DIAG" ] && tail -n 1500 "$DIAG" || echo 'No diagnostic entries yet.'
        ;;
    diag_ui_error)
        diag_event native_ui_error "$2" "$3"
        echo 'OK|logged'
        ;;

    spoof_custom)
        TUNE_RESULT=$(sh "$MODDIR/spoof.sh" setcustom "$2" "$3" "$4" "$5" "$6" 2>&1); diag_event spoof_custom 'global-custom-updated' "$TUNE_RESULT"; printf '%s\n' "$TUNE_RESULT"
        ;;
    spoof_custom_app)
        TUNE_RESULT=$(sh "$MODDIR/spoof.sh" setcustom_app "$2" "$3" "$4" "$5" "$6" "$7" 2>&1); diag_event spoof_custom_app "$2" "$TUNE_RESULT"; printf '%s\n' "$TUNE_RESULT"
        ;;

    spoof_restart)
        sh "$MODDIR/spoof.sh" restart "$2"
        ;;

    profile_list)
        game_ensure_data
        echo "on=$(prof_get ON 0)"
        echo "default=$(prof_get DEFAULT off)"
        _tmode="$(prof_get TOAST_MODE "")"
        case "$_tmode" in
            off|perf|all) ;;
            *)
                if [ "$(prof_get TOAST 0)" != "1" ]; then _tmode="off"
                elif [ "$(prof_get TOAST_ALL 0)" = "1" ]; then _tmode="all"
                else _tmode="perf"; fi
                ;;
        esac
        echo "toast=$(prof_get TOAST 0)"
        echo "toast_all=$(prof_get TOAST_ALL 0)"
        echo "toast_mode=$_tmode"
        _restore=$(prof_get RESTORE "")
        [ -n "$_restore" ] || _restore=$(prof_get SYS balance)
        echo "restore=$_restore"
        echo "sys=$_restore"
        [ -f "$PROF" ] && tr -d '\r' < "$PROF" | while IFS='=' read -r k v; do
            case "$k" in ON|DEFAULT|TOAST|TOAST_ALL|TOAST_MODE|SYS|RESTORE|""|\#*) ;; *) echo "app=$k|$v" ;; esac
        done
        ;;

    profile_cfg)
        case "$2:$3" in
            ON:0|ON:1) prof_set ON "$3"; echo "OK|ON=$3" ;;
            DEFAULT:off|DEFAULT:battery|DEFAULT:balance|DEFAULT:gaming) prof_set DEFAULT "$3"; echo "OK|DEFAULT=$3" ;;
            TOAST:0|TOAST:1) prof_set TOAST "$3"; echo "OK|TOAST=$3" ;;
            TOAST_ALL:0|TOAST_ALL:1) prof_set TOAST_ALL "$3"; echo "OK|TOAST_ALL=$3" ;;
            TOAST_MODE:off)
                prof_set TOAST_MODE off; prof_set TOAST 0; prof_set TOAST_ALL 0; echo "OK|TOAST_MODE=off" ;;
            TOAST_MODE:perf)
                prof_set TOAST_MODE perf; prof_set TOAST 1; prof_set TOAST_ALL 0; echo "OK|TOAST_MODE=perf" ;;
            TOAST_MODE:all)
                prof_set TOAST_MODE all; prof_set TOAST 1; prof_set TOAST_ALL 1; echo "OK|TOAST_MODE=all" ;;
            RESTORE:battery|RESTORE:balance|RESTORE:gaming)
                prof_set RESTORE "$3"
                prof_set SYS "$3" # compatibility mirror for older APKs
                echo "OK|RESTORE=$3" ;;
            SYS:battery|SYS:balance|SYS:gaming)
                prof_set RESTORE "$3"
                prof_set SYS "$3"
                echo "OK|RESTORE=$3" ;;
            *) echo "ERR|bad_cfg" ;;
        esac
        ;;

    profile_set)
        if ! valid_pkg "$2"; then echo "ERR|bad_pkg"; exit 0; fi
        case "$3" in gaming|balance|battery) ;; *) echo "ERR|bad_mode"; exit 0 ;; esac
        prof_set "$2" "$3"
        echo "OK|$2=$3"
        ;;

    profile_del)
        if ! valid_pkg "$2"; then echo "ERR|bad_pkg"; exit 0; fi
        if ! prof_set "$2" ""; then
            echo "ERR|profile_delete_write_failed"
            exit 0
        fi
        if awk -F= -v key="$2" '$1 == key { found=1 } END { exit found ? 0 : 1 }' "$PROF" 2>/dev/null; then
            echo "ERR|profile_delete_not_confirmed"
        else
            echo "OK|$2"
        fi
        ;;

    open_url)
        case "$2" in
            https://*) am start -a android.intent.action.VIEW -d "$2" >/dev/null 2>&1 ;;
            *) echo "ERR|bad_url" ;;
        esac
        ;;
    set)
        case "$2" in
            gaming|balance|battery)
                # A mode switch is successful when the adaptive preset has
                # completed and mode.sh has atomically committed current_mode.
                # A saved Manual profile is optional: tuning.sh rolls a failed
                # Manual transaction back to the adaptive baseline. Do not turn
                # that valid mode switch into a UI error just because the
                # optional Manual overlay was rejected.
                if sh "$MODDIR/mode.sh" "$2"; then
                    ACTUAL_MODE=$(rd "$DATA/current_mode")
                    if [ "$ACTUAL_MODE" != "$2" ]; then
                        echo "ERR|mode_state_mismatch|requested=$2|actual=${ACTUAL_MODE:-unknown}"
                    else
                        echo "OK|$2|adaptive_preset"
                        # Report what the preset really did: exit code 0 / committed mode alone is not proof
                        # that every CPU policy and the GPU were applied (see ModeApplyDetail.kt).
                        echo "APPLY|$(tail -n 1 "$DATA/tuning/last_apply.log" 2>/dev/null | tr -d '\r\n')"
                        echo "APPLY_DETAIL|$(tail -c 900 "$DATA/tuning/last_apply_detail.log" 2>/dev/null | tr '\n' ' ')"
                    fi
                else
                    ACTUAL_MODE=$(rd "$DATA/current_mode")
                    echo "ERR|mode_apply_failed|$2|actual=${ACTUAL_MODE:-unknown}"
                    echo "APPLY_DETAIL|$(tail -c 900 "$DATA/tuning/last_apply_detail.log" 2>/dev/null | tr '\n' ' ')"
                fi
                ;;
            *) echo "ERR|bad_mode" ;;
        esac
        ;;
esac
