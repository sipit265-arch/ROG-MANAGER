#!/system/bin/sh

# Resolve standard applets through the module-local BusyBox/Toybox symlink path.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
. "$_ROG_SCRIPT_DIR/util.sh"
# =============================================
# Kynos88 — Device Spoof PER-APP
#
# Butuh: (1) provider Zygisk yang kompatibel. Device Faker sudah
# dibundel sebagai engine internal (zygisk/arm64-v8a.so); script ini
# cuma nge-generate blok [[apps]] di
#   /data/adb/device_faker/config/config.toml
# dari daftar target ($DATA/spoof_apps, format "package|profil").
# Isi config.toml di luar blok TIDAK disentuh. Tanpa reboot: tutup app
# dari Recent lalu buka lagi.
#
# Pemakaian:
#   sh spoof.sh add PKG PROFIL | del PKG | sync | list | restart PKG
#   sh spoof.sh setcustom MAN BR MOD DEV MKT | setcustom_app PKG MAN BR MOD DEV MKT
# =============================================

case "$0" in */*) MODDIR="${0%/*}" ;; *) MODDIR="." ;; esac
. "$MODDIR/game_lib.sh"
game_ensure_data

SCFG="$DATA/spoof_cfg"      # field profil custom (CMAN/CBR/CMOD/CDEV/CMKT)
SAPPS="$DATA/spoof_apps"    # pkg|profil
SCAPPS="$DATA/spoof_custom_apps" # pkg|manufacturer|brand|model|device|market name
[ -f "$SCAPPS" ] || : > "$SCAPPS"
FDIR="${FAKER_DIR:-/data/adb/device_faker/config}"
FCFG="$FDIR/config.toml"
BEGIN="# >>> ANYMORE_ROG BEGIN (generated automatically; do not edit inside this block)"
END="# <<< ANYMORE_ROG END"
[ -f "$SAPPS" ] || : > "$SAPPS"

sget() { sed -n "s/^$1=//p" "$SCFG" 2>/dev/null | tail -n 1 | tr -d '\r\n'; }
sput() {
    [ -f "$SCFG" ] || : > "$SCFG"
    grep -v "^$1=" "$SCFG" 2>/dev/null > "$SCFG.tmp"
    echo "$1=$2" >> "$SCFG.tmp"
    mv "$SCFG.tmp" "$SCFG"
}

# cfg_has_pkg PKG: exact, fixed-string match of the quoted package token in config.toml.
# Never regex (dots are literal) and never a substring: "com.game" must not match "com.game.lite".
# Comment lines are ignored. Covers `package = "x"` and `packages = ["x", ...]` entries.
cfg_has_pkg() {
    [ -n "$1" ] && [ -f "$FCFG" ] || return 1
    P="$1" awk 'BEGIN { q = "\"" ENVIRON["P"] "\""; f = 0 }
        /^[ \t]*#/ { next }
        index($0, q) { f = 1 }
        END { exit !f }' "$FCFG" 2>/dev/null
}

# rows_uniq FILE: CR stripped, newline-terminated, first row per package only.
# A file without a trailing newline used to lose its last row under `while read`,
# and the next append then glued two rows together (root cause of vanished apps).
rows_uniq() {
    [ -f "$1" ] || return 0
    { tr -d '\r' < "$1"; echo; } | awk -F'|' '$1 != "" && !seen[$1]++'
}

# profile ID + package -> MAN BR MOD DEV PRD MKT FP BID (Custom is per-app, global fallback retained)
profile() {
    _profile_id="$1"; _profile_pkg="$2"
    FP=""; BID=""
    case "$1" in
        rm11)  MAN="Nubia";   BR="REDMAGIC"; MOD="NX809J"; DEV="NX809J"; PRD="NX809J"; MKT="RedMagic 11 Pro"
               FP="REDMAGIC/NX809J-UN/NX809J:16/BP2A.250605.031.A3/20251017.000000:user/release-keys"; BID="BP2A.250605.031.A3" ;;
        rm10)  MAN="nubia";   BR="nubia";    MOD="NX789J"; DEV="NX789J"; PRD="NX789J"; MKT="RedMagic 10 Pro" ;;
        rm9)   MAN="nubia";   BR="nubia";    MOD="NX769J"; DEV="NX769J"; PRD="NX769J"; MKT="RedMagic 9 Pro" ;;
        rog8)  MAN="asus";    BR="asus";     MOD="ASUS_AI2401_A"; DEV="ASUS_AI2401_A"; PRD="ASUS_AI2401_A"; MKT="ROG Phone 8" ;;
        mi15u) MAN="Xiaomi";  BR="Xiaomi";   MOD="25010PN30G"; DEV="xuanyuan"; PRD="xuanyuan"; MKT="Xiaomi 15 Ultra" ;;
        mi14u) MAN="Xiaomi";  BR="Xiaomi";   MOD="24030PN60G"; DEV="aurora"; PRD="aurora"; MKT="Xiaomi 14 Ultra" ;;
        s26u)  MAN="Samsung Electronics"; BR="Samsung"; MOD="SM-S948B"; DEV="M3"; PRD="M3"; MKT="Samsung Galaxy S26 Ultra" ;;
        s25u)  MAN="Samsung Electronics"; BR="Samsung"; MOD="SM-S938B"; DEV="Paradigm"; PRD="Paradigm"; MKT="Samsung Galaxy S25 Ultra" ;;
        s24u)  MAN="Samsung Electronics"; BR="Samsung"; MOD="SM-S928B"; DEV="Muse 3"; PRD="Muse 3"; MKT="Samsung Galaxy S24 Ultra" ;;
        op15)  MAN="OnePlus"; BR="OnePlus";  MOD="PLK110"; DEV="OP60FFL1"; PRD="PLK110"; MKT="OnePlus 15"; FP="OnePlus/PLK110/OP60FFL1:16/BP2A.250605.015/B.15d779e_af8764_af8093:user/release-keys" ;;
        iq15)  MAN="vivo";    BR="iQOO";     MOD="V2505A"; DEV="PD2505"; PRD="PD2505"; MKT="iQOO 15" ;;
        # Curated offline flagship profiles. Identity fields are from bundled templates;
        # fingerprint is emitted only when the source provided a non-empty value.
        rog8p) MAN="asus"; BR="asus"; MOD="ASUS_AI2401_A"; DEV="AI2401"; PRD="AI2401"; MKT="ROG Phone 8 Pro" ;;
        rog9)  MAN="asus"; BR="asus"; MOD="AI2501"; DEV="AI2501"; PRD="AI2501"; MKT="ROG Phone 9" ;;
        rog9p) MAN="asus"; BR="asus"; MOD="AI2501"; DEV="AI2501"; PRD="AI2501"; MKT="ROG Phone 9 Pro" ;;
        mi18pm) MAN="Xiaomi"; BR="Xiaomi"; MOD="2611FPNFAI"; DEV="madrid"; PRD="madrid"; MKT="Xiaomi 18 Pro Max 5G" ;;
        pocoF9u) MAN="Xiaomi"; BR="POCO"; MOD="26077PC53G"; DEV="songyuan"; PRD="songyuan"; MKT="POCO F9 Ultra 5G" ;;
        pocoF8u) MAN="Xiaomi"; BR="POCO"; MOD="2511FPC34G"; DEV="myron"; PRD="myron"; MKT="POCO F8 Ultra" ;;
        pocoF7u) MAN="Xiaomi"; BR="POCO"; MOD="25013PC47G"; DEV="verdi"; PRD="verdi"; MKT="POCO F7 Ultra" ;;
        pocoX8pm) MAN="Xiaomi"; BR="POCO"; MOD="2602BPC18G"; DEV="dash"; PRD="dash"; MKT="POCO X8 Pro Max" ;;
        mi17u) MAN="Xiaomi"; BR="Xiaomi"; MOD="2512BPNDAC"; DEV="nezha"; PRD="nezha"; MKT="Xiaomi 17 Ultra" ;;
        mi17pm) MAN="Xiaomi"; BR="Xiaomi"; MOD="2509FPN0BC"; DEV="popsicle"; PRD="popsicle"; MKT="Xiaomi 17 Pro Max" ;;
        redmi80u) MAN="Xiaomi"; BR="REDMI"; MOD="25060RK16C"; DEV="dali"; PRD="dali"; MKT="REDMI K80 Ultra" ;;
        redmi90) MAN="Xiaomi"; BR="Redmi"; MOD="2510DRK44C"; DEV="annibale"; PRD="annibale"; MKT="REDMI K90" ;;
        redmi90pm) MAN="Xiaomi"; BR="Redmi"; MOD="25102RKBEC"; DEV="myron"; PRD="myron"; MKT="REDMI K90 Pro Max" ;;
        s23u)  MAN="samsung"; BR="samsung"; MOD="SM-S918B"; DEV="dm3q"; PRD="dm3q"; MKT="Galaxy S23 Ultra" ;;
        op13)  MAN="OnePlus"; BR="OnePlus"; MOD="PJZ110"; DEV="OP5D0DL1"; PRD="PJZ110"; MKT="OnePlus 13"; FP="OnePlus/PJZ110/OP5D0DL1:16/BP2A.250605.015/V.3890a4c-14ef1e9-14f2de5:user/release-keys" ;;
        op12)  MAN="OnePlus"; BR="OnePlus"; MOD="PJD110"; DEV="waffle"; PRD="waffle"; MKT="OnePlus 12" ;;
        oppox7u) MAN="OPPO"; BR="OPPO"; MOD="PHY120"; DEV="pangu"; PRD="pangu"; MKT="OPPO Find X7 Ultra" ;;
        oppox8u) MAN="OPPO"; BR="OPPO"; MOD="PKJ110"; DEV="PKJ110"; PRD="PKJ110"; MKT="OPPO Find X8 Ultra"; FP="oppo/PKJ110/PKJ110:15/AP3A.240617.008/1758264862075:user/release-keys" ;;
        oppox9p) MAN="OPPO"; BR="OPPO"; MOD="PLG120"; DEV="changjiang"; PRD="changjiang"; MKT="OPPO Find X9 Pro" ;;
        oppox9u) MAN="OPPO"; BR="OPPO"; MOD="PMA120"; DEV="lighthouse"; PRD="lighthouse"; MKT="OPPO Find X9 Ultra" ;;
        vivo200u) MAN="vivo"; BR="vivo"; MOD="V2454DA"; DEV="PD2454"; PRD="PD2454"; MKT="vivo X200 Ultra" ;;
        vivo300p) MAN="vivo"; BR="vivo"; MOD="V2502DA"; DEV="PD2502"; PRD="PD2502"; MKT="vivo X300 Pro" ;;
        vivo300u) MAN="vivo"; BR="vivo"; MOD="V2547DA"; DEV="PD2547"; PRD="PD2547"; MKT="vivo X300 Ultra" ;;
        iq15t) MAN="vivo"; BR="iQOO"; MOD="V2564A"; DEV="PD2564"; PRD="PD2564"; MKT="iQOO 15T" ;;
        iq15u) MAN="vivo"; BR="iQOO"; MOD="V2546A"; DEV="V2546A"; PRD="V2546A"; MKT="iQOO 15 Ultra"; FP="vivo/PD2546/PD2546:16/BP2A.250605.031.A3/compiler260228234011:user/release-keys" ;;
        iq16)  MAN="vivo"; BR="iQOO"; MOD="iQOO 16"; DEV="I2607"; PRD="I2607"; MKT="iQOO 16" ;;
        honor8p) MAN="Honor Device Co., Ltd."; BR="Honor"; MOD="BVL-N49"; DEV="BVL"; PRD="BVL"; MKT="Honor Magic 8 Pro 5G" ;;
        honorPower) MAN="Honor Device Co., Ltd."; BR="Honor"; MOD="SER-NX9"; DEV="SER"; PRD="SER"; MKT="Honor Power" ;;
        honorWin) MAN="Honor Device Co., Ltd."; BR="Honor"; MOD="AAP-NX9"; DEV="AAP"; PRD="AAP"; MKT="Honor Win" ;;
        huawei70p) MAN="HUAWEI"; BR="HUAWEI"; MOD="PLR-AL30"; DEV="Pillar"; PRD="Pillar"; MKT="HUAWEI Mate 70 Pro" ;;
        huawei70rs) MAN="HUAWEI"; BR="HUAWEI"; MOD="PLU-AL10"; DEV="PillarU"; PRD="PillarU"; MKT="HUAWEI Mate 70 RS Ultimate Design" ;;
        pura80u) MAN="HUAWEI"; BR="HUAWEI"; MOD="LMR-AL10"; DEV="LamarrU"; PRD="LamarrU"; MKT="HUAWEI Pura 80 Ultra" ;;
        iphduo)  MAN="Apple"; BR="Apple"; MOD="iPhone Duo"; DEV="iPhoneDuo"; PRD="iPhoneDuo"; MKT="iPhone Duo" ;;
        iph18pm) MAN="Apple"; BR="Apple"; MOD="iPhone 18 Pro Max"; DEV="iPhone18ProMax"; PRD="iPhone18ProMax"; MKT="iPhone 18 Pro Max" ;;
        iph17pm) MAN="Apple"; BR="Apple"; MOD="iPhone 17 Pro Max"; DEV="iPhone18,2"; PRD="iPhone18,2"; MKT="iPhone 17 Pro Max" ;;
        iph16pm) MAN="Apple"; BR="Apple"; MOD="iPhone 16 Pro Max"; DEV="iPhone17,2"; PRD="iPhone17,2"; MKT="iPhone 16 Pro Max" ;;
        custom)
            _custom_line="$(awk -F'|' -v p="$_profile_pkg" '$1==p {print; exit}' "$SCAPPS" 2>/dev/null)"
            if [ -n "$_custom_line" ]; then
                IFS='|' read -r _cpkg MAN BR MOD DEV MKT <<EOF_CUSTOM
$_custom_line
EOF_CUSTOM
            else
                # Per-app identity overrides the global Custom fallback.
                MAN=$(sget CMAN); BR=$(sget CBR); MOD=$(sget CMOD); DEV=$(sget CDEV); MKT=$(sget CMKT)
            fi
            [ -n "$MAN" ] && [ -n "$BR" ] && [ -n "$MOD" ] && [ -n "$DEV" ] || return 1
            PRD="$DEV"; [ -n "$MKT" ] || MKT="$MOD"
            ;;
        *) return 1 ;;
    esac
    return 0
}

safe() { # huruf/angka/spasi/koma/garis miring/. _ + - (aman buat string TOML & shell)
    case "$1" in
        ""|*[!A-Za-z0-9\ ,._+/-]*) return 1 ;;
    esac
    return 0
}

# strip_conflicts FILE PKGLIST : buang [[apps]] lama untuk package target dan
# hapus package target dari array packages = [...] milik template lama.
strip_conflicts() {
    awk -v LIST="$2" '
    BEGIN { while ((getline l < LIST) > 0) { sub(/\r$/, "", l); if (l != "") T[l] = 1 } }
    function flush(   i, keep, pk, line, q, base) {
        if (n == 0) return
        keep = 1
        if (hdr ~ /^\[\[apps\]\]/) {
            for (i = 1; i <= n; i++) if (match(b[i], /^[ \t]*package[ \t]*=[ \t]*"[^"]*"/)) {
                pk = b[i]; sub(/^[^"]*"/, "", pk); sub(/".*$/, "", pk); base = pk; sub(/@.*$/, "", base)
                if (base in T) keep = 0
            }
        }
        if (keep) {
            if (hdr != "") print hdr
            for (i = 1; i <= n; i++) {
                line = b[i]
                if (hdr !~ /^\[\[apps\]\]/ && line ~ /"/) {
                    for (q in T) {
                        gsub("\"" q "\"[ \t]*,[ \t]*", "", line)
                        gsub(",[ \t]*\"" q "\"", "", line)
                        gsub("\"" q "\"", "", line)
                    }
                }
                print line
            }
        }
        n = 0
    }
    /^\[/ { flush(); hdr = $0; next }
    { b[++n] = $0 }
    END { flush() }
    ' "$1" > "$1.new" && mv "$1.new" "$1"
}

# --- Display-state safety (QS shrink fix) -----------------------------------
# The bundled Device Faker engine can override the GLOBAL display density through
# the window-manager density command when a config entry carries a `density` key (and then relies on its
# own restore on app switch). A failed or interrupted restore leaves the whole UI,
# including the Quick Settings panel, shrunk. Spoofing here is identity-only, so
# `density` keys are never emitted and are stripped from config.toml on sync.
# strip_density FILE: drop uncommented `density = ...` lines (identity spoof only).
strip_density() {
    [ -f "$1" ] || return 0
    sed '/^[[:space:]]*density[[:space:]]*=/d' "$1" > "$1.nd" && mv "$1.nd" "$1"
}

# Display snapshot: recorded ONLY by an explicit `display_snapshot` call, before any
# user-approved change; `display_restore` returns to exactly those recorded values.
DSNAP="$DATA/display_snapshot"
disp_ov() { wm "$1" 2>/dev/null | sed -n "s/^Override $1: *//p" | tail -n 1 | tr -d '\r\n '; }
disp_font() {
    _f=$(settings get system font_scale 2>/dev/null | tr -d '\r\n ')
    case "$_f" in ''|null) echo none ;; *) echo "$_f" ;; esac
}
disp_cur() { # name=value lines; "none" means no override is set
    _s=$(disp_ov size);    echo "size=${_s:-none}"
    _d=$(disp_ov density); echo "density=${_d:-none}"
    echo "font_scale=$(disp_font)"
}
disp_apply() { # KEY VALUE  (only reached from the explicit display_restore action)
    case "$1" in
        size|density)
            if [ "$2" = none ]; then wm "$1" reset; else wm "$1" "$2"; fi ;;
        font_scale)
            if [ "$2" = none ]; then settings delete system "$1"; else settings put system "$1" "$2"; fi ;;
    esac
}

