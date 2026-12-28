#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PRESET="$ROOT/app/src/main/assets/payload/rog/preset.sh"
MODE="$ROOT/app/src/main/assets/payload/rog/mode.sh"
SPOOF="$ROOT/app/src/main/assets/payload/rog/spoof.sh"
FC="$ROOT/app/src/main/assets/payload/fc/backend.sh"
SERVICE="$ROOT/app/src/main/assets/payload/fc/service.sh"
pass=0; fail=0
ok(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
ok no_mid_transaction_cpu_lock '! grep -q "rog_lock_node" "$PRESET"'
ok cpu_kernel_clamp_limited 'grep -q "kernel-clamped-to-valid-OPP" "$PRESET"'
ok all_cpu_policies_required 'grep -q "_cpu_ok.*_cpu_total" "$PRESET"'
ok whole_transaction_rollback 'grep -q "rollback_all.*_snap" "$PRESET"'
ok mode_lock_traps_exit_and_signals 'grep -q "trap.*cleanup_mode_lock.*EXIT" "$MODE" && grep -q "cleanup_mode_lock; exit 143" "$MODE"'
ok cpu_gpu_spoof_removed '[ ! -e "$ROOT/app/src/main/assets/payload/rog/cpu_gpu_spoof.sh" ]'
ok device_faker_preserved '[ -f "$SPOOF" ]'
ok fc_busybox_toybox_path 'grep -q "FC_BB=/data/adb/ksu/bin/busybox" "$FC" && grep -q "unset LD_LIBRARY_PATH" "$FC" && grep -q "unset LD_LIBRARY_PATH" "$SERVICE"'
ok fc_payload_bumped 'grep -q "FC_PAYLOAD_VERSION=42" "$SERVICE"'
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
