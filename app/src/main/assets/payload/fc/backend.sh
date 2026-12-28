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
# Fast Charging
# Backend: journaled safe FCC-ceiling control, ROM/kernel thermal protections retained,
# Charge Limit, session history and legacy ownership recovery.

ACTION=$1
ARG=$2

MODID="rog_manager/fc"
FC_AUTHOR="Kynos88"
FC_BUILD="sandykinos"
FC_MARK="fastcharging-backend"   # penanda untuk memastikan folder modul berisi backend ini
CONF_DIR="/data/adb/rog_manager/fc"
CONF="$CONF_DIR/config"
LOGFILE="$CONF_DIR/fastcharge.log"
DEF_MA=3000
MIN_MA=1000
MAX_MA=6000

mkdir -p "$CONF_DIR" 2>/dev/null

write_log() {
    if [ -f "$LOGFILE" ]; then
        LINES=$(wc -l < "$LOGFILE" 2>/dev/null | tr -d ' ')
        if [ -n "$LINES" ] && [ "$LINES" -gt 2000 ] 2>/dev/null; then
            tail -n 800 "$LOGFILE" > "$LOGFILE.tmp" 2>/dev/null
            mv "$LOGFILE.tmp" "$LOGFILE" 2>/dev/null
        fi
    fi
    _line="[$(date +'%H:%M:%S')] [BACKEND] $1"
    if ! echo "$_line" >> "$LOGFILE" 2>/dev/null; then
        echo "$_line" >> /data/local/tmp/rog-manager-fc-backend.log 2>/dev/null || true
    fi
}

get_conf() {
    V=$(grep -m 1 "^$1=" "$CONF" 2>/dev/null | cut -d'=' -f2 | tr -d '\r\n ')
    [ -z "$V" ] && V="$2"
    echo "$V"
}

get_conf_int() { # key default min max; rejects corrupt/out-of-range values
    _v=$(get_conf "$1" "$2")
    case "$_v" in ''|*[!0-9]*) write_log "Invalid config $1='$_v'; using default $2"; _v=$2 ;; esac
    if [ "$_v" -lt "$3" ] || [ "$_v" -gt "$4" ]; then
        write_log "Out-of-range config $1='$_v'; using default $2"; _v=$2
    fi
    echo "$_v"
}

set_conf() {
    grep -v "^$1=" "$CONF" 2>/dev/null > "$CONF.tmp"
    echo "$1=$2" >> "$CONF.tmp"
    mv "$CONF.tmp" "$CONF" 2>/dev/null
}

rd() { cat "$1" 2>/dev/null | tr -d '\r\n'; }


# ---- Kepemilikan node (ownership journal) ----
# Setiap node yang diubah ROG dicatat dulu: "node|nilai_awal|nilai_tulis". nilai_tulis = "-" selama
# belum berhasil ditulis. Restore hanya untuk node yang masih memegang nilai_tulis milik ROG,
# dan kembali ke nilai_awal persis (bukan default yang diasumsikan).
J_HOLD="$CONF_DIR/hold.journal"
J_CAP="$CONF_DIR/cap.journal"
J_QCOM_CUR="$CONF_DIR/qcom_cur.journal"
J_QCOM_EN="$CONF_DIR/qcom_enable.journal"
J_SMOOTH="$CONF_DIR/smooth-values.journal"
J_SMOOTH_PERM="$CONF_DIR/smooth-permissions.journal"
J_PERM="$CONF_DIR/perm.journal"
fc_perm_get() { grep -m 1 "^$1|" "$J_PERM" 2>/dev/null | cut -d'|' -f2; }
fc_perm_save() { # record original octal mode once before temporarily unlocking a read-only node
    [ -e "$1" ] || return 1
    [ -n "$(fc_perm_get "$1")" ] && return 0
    _pm=$(stat -c %a "$1" 2>/dev/null | tr -d '\r\n ')
    case "$_pm" in ''|*[!0-9]*) return 1 ;; esac
    grep -v "^$1|" "$J_PERM" 2>/dev/null > "$J_PERM.tmp" || true
    echo "$1|$_pm" >> "$J_PERM.tmp"
    mv "$J_PERM.tmp" "$J_PERM" 2>/dev/null
}
fc_unlock_node() { # temporarily chmod 0644 after journaling exact original mode
    [ -e "$1" ] || return 1
    fc_node_writable "$1" && return 0
    fc_perm_save "$1" || return 1
    chmod 644 "$1" 2>/dev/null || return 1
    return 0
}
fc_relock_node() { # restore exact original octal mode recorded in J_PERM
    _pm=$(fc_perm_get "$1")
    [ -n "$_pm" ] || return 0
    [ -e "$1" ] || return 1
    chmod "$_pm" "$1" 2>/dev/null || return 1
    return 0
}
fc_perm_del() {
    [ -s "$J_PERM" ] || return 0
    grep -v "^$1|" "$J_PERM" 2>/dev/null > "$J_PERM.tmp" || true
    if [ -s "$J_PERM.tmp" ]; then mv "$J_PERM.tmp" "$J_PERM"; else rm -f "$J_PERM.tmp" "$J_PERM"; fi
}
MODE_J="$CONF_DIR/mode.journal"
# Legacy Fast Charging journal; recovered once for migration and never written again.
J_LEGACY_FC="$CONF_DIR/ultimate.journal"
# Legacy Smooth Thermals recovery only. New code never opens sysfs permissions,
# never writes thermal/JEITA thresholds, and never applies the old preset.
mode_restore() {
    [ -s "$J_SMOOTH_PERM" ] || return 0
    KEEP="$J_SMOOTH_PERM.keep"; : > "$KEEP"; FAIL=0
    while IFS='|' read -r N M0; do
        [ -n "$N" ] || continue
        [ -e "$N" ] || continue
        MC=$(stat -c %a "$N" 2>/dev/null)
        if [ "$MC" = 777 ]; then
            chmod "$M0" "$N" 2>/dev/null || { echo "$N|$M0" >> "$KEEP"; FAIL=1; }
        elif [ "$MC" != "$M0" ]; then
            write_log "Permission restore dilewati; mode $N berubah pihak lain ($MC)"
        fi
    done < "$J_SMOOTH_PERM"
    if [ "$FAIL" = 1 ]; then mv "$KEEP" "$J_SMOOTH_PERM"; return 1; fi
    rm -f "$KEEP" "$J_SMOOTH_PERM"; return 0
}
smooth_restore() {
    own_release "$J_SMOOTH" || return 1
    mode_restore || return 1
    return 0
}
RESTORE_FAIL="$CONF_DIR/restore_fail"
CAP_DENIED="$CONF_DIR/cap_denied"
CAP_ACTIVE="$CONF_DIR/cap.active"
NODES_STATE="$CONF_DIR/nodes"
CAP_NODE=/sys/class/power_supply/battery/constant_charge_current_max
CAP_NODE_MAIN=/sys/class/power_supply/main/constant_charge_current_max

