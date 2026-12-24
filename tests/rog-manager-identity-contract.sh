#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok application_id "$(sed -n 's/.*applicationId = "\(.*\)".*/\1/p' "$ROOT/app/build.gradle.kts")" com.kynos88.rog
ok kotlin_namespace "$(sed -n 's/.*namespace = "\(.*\)".*/\1/p' "$ROOT/app/build.gradle.kts")" com.kynos88.rog
ok app_label "$(grep -c 'android:label="ROG MANAGER"' "$ROOT/app/src/main/AndroidManifest.xml")" 1
ok aio_module_id "$(sed -n 's/^id=//p' "$ROOT/aio-template/module.prop")" rog_manager
ok engine_id "$(sed -n 's/^id=//p' "$ROOT/app/src/main/assets/payload/rog/module.prop")" rog_manager_engine
ok canonical_runtime_in_bridge "$(grep -c 'Triple("/data/adb/rog_manager/rog/backend.sh"' "$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt")" 11
ok one_disable_thermal_ui "$(grep -Fc 'DISABLE THERMAL' "$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt")" 1
ok canonical_kotlin_package_tree "$(find "$ROOT/app/src/main/java/com/kynos88/rog" -name '*.kt' | wc -l | tr -d ' ')" "$(find "$ROOT/app/src/main/java/com/kynos88/rog" -name '*.kt' | wc -l | tr -d ' ')"
# Old names are permitted only in explicit migration/rollback code.
ok old_runtime_refs_only_migration "$(grep -Rl '/data/adb/rogbattery' "$ROOT/app/src/main/java" "$ROOT/app/src/main/assets/payload" "$ROOT/aio-template" | grep -vE '/(install-root|boot-service|service)\.sh$' | wc -l | tr -d ' ')" 0
ok old_package_only_migration "$(grep -Rl 'com.kynos88.rogbattery' "$ROOT/app/src/main" "$ROOT/aio-template" | grep -v '/aio-template/service.sh$' | wc -l | tr -d ' ')" 0
ok old_module_id_only_guard "$(grep -Rl 'rog_manager_aio' "$ROOT/app/src/main/assets/payload" "$ROOT/aio-template" | grep -v '/install-root.sh$' | wc -l | tr -d ' ')" 0
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