# Tulis ulang blok [[apps]] di config.toml dari $SAPPS
sync() {
    mkdir -p "$FDIR" 2>/dev/null
    chmod 755 "$FDIR" 2>/dev/null
    [ -f "$FCFG" ] || printf '# Spoof engine config\n' > "$FCFG"
    sed '/^# >>> ANYMORE_ROG BEGIN/,/^# <<< ANYMORE_ROG END/d' "$FCFG" > "$FCFG.tmp"
    # Engine memilih: [[apps]] > templates.packages. Entri LAMA di luar blok kita
    # (mis. template RedMagic 11 Pro dari konfigurasi lama) yang
    # memuat package target kita bikin spoof "terkunci" ke profil lama. Bersihkan
    # package target dari entri lama itu (backup dibuat sekali).
    cut -d'|' -f1 "$SAPPS" | tr -d '\r' | sed '/^$/d' > "$SAPPS.pk"
    if [ -s "$SAPPS.pk" ]; then
        [ -f "$FCFG.anymore.bak" ] || cp "$FCFG" "$FCFG.anymore.bak" 2>/dev/null
        strip_conflicts "$FCFG.tmp" "$SAPPS.pk"
    fi
    rm -f "$SAPPS.pk"
    [ -n "$(tail -c1 "$FCFG.tmp" 2>/dev/null)" ] && echo >> "$FCFG.tmp"
    {
        echo "$BEGIN"
        rows_uniq "$SAPPS" | while IFS='|' read -r pkg id; do
            [ -n "$pkg" ] || continue
            profile "$id" "$pkg" || continue
            echo "[[apps]]"
            echo "package = \"$pkg\""
            echo "manufacturer = \"$MAN\""
            echo "brand = \"$BR\""
            echo "marketname = \"$MKT\""
            echo "model = \"$MOD\""
            echo "device = \"$DEV\""
            echo "product = \"$PRD\""
            [ -n "$FP" ] && echo "fingerprint = \"$FP\""
            [ -n "$BID" ] && echo "build_id = \"$BID\""
            echo
        done
        echo "$END"
    } >> "$FCFG.tmp"
    if grep -q '^[[:space:]]*density[[:space:]]*=' "$FCFG.tmp" 2>/dev/null; then
        [ -f "$FCFG.anymore.bak" ] || cp "$FCFG" "$FCFG.anymore.bak" 2>/dev/null
        strip_density "$FCFG.tmp"
    fi
    mv "$FCFG.tmp" "$FCFG"
    chmod 644 "$FCFG" 2>/dev/null
    chcon u:object_r:system_file:s0 "$FCFG" "$FDIR" 2>/dev/null
    return 0
}

