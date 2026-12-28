#!/system/bin/sh
# Package migration regression: old package may be removed only after new APK verification.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SV="$ROOT/aio-template/service.sh"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT INT TERM
mkdir -p "$T/bin" "$T/module"
cp "$SV" "$T/service.sh"
awk '/^apk_want\(\)/{p=1} /^# Critical order:/{p=0} p{print}' "$SV" | sed 's#/system/bin/pm#$PM#g' > "$T/functions.sh"
cat > "$T/bin/pm" <<'EOF'
#!/bin/sh
case "$1" in
 path)
   case "$2" in
     android) [ -f "$T/pm-ready" ] ;;
     com.kynos88.rog) [ -f "$T/current.apk" ] && { echo "package:$T/current.apk"; exit 0; } ;;
     com.kynos88.rogbattery) [ -f "$T/legacy.installed" ] ;;
   esac
   exit $?
   ;;
 uninstall)
   echo "$3" >> "$T/uninstalls.log"
   [ "$3" = com.kynos88.rogbattery ] && rm -f "$T/legacy.installed"
   exit 0
   ;;
esac
exit 1
EOF
cat > "$T/bin/dumpsys" <<'EOF'
#!/bin/sh
if [ "$1" = package ] && [ "$2" = com.kynos88.rog ] && [ -f "$T/current.apk" ]; then echo '  versionCode=892 minSdk=26'; exit 0; fi
exit 1
EOF
cat > "$T/bin/pidof" <<'EOF'
#!/bin/sh
[ -f "$T/legacy.active" ]
EOF
chmod 0755 "$T/bin/pm" "$T/bin/dumpsys" "$T/bin/pidof"
export T PATH="$T/bin:$PATH" PM="$T/bin/pm" MODDIR="$T/module" APK="$T/module/rog-manager.apk" LOG="$T/migration.log" CURRENT_PKG=com.kynos88.rog LEGACY_PKG=com.kynos88.rogbattery
printf 'APK migration fixture bytes\n' > "$APK"; echo 892 > "$T/module/rog-manager.versionCode"; : > "$T/legacy.installed"; : > "$T/pm-ready"
# Source only the real functions. Suppress waits so failure paths remain fast and deterministic.
. "$T/functions.sh"
log(){ echo "$*" >> "$LOG"; }
sleep(){ :; }
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
# Missing APK: no old package deletion.
cp "$APK" "$T/good.apk"; rm -f "$APK"
apk_install_worker; rc=$?
ok missing_apk_fails "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok missing_apk_keeps_legacy "$([ -f "$T/legacy.installed" ] && echo yes || echo no)" yes
cp "$T/good.apk" "$APK"
# PackageManager unavailable: no old package deletion.
rm -f "$T/pm-ready"
apk_install_worker; rc=$?
ok pm_not_ready_fails "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok pm_not_ready_keeps_legacy "$([ -f "$T/legacy.installed" ] && echo yes || echo no)" yes
: > "$T/pm-ready"
# Install command fails: old package remains.
run_pm_install(){ return 1; }
apk_install_worker; rc=$?
ok install_failure_fails "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok install_failure_keeps_legacy "$([ -f "$T/legacy.installed" ] && echo yes || echo no)" yes
# Installer claims success but no new package appears: verification blocks cleanup.
run_pm_install(){ return 0; }
apk_install_worker; rc=$?
ok verify_failure_fails "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok verify_failure_keeps_legacy "$([ -f "$T/legacy.installed" ] && echo yes || echo no)" yes
# Valid install creates exact APK; verification requires path + versionCode + SHA-256.
run_pm_install(){ cp "$APK" "$T/current.apk"; return 0; }
apk_install_worker; rc=$?
ok verified_install_succeeds "$rc" 0
ok verified_new_package_exists "$( [ -f "$T/current.apk" ] && echo yes || echo no )" yes
# Active legacy app is not removed even though the new APK is verified.
: > "$T/legacy.active"
legacy_pkg_cleanup; rc=$?
ok active_legacy_cleanup_deferred "$([ "$rc" -ne 0 ] && echo yes || echo no)" yes
ok active_legacy_kept "$([ -f "$T/legacy.installed" ] && echo yes || echo no)" yes
rm -f "$T/legacy.active"
legacy_pkg_cleanup; rc=$?
ok verified_migration_succeeds "$rc" 0
ok legacy_removed_after_verification "$([ -f "$T/legacy.installed" ] && echo present || echo gone)" gone
ok new_package_still_installed "$([ -f "$T/current.apk" ] && echo yes || echo no)" yes
ok idempotent_cleanup "$(wc -l < "$T/uninstalls.log" | tr -d ' ')" 1
# Static orchestration contract: service.sh must gate legacy cleanup behind a successful APK worker.
worker_line=$(grep -n '^  if apk_install_worker; then' "$SV" | cut -d: -f1)
cleanup_line=$(grep -n '^    legacy_pkg_cleanup ||' "$SV" | cut -d: -f1)
ok service_orders_install_before_cleanup "$([ -n "$worker_line" ] && [ -n "$cleanup_line" ] && [ "$worker_line" -lt "$cleanup_line" ] && echo yes || echo no)" yes
ok service_cleanup_requires_verified_new_package "$(sed -n '/^legacy_pkg_cleanup()/,/^}/p' "$SV" | grep -c 'apk_verified')" 1
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
