#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
AIO="$ROOT/aio-template/service.sh"
UN="$ROOT/aio-template/uninstall.sh"
REC="$ROOT/aio-template/fc-recovery.sh"
INS="$ROOT/app/src/main/assets/payload/install-root.sh"
ROG="$ROOT/app/src/main/assets/payload/rog/service.sh"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok aio_stages_backend "$(grep -c 'rog/net_switcher.sh' "$AIO")" 1
ok aio_stage_version "$(sed -n 's/^STAGE_VERSION=//p' "$AIO")" 50
ok standalone_validates_backend "$(grep -c 'net_switcher.sh' "$INS")" 2
ok standalone_copies_backend "$(grep -c 'net_switcher.sh' "$INS")" 2
ok standalone_payload_version "$(sed -n 's/^VERSION=//p' "$INS")" 001
ok boot_restores_saved_rules "$(grep -c 'NET_SWITCHER_BOOT_RESTORE' "$ROG")" 3
ok uninstall_cleans_backend "$(grep -c 'NET_BACKEND=.*net_switcher.sh' "$UN")" 2
ok uninstall_defers_on_cleanup_failure "$(grep -c 'UNINSTALL_DEFERRED net_switcher_cleanup_incomplete' "$UN")" 2
ok recovery_retries_cleanup "$(grep -c 'net_switcher.sh.*cleanup' "$REC")" 1
ok recovery_fails_closed "$(grep -c 'RECOVERY_NET_SWITCHER_CLEANUP_FAILED' "$REC")" 2
ok state_snapshot_prepares_before_mutation "$(grep -c 'state_prepare ||' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 3
ok state_commit_is_atomic "$(grep -c 'mv -f "$NEW_STATE" "$STATE"' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 1
ok state_commit_readback_verified "$(grep -c 'state_same "$STATE" "$EXPECTED_STATE"' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 1
ok state_snapshot_byte_check "$(grep -c 'wc -c' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 3
ok xtables_wait_mutation_guard "$(grep -c 'xtables_wait_unavailable_mutation_denied' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 1
ok xtables_wait_wrapper "$(grep -c '"$_fw_bin" -w 5' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 1
ok boot_id_lock_marker "$(grep -c '/boot_id' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 9
ok boot_id_source_default "$(grep -c '^BOOT_ID_FILE="${ROG_NETSWITCH_BOOT_ID_FILE:-/proc/sys/kernel/random/boot_id}"$' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 1
ok boot_id_source_used_by_both_reads "$(grep -c 'cat "$BOOT_ID_FILE"' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh")" 2
ok no_cached_ready_stamp "$(grep -c '\.ready_' "$ROOT/app/src/main/assets/payload/rog/net_switcher.sh" || true)" 0
ok backend_harness_uses_unique_mktemp "$(grep -c 'mktemp -d.*rog-net-test' "$ROOT/tests/net-switcher-backend-test.sh")" 1
ok backend_harness_no_pid_temp_collision "$(grep -c 'rog-net-test-\$\$' "$ROOT/tests/net-switcher-backend-test.sh" || true)" 0
for f in "$AIO" "$UN" "$REC" "$INS" "$ROG"; do sh -n "$f"; done
ok shell_syntax yes yes
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
