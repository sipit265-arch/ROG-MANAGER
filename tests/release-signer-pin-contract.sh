#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUNNER="$ROOT/scripts/build.sh"
PIN="088927c763447ebbbefd7b86690db0a74850cfa1f24a43e22d1dd3a3e2b2f67b"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
ok pinned_certificate_present "$(grep -Fq "EXPECTED_SIGNER_SHA256=\"$PIN\"" "$RUNNER" && echo yes || echo no)" yes
ok no_historical_zip_dependency "$(grep -Ec 'BETA-0\.6\.zip|BASE=|unzip -p \"\$BASE' "$RUNNER" || true)" 0
ok output_directory_is_first_argument "$(grep -Fq 'OUTDIR="${1:-/sdcard/Download}"' "$RUNNER" && echo yes || echo no)" yes
ok new_apk_signer_is_checked "$(grep -Fq 'CERT=' "$RUNNER" && grep -Fq 'EXPECTED_SIGNER_SHA256' "$RUNNER" && echo yes || echo no)" yes
bash -n "$RUNNER"
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]

