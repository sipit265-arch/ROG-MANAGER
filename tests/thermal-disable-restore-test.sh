#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
RUNTIME="$TMP/runtime"; BIN="$RUNTIME/.bin"; SYS="$TMP/sys"; mkdir -p "$RUNTIME" "$BIN" "$SYS/class/thermal/thermal_zone0" "$SYS/class/thermal/thermal_zone1" "$SYS/class/thermal/thermal_zone2" "$SYS/class/thermal/thermal_zone3"
printf 'battery\n' > "$SYS/class/thermal/thermal_zone0/type"
printf 'pmic-0-usr\n' > "$SYS/class/thermal/thermal_zone1/type"
printf 'gpuss-0-lowf\n' > "$SYS/class/thermal/thermal_zone2/type"
printf 'skin-therm\n' > "$SYS/class/thermal/thermal_zone3/type"
cp -a "$ROOT/app/src/main/assets/payload/rog/." "$RUNTIME/"
STATE="$TMP/services"
cat > "$BIN/getprop" <<'EOF'
#!/bin/sh
key=${1#init.svc.}
awk -F= -v k="$key" '$1==k {print $2; found=1} END {if (!found) print ""}' "$THERMAL_TEST_SERVICES"
EOF
cat > "$BIN/setprop" <<'EOF'
#!/bin/sh
[ "$1" = ctl.stop ] || [ "$1" = ctl.start ] || exit 2
key="$2"; value=running; [ "$1" = ctl.stop ] && value=stopped
TMPF="$THERMAL_TEST_SERVICES.tmp"
awk -F= -v k="$key" '$1!=k {print}' "$THERMAL_TEST_SERVICES" > "$TMPF"
printf '%s=%s\n' "$key" "$value" >> "$TMPF"
mv "$TMPF" "$THERMAL_TEST_SERVICES"
EOF
chmod +x "$BIN/getprop" "$BIN/setprop"
export PATH="$BIN:$PATH" THERMAL_TEST_SERVICES="$STATE" ROG_MANAGER_RUNTIME="$RUNTIME" ANYMORE_DATA="$TMP/no-legacy" ROG_SYS_ROOT="$SYS"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
run(){ sh "$RUNTIME/backend.sh" "$@"; }
# Normal device snapshot: both Xiaomi daemons and HAL are running.
printf 'mi_thermald=running\nvendor.thermal-engine=running\nvendor.thermal-hal=running\n' > "$STATE"
ok initial_status "$(run thermal_status | sed -n 's/^state=//p')" off
ok zone_total_readonly "$(run thermal_status | sed -n 's/^thermal_zones_total=//p')" 4
ok protected_zone_count "$(run thermal_status | sed -n 's/^thermal_zones_protected=//p')" 2
ok gpu_skin_candidates_readonly "$(run thermal_status | sed -n 's/^thermal_zones_candidates_readonly=//p')" 2
ok enable_result "$(run thermal_set on | cut -d'|' -f1)" OK
ok mi_stopped "$(getprop init.svc.mi_thermald)" stopped
ok engine_stopped "$(getprop init.svc.vendor.thermal-engine)" stopped
ok hal_untouched "$(getprop init.svc.vendor.thermal-hal)" running
# Repeated ON must preserve the original running snapshot.
run thermal_set on >/dev/null
ok original_mi_snapshot "$(sed -n 's/^mi_thermald=//p' "$RUNTIME/config/thermal-services.state")" running
ok restore_result "$(run thermal_set off | cut -d'|' -f1)" OK
ok mi_restored "$(getprop init.svc.mi_thermald)" running
ok engine_restored "$(getprop init.svc.vendor.thermal-engine)" running
ok state_cleared "$( [ -e "$RUNTIME/config/thermal-services.state" ] && echo yes || echo no )" no
# Preserve an originally stopped service; restore only the originally running one.
printf 'mi_thermald=stopped\nvendor.thermal-engine=running\nvendor.thermal-hal=running\n' > "$STATE"
run thermal_set on >/dev/null
run thermal_set off >/dev/null
ok originally_stopped_remains_stopped "$(getprop init.svc.mi_thermald)" stopped
ok originally_running_restored "$(getprop init.svc.vendor.thermal-engine)" running
# OFF without a snapshot is a no-op and must not start a daemon.
printf 'mi_thermald=stopped\nvendor.thermal-engine=stopped\nvendor.thermal-hal=running\n' > "$STATE"
ok off_without_snapshot "$(run thermal_set off | cut -d'|' -f1)" OK
ok no_speculative_start "$(getprop init.svc.mi_thermald)" stopped
# Transitional init states fail closed before a snapshot is committed.
printf 'mi_thermald=starting\nvendor.thermal-engine=running\nvendor.thermal-hal=running\n' > "$STATE"
ok transitional_state_rejected "$(run thermal_set on | cut -d'|' -f1)" ERR
ok transitional_snapshot_not_saved "$( [ -e "$RUNTIME/config/thermal-services.state" ] && echo yes || echo no )" no
ok transitional_engine_untouched "$(getprop init.svc.vendor.thermal-engine)" running
# Invalid snapshot fails closed and does not start anything.
printf 'mi_thermald=maybe\nvendor.thermal-engine=running\n' > "$RUNTIME/config/thermal-services.state"
printf 'mi_thermald=stopped\nvendor.thermal-engine=stopped\nvendor.thermal-hal=running\n' > "$STATE"
ok invalid_snapshot_rejected "$(run thermal_set off | cut -d'|' -f1)" ERR
ok invalid_snapshot_on_rejected "$(run thermal_set on | cut -d'|' -f1)" ERR
ok invalid_snapshot_no_start "$(getprop init.svc.vendor.thermal-engine)" stopped
# HAL and thermal zone/cooling state are not part of the service control path.
if grep -Eq 'thermal_zone|cooling_device|vendor\.thermal-hal|ctl\.(start|stop).*thermal-hal' "$RUNTIME/backend.sh"; then
  # HAL may appear in status output only; reject any mutation primitive involving it.
  if grep -Eq 'setprop ctl\.(start|stop) vendor\.thermal-hal|echo .*thermal_zone|echo .*cooling_device' "$RUNTIME/backend.sh"; then ng=1; else ng=0; fi
else ng=0; fi
ok no_kernel_or_hal_mutation "$ng" 0
SERVICE="$ROOT/app/src/main/assets/payload/rog/service.sh"
UNINSTALL="$ROOT/aio-template/uninstall.sh"
RECOVERY="$ROOT/aio-template/fc-recovery.sh"
ok boot_reapplies_persisted_toggle "$(grep -c 'thermal_set on' "$SERVICE")" 1
ok uninstall_restores_before_defer "$(grep -c 'thermal_set off' "$UNINSTALL")" 1
ok recovery_retries_thermal_restore "$(grep -c 'thermal_set off' "$RECOVERY")" 1
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
ok native_ui_toggle_present "$(grep -Fc 'DISABLE THERMAL' "$MAIN")" 1
ok native_backend_set_route "$(grep -Fc 'rog_thermal_set' "$MAIN")" 3
ok backend_status_route "$(grep -Fc 'rog_thermal_status' "$MAIN")" 2
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
