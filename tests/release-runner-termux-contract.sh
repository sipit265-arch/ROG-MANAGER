#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUNNER="$ROOT/scripts/build.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
bash -n "$RUNNER"
ok canonical_download_keystore_path "$(grep -Fq 'KEY_DIR="/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY"' "$RUNNER" && echo yes || echo no)" yes
ok canonical_password_file "$(grep -Fq 'PASSFILE="$KEY_DIR/password"' "$RUNNER" && echo yes || echo no)" yes
ok fixed_release_alias "$(grep -Fq 'KEY_ALIAS="rogmanager_release"' "$RUNNER" && echo yes || echo no)" yes
ok legacy_config_key_not_selected "$(grep -Fq 'DEFAULT_KEY_DIR="$HOME/.config/rog-manager"' "$RUNNER" && echo yes || echo no)" no
ok keytool_preflight_before_gradle "$(awk '/-exportcert/{k=NR} /run_logged gradle --no-daemon :app:assembleRelease/{g=NR} END{if(k && g && k<g) print "yes"; else print "no"}' "$RUNNER")" yes
ok certificate_pin_checked_before_gradle "$(awk '/KEYSTORE_PIN_VERIFY=PASS/{k=NR} /run_logged gradle --no-daemon :app:assembleRelease/{g=NR} END{if(k && g && k<g) print "yes"; else print "no"}' "$RUNNER")" yes
ok expected_signer_pinned "$(grep -Fq 'EXPECTED_SIGNER_SHA256="2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea"' "$RUNNER" && echo yes || echo no)" yes
ok final_apk_signer_checked "$(grep -Fq 'ACTUAL_SIGNER_SHA256=$CERT' "$RUNNER" && grep -Fq '[ "$CERT" = "$EXPECTED_SIGNER_SHA256" ]' "$RUNNER" && echo yes || echo no)" yes
ok live_gradle_output "$(grep -Fq 'tee -a "$LOG"' "$RUNNER" && echo yes || echo no)" yes
ok clipboard_uses_stdin "$(grep -Fq 'termux-clipboard-set < "$LOG"' "$RUNNER" && echo yes || echo no)" yes
ok clipboard_byte_verification "$(grep -Fq 'termux-clipboard-get | cmp -s - "$LOG"' "$RUNNER" && echo yes || echo no)" yes
ok report_path_and_size "$(grep -Fq 'REPORT=$LOG' "$RUNNER" && grep -Fq 'REPORT_BYTES=' "$RUNNER" && echo yes || echo no)" yes
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
