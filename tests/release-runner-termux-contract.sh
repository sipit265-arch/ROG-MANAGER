#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUNNER="$ROOT/scripts/build.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
bash -n "$RUNNER"
ok live_output_logged "$(grep -Fq 'tee -a "$LOG"' "$RUNNER" && echo yes || echo no)" yes
ok real_exit_code_preserved "$(grep -Fq 'BUILD_EXIT_CODE=$RC' "$RUNNER" && echo yes || echo no)" yes
ok clipboard_uses_command_substitution "$(grep -Fq 'termux-clipboard-set "$(cat "$REPORT")"' "$RUNNER" && echo yes || echo no)" yes
ok clipboard_readback_saved_for_verification "$(grep -Fq 'termux-clipboard-get > "$VERIFY"' "$RUNNER" && echo yes || echo no)" yes
ok clipboard_verified_byte_for_byte "$(grep -Fq 'cmp -s "$REPORT" "$VERIFY"' "$RUNNER" && echo yes || echo no)" yes
ok legacy_stdin_clipboard_method_absent "$(grep -Fq 'termux-clipboard-set < "$REPORT"' "$RUNNER" && echo yes || echo no)" no
ok release_log_has_unique_timestamp "$(grep -Fq 'ROG-BETA1.0-BUILD-' "$RUNNER" && echo yes || echo no)" yes
ok existing_log_not_overwritten "$(grep -Fq 'mktemp "$LOG_DIR/ROG-BETA1.0-BUILD-' "$RUNNER" && echo yes || echo no)" yes
ok successful_release_log_preserved "$(grep -Fq 'LOG=$LOG' "$RUNNER" && echo yes || echo no)" yes
ok final_artifacts_not_overwritten "$(grep -Fq '[ ! -e "$OUTAPK" ]' "$RUNNER" && grep -Fq '[ ! -e "$OUTAIO" ]' "$RUNNER" && grep -Fq 'mv -n "$STAGED_APK" "$OUTAPK"' "$RUNNER" && echo yes || echo no)" yes
ok short_report_generated "$(grep -Fq 'SHORT REPORT' "$RUNNER" && grep -Fq 'REPORT=$REPORT' "$RUNNER" && echo yes || echo no)" yes
ok default_release_log_directory "$(grep -Fq 'LOG_DIR="${2:-$HOME/ROG-RELEASE-LOGS}"' "$RUNNER" && echo yes || echo no)" yes
ok apk_staged_before_packaging "$(awk '/cp "\$APK" "\$STAGED_APK"/{c=NR} /package-aio.sh/{p=NR} END{if(c && p>c) print "yes"; else print "no"}' "$RUNNER")" yes
ok final_apk_publish_after_packaging "$(awk '/package-aio.sh/{p=NR} /mv -n "\$STAGED_APK" "\$OUTAPK"/{m=NR} END{if(p && m>p) print "yes"; else print "no"}' "$RUNNER")" yes
ok beta10_identity_present "$(grep -Fq '[ "$CODE" = "$APK_VERSION_CODE" ]' "$RUNNER" && grep -Fq '[ "$NAME" = "$VERSION_NAME" ]' "$RUNNER" && echo yes || echo no)" yes
ok release_runner_runs_mode_sync_contract "$(grep -Fq 'bash tests/ui/mode-sync-contract.sh' "$RUNNER" && echo yes || echo no)" yes
# Every test script the release runner invokes must exist (a missing path aborts the build under set -e).
_missing=""
for _t in $(grep -oE '(tests)/[A-Za-z0-9_./-]+\.(sh|py)' "$RUNNER" | sort -u); do [ -f "$ROOT/$_t" ] || _missing="$_missing $_t"; done
ok runner_referenced_tests_exist "${_missing:-none}" none
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
