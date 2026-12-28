#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-ultimatum-guard.XXXXXX")
trap 'rm -rf "$T"' EXIT INT TERM
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }

# Mode engine must fail before loading runtime state or writing CPU/GPU sysfs.
mkdir -p "$T/ultimatum"
if ROG_ULTIMATUM_MODULE_DIR="$T/ultimatum" sh "$ROOT/app/src/main/assets/payload/rog/mode.sh" gaming > "$T/mode.out" 2>&1; then rc=0; else rc=$?; fi
ok mode_guard_exit_code "$rc" 73
ok mode_guard_message "$(cat "$T/mode.out")" 'ERR|external_tuning_engine_active|ultimatum_engine'

# A disabled module must not be treated as an active conflict (static branch contract).
MODE="$ROOT/app/src/main/assets/payload/rog/mode.sh"
ok mode_guard_honors_disable_marker "$(grep -c 'ULTIMATUM_MOD/disable' "$MODE")" 1
ok mode_guard_honors_remove_marker "$(grep -c 'ULTIMATUM_MOD/remove' "$MODE")" 1

# Standalone boot keeps FC available but holds ROG CPU/GPU daemon while Ultimatum is active.
mkdir -p "$T/root/rog" "$T/root/fc" "$T/ultimatum" "$T/bin"
cat > "$T/bin/getprop" <<'EOF'
#!/bin/sh
echo 1
EOF
chmod 700 "$T/bin/getprop"
cat > "$T/root/rog/service.sh" <<EOF
#!/bin/sh
echo started > "$T/rog-started"
EOF
cat > "$T/root/fc/service.sh" <<EOF
#!/bin/sh
echo started > "$T/fc-started"
EOF
PATH="$T/bin:$PATH" ROG_ROOT="$T/root" ROG_ULTIMATUM_MODULE_DIR="$T/ultimatum" sh "$ROOT/app/src/main/assets/payload/boot-service.sh"
sleep 1
ok standalone_rog_engine_held "$([ -e "$T/rog-started" ] && echo started || echo held)" held
ok standalone_fc_engine_kept "$([ -e "$T/fc-started" ] && echo started || echo missing)" started

# AIO installer refuses an active Ultimatum module before applying permissions.
CUSTOM="$ROOT/aio-template/customize.sh"
if ROG_ULTIMATUM_MODULE_DIR="$T/ultimatum" sh -c 'ui_print(){ :; }; abort(){ exit 42; }; getprop(){ echo arm64-v8a; }; set_perm_recursive(){ :; }; set_perm(){ :; }; . "$1"' sh "$CUSTOM" >/dev/null 2>&1; then rc=0; else rc=$?; fi
ok aio_installer_refuses_active_ultimatum "$rc" 42

# AIO runtime repeats the guard before APK migration and daemon staging.
AIO="$ROOT/aio-template/service.sh"
line_conflict=$(grep -n 'legacy_module_conflict' "$AIO" | head -n1 | cut -d: -f1)
line_worker=$(grep -n 'APK_WORKER_STARTED' "$AIO" | head -n1 | cut -d: -f1)
if [ -n "$line_conflict" ] && [ -n "$line_worker" ] && [ "$line_conflict" -lt "$line_worker" ]; then v=yes; else v=no; fi
ok aio_conflict_preflight_before_apk_worker "$v" yes
ok aio_conflict_list_contains_ultimatum "$(grep -c 'LEGACY_IDS=.*ultimatum_engine' "$AIO")" 1

printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
