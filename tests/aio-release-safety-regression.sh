#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
SERVICE="$ROOT/aio-template/service.sh"
PKG="$ROOT/scripts/package-aio.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
# Runtime APK installation must never weaken SELinux policy.
if grep -Eq 'ksud[[:space:]]+sepolicy[[:space:]]+patch|sepolicy[[:space:]]+patch' "$SERVICE"; then v=yes; else v=no; fi
ok no_sepolicy_patch_fallback "$v" no
ok single_pm_install_attempt "$(sed -n '/^run_pm_install()/,/^}/p' "$SERVICE" | grep -c '/system/bin/pm install -r')" 1
# The AIO is built from current source and must not bundle vendor thermal daemons.
if grep -Eq 'sleep[[:space:]]+86400|while[[:space:]]+true.*sleep' "$PKG"; then v=yes; else v=no; fi
ok no_fake_thermal_daemons "$v" no
ok no_vendor_thermal_daemon_payload "$(grep -Ec 'mi_thermald|thermal_factory|thermal-engine' "$PKG" || true)" 0
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
