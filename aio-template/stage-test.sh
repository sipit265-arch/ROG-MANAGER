#!/bin/sh
# Harness: extracts the staging block from the AIO service.sh and runs it against a fake /data/adb.
set -u
NEW=$(cd "$(dirname "$0")/.." && pwd)
AIO="$NEW/aio-template"
PAYLOAD="$NEW/app/src/main/assets/payload"
T=$(mktemp -d)
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
mkdir -p "$T/data/adb/modules/rog_manager" 2>/dev/null
# Extract block between markers, rewrite absolute paths to the sandbox.
sed -n '/^# --- AIO-owned runtime staging/,/^stage_runtime || /p' "$AIO/service.sh" \
 | sed "s#/data/adb#$T/data/adb#g" > "$T/block.sh"
# In the real module the block runs with these variables in scope.
run_block() {
  ( MODDIR="$T/module"; ROOT="$T/data/adb/rog_manager"; LOG="$T/log"
    log(){ echo "$*" >> "$LOG"; }
    export MODDIR ROOT LOG
    . "$T/block.sh" ) ; return $?
}
rm -rf "$T/module"; mkdir -p "$T/module"; cp -a "$PAYLOAD" "$T/module/payload"; cp "$AIO/module.prop" "$T/module/module.prop"
# Test 1: fresh standalone device; a legacy boot hook exists and must be retired.
mkdir -p "$T/data/adb/service.d"; echo '#!/system/bin/sh' > "$T/data/adb/service.d/rogbattery.sh"
run_block; rc=$?
ok fresh_rc "$rc" 0
ok staged_marker "$(cat $T/data/adb/rog_manager/.payload-version)" 50
ok module_id "$(cat $T/data/adb/rog_manager/.aio-module-id)" rog_manager
ok module_version "$(cat $T/data/adb/rog_manager/.aio-module-version)" "$(sed -n 's/^versionCode=//p' "$AIO/module.prop")"
ok backend_synced "$(cmp -s $PAYLOAD/rog/gamed.sh $T/data/adb/rog_manager/rog/gamed.sh && echo yes)" yes
ok net_switcher_staged "$(cmp -s $PAYLOAD/rog/net_switcher.sh $T/data/adb/rog_manager/rog/net_switcher.sh && echo yes)" yes
ok fc_backend_synced "$(cmp -s $PAYLOAD/fc/backend.sh $T/data/adb/rog_manager/fc/backend.sh && echo yes)" yes
ok fc_integrity_synced "$(cmp -s $PAYLOAD/fc/integrity.sha256 $T/data/adb/rog_manager/fc/integrity.sha256 && echo yes)" yes
ok tuning_common_staged "$(cmp -s $PAYLOAD/rog/tuning_common.sh $T/data/adb/rog_manager/rog/tuning_common.sh && echo yes)" yes
ok tuning_engine_staged "$(cmp -s $PAYLOAD/rog/tuning_engine.sh $T/data/adb/rog_manager/rog/tuning_engine.sh && echo yes)" yes
ok app_freezer_helper_staged "$(cmp -s $PAYLOAD/rog/app_freezer.sh $T/data/adb/rog_manager/rog/app_freezer.sh && echo yes)" yes
ok restore_defaults_helper_staged "$(cmp -s $PAYLOAD/rog/restore_defaults.sh $T/data/adb/rog_manager/rog/restore_defaults.sh && echo yes)" yes
ok gamed_is_canonical_loop "$(grep -c 'uninstalling' $T/data/adb/rog_manager/rog/gamed.sh)" "$(grep -c 'uninstalling' $PAYLOAD/rog/gamed.sh)"
ok hook_retired "$([ -e $T/data/adb/service.d/rogbattery.sh ] && echo present || echo gone)" gone
ok hook_backup_marker "$(cat $T/data/adb/rog_manager/.aio-backup-path 2>/dev/null)" "$(find $T/data/adb/rog_manager-backups -path '*/service.d/rogbattery.sh' -print | sed 's#/service.d/rogbattery.sh##' | head -n 1)"
ok hook_backup_file "$(find $T/data/adb/rog_manager-backups -path '*/service.d/rogbattery.sh' -type f | wc -l | tr -d ' ')" 1
ok no_stale_tmp "$(ls $T/data/adb/rog_manager | grep -c tmp || true)" 0
# Test 2: second run must not restage.
run_block; ok idempotent_rc "$?" 0
ok idempotent_log "$(grep -c STAGE_UP_TO_DATE $T/log)" 1
# Test 3: user config survives restaging (not in the payload list).
echo 'custom=keep' > "$T/data/adb/rog_manager/rog/config/spoof_apps.keep"; echo 0 > "$T/data/adb/rog_manager/.payload-version"
run_block; ok config_preserved "$(cat $T/data/adb/rog_manager/rog/config/spoof_apps.keep)" 'custom=keep'
ok restaged "$(cat $T/data/adb/rog_manager/.payload-version)" 50
ok backup_created "$(ls -d $T/data/adb/rog_manager-backups/aio-stage-50-* 2>/dev/null | wc -l | tr -d " ")" 2
# Test 3b: a legacy predecessor stage marker must re-trigger staging on devices that carry ANY older/other marker.
for old in 49 47 46 45 44 42 37 35 34 32 31 28 27 0; do
  echo "$old" > "$T/data/adb/rog_manager/.payload-version"; : > "$T/log"
  run_block
  ok "restage_from_$old" "$(cat $T/data/adb/rog_manager/.payload-version)" 50
  ok "restage_from_${old}_logged" "$(grep -c 'STAGED version=50' $T/log)" 1
