#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ACT="$ROOT/app/src/main/java/com/kynos88/rog/AppFreezeActivity.kt"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
MAN="$ROOT/app/src/main/AndroidManifest.xml"
pass=0; fail=0
check() { local name="$1"; shift; if "$@"; then printf 'PASS: %s\n' "$name"; pass=$((pass+1)); else printf 'FAIL: %s\n' "$name"; fail=$((fail+1)); fi; }
has() { grep -Fq -- "$2" "$1"; }
check 'App freezer activity exists' test -s "$ACT"
check 'Activity registered non-exported' grep -Fq 'android:name=".AppFreezeActivity" android:exported="false"' "$MAN"
check 'ROG tab exposes App Freezer action' grep -Fq '"APP FREEZER"' "$MAIN"
check 'ROG action launches native activity' grep -Fq 'AppFreezeActivity::class.java' "$MAIN"
CACHE="$ROOT/app/src/main/java/com/kynos88/rog/AppListCache.kt"
check 'Installed apps are enumerated' bash -c "grep -Fq 'AppListCache.get(this)' '$ACT' && grep -Fq 'getInstalledApplications(0)' '$CACHE'"
check 'Root permission is verified' grep -Fq 'rootOut.contains("uid=0")' "$ACT"
check 'Package state and persistent ledger must be readable before actions' grep -Fq 'canManage = rootOk && stateCode == 0 && ownedCode == 0' "$ACT"
check 'Freeze delegates to persistent root ledger helper' grep -Fq 'app_freezer.sh $action' "$ACT"
HELPER="$ROOT/app/src/main/assets/payload/rog/app_freezer.sh"
check 'Persistent App Freezer helper exists' test -s "$HELPER"
check 'Helper freezes Android user 0' grep -Fq 'disable-user --user 0' "$HELPER"
check 'Helper force-stops selected app' grep -Fq 'force-stop --user 0' "$HELPER"
check 'Helper restores same Android user' grep -Fq 'enable --user 0' "$HELPER"
check 'Frozen state is verified after command' grep -Fq 'list packages -d --user 0' "$HELPER"
check 'ROG ownership ledger is persistent under runtime directory' grep -Fq 'app_freezer_owned.list' "$HELPER"
check 'AIO uninstall restores owned frozen apps' grep -Fq 'APP_FREEZER_RESTORE_OK' "$ROOT/aio-template/uninstall.sh"
check 'Boot recovery restores owned frozen apps' grep -Fq 'RECOVERY_APP_FREEZER_RESTORE_VERIFIED' "$ROOT/aio-template/fc-recovery.sh"
check 'Externally disabled apps are not re-enabled' grep -Fq 'ROG will not enable an app it did not freeze' "$ACT"
check 'Core packages protected' grep -Fq 'com.android.systemui' "$ACT"
check 'Home launcher protected' grep -Fq 'CATEGORY_HOME' "$ACT"
check 'Root commands have timeout' grep -Fq 'waitFor(12, TimeUnit.SECONDS)' "$ACT"
check 'System app list requires explicit opt-in' grep -Fq 'Show system apps (advanced)' "$ACT"
no_engine_feature() { ! grep -Riq 'Engine ON/OFF' "$ACT" "$MAIN"; }
check 'No engine ON/OFF feature added' no_engine_feature
printf 'APP_FREEZER_CONTRACT: %d PASS / %d FAIL\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
