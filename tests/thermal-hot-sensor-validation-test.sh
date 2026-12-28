#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
awk '/^thermal_hot\(\) \{/ {p=1} p {print} p && /^}/ {exit}' "$ROOT/app/src/main/assets/payload/rog/tuning.sh" > "$TMP/fn.sh"
cat >> "$TMP/fn.sh" <<'EOF'
rd(){ [ -r "$1" ] && { IFS= read -r v < "$1"; printf '%s' "$v"; }; }
EOF
. "$TMP/fn.sh"
SYS="$TMP/sys"; export SYS
zone(){ d="$SYS/class/thermal/thermal_zone$1"; mkdir -p "$d"; printf '%s\n' "$2" > "$d/type"; printf '%s\n' "$3" > "$d/temp"; printf '%s\n' "$4" > "$d/mode"; }
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
zone 0 soc 274000 disabled
zone 1 cpu-0-0-usr 47800 enabled
if thermal_hot; then v=yes; else v=no; fi
ok disabled_soc_sentinel_ignored "$v" no
zone 2 gpuss-0-lowf 72000 enabled
if thermal_hot; then v=yes; else v=no; fi
ok enabled_gpu_lowf_hot_detected "$v" yes
printf '274000\n' > "$SYS/class/thermal/thermal_zone2/temp"
if thermal_hot; then v=yes; else v=no; fi
ok out_of_range_sentinel_ignored "$v" no
zone 3 cpu-0-1-usr 70000 disabled
if thermal_hot; then v=yes; else v=no; fi
ok disabled_cpu_sensor_ignored "$v" no
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
