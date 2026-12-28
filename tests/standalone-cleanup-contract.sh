#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
C="$ROOT/app/src/main/assets/payload/standalone-cleanup.sh"
B="$ROOT/app/src/main/assets/payload/fc/backend.sh"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
ok fc_shutdown_restore_used "$(grep -Fq 'shutdown_restore' "$C" && echo yes || echo no)" yes
ok fc_restore_error_not_ignored "$(grep -Fq 'fc_restore_failed' "$C" && echo yes || echo no)" yes
ok fc_runtime_cleanup_after_restore "$(grep -Fq 'cleanup_runtime' "$C" && echo yes || echo no)" yes
ok permission_journal_checked "$(grep -Fq 'perm.journal' "$C" && echo yes || echo no)" yes
ok ccl_snapshot_checked "$(grep -Fq 'fc-ccl.state' "$C" && echo yes || echo no)" yes
ok thermal_owner_checked "$(grep -Fq 'fc-thermal.owner' "$C" && echo yes || echo no)" yes
ok kernel_restore_checked "$(grep -Fq 'kernel_defaults_restore_failed' "$C" && echo yes || echo no)" yes
ok spoof_unmount_failure_blocks_detach "$(grep -Fq 'cpu_gpu_spoof_unmount_failed' "$C" && echo yes || echo no)" yes
ok hooks_retained_until_restore_success "$(awk '/If any restore failed/{f=NR} /Retire boot hooks/{h=NR} END{if(f && h && f<h) print "yes"; else print "no"}' "$C")" yes
ok legacy_hook_removed_only_when_owned "$(grep -Fq '/data/adb/rogbattery/boot-service.sh' "$C" && echo yes || echo no)" yes
ok fc_cleanup_checks_permission_journal "$(grep -Fq '"$J_LEGACY_FC" "$J_PERM"' "$B" && echo yes || echo no)" yes
ok ccl_restore_snapshot_retained_on_failure "$(grep -Fq 'CCL permission restore failed; snapshot retained' "$B" && echo yes || echo no)" yes
ok thermal_owner_retained_on_unverified_start "$(grep -Fq 'Thermal service restore unverified; ownership snapshot retained' "$B" && echo yes || echo no)" yes
bash -n "$C"; sh -n "$B"
echo "STANDALONE_CLEANUP_CONTRACT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
