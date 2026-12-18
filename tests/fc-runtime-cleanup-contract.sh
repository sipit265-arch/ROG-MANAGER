#!/system/bin/sh
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
B="$ROOT/app/src/main/assets/payload/fc/backend.sh"
U="$ROOT/aio-template/uninstall.sh"
R="$ROOT/aio-template/fc-recovery.sh"
P="$ROOT/scripts/package-aio.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
ok backend_cleanup_action "$(grep -c '"cleanup_runtime")' "$B")" 1
ok cleanup_checks_all_journals "$(grep -c 'Runtime cleanup blocked: ownership journal remains' "$B")" 1
ok cleanup_checks_daemon_identity "$(grep -c 'Runtime cleanup blocked: FC daemon is still alive' "$B")" 1
ok cleanup_preserves_session "$(grep -c 'Preserve config, session history' "$B")" 1
ok cleanup_removes_stale_pid "$(grep -c 'rm -f.*daemon.pid' "$B")" 1
ok uninstall_invokes_cleanup "$(grep -c 'cleanup_runtime' "$U")" 1
ok recovery_invokes_cleanup "$(grep -c 'cleanup_runtime' "$R")" 1
ok packager_does_not_bundle_vendor_thermal_daemons "$(grep -Ec 'mi_thermald|thermal_factory' "$P" || true)" 0
if grep -q 'while :; do' "$P"; then ok no_fake_thermal_daemon no no; else ok no_fake_thermal_daemon yes yes; fi
for f in "$B" "$U" "$R"; do sh -n "$f"; done
bash -n "$P"
ok shell_syntax ok ok
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