# Android /system/bin/sh pada perangkat target tidak memproses pola parameter
# ${value#*|} / ${value%%|*} seperti yang diasumsikan script lama.
# Semua parsing record ber-delimiter wajib melalui cut agar konsisten.
field_get() { # $1 record, $2 nomor kolom (1-based)
    printf '%s\n' "$1" | cut -d'|' -f"$2"
}
own_ent() { # $1 journal, $2 node -> "v0|vt" bila ada
    grep -m 1 "^$2|" "$1" 2>/dev/null | cut -d'|' -f2-3
}
# FIX19: nilai asli vendor per node disimpan sekali di $CONF_DIR/orig/. Tidak pernah ditimpa nilai tulisan ROG.
ORIG_DIR="$CONF_DIR/orig"
orig_key() { printf '%s' "$1" | tr '/' '_'; }
orig_get() { [ -f "$ORIG_DIR/$(orig_key "$1")" ] && cat "$ORIG_DIR/$(orig_key "$1")" 2>/dev/null; }
orig_seed() { # $1 node, $2 nilai asli bawaan (dipakai bila belum ada catatan)
    [ -n "$(orig_get "$1")" ] && return 0
    mkdir -p "$ORIG_DIR" 2>/dev/null
    printf '%s\n' "$2" > "$ORIG_DIR/$(orig_key "$1")" 2>/dev/null
}
orig_default() { # Never guess a vendor/ROM default: snapshot the live value immediately before ROG first writes.
    rd "$1"
}
own_put() { # $1 journal, $2 node, $3 v0, $4 vt
    grep -v "^$2|" "$1" 2>/dev/null > "$1.tmp"
    echo "$2|$3|$4" >> "$1.tmp"
    mv "$1.tmp" "$1"
}
own_del() { # $1 journal, $2 node
    grep -v "^$2|" "$1" 2>/dev/null > "$1.tmp"
    if [ -s "$1.tmp" ]; then mv "$1.tmp" "$1"; else rm -f "$1.tmp" "$1"; fi
}
node_write() { # tulis $2 ke $1, lalu baca ulang sampai 2 detik; sukses hanya bila nilai read back sama
    # Sysfs vendor bisa menerapkan nilai sedikit terlambat (restrict_cur terbukti begitu di vayu).
    # Node read-only: echo failed langsung, tidak perlu menunggu (menjaga apply di bawah batas timeout bridge 20 s).
    NW_WHY=echo
    { echo "$2" > "$1"; } 2>/dev/null || return 1   # braces: redirect-open errors (EACCES/SELinux) must not leak to stderr
    NW_WHY=readback
    NW_I=0
    while [ "$NW_I" -lt 10 ]; do
        [ "$(rd "$1")" = "$2" ] && { NW_WHY=ok; return 0; }
        sleep 0.2; NW_I=$((NW_I + 1))
    done
    return 1
}
# Ambil alih satu node. $1 journal, $2 node, $3 target, $4 mode:
#   lower = hanya boleh menurunkan nilai kernel (untuk pengaman; ROG tidak menaikkan nilai kernel)
#   any   = boleh mengubah ke arah mana pun (hanya dipakai untuk node yang sudah dimiliki ROG)
own_take() {
    # FIX14: T lokal. Sebelumnya T global tertimpa oleh pemanggil own_take (mis. nilai 1 dari restrict_chg),
    # sehingga fallback FCC menulis constant_charge_current_max=1 (ditolak kernel).
    local T
    J=$1; N=$2; T=$3; MODE=$4; UNLOCK=${5:-}; TAKE_WHY=""; DID_UNLOCK=0
    [ -e "$N" ] || return 1
    if ! fc_node_writable "$N"; then
        if [ "$UNLOCK" = "unlock" ]; then
            if fc_unlock_node "$N"; then DID_UNLOCK=1; else write_log "Cannot unlock $N (read-only)"; return 1; fi
        elif [ ! -w "$N" ]; then
            write_log "Cannot write $N (read-only)"; return 1
        fi
    fi
    CUR=$(rd "$N")
    case "$CUR" in ''|*[!0-9]*) write_log "Original value $N is invalid ('$CUR'): was not written"; return 1 ;; esac
    ENT=$(own_ent "$J" "$N")
    if [ -n "$ENT" ]; then
        # FIX19: journal lama bisa menyimpan nilai ROG sebagai V0; V0 yang benar adalah nilai asli vendor.
        orig_seed "$N" "$(orig_default "$N")"
        ORV=$(orig_get "$N"); [ -n "$ORV" ] && ENT="$ORV|$(field_get "$ENT" 2)"
    fi
    if [ "$CUR" = "$T" ]; then
        [ "$DID_UNLOCK" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
        # Nilai yang kebetulan sama bukan bukti ROG menulis node.
        # Hanya pulihkan jurnal tertunda (nilai awal sudah dicatat sebelum write).
        if [ -n "$ENT" ]; then
            V0=$(field_get "$ENT" 1); VT=$(field_get "$ENT" 2)
            if [ "$VT" = "$T" ]; then return 0; fi
            if [ "$VT" = "-" ]; then own_put "$J" "$N" "$V0" "$T"; return 0; fi
        fi
        return 1
    fi
    if [ -n "$ENT" ]; then
        VT=$(field_get "$ENT" 2)
        if [ "$VT" != "-" ] && [ "$CUR" != "$VT" ]; then
            own_del "$J" "$N"; ENT=""
            write_log "$N was changed externally (current value $CUR): ownership released; value was not overwritten"
        fi
    fi
    if [ -n "$ENT" ]; then
        V0=$(field_get "$ENT" 1)
        if node_write "$N" "$T"; then
            own_put "$J" "$N" "$V0" "$T"
            [ "$DID_UNLOCK" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
            return 0
        fi
        TAKE_WHY=$NW_WHY
        [ "$DID_UNLOCK" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
        write_log "$(take_reason "$N" "$T" "$NW_WHY")"; return 1
    fi
    if [ "$MODE" = "lower" ] && [ "$T" -ge "$CUR" ]; then
        return 0
    fi
    orig_seed "$N" "$(orig_default "$N")"
    ORV=$(orig_get "$N"); [ -n "$ORV" ] || ORV=$CUR
    own_put "$J" "$N" "$ORV" "-"          # nilai asli dicatat SEBELUM tulisan pertama
    if node_write "$N" "$T"; then
        own_put "$J" "$N" "$ORV" "$T"; rm -f "$CAP_DENIED"
        [ "$DID_UNLOCK" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
        return 0
    fi
    TAKE_WHY=$NW_WHY
    # tulis failed dan node tidak berubah: jangan klaim kepemilikan
    if [ "$(rd "$N")" = "$CUR" ]; then own_del "$J" "$N"; fi
    if [ "$NW_WHY" = "echo" ]; then echo "$(date +%s)" > "$CAP_DENIED"; fi
    [ "$DID_UNLOCK" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
    write_log "$(take_reason "$N" "$T" "$NW_WHY")"
    return 1
}
# Pesan failed yang jujur: 'echo' = kernel/SELinux menolak penulisan; 'readback' = tulisan diterima tapi nilai berbeda (kemungkinan ditimpa pihak lain)
take_reason() { # $1 node, $2 target, $3 why
    case "$3" in
        echo) echo "Penulisan $1=$2 ditolak kernel/izin (echo failed)" ;;
        *)    echo "Nilai $1 does not match target $2 after write (read back $(rd "$1")): may have been changed externally; retry on the next operation" ;;
    esac
}
# Pulihkan node milik ROG. Return 0 bila semua beres. Bila failed, backup disimpan dan status ditulis.
own_release() { # $1 journal; retain unresolved ownership records, never overwrite external changes
    J=$1
    [ -s "$J" ] || { rm -f "$J"; return 0; }
    KEEP="$J.keep"; : > "$KEEP"; FAILS=0
    while IFS='|' read -r N V0 VT; do
        [ -n "$N" ] || continue
        ORV=$(orig_get "$N"); [ -n "$ORV" ] && V0=$ORV   # FIX19: restore ke nilai asli vendor
        if [ ! -f "$N" ]; then
            write_log "Restore $N failed: node not found or invalid; journal retained"
            FAILS=$((FAILS + 1)); echo "$N|$V0|$VT" >> "$KEEP"; continue
        fi
        CUR=$(rd "$N")
        [ "$CUR" = "$V0" ] && continue
        if [ "$VT" = "-" ]; then
            # A pending write has no proven ROG value. Only discard if still at original value.
            write_log "Restore conflict for $N: write is not verified; current value $CUR was left untouched"
            FAILS=$((FAILS + 1)); echo "$N|$V0|$VT" >> "$KEEP"; continue
        fi
        if [ "$CUR" != "$VT" ]; then
            write_log "Restore $N dilewati: nilai $CUR bukan milik ROG (tulis $VT); jurnal dilepas"
            continue
        fi
        _REL_UNLOCKED=0
        if ! fc_node_writable "$N" && [ -n "$(fc_perm_get "$N")" ]; then
            fc_unlock_node "$N" && _REL_UNLOCKED=1 || true
        fi
        if [ ! -w "$N" ]; then
            FAILS=$((FAILS + 1)); echo "$N|$V0|$VT" >> "$KEEP"; continue
        fi
        if node_write "$N" "$V0"; then
            if [ -n "$(fc_perm_get "$N")" ]; then
                if fc_relock_node "$N" 2>/dev/null; then
                    fc_perm_del "$N"
                else
                    FAILS=$((FAILS + 1)); echo "$N|$V0|$VT" >> "$KEEP"
                    write_log "Restore permission $N failed; permission journal retained"
                    continue
                fi
            fi
            write_log "Dipulihkan $N=$V0"
        else
            [ "$_REL_UNLOCKED" = "1" ] && fc_relock_node "$N" 2>/dev/null || true
            FAILS=$((FAILS + 1)); echo "$N|$V0|$VT" >> "$KEEP"
            write_log "Restore $N failed (read back $(rd "$N"), target $V0); backup dipertahankan"
        fi
    done < "$J"
    if [ "$FAILS" -gt 0 ]; then
        mv "$KEEP" "$J"; echo "$(date +%s) failed=$FAILS" > "$RESTORE_FAIL"; return 1
    fi
    rm -f "$KEEP" "$J"; return 0
}


# Batas arus (mA) = plafon constant_charge_current_max. Kernel tetap memilih arus di bawah plafon.
# QCOM restriction votes, thermal levels, JEITA, constant_charge_current dan usb/* tidak ditulis.
# Daemon FC aktif hanya bila PID di daemon.pid masih berjalan dan cmdline-nya fc/service.sh.
daemon_alive() { # 1 = PID di daemon.pid masih proses service.sh FC yang sama (PID + waktu mulai cocok)
    [ -s "$CONF_DIR/daemon.pid" ] || { echo 0; return 0; }
    read -r DP DS < "$CONF_DIR/daemon.pid" 2>/dev/null || true
    case "$DP:$DS" in ''|:*|*:|*[!0-9:]*) echo 0; return ;; esac
    [ "$(sed 's/.*) //' "/proc/$DP/stat" 2>/dev/null | cut -d' ' -f20)" = "$DS" ] || { echo 0; return; }
    if tr '\0' ' ' < "/proc/$DP/cmdline" 2>/dev/null | grep -q "/data/adb/rog_manager/fc/service.sh"; then echo 1; else echo 0; fi
}
# ---- FCC ownership recovery + safe current-ceiling policy v5 ----
QCOM=/sys/class/qcom-battery
QCOM_CUR="$QCOM/restrict_cur"
QCOM_EN="$QCOM/restrict_chg"
qcom_release() {
    # Legacy recovery only: attempt both independent QCOM journal restores.
    # New policy never acquires these votes; release exists only for legacy journal recovery.
    QR=0
    own_release "$J_QCOM_EN" || QR=1
    own_release "$J_QCOM_CUR" || QR=1
    [ -s "$J_QCOM_EN" ] || [ -s "$J_QCOM_CUR" ] || rm -f "$CAP_ACTIVE"
    return "$QR"
}
# ---- FastCharging policy v5: safe current-ceiling control ----
# ON may manage battery/main constant_charge_current_max only. It does not change QCOM
# restriction votes, restricted_charging, system_temp_level, JEITA, thermal zones,
# cooling devices, USB/PD limits or charging enable/suspend. ROM/kernel thermal policy
# remains authoritative and may reduce or stop charging at any time.
# ON requires valid battery temperature (5..45 C), thermal-zone, trip-point and JEITA
# sensor visibility. OFF/RESET restore every node actually owned by ROG to its exact
# pre-write value. Legacy journals from older builds are restored, never re-applied.
J_FLAGS="$CONF_DIR/fc_flags.journal"
J_THERM_FC="$CONF_DIR/fc_therm.journal"
ULT_YIELD="$CONF_DIR/ult.yield"          # legacy v3 marker; no longer created, still removed
ULT_STATE_F="$CONF_DIR/ult.state"
FC_EVID_TS="$CONF_DIR/fc_evidence.ts"
THERM_LEVEL=/sys/class/power_supply/battery/system_temp_level
FC_RUNGS="6000000 5900000 4500000 4000000 3600000"       # FCC rungs tried in order; kernel read-back decides which is accepted
FC_USEFUL_UA=3600000                     # a node already at/above this after all rungs are refused is at its hardware ceiling
ult_on() { [ "$(get_conf cur_on 0)" = "1" ]; }
ult_set() { # $1 state, $2 backend, $3 note
    ULT_ST=$1; ULT_BACK=${2:-none}; ULT_NOTE=${3:-}
    echo "$1|${2:-none}|${3:-}" > "$ULT_STATE_F" 2>/dev/null
}
ult_ceiling() { # prints ceiling in uA; fails when no FCC node exists
    for N in "$CAP_NODE" "$CAP_NODE_MAIN"; do
        [ -e "$N" ] && { echo $((MAX_MA * 1000)); return 0; }
    done
    return 1
}
ult_gate() { # read-only preconditions for turning ON; sets GATE_REPORT. 0 = pass. Never writes any node.
    G_BAT=FAIL; G_TZ=FAIL; G_TRIP=FAIL; G_JEITA=FAIL
    GT=$(rd "$PSD/battery/temp")
    case "$GT" in ''|*[!0-9]*) ;; *) [ "$GT" -ge 50 ] && [ "$GT" -le 450 ] && G_BAT=OK ;; esac
    THDIR="$(dirname "$PSD")/thermal"
    for GZ in "$THDIR"/thermal_zone*; do
        [ -d "$GZ" ] || continue
        GMODE=$(rd "$GZ/mode")
        [ -z "$GMODE" ] || [ "$GMODE" = enabled ] || continue
        GV=$(rd "$GZ/temp"); case "$GV" in ''|*[!0-9]*) continue ;; esac
        [ "$GV" -gt 0 ] 2>/dev/null && [ "$GV" -lt 150000 ] 2>/dev/null || continue
        G_TZ=OK
        for GP in "$GZ"/trip_point_*_temp; do
            [ -e "$GP" ] || continue
            GV=$(rd "$GP"); case "$GV" in ''|*[!0-9]*) ;; *) G_TRIP=OK ;; esac
        done
        [ "$G_TZ" = OK ] && [ "$G_TRIP" = OK ] && break
    done
    for GJ in "$PSD"/bms/temp_cold "$PSD"/bms/temp_cool "$PSD"/bms/temp_warm "$PSD"/bms/temp_hot "$PSD"/*/*jeita*; do
        [ -f "$GJ" ] && [ -r "$GJ" ] && { G_JEITA=OK; break; }
    done
    GATE_REPORT="battery_temp=$G_BAT thermal_zone=$G_TZ trip_points=$G_TRIP jeita_nodes=$G_JEITA"
    echo "$(date +%s)|$GATE_REPORT" > "$CONF_DIR/gate.state" 2>/dev/null
    [ "$G_BAT$G_TZ$G_TRIP$G_JEITA" = "OKOKOKOK" ]
}
fc_snapshot() { # rate-limited evidence line: protocol, caps, restrictions and the ACTUAL current
    SN=$(date +%s); SL=$(rd "$FC_EVID_TS"); case "$SL" in ''|*[!0-9]*) SL=0 ;; esac
    [ $((SN - SL)) -ge 60 ] || return 0
    echo "$SN" > "$FC_EVID_TS" 2>/dev/null
    SU=$PSD/usb; SB=$PSD/battery
    write_log "FC_EVIDENCE type=$(rd $SU/real_type) usb_v=$(rd $SU/voltage_now) usb_imax=$(rd $SU/current_max) bat_now=$(rd $SB/current_now) bat_v=$(rd $SB/voltage_now) cap=$(rd $SB/capacity) temp_dC=$(rd $SB/temp) fcc=$(rd $CAP_NODE) main_fcc=$(rd $CAP_NODE_MAIN) restrict=$(rd $QCOM_EN)/$(rd $QCOM_CUR) restricted=$(rd $SB/restricted_charging) tlevel=$(rd $THERM_LEVEL) bq_en=$(rd $PSD/bq2597x-standalone/charging_enabled)"
}
ult_nodes_state() { # rebuild the verified-node list from the live journals
    : > "$NODES_STATE.tmp"
    for J in "$J_CAP" "$J_QCOM_CUR" "$J_QCOM_EN" "$J_FLAGS"; do
        [ -s "$J" ] || continue
        while IFS='|' read -r N V0 VT; do
            [ -n "$N" ] || continue
            if [ "$VT" != "-" ] && [ "$(rd "$N")" = "$VT" ]; then echo "$N|OK|$VT|$(rd "$N")" >> "$NODES_STATE.tmp"
            else echo "$N|FAIL|$VT|$(rd "$N")" >> "$NODES_STATE.tmp"; fi
        done < "$J"
    done
    mv "$NODES_STATE.tmp" "$NODES_STATE" 2>/dev/null
}
# $1 journal, $2 node, $3 target, $4 dir (up = value must be >= target, down = <= target), $5 optional (1 = skip silently when absent/read-only)
ult_force_node() {
    [ -e "$2" ] || return 0
    FV=$(rd "$2"); case "$FV" in ''|*[!0-9]*) return 0 ;; esac
    FE=$(own_ent "$1" "$2")
    FOK=0
    if [ "$4" = "up" ]; then [ "$FV" -ge "$3" ] && FOK=1; else [ "$FV" -le "$3" ] && FOK=1; fi
    if [ "$FOK" = "1" ]; then
        # Acceptable value. Drop a stale ownership record when the ROM moved the node itself.
        [ -n "$FE" ] && [ "$FV" != "$(field_get "$FE" 2)" ] && own_del "$1" "$2"
        return 0
    fi
    [ "$5" = "1" ] && [ ! -w "$2" ] && return 0
    if own_take "$1" "$2" "$3" any; then return 0; fi
    ULT_FAILN=$((ULT_FAILN + 1)); return 1
}
# True only when a node has an explicit write permission bit (root's [ -w ] ignores 0444 via CAP_DAC_OVERRIDE).
fc_node_writable() {
    [ -e "$1" ] || return 1
    _mode=$(ls -ld "$1" 2>/dev/null | cut -c1-10)
    case "$_mode" in
        -*w*) [ -w "$1" ] && return 0; return 1 ;;
        *) return 1 ;;
    esac
}
# Raise one FCC node to the highest accepted rung. Read-back decides; a node already at its hardware ceiling is a no-op, not a failure.
ult_force_cap() {
    [ -e "$1" ] || return 0
    CV=$(rd "$1"); case "$CV" in ''|*[!0-9]*) ULT_FAILN=$((ULT_FAILN + 1)); return 1 ;; esac
    CE=$(own_ent "$J_CAP" "$1")
    # Already ours and still holding our value: nothing to do (no ladder walk on every tick).
    [ -n "$CE" ] && [ "$CV" = "$(field_get "$CE" 2)" ] && return 0
    CK="$CONF_DIR/capskip.$(orig_key "$1")"
    if [ -z "$CE" ] && [ -f "$CK" ]; then
        CT=$(rd "$CK"); case "$CT" in ''|*[!0-9]*) CT=0 ;; esac
        [ $(( $(date +%s) - CT )) -lt 600 ] && return 0
    fi
    _USE_UNLOCK=""
    if ! fc_node_writable "$1"; then
        if [ "$(rd "$1")" -ge "$FC_USEFUL_UA" ] 2>/dev/null; then return 0; fi
        _USE_UNLOCK="unlock"
    fi
    for TV in $FC_RUNGS; do
        [ "$TV" -gt $((MAX_MA * 1000)) ] && continue
        if [ -z "$CE" ] && [ "$CV" -ge "$TV" ]; then rm -f "$CK"; return 0; fi
        if own_take "$J_CAP" "$1" "$TV" any "$_USE_UNLOCK"; then rm -f "$CK"; return 0; fi
    done
    if [ "$_USE_UNLOCK" = "unlock" ] && ! fc_node_writable "$1"; then
        ULT_RO_NODES=$((ULT_RO_NODES + 1))
        ULT_FAILN=$((ULT_FAILN + 1))
        write_log "Cannot write $1 (read-only mode; unlock rejected)"
        return 1
    fi
    # Every rung refused. At/above the useful floor the node is simply at its hardware ceiling.
    if [ -z "$(own_ent "$J_CAP" "$1")" ] && [ "$(rd "$1")" -ge "$FC_USEFUL_UA" ] 2>/dev/null; then
        date +%s > "$CK" 2>/dev/null
        write_log "$1 refused every rung but already at $(rd "$1") uA: treated as hardware ceiling"
        return 0
    fi
    ULT_FAILN=$((ULT_FAILN + 1)); return 1
}
ult_apply() {
    # Never write FCC ceiling nodes while Charge Limit HOLD is active (prevents fighting HOLD on ce/is).
    if [ -f "$HOLD" ] || [ -s "$J_HOLD" ]; then
        return 0
    fi
    if [ -f "$CAP_DENIED" ] && [ "${CAP_RETRY:-0}" != "1" ]; then
        FD=$(rd "$CAP_DENIED"); case "$FD" in ''|*[!0-9]*) FD=0 ;; esac
        [ $(( $(date +%s) - FD )) -lt 300 ] && return 1     # failed apply: retry at most every 5 minutes
    fi
    ULT_ST=""; ULT_BACK=none
    CEIL=$(ult_ceiling) || { ult_set UNSUPPORTED none no_fcc_node; return 1; }
    ULT_FAILN=0; ULT_RO_NODES=0
    # Without a charger the FCC nodes are not meaningful (they may read lower or be refused). That is not a failure:
    # nothing is written, the toggle stays ON and the policy applies on the next tick once a charger is connected.
    if [ ! -s "$J_CAP" ] && ! { usb_plugged || [ "$(rd "$PSD/battery/status")" = "Charging" ]; }; then
        rm -f "$CAP_ACTIVE" "$CAP_DENIED" "$CONF_DIR/plug_ts"
        ult_set ARMED none waiting_for_charger
        return 0
    fi
    # Never fight Charge Limit or Full-charge cutoff while HOLD is requested.
    if reason_has limit || reason_has full; then
        ult_set ARMED none waiting_for_hold_release
        return 0
    fi
    # Wait up to 15s after initial plug-in (when not already owned) so Xiaomi Mi Turbo / PD handshake completes.
    _hs_sec="${FC_HANDSHAKE_SEC:-15}"
    if [ ! -s "$J_CAP" ] && [ "$_hs_sec" -gt 0 ] 2>/dev/null && [ -f "$CONF_DIR/plug_ts" ]; then
        _pts=$(cat "$CONF_DIR/plug_ts" 2>/dev/null)
        _now=$(date +%s 2>/dev/null || echo 0)
        case "$_pts" in ''|*[!0-9]*) ;; *)
            if [ "$_now" -gt 0 ] && [ $((_now - _pts)) -lt "$_hs_sec" ] 2>/dev/null; then
                ult_set ARMED none waiting_handshake
                return 0
            fi
        ;; esac
    fi
    ult_force_cap "$CAP_NODE"
    ult_force_cap "$CAP_NODE_MAIN"
    # Safely lift QCOM/ROM charging restriction votes while Toggle is ON and charger is plugged in.
    # All writes are journaled and restored to exact original ROM values + permissions on OFF/RESET.
    if [ -e "$QCOM_EN" ]; then
        _qen=$(rd "$QCOM_EN")
        case "$_qen" in 1) own_take "$J_QCOM_EN" "$QCOM_EN" 0 any unlock || true ;; esac
    fi
    if [ -e "$QCOM_CUR" ]; then
        _qcur=$(rd "$QCOM_CUR")
        case "$_qcur" in
            ''|*[!0-9]*) ;;
            *)
                if [ "$_qcur" -lt "$FC_USEFUL_UA" ] 2>/dev/null; then
                    for _qv in $FC_RUNGS; do
                        [ "$_qv" -gt $((MAX_MA * 1000)) ] && continue
                        if own_take "$J_QCOM_CUR" "$QCOM_CUR" "$_qv" any unlock; then break; fi
                    done
                fi
                ;;
        esac
    fi
    # Safe ROG Manager FastCharging Tier 1 flags (journaled via own_take; exact original value + perm restored on OFF/RESET).
    for _fnode in \
        "$PSD/battery/fastcharge_mode" \
        "$PSD/battery/fastcharge" \
        "$PSD/usb/fast_charge" \
        "$PSD/battery/fast_charge" \
        "/sys/kernel/fast_charge/fastchg_enabled" \
        "$PSD/battery/allow_hvdcp3"; do
        [ -e "$_fnode" ] || continue
        [ "$(rd "$_fnode")" = "0" ] && own_take "$J_FLAGS" "$_fnode" 1 any unlock || true
    done
    for _rnode in "$PSD/battery/restricted_charging" "$PSD/main/restricted_charging" "$PSD/usb/restricted_charging"; do
        [ -e "$_rnode" ] || continue
        [ "$(rd "$_rnode")" = "1" ] && own_take "$J_FLAGS" "$_rnode" 0 any unlock || true
    done
    # Reversible step_charging_enabled (1 -> 0) and system_temp_level (>0 -> 0) while ON & charger plugged in.
    for _snode in "$PSD/battery/step_charging_enabled" "$PSD/main/step_charging_enabled" "$PSD/usb/step_charging_enabled"; do
        [ -e "$_snode" ] || continue
        [ "$(rd "$_snode")" = "1" ] && own_take "$J_FLAGS" "$_snode" 0 any unlock || true
    done
    if [ -e "$THERM_LEVEL" ]; then
        _tl=$(rd "$THERM_LEVEL")
        case "$_tl" in
            ''|*[!0-9]*) ;;
            *) [ "$_tl" -gt 0 ] 2>/dev/null && own_take "$J_FLAGS" "$THERM_LEVEL" 0 any unlock || true ;;
        esac
    fi
    # Journaled ROG Manager FastCharging Tier 2 current-limit paths (original value + perm saved via own_take before writing;
    # exact original ROM/kernel values restored on OFF/RESET/unplug — never hardcoded 3000000).
    for _icl_node in \
        "$PSD/battery/input_current_limit" \
        "$PSD/ac/current_max" \
        "$PSD/usb/current_max" \
        "$PSD/battery/input_current_max" \
        "$PSD/usb/input_current_settled" \
        "$PSD/wireless/current_max" \
        "$PSD/usb/hw_current_max"; do
        [ -e "$_icl_node" ] || continue
        _iv=$(rd "$_icl_node")
        case "$_iv" in
            ''|*[!0-9]*) ;;
            *)
                if [ "$_iv" -lt "$FC_USEFUL_UA" ] 2>/dev/null; then
                    for _tv in $FC_RUNGS; do
                        [ "$_tv" -gt $((MAX_MA * 1000)) ] && continue
                        if own_take "$J_CAP" "$_icl_node" "$_tv" any unlock; then break; fi
                    done
                fi
                ;;
        esac
    done
    # Journaled ROG Manager FastCharging Tier 3 thermal/JEITA paths (saved in $J_THERM_FC before writing;
    # automatically restored to exact original ROM/kernel value + perm on OFF/RESET/unplug/limit/full/THERMAL_HOLD).
    _fc_bst=$(sed -n 's/^fc_boost_state=//p' "$FC_THERMAL_STATUS" 2>/dev/null | head -n 1)
    if [ "$_fc_bst" != "THERMAL_HOLD" ]; then
        for _mtn in /sys/module/msm_thermal/parameters/enabled /sys/kernel/msm_thermal/enabled; do
            [ -e "$_mtn" ] || continue
            [ "$(rd "$_mtn")" = "Y" ] && own_take "$J_THERM_FC" "$_mtn" N any unlock || true
        done
        if [ -e /sys/class/thermal/thermal_zone0/mode ] && [ "$(rd /sys/class/thermal/thermal_zone0/mode)" = "enabled" ]; then
            own_take "$J_THERM_FC" /sys/class/thermal/thermal_zone0/mode disabled any unlock || true
        fi
        for _jtn in \
            "$PSD/battery/input_suspend_temp" \
            "$PSD/battery/temp_warm" \
            "$PSD/battery/jeita_temp_above_t4_cv"; do
            [ -e "$_jtn" ] || continue
            _jv=$(rd "$_jtn")
            case "$_jv" in
                ''|*[!0-9]*) ;;
                *) [ "$_jv" -lt 600 ] 2>/dev/null && own_take "$J_THERM_FC" "$_jtn" 600 any unlock || true ;;
            esac
        done
    fi
    # Reversible force_main_fcc fallback when present and below useful ceiling (never touches Charge Limit nodes).
    _fm_fcc="$PSD/main/force_main_fcc"
    if [ -e "$_fm_fcc" ]; then
        _fmv=$(rd "$_fm_fcc")
        case "$_fmv" in
            ''|*[!0-9]*) ;;
            *)
                if [ "$_fmv" -lt "$FC_USEFUL_UA" ] 2>/dev/null; then
                    for _fv in $FC_RUNGS; do
                        [ "$_fv" -gt $((MAX_MA * 1000)) ] && continue
                        if own_take "$J_CAP" "$_fm_fcc" "$_fv" any unlock; then break; fi
                    done
                fi
                ;;
        esac
    fi
    OWN=0
    for FJ in "$J_CAP" "$J_QCOM_CUR" "$J_QCOM_EN" "$J_FLAGS" "$J_THERM_FC"; do [ -s "$FJ" ] && OWN=1; done
    if [ "$OWN" = "1" ]; then
        BACK=$CAP_NODE
        if [ -s "$J_CAP" ]; then BACK=$(cut -d'|' -f1 "$J_CAP" | head -n 1)
        elif [ -s "$J_QCOM_CUR" ]; then BACK=$QCOM_CUR
        elif [ -s "$J_QCOM_EN" ]; then BACK=$QCOM_EN
        elif [ -s "$J_FLAGS" ]; then BACK=$(cut -d'|' -f1 "$J_FLAGS" | head -n 1); fi
        echo "$BACK" > "$CAP_ACTIVE"
        ult_nodes_state
        if [ "$ULT_FAILN" -gt 0 ]; then
            ult_set APPLIED "$BACK" partial_${ULT_FAILN}_node_refused
            write_log "FastCharging applied partially: $ULT_FAILN node(s) refused; owned nodes verified"
        else
            ult_set APPLIED "$BACK" fcc_ceiling_applied
        fi
        rm -f "$CAP_DENIED" "$CONF_DIR/cap_pre"
        fc_snapshot
        return 0
    fi
    rm -f "$CAP_ACTIVE"
    if [ "$ULT_FAILN" -gt 0 ]; then
        date +%s > "$CAP_DENIED"
        _n1_w=$(fc_node_writable "$CAP_NODE" && echo rw || echo ro)
        _n2_w=$(fc_node_writable "$CAP_NODE_MAIN" && echo rw || echo ro)
        if [ "$ULT_RO_NODES" -ge "$ULT_FAILN" ]; then
            ult_set UNSUPPORTED none readonly_fcc_nodes
            write_log "FastCharging UNSUPPORTED (read-only kernel FCC): battery_fcc=$(rd "$CAP_NODE")($_n1_w) main_fcc=$(rd "$CAP_NODE_MAIN")($_n2_w) type=$(rd "$PSD/usb/real_type")"
        else
            ult_set FAILED none no_node_accepted_write
            write_log "FastCharging NOT APPLIED: battery_fcc=$(rd "$CAP_NODE")($_n1_w) main_fcc=$(rd "$CAP_NODE_MAIN")($_n2_w) type=$(rd "$PSD/usb/real_type")"
        fi
        return 1
    fi
    # Nothing needed overriding: the ROM currently imposes no restriction below the target.
    ult_nodes_state
    ult_set ARMED none rom_unrestricted_reasserts_on_change
    rm -f "$CAP_DENIED"
    fc_snapshot
    return 0
}
thermal_verify() { # live proof that every ROG-owned FastCharging node still holds the written value
    ACT=$(cat "$CAP_ACTIVE" 2>/dev/null); [ -n "$ACT" ] || return 1
    for J in "$J_CAP" "$J_QCOM_CUR" "$J_QCOM_EN" "$J_FLAGS"; do
        [ -s "$J" ] || continue
        while IFS='|' read -r N V0 VT; do
            [ -n "$N" ] || continue
            [ "$VT" != "-" ] && [ "$(rd "$N")" = "$VT" ] || return 1
        done < "$J"
    done
    return 0
}
apply_limit() { ult_apply; }

# ---- default bawaan kernel/ROM: snapshot saat boot, pulihkan saat Reset ----
STOCK="$CONF_DIR/stock"
FORCED="$CONF_DIR/forced"
LIM_NODES="current_max constant_charge_current constant_charge_current_max input_current_limit input_current_max hw_current_max pd_current_max ctm_current_max sdp_current_max restricted_current main_current_max usb_current_max fc_current_limit fast_charge_current_limit vbus_current_max screen_on_current_limit"
# One-time recovery of the previous Fast Charging profile (journal "ultimate.journal", config key
# ultimate_fast_on). Only nodes that still hold the value written by ROG are restored, to the exact recorded
# original; the persisted ON intent is carried over to cur_on so the user's choice survives the upgrade.
legacy_fc_recover() {
    if [ -s "$J_LEGACY_FC" ]; then
        own_release "$J_LEGACY_FC" || { write_log "Previous Fast Charging profile restore incomplete; journal retained"; return 1; }
        write_log "Previous Fast Charging profile restored from its ownership journal"
    fi
    rm -f "$J_LEGACY_FC" "$CONF_DIR/ultimate.state" 2>/dev/null
    return 0
}
# --- Adaptive Thermal CCL + Coordinated Thermal Daemon Ownership (FastCharging only) ---
# Separate ownership from ROG Disable Thermal (/data/adb/rog_manager/rog/config/thermal-services.state).
# Never touches battery_charging_enabled or input_suspend (owned exclusively by Charge Limit).
FC_THERMAL_OWNER="$CONF_DIR/fc-thermal.owner"
FC_CCL_STATE="$CONF_DIR/fc-ccl.state"
FC_THERMAL_STATUS="$CONF_DIR/fc-thermal.status"
ROG_THERMAL_STATE="${ROG_THERMAL_STATE_OVERRIDE:-/data/adb/rog_manager/rog/config/thermal-services.state}"

fc_tz_temp() {
    _want_t="$1"
    for _z in /sys/class/thermal/thermal_zone*; do
        [ -f "$_z/type" ] || continue
        _zt=$(rd "$_z/type")
        if [ "$_zt" = "$_want_t" ]; then
            _zv=$(rd "$_z/temp")
            case "$_zv" in ''|*[!0-9-]*) return 1 ;; esac
            printf '%s' "$_zv"
            return 0
        fi
    done
    return 1
}

fc_svc_state() {
    _s=$(getprop "init.svc.$1" 2>/dev/null | tr -d '\r\n')
    case "$_s" in running|stopped) printf '%s' "$_s" ;; "") printf 'missing' ;; *) printf 'unknown' ;; esac
}

fc_ccl_write_val() {
    _n="$PSD/battery/charge_control_limit"
    _v="$1"
    [ -f "$_n" ] || return 1
    _orig_p=$(stat -c %a "$_n" 2>/dev/null | tr -d '\r\n')
    chmod 0644 "$_n" 2>/dev/null || return 1
    printf '%s\n' "$_v" > "$_n" 2>/dev/null
    _wrc=$?
    _rb=$(rd "$_n")
    [ -n "$_orig_p" ] && chmod "$_orig_p" "$_n" 2>/dev/null || true
    [ "$_wrc" -eq 0 ] && [ "$_rb" = "$_v" ]
}

fc_ccl_restore() {
    _n="$PSD/battery/charge_control_limit"
    [ -s "$FC_CCL_STATE" ] || return 0
    _saved_v=$(sed -n 's/^val=//p' "$FC_CCL_STATE" | head -n 1)
    _saved_p=$(sed -n 's/^perm=//p' "$FC_CCL_STATE" | head -n 1)
    case "$_saved_v" in ''|*[!0-9]*) write_log "CCL restore state is invalid; snapshot retained"; return 1 ;; esac
    [ -f "$_n" ] || { write_log "CCL restore node missing; snapshot retained"; return 1; }
    chmod 0644 "$_n" 2>/dev/null || { write_log "CCL restore unlock failed; snapshot retained"; return 1; }
    printf '%s\n' "$_saved_v" > "$_n" 2>/dev/null || { write_log "CCL restore write failed; snapshot retained"; return 1; }
    [ "$(rd "$_n")" = "$_saved_v" ] || { write_log "CCL restore readback failed; snapshot retained"; return 1; }
    if [ -n "$_saved_p" ]; then
        chmod "$_saved_p" "$_n" 2>/dev/null || { write_log "CCL permission restore failed; snapshot retained"; return 1; }
        _now_p=$(stat -c %a "$_n" 2>/dev/null | tr -d '\r\n ')
        [ "$_now_p" = "$_saved_p" ] || { write_log "CCL permission readback failed; snapshot retained"; return 1; }
    fi
    rm -f "$FC_CCL_STATE"
    return 0
}

fc_thermal_pause_daemons() {
    # Never take ownership if ROG Disable Thermal is already ON.
    [ -s "$ROG_THERMAL_STATE" ] && return 0
    if [ ! -s "$FC_THERMAL_OWNER" ]; then
        _mi=$(fc_svc_state mi_thermald)
        _ve=$(fc_svc_state vendor.thermal-engine)
        if [ "$_mi" = "running" ] || [ "$_ve" = "running" ]; then
            _tmp="$FC_THERMAL_OWNER.tmp.$$"
            {
                printf 'mi_thermald=%s\n' "$_mi"
                printf 'vendor.thermal-engine=%s\n' "$_ve"
            } > "$_tmp" 2>/dev/null && mv -f "$_tmp" "$FC_THERMAL_OWNER" 2>/dev/null || rm -f "$_tmp"
        else
            return 0
        fi
    fi
    for _svc in mi_thermald vendor.thermal-engine; do
        [ "$(fc_svc_state "$_svc")" = "running" ] || continue
        setprop ctl.stop "$_svc" 2>/dev/null || true
    done
    return 0
}

fc_thermal_restore_daemons() {
    [ -s "$FC_THERMAL_OWNER" ] || return 0
    # If ROG Disable Thermal took over meanwhile, drop FC marker without restarting daemons.
    if [ -s "$ROG_THERMAL_STATE" ]; then
        rm -f "$FC_THERMAL_OWNER"
        return 0
    fi
    _mi_s=$(sed -n 's/^mi_thermald=//p' "$FC_THERMAL_OWNER" | head -n 1)
    _ve_s=$(sed -n 's/^vendor\.thermal-engine=//p' "$FC_THERMAL_OWNER" | head -n 1)
    _restore_failed=0
    if [ "$_mi_s" = "running" ] && [ "$(fc_svc_state mi_thermald)" != "running" ]; then
        setprop ctl.start mi_thermald 2>/dev/null || true
        [ "$(fc_svc_state mi_thermald)" = "running" ] || _restore_failed=1
    fi
    if [ "$_ve_s" = "running" ] && [ "$(fc_svc_state vendor.thermal-engine)" != "running" ]; then
        setprop ctl.start vendor.thermal-engine 2>/dev/null || true
        [ "$(fc_svc_state vendor.thermal-engine)" = "running" ] || _restore_failed=1
    fi
    if [ "$_restore_failed" = "1" ]; then
        write_log "Thermal service restore unverified; ownership snapshot retained"
        return 1
    fi
    rm -f "$FC_THERMAL_OWNER"
    return 0
}

fc_thermal_status_write() {
    _st="$1"; _paused="$2"; _ccl="$3"; _cmax="$4"; _pmic="$5"; _quiet="$6"
    _tmp="$FC_THERMAL_STATUS.tmp.$$"
    {
        printf 'fc_boost_state=%s\n' "$_st"
        printf 'fc_thermal_paused=%s\n' "$_paused"
        printf 'ccl_cur=%s\n' "$_ccl"
        printf 'ccl_max=%s\n' "$_cmax"
        printf 'pmic_mc=%s\n' "$_pmic"
        printf 'quiet_mc=%s\n' "$_quiet"
    } > "$_tmp" 2>/dev/null && mv -f "$_tmp" "$FC_THERMAL_STATUS" 2>/dev/null || rm -f "$_tmp"
}

fc_thermal_boost_release() {
    own_release "$J_THERM_FC" || true
    fc_ccl_restore || return 1
    fc_thermal_restore_daemons || return 1
    rm -f "$FC_THERMAL_STATUS"
    return 0
}

fc_thermal_boost_tick() {
    _ccl_node="$PSD/battery/charge_control_limit"
    _ccl_max_node="$PSD/battery/charge_control_limit_max"
    _ccl_cur=$(rd "$_ccl_node")
    _ccl_max=$(rd "$_ccl_max_node")
    _pmic=$(fc_tz_temp pm8150b_tz || true)
    _quiet=$(fc_tz_temp quiet_therm || true)
    _bat=$(rd "$PSD/battery/temp")
    _paused=0; [ -s "$FC_THERMAL_OWNER" ] && _paused=1

    # Standby when FastCharging OFF, charger unplugged, or Charge Limit / Full cutoff actively holding.
    if ! ult_on || ! plugged || reason_has limit || reason_has full; then
        fc_thermal_boost_release
        _st="OFF"; ult_on && _st="STANDBY"
        fc_thermal_status_write "$_st" "0" "${_ccl_cur:-}" "${_ccl_max:-}" "${_pmic:-}" "${_quiet:-}"
        return 0
    fi
    _st_now=$(rd "$PSD/battery/status")
    if [ "$_st_now" != "Charging" ]; then
        fc_thermal_boost_release
        fc_thermal_status_write "STANDBY" "0" "${_ccl_cur:-}" "${_ccl_max:-}" "${_pmic:-}" "${_quiet:-}"
        return 0
    fi

    _prev_st=$(sed -n 's/^fc_boost_state=//p' "$FC_THERMAL_STATUS" 2>/dev/null | head -n 1)
    _hot=0; _warm=0; _still_hot=0
    case "$_bat" in ''|*[!0-9-]*) ;; *)
        [ "$_bat" -ge 400 ] 2>/dev/null && _hot=1
        [ "$_bat" -ge 370 ] 2>/dev/null && _warm=1
        [ "$_bat" -gt 380 ] 2>/dev/null && _still_hot=1
    ;; esac
    case "$_pmic" in ''|*[!0-9-]*) ;; *)
        [ "$_pmic" -ge 52000 ] 2>/dev/null && _hot=1
        [ "$_pmic" -ge 46000 ] 2>/dev/null && _warm=1
        [ "$_pmic" -gt 49000 ] 2>/dev/null && _still_hot=1
    ;; esac
    case "$_quiet" in ''|*[!0-9-]*) ;; *)
        [ "$_quiet" -ge 46000 ] 2>/dev/null && _hot=1
        [ "$_quiet" -ge 42000 ] 2>/dev/null && _warm=1
        [ "$_quiet" -gt 43000 ] 2>/dev/null && _still_hot=1
    ;; esac

    if [ "$_hot" = "1" ] || { [ "$_prev_st" = "THERMAL_HOLD" ] && [ "$_still_hot" = "1" ]; }; then
        own_release "$J_THERM_FC" || true
        fc_ccl_restore
        fc_thermal_restore_daemons
        _ccl_cur=$(rd "$_ccl_node")
        fc_thermal_status_write "THERMAL_HOLD" "0" "${_ccl_cur:-}" "${_ccl_max:-}" "${_pmic:-}" "${_quiet:-}"
        return 0
    fi

    # Pause thermal userspace daemons only when ROG Disable Thermal is OFF.
    fc_thermal_pause_daemons
    [ -s "$FC_THERMAL_OWNER" ] && _paused=1

    _target=0
    [ "$_warm" = "1" ] && _target=8
    if [ -f "$_ccl_node" ]; then
        case "$_ccl_max" in ''|*[!0-9]*) ;; *)
            [ "$_target" -gt "$_ccl_max" ] 2>/dev/null && _target="$_ccl_max"
        ;; esac
        if [ ! -s "$FC_CCL_STATE" ]; then
            case "$_ccl_cur" in ''|*[!0-9]*) ;; *)
                _cp=$(stat -c %a "$_ccl_node" 2>/dev/null | tr -d '\r\n')
                _tmp="$FC_CCL_STATE.tmp.$$"
                { printf 'val=%s\n' "$_ccl_cur"; printf 'perm=%s\n' "${_cp:-0444}"; } > "$_tmp" 2>/dev/null && mv -f "$_tmp" "$FC_CCL_STATE" 2>/dev/null || rm -f "$_tmp"
            ;; esac
        fi
        case "$_ccl_cur" in ''|*[!0-9]*) ;; *)
            if [ "$_ccl_cur" -ne "$_target" ] 2>/dev/null; then
                fc_ccl_write_val "$_target" >/dev/null 2>&1 || true
            fi
        ;; esac
        _ccl_cur=$(rd "$_ccl_node")
    fi
    fc_thermal_status_write "ACTIVE" "$_paused" "${_ccl_cur:-}" "${_ccl_max:-}" "${_pmic:-}" "${_quiet:-}"
    return 0
}

# Pulihkan HANYA node plafon yang dimiliki ROG (dari journal), ke nilai awal persisnya.
# Snapshot boot (STOCK) tidak lagi dipakai untuk menulis ulang node.
restore_stock() {
    R=0
    fc_thermal_boost_release || true
    qcom_release || R=1
    own_release "$J_CAP" || R=1
    own_release "$J_FLAGS" || R=1
    own_release "$J_THERM_FC" || R=1
    if [ ! -s "$J_CAP" ] && [ ! -s "$J_QCOM_CUR" ] && [ ! -s "$J_QCOM_EN" ] && [ ! -s "$J_FLAGS" ] && [ ! -s "$J_THERM_FC" ]; then
        rm -f "$FORCED" "$CAP_ACTIVE" "$RESTORE_FAIL" "$ULT_YIELD" "$ULT_STATE_F" "$J_PERM" "$CONF_DIR/cap_pre" "$CONF_DIR"/capskip.*
        # Restrictions/FCC are dynamic: the next ON must snapshot the live ROM value, not a stale first-ever one.
        for _fn in "$QCOM_EN" "$QCOM_CUR" "$CAP_NODE" "$CAP_NODE_MAIN" "$PSD/battery/restricted_charging" "$PSD/battery/step_charging_enabled" "$PSD/usb/restricted_charging" "$PSD/main/restricted_charging" "$PSD/usb/step_charging_enabled" "$PSD/main/step_charging_enabled" "$THERM_LEVEL" "$PSD/main/force_main_fcc"; do
            rm -f "$ORIG_DIR/$(orig_key "$_fn")" 2>/dev/null
        done
    fi
    return $R
}
# FastCharging has no manual target: effective_limit prints the automatic ceiling in mA while ON, 0 while OFF.
effective_limit() {
    ult_on || { echo 0; return; }
    C=$(ult_ceiling) || { echo 0; return; }
    echo $((C / 1000))
}
apply_cfg() {
    if ult_on; then
        ult_apply
        fc_thermal_boost_tick
    else
        restore_stock >/dev/null 2>&1
    fi
}


SESSION="$CONF_DIR/session"

norm_ma() {
    R=$(rd /sys/class/power_supply/battery/current_now); R=${R#-}; [ -z "$R" ] && R=0
    [ "$R" -gt 20000 ] 2>/dev/null && R=$((R / 1000))
    echo "$R"
}
norm_mv() {
    R=$(rd /sys/class/power_supply/battery/voltage_now); [ -z "$R" ] && R=0
    [ "$R" -gt 100000 ] 2>/dev/null && R=$((R / 1000))
    echo "$R"
}
# Track current/power min-max for the current plugged or unplugged period.
# This telemetry is independent of charge-session history, so it remains useful on battery too.
RANGE="$CONF_DIR/power_range"
range_tick() {
    _st=$(rd /sys/class/power_supply/battery/status)
    _present=$(rd /sys/class/power_supply/usb/present)
    _online=$(rd /sys/class/power_supply/usb/online)
    _mode=battery
    if [ "$_st" = "Charging" ] || [ "$_st" = "Full" ] || [ "$_st" = "Held" ] || [ "$_present" = "1" ] || [ "$_online" = "1" ]; then _mode=charger; fi

    # Skip unavailable/invalid sensor samples instead of recording them as 0 mA/W.
    _rawma=$(rd /sys/class/power_supply/battery/current_now)
    _rawmv=$(rd /sys/class/power_supply/battery/voltage_now)
    case "$_rawma:$_rawmv" in ''|:*|*:|*[!0-9:-]*) return ;; esac
    _ma=${_rawma#-}; _mv=$_rawmv
    [ "$_ma" -gt 20000 ] 2>/dev/null && _ma=$((_ma / 1000))
    [ "$_mv" -gt 100000 ] 2>/dev/null && _mv=$((_mv / 1000))
    case "$_ma:$_mv" in ''|:*|*:|*[!0-9:]*) return ;; esac
    [ "$_ma" -gt 20000 ] && return
    [ "$_mv" -lt 2500 ] && return
    [ "$_mv" -gt 6000 ] && return
    _mw=$((_ma * _mv / 1000))
    [ "$_mw" -gt 35000 ] && return

    _oldmode=; _minma=0; _maxma=0; _minmw=0; _maxmw=0; _valid=0
    if [ -f "$RANGE" ]; then
        read -r _oldmode _minma _maxma _minmw _maxmw < "$RANGE"
        case "$_minma:$_maxma:$_minmw:$_maxmw" in
            ''|:*|*:|*[!0-9:]*) _valid=0 ;;
            *) _valid=1 ;;
        esac
    fi
    if [ "$_oldmode" != "$_mode" ] || [ "$_valid" != "1" ]; then
        _minma=$_ma; _maxma=$_ma; _minmw=$_mw; _maxmw=$_mw
    else
        [ "$_ma" -lt "$_minma" ] && _minma=$_ma
        [ "$_ma" -gt "$_maxma" ] && _maxma=$_ma
        [ "$_mw" -lt "$_minmw" ] && _minmw=$_mw
        [ "$_mw" -gt "$_maxmw" ] && _maxmw=$_mw
    fi
    _tmp="$RANGE.tmp.$$"
    if echo "$_mode $_minma $_maxma $_minmw $_maxmw" > "$_tmp" 2>/dev/null && mv -f "$_tmp" "$RANGE" 2>/dev/null; then
        :
    else
        rm -f "$_tmp"
    fi
}
range_fields() {
    _mode=battery; _minma=0; _maxma=0; _minmw=0; _maxmw=0
    [ -f "$RANGE" ] && read -r _mode _minma _maxma _minmw _maxmw < "$RANGE"
    case "$_mode" in charger|battery) ;; *) _mode=battery; _minma=0; _maxma=0; _minmw=0; _maxmw=0 ;; esac
    echo "$_mode|${_minma:-0}|${_maxma:-0}|${_minmw:-0}|${_maxmw:-0}"
}
# kapasitas penuh (mAh): bms/battery charge_full, fallback charge_full_design, fallback 5160
# Capacity override: config "capacity=<mAh>" (default 6000 = Deji BN61 battery). "capacity=auto" -> baca dari kernel.
DEF_CAP=6000
full_mah() {
    # FIX15: hanya 5160 / 5220 / 6000 (pilihan UI) atau otomatis (baca kernel). Nilai lain diabaikan.
    V=$(get_conf capacity "")
    case "$V" in
        5160|5220|6000) echo "$V"; return ;;
    esac
    for f in /sys/class/power_supply/bms/charge_full /sys/class/power_supply/battery/charge_full /sys/class/power_supply/bms/charge_full_design /sys/class/power_supply/battery/charge_full_design; do
        R=$(rd $f)
        if [ -n "$R" ] && [ "$R" -gt 0 ] 2>/dev/null; then
            [ "$R" -gt 100000 ] && R=$((R / 1000))
            echo "$R"; return
        fi
    done
    echo $DEF_CAP
}

# Beberapa ROM melaporkan baterai tanpa kabel sebagai "Not charging" sesaat,
# bukan "Discharging". Perlakukan itu sebagai discharge hanya bila daya eksternal
# benar-benar tidak terdeteksi; jangan mulai sesi saat status masih Unknown.

valid_ma() {
    case "$1" in
        ""|*[!0-9]*) return 1 ;;
    esac
    [ "$1" -ge "$MIN_MA" ] && [ "$1" -le "$MAX_MA" ]
}

# ---------- Charge Limit (ROG thermal automation removed; kernel thermal policy preserved) ----------
PSD=/sys/class/power_supply
HOLD="$CONF_DIR/hold"
THS="$CONF_DIR/thermal_state"
THR="$CONF_DIR/thermal_result"   # ok | denied | fail: hasil verifikasi penerapan Thermal terakhir
usb_plugged() {
    [ "$(rd "$PSD/usb/present")" = "1" ] || [ "$(rd "$PSD/usb/online")" = "1" ] ||
    [ "$(rd "$PSD/dc/present")" = "1" ] || [ "$(rd "$PSD/dc/online")" = "1" ]
}
plugged() {
    usb_plugged || [ "$ST_RAW" = "Charging" ] || [ "$ST" = "Charging" ]
}
# Hentikan pengisian: utama lewat battery_charging_enabled, cadangan input_suspend
# ---- Charge Limit: beberapa metode bertingkat, diverifikasi lewat arus charging ----
HMETHODS="is ce"   # input_suspend first so charging stops completely and clears bolt icon; battery_charging_enabled fallback.
cur_sign() { R=$(rd $PSD/battery/current_now); case "$R" in -*) echo neg ;; *) echo pos ;; esac; }
chg_active() { # true bila baterai masih menerima arus (besar & arah sama seperti saat mengisi)
    M=$(norm_ma); [ "${M:-0}" -ge 250 ] && [ "$(cur_sign)" = "$PRESIGN" ]
}
# Hold: hanya node yang benar-benar diambil alih ROG yang ditulis dan dicatat ke journal.
# Metode HOLD: battery_charging_enabled, lalu input_suspend sebagai cadangan terverifikasi (hanya Charge Limit).
# ---- Koordinator charging: SATU-SATUNYA pengelola HOLD ----
# Alasan HOLD disimpan sebagai penanda terpisah. HOLD ada selama minimal satu alasan aktif.
#   limit = Charge Limit (mulai di batas berhenti, lepas di batas lanjut)
# Kernel JEITA/thermal policy remains active and is never written by this backend.
# Fitur lain tidak boleh menulis battery_charging_enabled secara langsung.
REASONS="$CONF_DIR/reasons"
mkdir -p "$REASONS" 2>/dev/null
ST_RAW=""; LV=0
reason_set() { mkdir -p "$REASONS" 2>/dev/null; touch "$REASONS/$1" 2>/dev/null; }
reason_clear() { rm -f "$REASONS/$1"; }
reason_has() { [ -f "$REASONS/$1" ]; }
reasons_list() {
    R=""
    reason_has limit && R="limit"
    if reason_has full; then
        [ -n "$R" ] && R="$R,full" || R="full"
    fi
    echo "$R"
}
reasons_any() { [ -n "$(reasons_list)" ]; }

# Hold failed: kembalikan node yang kita ambil, tunggu cooldown sebelum mencoba lagi.
hold_abort() {
    rm -f "$CONF_DIR/hold_leak" "$CONF_DIR/hold_leak_esc"
    echo "$(date +%s)" > "$CONF_DIR/holdfail"
    if own_release "$J_HOLD"; then rm -f "$HOLD"; fi
    write_log "Koordinator: HOLD failed, node dipulihkan (${LV}%)"
}
# Lepas HOLD: pulihkan hanya node milik ROG. Penanda HOLD dihapus hanya bila restore berhasil.
hold_release() { # $1 = alasan (untuk log)
    rm -f "$CONF_DIR/hold_leak" "$CONF_DIR/hold_leak_esc"
    if own_release "$J_HOLD"; then
        rm -f "$HOLD"; write_log "Koordinator: HOLD dilepas ($1)"
    else
        write_log "Koordinator: restore failed, backup dipertahankan (lihat restore_fail)"
    fi
}
release_charge() { hold_release "perintah pengguna / reset"; }

# Verifikasi bahwa arus charging benar-benar berhenti: dua sampel arus rendah berturut-turut dalam 8 detik.
# Satu sampel sesaat tidak cukup. Mengatur CE_LOW dan CE_LAST (detik terakhir).
hold_verify() {
    CE_LOW=0; CE_LAST=0; CE_I=1
    while [ "$CE_I" -le 12 ]; do
        sleep 1
        if ! chg_active; then CE_LOW=$((CE_LOW + 1)); else CE_LOW=0; fi
        CE_LAST=$CE_I
        [ "$CE_LOW" -ge 2 ] && break
        CE_I=$((CE_I + 1))
    done
    [ "$CE_LOW" -ge 2 ]
}
# Pasang HOLD (Charge Limit saja, kepemilikan sendiri di J_HOLD). Metode bertingkat, masing-masing diverifikasi lewat arus:
#   1) is: input_suspend=1
#   2) ce: battery_charging_enabled=0 (fallback bila input_suspend tidak menghentikan arus)
# Bila tidak ada metode yang menghentikan arus, semua node milik ROG dipulihkan dan HOLD dibatalkan.
hold_engage() {
    HF=$(cat "$CONF_DIR/holdfail" 2>/dev/null); HF=${HF:-0}
    [ $(( $(date +%s) - HF )) -ge 90 ] || return 1
    PRESIGN=$(cat "$CONF_DIR/presign" 2>/dev/null); [ -n "$PRESIGN" ] || PRESIGN=$(cur_sign)
    CE_W=0; IS_W=0
    if own_take "$J_HOLD" "$PSD/battery/input_suspend" 1 any; then
        IS_W=1
        if hold_verify; then
            echo "is" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied"
            write_log "Koordinator: HOLD aktif metode is (verified: ${CE_LAST}s, 2 low-current samples; alasan: $(reasons_list), ${LV}%)"
            return 0
        fi
        write_log "Koordinator: metode is belum menghentikan arus dalam 8s (${CE_LAST}s); mencoba battery_charging_enabled"
    fi
    if own_take "$J_HOLD" "$PSD/battery/battery_charging_enabled" 0 lower; then
        CE_W=1
        if hold_verify; then
            echo "ce" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied"
            write_log "Koordinator: HOLD aktif metode ce (verified: ${CE_LAST}s, 2 low-current samples; alasan: $(reasons_list), ${LV}%)"
            return 0
        fi
        write_log "Koordinator: metode ce belum menghentikan arus dalam 8s (${CE_LAST}s); HOLD tidak diverifikasi"
    fi
    if [ "$CE_W" = "0" ] && [ "$IS_W" = "0" ]; then echo "$(date +%s)" > "$CONF_DIR/hold_denied"; fi
    hold_abort; return 1
}
# Continuous HOLD verification. A HOLD node that still reads back its held value is not proof that
# charging stopped: some ROM/PMIC combinations keep charging (for example through a second charger
# path) while battery_charging_enabled still reads 0. Returns 0 only after HOLD_LEAK_TICKS consecutive
# coordinator ticks of real charging current in the original charge direction.
HOLD_LEAK_TICKS=3
LEAKF="$CONF_DIR/hold_leak"
LEAK_ESC="$CONF_DIR/hold_leak_esc"
hold_leak_check() {
    PRESIGN=$(cat "$CONF_DIR/presign" 2>/dev/null)
    if [ -n "$PRESIGN" ] && plugged && chg_active; then
        _lk=$(cat "$LEAKF" 2>/dev/null); case "$_lk" in ''|*[!0-9]*) _lk=0 ;; esac
        _lk=$((_lk + 1)); echo "$_lk" > "$LEAKF"
        [ "$_lk" -ge "$HOLD_LEAK_TICKS" ] && return 0
        return 1
    fi
    rm -f "$LEAKF"
    return 1
}
# Charging continues although HOLD is claimed: add the independent input_suspend node while keeping
# every node ROG already owns, and claim success only after the charging current verifiably stops.
hold_leak_recover() { # $1 = current method (ce|is)
    write_log "Koordinator: HOLD method $1 leaking (charging current continues at ${LV}%, limit stop $(get_conf limit_stop 80)%); trying verified fallback"
    rm -f "$LEAKF"
    if [ "$1" = "ce" ]; then
        # Escalate directly to input_suspend on a repeat CE leak so Charge Limit stops oscillating.
        if [ ! -f "$LEAK_ESC" ]; then
            echo 1 > "$LEAK_ESC" 2>/dev/null || true
            own_take "$J_HOLD" "$PSD/battery/battery_charging_enabled" 0 lower || return 1
            if hold_verify; then
                echo "ce" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied"
                write_log "Koordinator: HOLD recovered via CE re-assert (verified: ${CE_LAST}s, 2 low-current samples; alasan: $(reasons_list), ${LV}%)"
                return 0
            fi
        fi
        own_take "$J_HOLD" "$PSD/battery/battery_charging_enabled" 0 lower || { hold_abort; return 1; }
        if own_take "$J_HOLD" "$PSD/battery/input_suspend" 1 any && hold_verify; then
            echo "is" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied" "$LEAK_ESC"
            write_log "Koordinator: HOLD recovered via input_suspend after CE leak (verified: ${CE_LAST}s, 2 low-current samples; CE=0 kept; alasan: $(reasons_list), ${LV}%)"
            return 0
        fi
    fi
    hold_abort
    return 1
}
# Sinkronkan HOLD dengan alasan. Satu-satunya tempat yang memutuskan tulis/lepas HOLD.
hold_sync() {
    _has_hold=0
    { [ -f "$HOLD" ] || [ -s "$J_HOLD" ]; } && _has_hold=1
    if ! reasons_any; then
        rm -f "$CONF_DIR/unplug_ticks"
        if [ "$_has_hold" = "1" ]; then hold_release "tidak ada alasan aktif"; fi
        return
    fi

    # Explicit external-power signals always prove a connected charger.
    if usb_plugged || [ "$ST_RAW" = "Charging" ]; then
        rm -f "$CONF_DIR/unplug_ticks"
    elif [ "$_has_hold" = "1" ] && { [ "$ST_RAW" = "Discharging" ] || { [ "$ST_RAW" = "Not charging" ] && [ "$(norm_ma)" -ge 250 ] && [ "$(cur_sign)" = "pos" ]; }; }; then
        # Confirmed Discharging (or positive discharge current) plus absent USB/DC signals counts as unplug.
        _u=$(cat "$CONF_DIR/unplug_ticks" 2>/dev/null); case "$_u" in ''|*[!0-9]*) _u=0 ;; esac
        _u=$((_u + 1)); echo "$_u" > "$CONF_DIR/unplug_ticks"
        if [ "$_u" -ge 3 ]; then
            reason_clear limit
            reason_clear full
            hold_release "charger unplugged (3 confirmed ticks)"
            rm -f "$CONF_DIR/unplug_ticks" "$CONF_DIR/plug_ts"
            return
        fi
        return
    elif [ "$_has_hold" = "1" ]; then
        # Not charging/unknown while a HOLD is owned is ambiguous, not proof of unplug.
        rm -f "$CONF_DIR/unplug_ticks"
        return
    else
        rm -f "$CONF_DIR/unplug_ticks"
    fi

    if [ -f "$HOLD" ]; then
        _hold_method=$(cat "$HOLD" 2>/dev/null)
        case "$_hold_method" in
            ce)
                _ce_now=$(rd "$PSD/battery/battery_charging_enabled")
                if [ "$_ce_now" = "0" ]; then
                    if hold_leak_check; then hold_leak_recover ce; fi
                    return
                fi
                # ROM/PMIC overrode the CE node while Charge Limit still requires HOLD.
                # Yield only the externally changed CE ownership, then try the independent
                # input_suspend fallback and claim it only after current verification.
                write_log "Koordinator: CE HOLD overridden externally (current=${_ce_now:-unknown}); trying verified input_suspend fallback"
                if ! own_release "$J_HOLD" >/dev/null 2>&1; then
                    write_log "Koordinator: CE ownership release failed; refusing HOLD method switch"
                    return 1
                fi
                rm -f "$HOLD"
                if own_take "$J_HOLD" "$PSD/battery/input_suspend" 1 any && hold_verify; then
                    echo "is" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied"
                    write_log "Koordinator: HOLD recovered via input_suspend after CE override (verified: ${CE_LAST}s, 2 low-current samples; alasan: $(reasons_list), ${LV}%)"
                    return
                fi
                hold_abort
                return
                ;;
            is)
                _is_now=$(rd "$PSD/battery/input_suspend")
                if [ "$_is_now" = "1" ]; then
                    if hold_leak_check; then hold_leak_recover is; fi
                    return
                fi
                # If ROM releases input_suspend, attempt the primary CE method again.
                write_log "Koordinator: input_suspend HOLD overridden externally (current=${_is_now:-unknown}); trying verified CE fallback"
                if ! own_release "$J_HOLD" >/dev/null 2>&1; then
                    write_log "Koordinator: input_suspend ownership release failed; refusing HOLD method switch"
                    return 1
                fi
                rm -f "$HOLD"
                if own_take "$J_HOLD" "$PSD/battery/battery_charging_enabled" 0 lower && hold_verify; then
                    echo "ce" > "$HOLD"; rm -f "$CONF_DIR/holdfail" "$CONF_DIR/hold_denied"
                    write_log "Koordinator: HOLD recovered via CE after input_suspend override (verified: ${CE_LAST}s, 2 low-current samples; alasan: $(reasons_list), ${LV}%)"
                    return
                fi
                hold_abort
                return
                ;;
            *)
                write_log "Koordinator: unknown HOLD method '$_hold_method'; refusing blind node writes"
                return
                ;;
        esac
    fi
    if [ "$ST_RAW" = "Charging" ] || [ "$ST_RAW" = "Full" ] || [ "${LV:-0}" -ge 100 ]; then hold_engage; fi
}

# Level untuk melanjutkan pengisian (50-99, selalu di bawah level berhenti).
resume_lvl() {
    _S=$(get_conf_int limit_stop 80 51 100); _R=$(get_conf limit_resume "")
    case "$_R" in ''|*[!0-9]*) _R=$((_S - $(get_conf_int limit_gap 10 1 50))) ;; esac
    [ "$_R" -ge "$_S" ] && _R=$((_S - 1))
    [ "$_R" -lt 50 ] && _R=50
    echo "$_R"
}
# Alasan limit dari level baterai (histeresis: mulai di stop, lepas di resume)
limit_eval() {
    if [ "$(get_conf limit_on 0)" != "1" ]; then reason_clear limit; return; fi
    LSTOP=$(get_conf_int limit_stop 80 51 100); LRES=$(resume_lvl)
    if reason_has limit; then
        if [ "$LV" -le "$LRES" ]; then reason_clear limit; write_log "Charge limit: lanjut pada ${LV}%"; fi
    elif [ "$ST_RAW" = "Charging" ] && [ "$LV" -ge "$LSTOP" ]; then
        reason_set limit; write_log "Charge limit: mencapai ${LSTOP}%, charging is held"
    fi
}

# ROG thermal automation intentionally removed. Hardware/kernel thermal and JEITA policy stay with the kernel.
# Full-charge cutoff: hold incoming current at 100% / Full using the verified Charge Limit coordinator.
full_eval() {
    if ! plugged; then
        reason_clear full
        rm -f "$CONF_DIR/plug_ts"
        return
    fi
    [ -f "$CONF_DIR/plug_ts" ] || date +%s > "$CONF_DIR/plug_ts" 2>/dev/null || true
    if reason_has full; then
        if [ "${LV:-0}" -le 98 ] 2>/dev/null; then
            reason_clear full
            write_log "Full cutoff: resumed at ${LV}%"
        fi
    elif [ "${LV:-0}" -ge 100 ] 2>/dev/null || [ "$ST_RAW" = "Full" ]; then
        reason_set full
        write_log "Full cutoff: reached ${LV}% ($ST_RAW), engaging verified HOLD"
    fi
}

# Satu putaran koordinator: hitung alasan Charge Limit & Full cutoff, lalu sinkronkan HOLD. Independen dari FastCharging.
coord_tick() {
    ST_RAW=$(rd $PSD/battery/status)
    LV=$(rd $PSD/battery/capacity); LV=${LV:-0}
    if [ ! -f "$HOLD" ] && [ ! -s "$J_HOLD" ] && [ "$(rd "$PSD/battery/battery_charging_enabled")" != "0" ] && [ "$(rd "$PSD/battery/input_suspend")" != "1" ] && [ "$ST_RAW" = "Charging" ] && [ "$(norm_ma)" -ge 500 ]; then cur_sign > "$CONF_DIR/presign"; fi
    limit_eval
    full_eval
    hold_sync
    plugged || rm -f "$ULT_YIELD"      # replug gives ROG one fresh attempt after a ROM override
}
cl_fields() {
    H=0; [ -f "$HOLD" ] && H=1
    CY=$(rd $PSD/battery/cycle_count); CY=${CY:-0}
    echo "$(get_conf limit_on 0)|$(get_conf limit_stop 80)|$(get_conf_int limit_gap 10 1 50)|$H|0|0|0|0|$CY|$(resume_lvl)"
}



case "$ACTION" in tick|applied|status|export|"") ;; *) write_log "CMD $ACTION ${ARG:-}" ;; esac
if [ -f "$CONF_DIR/uninstall.pending" ]; then
    case "$ACTION" in
        shutdown_restore|cleanup_runtime|status|export) : ;;
        *) echo "ERR|FC uninstall/recovery is pending; writes are blocked"; exit 75 ;;
    esac
fi
case "$ACTION" in
    "export")
        EXD="${FC_EXPORT_DIR:-/sdcard/Download}"; mkdir -p "$EXD" 2>/dev/null
        OUT="$EXD/rog-fc-export-$(date +%Y%m%d-%H%M%S).txt"
        {
            echo "== ROG FC EXPORT $(date)"
            echo "== APPLIED"; sh "$0" applied
            echo "== CONFIG"; cat "$CONF" 2>/dev/null
            echo "== JOURNAL cap"; cat "$J_CAP" 2>/dev/null
            echo "== JOURNAL qcom_cur"; cat "$J_QCOM_CUR" 2>/dev/null
            echo "== JOURNAL qcom_enable"; cat "$J_QCOM_EN" 2>/dev/null
            echo "== JOURNAL hold"; cat "$J_HOLD" 2>/dev/null
            echo "== JOURNAL fc flags"; cat "$J_FLAGS" 2>/dev/null
            echo "== JOURNAL fc therm"; cat "$J_THERM_FC" 2>/dev/null
            echo "== ULT STATE"; cat "$ULT_STATE_F" 2>/dev/null
            echo "== JOURNAL smooth values"; cat "$J_SMOOTH" 2>/dev/null
            echo "== JOURNAL smooth permissions"; cat "$J_SMOOTH_PERM" 2>/dev/null
            echo "== JOURNAL mode"; cat "$MODE_J" 2>/dev/null
            echo "== NODES"; cat "$NODES_STATE" 2>/dev/null
            echo "== SYSFS"
            for n in $PSD/battery/current_now $PSD/battery/voltage_now $PSD/battery/temp $PSD/battery/status $PSD/battery/capacity $PSD/battery/constant_charge_current_max $PSD/battery/battery_charging_enabled $PSD/battery/input_suspend $PSD/battery/charge_control_limit $PSD/battery/charge_control_limit_max $PSD/battery/sw_jeita_enabled $PSD/battery/dc_thermal_levels $PSD/battery/charger_temp_max $PSD/battery/step_charging_enabled $PSD/battery/input_current_limited $PSD/usb/present $PSD/usb/online $PSD/usb/type $PSD/usb/current_max $PSD/usb/hw_current_max $PSD/usb/pd_current_max $PSD/main/current_max $PSD/main/constant_charge_current_max $PSD/dc/present $PSD/dc/input_suspend $QCOM/restrict_cur $QCOM/restrict_chg $QCOM/parallel_pct $QCOM/fcc_stepping_in_progress; do
                [ -e "$n" ] && echo "$n=$(rd "$n")"
            done
            echo "== LOG (800 baris terakhir)"; tail -n 800 "$LOGFILE" 2>/dev/null
            echo "== LOGCAT APLIKASI & FC (filter)"; logcat -d -v threadtime 2>/dev/null | grep -Ei "rogbattery|kynos88|fastcharg|backend\.sh|charg|battery" | tail -n 2000
            echo "== LOGCAT (1500 baris terakhir, semua tag)"; logcat -d -v threadtime 2>/dev/null | tail -n 1500
            echo "== DMESG (300 baris terakhir)"; dmesg 2>/dev/null | tail -n 300
        } > "$OUT" 2>&1
        if [ -s "$OUT" ]; then echo "OK|$OUT"; else echo "ERR|export failed"; fi
        ;;
    "wmset")
        case "$ARG" in
            on)  set_conf watermark 1; echo "OK|watermark on" ;;
            off) set_conf watermark 0; echo "OK|watermark off" ;;
            *)   echo "ERR|pakai: on atau off" ;;
        esac
        ;;
    "wmflag")
        get_conf watermark 0
        ;;
    "watermark")
        # Penanda author harus tetap ada di file utama. Kalau hilang, dicatat di log.
        MD="/data/adb/rog_manager/fc"
        MISS=""
        for f in backend.sh service.sh; do
            grep -q "$FC_AUTHOR" "$MD/$f" 2>/dev/null || MISS="$MISS $f"
        done
        if [ -z "$MISS" ]; then
            echo "OK|$FC_AUTHOR|$FC_BUILD"
        else
            echo "MISSING|${MISS# }"
            write_log "Penanda author hilang di:$MISS"
        fi
        ;;
    "integrity")
        # Bandingkan file modul dengan integrity.sha256 (dibuat saat rilis). Hanya mendeteksi perubahan, bukan pembuat palsu.
        MD="/data/adb/rog_manager/fc"
        if ! command -v sha256sum >/dev/null 2>&1; then
            echo "NA|sha256sum is unavailable"
        elif [ ! -f "$MD/integrity.sha256" ]; then
            echo "NA|manifest not found"
        else
            BAD=$(cd "$MD" && sha256sum -c integrity.sha256 2>/dev/null | grep -v ': OK$' | cut -d: -f1 | paste -sd ',' - )
            if [ -z "$BAD" ]; then
                echo "OK"
            else
                echo "CHANGED|$BAD"
                write_log "Integrity warning: module file changed: $BAD"
            fi
        fi
        ;;
    "status")
        B=/sys/class/power_supply/battery
        U=/sys/class/power_supply/usb

        CAP=$(rd $B/capacity)
        ST=$(rd $B/status)
        [ -f "$HOLD" ] && ST="Held"

        RAW=$(rd $B/current_now); RAW=${RAW#-}; [ -z "$RAW" ] && RAW=0
        [ "$RAW" -gt 20000 ] 2>/dev/null && RAW=$((RAW / 1000))
        MA=$RAW

        RAW=$(rd $B/voltage_now); [ -z "$RAW" ] && RAW=0
        [ "$RAW" -gt 100000 ] 2>/dev/null && RAW=$((RAW / 1000))
        MV=$RAW

        RAW=$(rd $B/temp); [ -z "$RAW" ] && RAW=0
        TEMP="$((RAW / 10)).$((RAW % 10))"

        TYPE=$(rd $U/real_type)
        [ -z "$TYPE" ] && TYPE=$(rd $U/type)
        [ -z "$TYPE" ] && TYPE=$(rd $B/charge_type)
        [ -z "$TYPE" ] && TYPE="-"

        LIMIT=$(get_conf limit $DEF_MA)
        AUTO=0

        DAEMON=$(daemon_alive)

        ROOT=0
        [ "$(id -u 2>/dev/null)" = "0" ] && ROOT=1

        FULL=$(full_mah)
        S_ACTIVE=0; S_START=0; S_SLVL=0; S_END=0; S_ELVL=0; S_N=0; S_SUM=0; S_MAX=0; S_HELD=0
        [ -f "$SESSION" ] && read -r S_ACTIVE S_START S_SLVL S_END S_ELVL S_N S_SUM S_MAX S_SUMMW S_HELD < "$SESSION"
        case "$S_HELD" in ''|*[!0-9]*) S_HELD=0 ;; esac
        S_AVG=0; S_AVGMW=0
        [ "${S_N:-0}" -gt 0 ] 2>/dev/null && S_AVG=$((S_SUM / S_N))
        [ "${S_N:-0}" -gt 0 ] 2>/dev/null && S_AVGMW=$((${S_SUMMW:-0} / S_N))
        NOW=$(date +%s)

        echo "${CAP:-0}|${ST:-Unknown}|$MA|$MV|$TEMP|$TYPE|$LIMIT|$AUTO|$DAEMON|$ROOT|$FULL|${S_ACTIVE:-0}|${S_START:-0}|${S_SLVL:-0}|${S_END:-0}|${S_ELVL:-0}|$S_AVG|${S_MAX:-0}|$NOW|$(cl_fields)|$(range_fields)|$S_AVGMW|${S_HELD:-0}"
        ;;

    "charge")  # ARG = on | off   (legacy "on:<mA>" / "<mA>" is accepted as ON; the number is ignored)
        case "$ARG" in
            "off"|"0"|"def"|"")
                # FastCharging is independent from Charge Limit: only ROG-owned FCC/flag nodes are released.
                set_conf cur_on 0
                rm -f "$CAP_DENIED"
                if ! restore_stock; then
                    write_log "FastCharging OFF: restore incomplete; journal retained"
                    echo "ERR|Node restoration is incomplete; the ownership journal was retained. Check the log."
                    exit 1
                fi
                write_log "FastCharging OFF: ROM/kernel controls charging current"
                echo "OK|FastCharging OFF (ROM/kernel controls charging current)"
                exit 0 ;;
            on|on:*|[0-9]*) ;;
            *) echo "ERR|Invalid FastCharging argument (use on or off)"; exit 0 ;;
        esac
        if ! ult_gate; then
            write_log "FastCharging safety gate FAILED: $GATE_REPORT; nothing changed"
            echo "ERR|FastCharging safety gate failed ($GATE_REPORT). Nothing was changed; FastCharging stays OFF."
            exit 1
        fi
        set_conf cur_on 1
        CAP_RETRY=1
        rm -f "$CAP_DENIED" "$CONF_DIR/cap_pre" "$ULT_YIELD" "$FC_EVID_TS"
        if ult_apply; then
            write_log "FastCharging ON (safe FCC ceiling only): state=$ULT_ST backend=$ULT_BACK"
            case "$ULT_ST" in
                ARMED) if [ "$ULT_NOTE" = "waiting_for_charger" ]; then echo "OK|FastCharging ON · state=ARMED · waiting for a charger; the FCC policy is applied once one is connected"
                       else echo "OK|FastCharging ON · state=ARMED · the ROM/kernel currently impose no lower FCC ceiling; ROG maintains only its supported FCC ceiling"; fi ;;
                *)     echo "OK|FastCharging ON · state=$ULT_ST · backend=$ULT_BACK · FCC ceiling applied and read back; ROM/kernel thermal controls remain authoritative" ;;
            esac
            exit 0
        fi
        # Rollback: undo everything taken during this attempt and leave the feature OFF.
        set_conf cur_on 0
        if restore_stock; then
            write_log "FastCharging ON failed ($ULT_ST); rolled back"
            if [ "$ULT_ST" = "UNSUPPORTED" ]; then
                _b_ua=$(rd "$CAP_NODE"); _m_ua=$(rd "$CAP_NODE_MAIN")
                _b_ma="n/a"; _m_ma="n/a"
                case "$_b_ua" in ''|*[!0-9]*) ;; *) _b_ma=$((_b_ua / 1000)) ;; esac
                case "$_m_ua" in ''|*[!0-9]*) ;; *) _m_ma=$((_m_ua / 1000)) ;; esac
                echo "ERR|FastCharging is UNSUPPORTED on this kernel (read-only FCC nodes: battery ${_b_ma} mA, main ${_m_ma} mA). Changes were rolled back; thermal and USB limits were not modified."
            else
                echo "ERR|FastCharging could not be applied (${ULT_ST:-FAILED}); changes were rolled back. USB ICL/AICL and Charge Limit nodes were not modified."
            fi
        else
            write_log "FastCharging ON failed ($ULT_ST); rollback incomplete, journal retained"
            echo "ERR|FastCharging failed and rollback is incomplete; the ownership journal was retained."
        fi
        exit 1
        ;;

    "climit")  # ARG = on:stop:resume
        #  (resume = level untuk melanjutkan pengisian, 50..stop-1)
        set -- $(echo "$ARG" | tr ':' ' ')
        CON=$1; CST=$2; CRS=$3
        case "$CON$CST$CRS" in ''|*[!0-9]*) echo "ERR|Value is invalid"; exit 0 ;; esac
        if [ "$CST" -lt 51 ] || [ "$CST" -gt 100 ] || [ "$CRS" -lt 50 ] || [ "$CRS" -gt 100 ]; then echo "ERR|Range is invalid"; exit 0; fi
        # level lanjut harus di bawah level berhenti
        [ "$CRS" -ge "$CST" ] && CRS=$((CST - 1))
        set_conf limit_on "$CON"; set_conf limit_stop "$CST"; set_conf limit_resume "$CRS"; set_conf limit_gap "$((CST - CRS))"
        if [ "$CON" = "1" ]; then
            ST=$(rd /sys/class/power_supply/battery/status); LV=$(rd /sys/class/power_supply/battery/capacity); LV=${LV:-0}
            rm -f "$CONF_DIR/hold_denied" "$CONF_DIR/holdfail"
            coord_tick
            echo "OK|Charge Limit enabled: stop at $CST%, resume at $CRS%."
        else
            reason_clear limit
            coord_tick
            echo "OK|Charge Limit disabled."
        fi
        ;;

    # Nilai yang BENAR-BENAR read back dari node (bukan nilai konfigurasi pengguna)
    "applied")
        # Live status: derived from journals + read-back, never from the saved toggle alone.
        ACTIVE_NODE=$(cat "$CAP_ACTIVE" 2>/dev/null)
        LIVE_OWN=0; LIVE_BAD=0
        for _J in "$J_CAP"; do
            [ -s "$_J" ] || continue
            while IFS='|' read -r _N _V0 _VT; do
                [ -n "$_N" ] || continue
                LIVE_OWN=$((LIVE_OWN + 1))
                [ "$_VT" != "-" ] && [ "$(rd "$_N")" = "$_VT" ] || LIVE_BAD=1
            done < "$_J"
        done
        CAPNOW=0
        if [ "$ACTIVE_NODE" = "qcom" ]; then CAPNOW=$(rd "$QCOM_CUR")
        elif [ -n "$ACTIVE_NODE" ]; then CAPNOW=$(rd "$ACTIVE_NODE"); fi
        case "$CAPNOW" in ''|*[!0-9]*) CAPNOW=0 ;; esac
        OWNCAP=0; [ "$LIVE_OWN" -gt 0 ] && [ "$LIVE_BAD" = 0 ] && OWNCAP=1
        ULT_LINE=$(cat "$ULT_STATE_F" 2>/dev/null); ULT_S=$(printf '%s' "$ULT_LINE" | cut -d'|' -f1); ULT_R=$(printf '%s' "$ULT_LINE" | cut -d'|' -f3)
        OWNHOLD=0; [ -s "$J_HOLD" ] && OWNHOLD=1
        HS=0; [ -f "$HOLD" ] && HS=1
        RF=0; [ -f "$RESTORE_FAIL" ] && RF=1
        CD=0; [ -f "$CAP_DENIED" ] && CD=1
        TA=0
        HF=0; [ -f "$CONF_DIR/holdfail" ] && HF=1
        HD=0; [ -f "$CONF_DIR/hold_denied" ] && HD=1
        DM=$(daemon_alive)
        TRES=$(cat "$THR" 2>/dev/null)
        CE_NOW=$(rd $PSD/battery/battery_charging_enabled); IS_NOW=$(rd $PSD/battery/input_suspend)
        HOLD_OK=0
        case "$(cat "$HOLD" 2>/dev/null)" in ce) [ "$CE_NOW" = "0" ] && HOLD_OK=1 ;; is) [ "$IS_NOW" = "1" ] && HOLD_OK=1 ;; esac
        # Node read-back alone is not proof: while charging current is observed under HOLD, do not report ACTIVE.
        [ "$HOLD_OK" = "1" ] && [ -s "$CONF_DIR/hold_leak" ] && HOLD_OK=0
        LS=$(get_conf limit_stop 80); LR=$(get_conf limit_resume ""); [ -z "$LR" ] && LR=$((LS - $(get_conf_int limit_gap 10 1 50)))
        CL_OK=0
        case "$LS$LR" in ''|*[!0-9]*) ;; *) [ "$LS" -ge 51 ] && [ "$LS" -le 100 ] && [ "$LR" -ge 50 ] && [ "$LR" -lt "$LS" ] && CL_OK=1 ;; esac
        if ! ult_on; then CS=DISABLED
        elif [ "$LIVE_BAD" = "1" ]; then CS=REASSERTING
        elif [ "$LIVE_OWN" -gt 0 ]; then CS=APPLIED
        elif [ -n "$ULT_S" ]; then CS=$ULT_S
        elif [ "$CD" = "1" ]; then CS=FAILED
        else CS=NOT_VERIFIED; fi
        if [ "$(get_conf limit_on 0)" != "1" ]; then CLS=DISABLED
        elif [ "$RF" = "1" ]; then CLS=RESTORE_FAILED
        elif [ "$DM" != "1" ]; then CLS=DAEMON_STOPPED
        elif [ "$CL_OK" != "1" ]; then CLS=INVALID
        elif ! reason_has limit; then CLS=IDLE
        elif [ "$HD" = "1" ]; then CLS=UNSUPPORTED
        elif [ "$HS" = "1" ] && [ "$HOLD_OK" = "1" ]; then CLS=ACTIVE
        elif [ "$HF" = "1" ]; then CLS=FAILED
        else CLS=APPLYING; fi
        THS_=REMOVED; TCAP=REMOVED; SS=REMOVED
        TICK=$(rd "$CONF_DIR/tick"); TICK=${TICK:-0}; TAGE=$(( $(date +%s) - TICK ))
        MAINNOW=$(rd "$CAP_NODE_MAIN" 2>/dev/null); case "${MAINNOW:-x}" in *[!0-9]*|"") MAINNOW=-1 ;; *) MAINNOW=$((MAINNOW / 1000)) ;; esac
        NOK=$(grep -c '|OK|' "$NODES_STATE" 2>/dev/null); NOK=${NOK:-0}
        NTOT=$(grep -c . "$NODES_STATE" 2>/dev/null); NTOT=${NTOT:-0}
        EFS=${ULT_S:-NO_DATA}
        CBACK=$(cat "$CAP_ACTIVE" 2>/dev/null); [ -n "$CBACK" ] || CBACK=none
        BATNOW=$(rd "$CAP_NODE" 2>/dev/null); case "${BATNOW:-x}" in *[!0-9]*|"") BATNOW=-1 ;; *) BATNOW=$((BATNOW / 1000)) ;; esac
        _bat_perm=$(ls -ld "$CAP_NODE" 2>/dev/null | cut -c3)
        _main_perm=$(ls -ld "$CAP_NODE_MAIN" 2>/dev/null | cut -c3)
        BAT_RO=$(if [ "$_bat_perm" = "w" ]; then echo rw; else echo ro; fi)
        MAIN_RO=$(if [ "$_main_perm" = "w" ]; then echo rw; else echo ro; fi)
        R_CHG=$(rd "$QCOM_EN" 2>/dev/null); [ -n "$R_CHG" ] || R_CHG=N/A
        R_CUR=$(rd "$QCOM_CUR" 2>/dev/null); [ -n "$R_CUR" ] || R_CUR=N/A
        F_STEP=$(rd "$QCOM/fcc_stepping_in_progress" 2>/dev/null); [ -n "$F_STEP" ] || F_STEP=N/A
        U_TYPE=$(rd "$PSD/usb/real_type" 2>/dev/null); [ -n "$U_TYPE" ] || U_TYPE=N/A
        BQ_EN=$(rd "$PSD/bq2597x-standalone/charging_enabled" 2>/dev/null); [ -n "$BQ_EN" ] || BQ_EN=N/A
        echo "cap_backend=$CBACK|nodes_ok=$NOK|nodes_total=$NTOT|effect_state=$EFS|hold_method=$(cat "$HOLD" 2>/dev/null)|hold_reasons=$(reasons_list)|thermal_cap_state=$TCAP|smart_state=$SS|smart_on=0|tick_age=$TAGE|ult_state=${ULT_S:-none}|ult_reason=${ULT_R:-}|ult_owned_nodes=$LIVE_OWN|cfg_limit=0|applied_mA=$((CAPNOW / 1000))|bat_fcc_mA=$BATNOW|bat_fcc_ro=$BAT_RO|main_mA=$MAINNOW|main_fcc_ro=$MAIN_RO|restrict_chg=$R_CHG|restrict_cur=$R_CUR|fcc_step=$F_STEP|usb_type=$U_TYPE|bq_en=$BQ_EN|cap_owned=$OWNCAP|hold=$HS|hold_owned=$OWNHOLD|restore_fail=$RF|thermal_active=$TA|cap_denied=$CD|cur_state=$CS|climit_state=$CLS|thermal_state=$THS_|daemon=$DM|capacity_state=SAVED"
        ;;

    "audit")  # hanya membaca: not found tulisan ke node. Untuk diagnosis permission, konteks SELinux, dan nilai.
        for n in battery/constant_charge_current_max main/constant_charge_current_max battery/battery_charging_enabled battery/input_suspend usb/current_max; do
            f=$PSD/$n
            echo "== $n"
            if [ -e "$f" ]; then ls -lZ "$f" 2>&1; echo "value=$(rd "$f")"; else echo "not found"; fi
        done
        for f in "$QCOM_CUR" "$QCOM_EN"; do
            echo "== $f"
            if [ -f "$f" ]; then ls -lZ "$f" 2>&1; echo "value=$(rd "$f")"; else echo "not found"; fi
        done
        echo "cap_denied=$([ -f "$CAP_DENIED" ] && echo 1 || echo 0)"
        ;;

    "capacity")
        case "$ARG" in
            auto) set_conf capacity auto; echo "OK|Capacity: automatic (kernel)" ;;
            5160|5220|6000) set_conf capacity "$ARG"; echo "OK|Capacity set to $ARG mAh" ;;
            *) echo "ERR|Invalid selection (auto, 5160, 5220, 6000)" ;;
        esac
        ;;

    # dipanggil oleh service.sh (loop) saat sedang mengisi daya
    "reapply")
        # Upgrade from the previous Fast Charging profile: restore its journal first, then carry the ON intent over.
        if [ -s "$J_LEGACY_FC" ] || [ -n "$(get_conf ultimate_fast_on "")" ]; then
            _was_on=$(get_conf ultimate_fast_on 0)
            if legacy_fc_recover; then
                set_conf ultimate_fast_on ""
                [ "$_was_on" = "1" ] && set_conf cur_on 1
                write_log "Previous Fast Charging profile migrated (was_on=$_was_on)"
            fi
        fi
        # Policy migration: legacy builds could persist cur_on=1. New policy is OFF by default.
        # Disable first, then restore only journal-owned nodes; never apply the legacy preset.
        # Keep retrying restoration on later starts if a node is temporarily unavailable.
        if [ "$(get_conf fc_policy_version 0)" = "3" ]; then
            # Stage the v3 config for the v5 migration below; keep it non-v5 so restore runs.
            set_conf fc_policy_version 4
            write_log "FC policy migrated v3 -> v4 legacy marker before safe v5 restore"
        fi
        if [ "$(get_conf fc_policy_version 0)" != "5" ]; then
            set_conf cur_on 0
            if restore_stock; then
                set_conf fc_policy_version 5
                write_log "FC policy migrated to v5: Fast Charging defaults OFF; legacy override journals restored"
            else
                write_log "FC policy migration restore incomplete; Fast Charging remains OFF and ownership journal retained"
            fi
        fi
        # probe penulisan plafon sekali per boot; pemulihan memakai journal kepemilikan (tanpa snapshot)
        rm -f "$CAP_DENIED"
        # Preserve a limit reason while an owned HOLD/journal exists across daemon restart.
        # A temporary Not charging state can be caused by our own HOLD, not an unplug.
        if [ "$(get_conf limit_on 0)" != "1" ]; then reason_clear limit; fi
        rm -f "$THS" "$DENYLIST"
        # Recover legacy Smooth Thermals journals only; never reapply the old preset.
        smooth_restore >/dev/null 2>&1 || true
        FCC_RC=0
        apply_cfg || FCC_RC=$?
        # FCC failure must never prevent the independent Charge Limit coordinator
        # from running. Keep its truthful failure journal/status and continue daemon.
        coord_tick
        if [ "$FCC_RC" -ne 0 ]; then
            write_log "FCC reapply pending/unsupported; Charge Limit coordinator remains active"
            echo "WARN|FCC is not verified; Charge Limit remains active"
        else
            echo "OK|FCC reapply completed; Charge Limit coordinator is active."
        fi
        exit 0
        ;;

    # dipanggil service.sh tiap beberapa detik: catat sesi charging dan terapkan limit
    "tick")
        range_tick
        NOW=$(date +%s)
        echo "$NOW" > "$CONF_DIR/tick"
        coord_tick
        ST=$(rd /sys/class/power_supply/battery/status)
        [ -f "$HOLD" ] && ST="Held"
        A=0; T0=0; L0=0; T1=0; L1=0; N=0; SUM=0; MX=0; SUMMW=0
        [ -f "$SESSION" ] && read -r A T0 L0 T1 L1 N SUM MX SUMMW HELDS < "$SESSION"
        case "$HELDS" in ''|*[!0-9]*) HELDS=0 ;; esac
        case "$SUMMW" in ''|*[!0-9]*) SUMMW=0 ;; esac
        # Ditahan limit (Held) saat charger masih terpasang: sesi tetap berjalan, tanpa sampel daya
        if [ "$ST" = "Charging" ] || { [ "$ST" = "Held" ] && plugged; }; then
            MA=0; MV=0; MW=0
            if [ "$ST" = "Charging" ]; then MA=$(norm_ma); MV=$(norm_mv); MW=$((MA * MV / 1000)); fi
            # Sesi baru bila belum aktif, atau sesi lama tidak diperbarui > 3 menit (daemon sempat mati)
            case "$T1" in ''|*[!0-9]*) T1=0 ;; esac
            if [ "$A" != "1" ] || [ $(( NOW - T1 )) -gt 180 ]; then
                A=1; T0=$NOW; L0=$LV; N=0; SUM=0; MX=0; SUMMW=0; HELDS=0
            fi
            # buang pembacaan tidak masuk akal (glitch sensor): baterai ini tidak mungkin > 6,5A / 35W
            [ "$MX" -gt 35000 ] && MX=0
            if [ "$ST" = "Charging" ] && [ "$MA" -le 6500 ] && [ "$MW" -le 35000 ]; then
                N=$((N + 1)); SUM=$((SUM + MA)); SUMMW=$((SUMMW + MW))
                [ "$MW" -gt "$MX" ] && MX=$MW
            fi
            if [ "$ST" = "Held" ] && [ $(( NOW - T1 )) -ge 0 ] && [ $(( NOW - T1 )) -le 15 ]; then HELDS=$((HELDS + NOW - T1)); fi
            T1=$NOW; L1=$LV
            echo "$A $T0 $L0 $T1 $L1 $N $SUM $MX $SUMMW $HELDS" > "$SESSION"
            rm -f "$THR"
            apply_cfg
        else
            fc_thermal_boost_tick
            if [ "$A" = "1" ]; then
                echo "0 $T0 $L0 $NOW $LV $N $SUM $MX $SUMMW ${HELDS:-0}" > "$SESSION"
            fi
        fi
        ;;

    "smooth_restore")
        if smooth_restore; then echo "OK|Smooth Thermals values and sysfs permissions restored"; else echo "ERR|Smooth restore incomplete; ownership journal retained"; exit 1; fi
        ;;
    "cleanup_runtime")
        # Called only after shutdown_restore has verified that all node ownership is released.
        # Preserve config, session history, orig/ backups and logs; remove only volatile daemon state.
        for _j in "$J_HOLD" "$J_CAP" "$J_QCOM_CUR" "$J_QCOM_EN" "$J_FLAGS" "$J_THERM_FC" "$J_SMOOTH" "$J_SMOOTH_PERM" "$MODE_J" "$J_LEGACY_FC" "$J_PERM"; do
            [ ! -s "$_j" ] || { echo "ERR|Runtime cleanup blocked: ownership journal remains ($_j)"; exit 1; }
        done
        [ ! -f "$HOLD" ] || { echo "ERR|Runtime cleanup blocked: HOLD marker remains"; exit 1; }
        [ ! -f "$RESTORE_FAIL" ] || { echo "ERR|Runtime cleanup blocked: restore failure marker remains"; exit 1; }
        [ ! -s "$FC_CCL_STATE" ] || { echo "ERR|Runtime cleanup blocked: CCL snapshot remains"; exit 1; }
        [ ! -s "$FC_THERMAL_OWNER" ] || { echo "ERR|Runtime cleanup blocked: thermal owner snapshot remains"; exit 1; }
        [ "$(daemon_alive)" = "0" ] || { echo "ERR|Runtime cleanup blocked: FC daemon is still alive"; exit 1; }
        if [ -d "$CONF_DIR/daemon.lock" ]; then
            read -r _lp _ls < "$CONF_DIR/daemon.lock/owner" 2>/dev/null || true
            case "$_lp:$_ls" in *[!0-9:]*|:|:*) _lp=; _ls= ;; esac
            if [ -n "$_lp" ] && [ -n "$_ls" ] && [ "$(sed 's/.*) //' "/proc/$_lp/stat" 2>/dev/null | cut -d' ' -f20)" = "$_ls" ] && tr '\000' ' ' < "/proc/$_lp/cmdline" 2>/dev/null | grep -Fq "$CONF_DIR/service.sh"; then
                echo "ERR|Runtime cleanup blocked: lock owner is alive ($_lp)"; exit 1
            fi
            rm -f "$CONF_DIR/daemon.lock/owner" 2>/dev/null
            rmdir "$CONF_DIR/daemon.lock" 2>/dev/null || { echo "ERR|Runtime cleanup blocked: stale daemon lock could not be removed"; exit 1; }
        fi
        rm -f "$CONF_DIR/daemon.pid" "$NODES_STATE" "$FC_THERMAL_STATUS" "$CONF_DIR/presign" "$CONF_DIR/effect" "$CONF_DIR/tick" "$CONF_DIR/last_tick" "$CAP_ACTIVE" "$CAP_DENIED" "$CONF_DIR/cap_pre" "$ULT_STATE_F" "$ULT_YIELD" "$CONF_DIR/plug_ts" 2>/dev/null
        write_log "Uninstall runtime cleanup completed; persistent config/session/backups/logs retained"
        echo "OK|FC runtime artifacts cleaned; config, session, backups and logs retained"
        ;;
    "shutdown_restore")
        release_charge || { echo "ERR|Charge HOLD restore failed; journal retained"; exit 1; }
        restore_stock || { echo "ERR|FCC restore failed; ownership journal retained"; exit 1; }
        legacy_fc_recover || { echo "ERR|Previous Fast Charging profile restore failed; ownership journal retained"; exit 1; }
        smooth_restore || { echo "ERR|Smooth restore failed; ownership journal retained"; exit 1; }
        fc_thermal_boost_release || { echo "ERR|Thermal/CCL restore failed; ownership snapshot retained"; exit 1; }
        for _j in "$J_HOLD" "$J_CAP" "$J_QCOM_CUR" "$J_QCOM_EN" "$J_FLAGS" "$J_THERM_FC" "$J_SMOOTH" "$J_SMOOTH_PERM" "$MODE_J" "$J_LEGACY_FC" "$J_PERM"; do
            [ ! -s "$_j" ] || { echo "ERR|Ownership journal remains: $_j"; exit 1; }
        done
        [ ! -f "$HOLD" ] || { echo "ERR|HOLD marker remains"; exit 1; }
        rm -f "$RESTORE_FAIL"
        echo "OK|ROG-owned charging controls restored and verified"
        ;;
    "reset_fastcharge")
        # Restore the ROM values recorded before ROG took over. Idempotent; journals are removed only after
        # every owned node is verified restored. Charge Limit, statistics and session history are untouched.
        set_conf cur_on 0
        rm -f "$CAP_DENIED" "$CONF_DIR/cap_pre"
        if ! restore_stock >/dev/null 2>&1; then
            write_log "FastCharging reset incomplete; ownership journal retained"
            echo "ERR|FastCharging restore incomplete; ownership journal retained"
            exit 1
        fi
        write_log "FastCharging reset: ROG-owned nodes restored; Charge Limit/configuration preserved"
        echo "OK|FastCharging reset; ROM/kernel now controls current. Charge Limit and statistics preserved"
        ;;

    "reset")
        set_conf limit 0
        set_conf auto 0
        set_conf limit_on 0
        set_conf thermal_on 0; set_conf smart_on 0
        rm -f "$REASONS"/* 2>/dev/null
        # pulihkan hanya node milik ROG (journal); penanda dihapus oleh release bila berhasil
        release_charge || { echo "ERR|Charge HOLD restoration failed; the ownership journal was retained."; exit 1; }
        restore_stock >/dev/null 2>&1 || { write_log "Reset failed: restore journal belum selesai"; echo "ERR|FCC restoration is incomplete; the ownership journal was retained."; exit 1; }
        rm -f "$THS" "$THR" "$CONF_DIR/hold_denied"
        write_log "Standalone reset: configuration cleared; ROG-owned nodes restored; kernel controls untouched"
        echo "OK|Config reset; kernel protections untouched"
        ;;

    "pdcheck")
        B=/sys/class/power_supply/battery
        U=/sys/class/power_supply/usb
        Q=/sys/class/power_supply/bq2597x-standalone
        show_mv() { V=$(rd "$1"); if [ -n "$V" ]; then echo "$2=$((V / 1000))mV"; else echo "$2=-"; fi; }
        show_ma() { V=$(rd "$1"); if [ -n "$V" ]; then echo "$2=$((V / 1000))mA"; else echo "$2=-"; fi; }
        echo "== Port USB"
        echo "type=$(rd $U/type)"
        echo "online=$(rd $U/online)"
        echo "pd_active=$(rd $U/pd_active)"
        show_mv $U/voltage_now usb_now
        show_mv $U/voltage_max usb_vmax
        show_ma $U/current_max usb_imax
        echo "== Battery"
        echo "status=$(rd $B/status)"
        show_ma $B/current_now bat_now
        show_mv $B/voltage_now bat_v
        T=$(rd $B/temp); [ -n "$T" ] && echo "temp=$((T / 10))C" || echo "temp=-"
        echo "== Charger bq2597x"
        echo "status=$(rd $Q/status)"
        echo "charging_enabled=$(rd $Q/charging_enabled)"
        show_mv $Q/ti_bus_voltage bus_v
        echo "== Modul"
        [ -f "$HOLD" ] && echo "hold=yes" || echo "hold=no"
        echo "== Kesimpulan"
        VM=$(rd $U/voltage_max); VN=$(rd $U/voltage_now)
        BV=$(rd $Q/ti_bus_voltage)
        if [ "${VM:-0}" -ge 9000000 ] 2>/dev/null || [ "${BV:-0}" -ge 8000 ] 2>/dev/null; then
            echo "Voltage is above 5V: PD/PPS negotiation appears active."
        else
            echo "Voltage remains at 5V: the kernel has not requested 9V or higher PD/PPS."
        fi
        ;;
esac
