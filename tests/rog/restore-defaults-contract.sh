#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MODE="$ROOT/app/src/main/assets/payload/rog/mode.sh"
PRESET="$ROOT/app/src/main/assets/payload/rog/preset.sh"
HELPER="$ROOT/app/src/main/assets/payload/rog/restore_defaults.sh"
UN="$ROOT/aio-template/uninstall.sh"
REC="$ROOT/aio-template/fc-recovery.sh"
SERVICE="$ROOT/aio-template/service.sh"
INSTALL="$ROOT/app/src/main/assets/payload/install-root.sh"
PASS=0; FAIL=0
ck(){ local n="$1"; shift; if "$@"; then echo "PASS $n"; PASS=$((PASS+1)); else echo "FAIL $n"; FAIL=$((FAIL+1)); fi; }
ck mode_sources_restore_helper grep -Fq 'restore_defaults.sh' "$MODE"
ck mode_captures_cpu_gpu_baseline grep -Fq 'tuning.sh" snapshot' "$MODE"
ck mode_fails_closed_on_snapshot_failure grep -Fq 'rom_baseline_snapshot_failed' "$MODE"
ck mode_writes_are_journaled grep -Fq 'rog_track_before' "$MODE"
ck preset_sources_restore_helper grep -Fq 'restore_defaults.sh' "$PRESET"
ck preset_non_cpu_gpu_writes_are_journaled grep -Fq 'rog_track_before' "$PRESET"
ck restore_helper_uses_per_boot_ledger grep -Fq 'owned_nodes.tsv' "$HELPER"
ck restore_helper_preserves_external_changes grep -Fq 'external_changes_preserved' "$HELPER"
ck restore_helper_special_cases_scheduler grep -Fq 'queue/scheduler' "$HELPER"
if [ -d "$ROOT/aio-template" ]; then
  ck aio_uninstall_restores_cpu_gpu_baseline grep -Fq 'ROG_MODE_BASELINE_RESTORE_OK' "$UN"
  ck aio_uninstall_restores_other_mode_nodes grep -Fq 'ROG_MODE_DEFAULTS_RESTORE_OK' "$UN"
  ck recovery_restores_cpu_gpu_baseline grep -Fq 'RECOVERY_ROG_MODE_BASELINE_RESTORE_VERIFIED' "$REC"
  ck recovery_restores_other_mode_nodes grep -Fq 'RECOVERY_ROG_MODE_DEFAULTS_RESTORE_VERIFIED' "$REC"
  ck aio_stages_restore_helper grep -Fq 'rog/restore_defaults.sh' "$SERVICE"
fi
ck standalone_installer_copies_restore_helper grep -Fq 'restore_defaults.sh' "$INSTALL"
printf 'ROG_RESTORE_DEFAULTS_CONTRACT: %d PASS / %d FAIL\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