# hapus entri pkg dari $SAPPS
drop() {
    rows_uniq "$SAPPS" | awk -F'|' -v p="$1" '$1 != p' > "$SAPPS.tmp"
    mv "$SAPPS.tmp" "$SAPPS"
    rows_uniq "$SCAPPS" | awk -F'|' -v p="$1" '$1 != p' > "$SCAPPS.tmp"
    mv "$SCAPPS.tmp" "$SCAPPS"
}

 # Remove only the block generated by ROG MANAGER. Provider-owned content and
# config.toml.anymore.bak are deliberately preserved. Ambiguous marker layouts
# are rejected without changing the file.
cleanup_device_faker() {
    [ -f "$FCFG" ] || return 0
    _clean_tmp="$FCFG.rog-cleanup.tmp"
    awk '
        BEGIN { inside=0; begins=0; ends=0; bad=0 }
        /^# >>> ANYMORE_ROG BEGIN \(generated automatically; do not edit inside this block\)$/ {
            begins++; if (inside || ends) bad=1; inside=1; next
        }
        /^# <<< ANYMORE_ROG END$/ {
            ends++; if (!inside || ends > 1) bad=1; inside=0; next
        }
        { if (!inside) print }
        END {
            if (inside || begins != ends || begins > 1 || bad) exit 2
            if (begins == 0 && ends == 0) exit 0
            exit 1
        }
    ' "$FCFG" > "$_clean_tmp"; _clean_rc=$?
    case "$_clean_rc" in
        0) rm -f "$_clean_tmp"; return 0 ;;
        1)
            if mv -f "$_clean_tmp" "$FCFG"; then
                chmod 644 "$FCFG" 2>/dev/null
                chcon u:object_r:system_file:s0 "$FCFG" "$FDIR" 2>/dev/null
                return 0
            fi
            rm -f "$_clean_tmp"; return 1
            ;;
        *) rm -f "$_clean_tmp"; return 2 ;;
    esac
}