done
: > "$T/log"; run_block
ok marker_50_is_up_to_date "$(grep -c 'STAGE_UP_TO_DATE version=50' $T/log)" 1
# Test 4: missing payload file must fail closed and not touch the marker.
rm -f "$T/module/payload/rog/net_switcher.sh"; echo 0 > "$T/data/adb/rog_manager/.payload-version"
run_block; rc=$?
ok missing_net_switcher_rc "$([ $rc -ne 0 ] && echo nonzero || echo zero)" nonzero
ok missing_net_switcher_marker "$(cat $T/data/adb/rog_manager/.payload-version)" 0
ok missing_net_switcher_logged "$(grep -c 'payload_missing:rog/net_switcher.sh' $T/log)" 1
cp "$PAYLOAD/rog/net_switcher.sh" "$T/module/payload/rog/net_switcher.sh"
rm -f "$T/module/payload/fc/service.sh"; echo 0 > "$T/data/adb/rog_manager/.payload-version"
run_block; rc=$?
ok missing_payload_rc "$([ $rc -ne 0 ] && echo nonzero || echo zero)" nonzero
ok missing_payload_marker "$(cat $T/data/adb/rog_manager/.payload-version)" 0
ok missing_payload_logged "$(grep -c 'payload_missing:fc/service.sh' $T/log)" 1
rm -f "$T/module/payload/rog/restore_defaults.sh"; cp "$PAYLOAD/fc/service.sh" "$T/module/payload/fc/service.sh"; echo 0 > "$T/data/adb/rog_manager/.payload-version"
run_block; rc=$?
ok missing_restore_defaults_rc "$([ $rc -ne 0 ] && echo nonzero || echo zero)" nonzero
ok missing_restore_defaults_logged "$(grep -c "payload_missing:rog/restore_defaults.sh" $T/log)" 1
# The merged Toast implementation belongs to the main APK; AIO must not mount a helper APK.
ok no_helper_system_apk "$(find "$AIO" -path '*ROGToastHelper*' -o -path '*rogtoast*' | wc -l | tr -d ' ')" 0
echo "passed=$PASS failed=$FAIL"
rm -rf "$T"
[ "$FAIL" -eq 0 ]
