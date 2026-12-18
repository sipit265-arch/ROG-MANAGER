#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
P="$ROOT/scripts/package-aio.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
ok two_argument_usage "$(grep -Fq '<beta1.0.apk> <output.zip>' "$P" && echo yes)" yes
ok no_old_aio_base_dependency "$(grep -Ec 'BASE=|unzip .*BASE|base-aio\.zip' "$P" || true)" 0
ok current_template_is_used "$(grep -Fq 'TEMPLATE="$ROOT/aio-template"' "$P" && echo yes)" yes
ok current_payload_replaces_whole_tree "$(grep -Fq 'cp -a "$SRC/rog" "$WORK/payload/rog"' "$P" && grep -Fq 'cp -a "$SRC/fc" "$WORK/payload/fc"' "$P" && echo yes)" yes
ok source_zygisk_copied_to_root "$(grep -Fq '"$WORK/zygisk/arm64-v8a.so"' "$P" && echo yes)" yes
ok source_fc_integrity_verified "$(grep -Fq 'sha256sum -c integrity.sha256' "$P" && echo yes)" yes
ok apk_payload_byte_pairing "$(grep -Fq 'APK payload differs from source' "$P" && echo yes)" yes
ok no_vendor_thermal_daemon_injection "$(grep -Ec 'mi_thermald|thermal_factory|thermal-engine' "$P" || true)" 0
bash -n "$P"
ok source_symlinks_preserved "$(grep -Fq 'zip -qr -X -y "$STAGED_OUT" .' "$P" && echo yes)" yes
ok refuse_existing_output "$(grep -Fq '[ ! -e "$OUT" ]' "$P" && ! grep -Fq 'rm -f "$OUT"' "$P" && echo yes)" yes
ok validate_before_publish "$(grep -Fq 'unzip -tq "$STAGED_OUT"' "$P" && grep -Fq 'mv -n "$STAGED_OUT" "$OUT"' "$P" && echo yes)" yes
ok packager_shell_syntax yes yes
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