case "$1" in
    cleanup)
        if cleanup_device_faker; then echo "OK|device_faker_cleanup"; else echo "ERR|device_faker_cleanup_ambiguous_or_failed"; exit 1; fi
        ;;
    add)
        valid_pkg "$2" || { echo "ERR|bad_pkg"; exit 0; }
        profile "$3" "$2" || { echo "ERR|bad_profile"; exit 0; }
        # ganti di tempat kalau sudah ada (urutan daftar tidak loncat), kalau belum tambah di akhir
        # Upsert in place: one row per package, exact match, no duplicate registration.
        rows_uniq "$SAPPS" | awk -F'|' -v p="$2" -v id="$3" 'BEGIN { OFS = "|"; f = 0 }
            $1 == p { $2 = id; f = 1 } { print } END { if (!f) print p, id }' > "$SAPPS.tmp"
        mv "$SAPPS.tmp" "$SAPPS"
        sync
        echo "OK|$MKT"
        ;;
    del)
        valid_pkg "$2" || { echo "ERR|bad_pkg"; exit 0; }
        drop "$2"
        sync
        echo "OK|$2"
        ;;
    sync)
        sync
        echo "OK|sync"
        ;;
    setcustom)
        for v in "$2" "$3" "$4" "$5"; do
            safe "$v" || { echo "ERR|bad_chars"; exit 0; }
        done
        if [ -n "$6" ] && ! safe "$6"; then echo "ERR|bad_mkt"; exit 0; fi
        sput CMAN "$2"; sput CBR "$3"; sput CMOD "$4"; sput CDEV "$5"; sput CMKT "$6"
        sync   # kalau ada target yang pakai profil custom, langsung ikut ter-update
        echo "OK|custom"
        ;;
    setcustom_app)
        valid_pkg "$2" || { echo "ERR|bad_pkg"; exit 0; }
        for v in "$3" "$4" "$5" "$6"; do safe "$v" || { echo "ERR|bad_chars"; exit 0; }; done
        if [ -n "$7" ] && ! safe "$7"; then echo "ERR|bad_mkt"; exit 0; fi
        rows_uniq "$SCAPPS" | awk -F'|' -v p="$2" '$1 != p' > "$SCAPPS.tmp"
        printf '%s|%s|%s|%s|%s|%s\n' "$2" "$3" "$4" "$5" "$6" "$7" >> "$SCAPPS.tmp"
        mv "$SCAPPS.tmp" "$SCAPPS"
        # Custom identity is applied only through a SAPPS row, so register it there too.
        rows_uniq "$SAPPS" | awk -F'|' -v p="$2" 'BEGIN { OFS = "|"; f = 0 } $1 == p { $2 = "custom"; f = 1 } { print } END { if (!f) print p, "custom" }' > "$SAPPS.tmp"
        mv "$SAPPS.tmp" "$SAPPS"
        sync
        echo "OK|custom_app|$2"
        ;;
    display_snapshot)
        disp_cur > "$DSNAP.tmp" && mv "$DSNAP.tmp" "$DSNAP" && echo "OK|display_snapshot" || { rm -f "$DSNAP.tmp"; echo "ERR|snapshot_failed"; exit 1; }
        ;;
    display_status)
        disp_cur
        ;;
    display_restore)
        [ -s "$DSNAP" ] || { echo "ERR|no_snapshot"; exit 1; }
        _cur="$(disp_cur)"; _rc=0
        while IFS='=' read -r k v; do
            case "$k" in size|density|font_scale) ;; *) continue ;; esac
            [ -n "$v" ] || continue
            printf '%s\n' "$_cur" | grep -Fxq "$k=$v" && continue
            disp_apply "$k" "$v" >/dev/null 2>&1 || _rc=1
        done < "$DSNAP"
        [ "$_rc" = 0 ] && echo "OK|display_restored" || { echo "ERR|display_restore_failed"; exit 1; }
        ;;
    restart)
        # UI only invokes the package-scoped form. Refuse an empty target so
        # this action can never silently become a mass force-stop.
        [ -n "$2" ] || { echo "ERR|package_required"; exit 1; }
        valid_pkg "$2" || { echo "ERR|bad_pkg"; exit 1; }
        if ! pm path "$2" >/dev/null 2>&1; then
            echo "ERR|package_not_installed|$2"
            exit 1
        fi
        if am force-stop "$2" >/dev/null 2>&1; then
            echo "OK|force_stopped|$2"
        else
            echo "ERR|force_stop_failed|$2"
            exit 1
        fi
        ;;
    list)
        echo "engine=$( ( [ -f "$MODDIR/zygisk/arm64-v8a.so" ] || [ -f "$MODDIR/zygisk/armeabi-v7a.so" ] ) && echo 1 || echo 0)"
        # Match the same provider IDs used by backend.sh. Zygisk Next is a
        # module (commonly id=zygisksu); its runtime library filename is not a
        # stable detection interface across KernelSU/Magisk implementations.
        ZY_ID=""; ZY_NAME=""; ZY_RANK=9
        for mp in "${ZYGISK_MODULES_ROOT:-/data/adb/modules}"/*/module.prop; do
            [ -f "$mp" ] || continue
            ZY_DIR=${mp%/module.prop}
            [ -e "$ZY_DIR/disable" ] && continue
            [ -e "$ZY_DIR/remove" ] && continue
            mid=$(sed -n 's/^id=//p' "$mp" | head -n 1 | tr -d '\r')
            case "$mid" in
                zygisksu) rank=0 ;;
                zygisk_next) rank=1 ;;
                zygisknext) rank=2 ;;
                *) continue ;;
            esac
            [ "$rank" -lt "$ZY_RANK" ] || continue
            ZY_RANK=$rank
            ZY_ID=$mid
            ZY_NAME=$(sed -n 's/^name=//p' "$mp" | head -n 1 | tr -d '\r')
            [ -n "$ZY_NAME" ] || ZY_NAME=$ZY_ID
        done
        if [ -n "$ZY_ID" ]; then
            echo "zygisk=1"
            echo "zygisk_name=$ZY_NAME"
        else
            echo "zygisk=0"
            echo "zygisk_name="
        fi
        echo "cman=$(sget CMAN)"; echo "cbr=$(sget CBR)"; echo "cmod=$(sget CMOD)"; echo "cdev=$(sget CDEV)"; echo "cmkt=$(sget CMKT)"
        rows_uniq "$SCAPPS" | while IFS='|' read -r _pkg _man _br _mod _dev _mkt; do
            _inst=0; pm path "$_pkg" >/dev/null 2>&1 && _inst=1
            echo "appcustom=$_pkg|$_man|$_br|$_mod|$_dev|$_mkt|$_inst"
        done
        # FIX23: app dengan profil preset. Kirim model + status tersimpan di config.toml.
        # Fields: pkg|id|manufacturer|model|marketname|config_active|installed|profile_ok
        rows_uniq "$SAPPS" | while IFS='|' read -r pkg id; do
            [ -n "$pkg" ] || continue
            if [ "$id" = custom ] && awk -F'|' -v p="$pkg" '$1 == p { f = 1 } END { exit !f }' "$SCAPPS" 2>/dev/null; then
                continue   # listed above as appcustom
            fi
            _pok=1
            profile "$id" "$pkg" || { _pok=0; MAN=""; MOD=""; MKT=""; }
            ST=0; cfg_has_pkg "$pkg" && ST=1
            _inst=0; pm path "$pkg" >/dev/null 2>&1 && _inst=1
            echo "appprofile=$pkg|$id|$MAN|$MOD|$MKT|$ST|$_inst|$_pok"
        done
        ;;
    *)
        echo "usage: spoof.sh add PKG PROFIL | del PKG | sync | list | restart PKG | setcustom MAN BR MOD DEV MKT | display_snapshot | display_status | display_restore"
        ;;
esac
