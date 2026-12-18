#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAN="$ROOT/app/src/main/AndroidManifest.xml"
RCV="$ROOT/app/src/main/java/com/kynos88/rog/ToastReceiver.java"
SEND="$ROOT/app/src/main/assets/payload/rog/gamed.sh"
PACK="$ROOT/scripts/package-aio.sh"
AIO="$ROOT/aio-template"
PASS=0; FAIL=0
ok(){ if [ "$1" = yes ]; then echo "PASS $2"; PASS=$((PASS+1)); else echo "FAIL $2"; FAIL=$((FAIL+1)); fi; }
check_file(){ [ -s "$1" ] && ok yes "$2" || ok no "$2"; }
check_file "$RCV" 'Liquid Glass ToastReceiver is part of main app source'
grep -qF 'package com.kynos88.rog;' "$RCV" && ok yes 'receiver uses main app namespace' || ok no 'receiver uses main app namespace'
grep -qF 'com.kynos88.rogtoast.SHOW_TOAST' "$RCV" && ok yes 'legacy broadcast action remains compatible' || ok no 'legacy broadcast action remains compatible'
grep -A3 -F 'android:name=".ToastReceiver"' "$MAN" | grep -qF 'android:exported="false"' && ok yes 'main receiver is private; root explicit broadcast remains supported' || ok no 'main receiver is private; root explicit broadcast remains supported'
grep -qF 'com.kynos88.rog/com.kynos88.rog.ToastReceiver' "$SEND" && grep -qF -- '--es mode "$(cur_mode)"' "$SEND" && ok yes 'gamed targets main app receiver and sends active mode' || ok no 'gamed targets main app receiver and sends active mode'
grep -qF 'getStringExtra("template")' "$RCV" && grep -qF 'getStringExtra("pkg")' "$RCV" && grep -qF 'getStringExtra("mode")' "$RCV" && ok yes 'message/template/pkg/mode extras retained' || ok no 'message/template/pkg/mode extras retained'
if grep -RqiE 'ROGToastHelper|com.kynos88.rogtoast/|toast_install.sh' --exclude='stage-test.sh' "$ROOT/app/src/main/assets/payload" "$AIO"; then ok no 'no standalone helper APK install or system mount'; else ok yes 'no standalone helper APK install or system mount'; fi
grep -qF 'legacy_toast_helper_cleanup()' "$AIO/service.sh" && grep -qF 'LEGACY_TOAST_HELPER_CLEANUP_SKIPPED main_app_not_verified' "$AIO/service.sh" && grep -qF 'pm uninstall -k' "$AIO/service.sh" && grep -qF 'LEGACY_TOAST_HELPER_PM_UNKNOWN' "$AIO/service.sh" && ok yes 'legacy helper cleanup requires verified main APK, preserves data, and fails closed on PM errors' || ok no 'legacy helper cleanup requires verified main APK, preserves data, and fails closed on PM errors'
[ ! -e "$AIO/post-fs-data.sh" ] && ! grep -qF 'post-fs-data.sh' "$PACK" && ok yes 'helper SELinux mount hook removed' || ok no 'helper SELinux mount hook removed'
[ ! -e "$ROOT/vendor/prebuilt/ROGToastHelper.apk" ] && ok yes 'prebuilt helper APK removed from source' || ok no 'prebuilt helper APK removed from source'
bash -n "$PACK" && sh -n "$SEND" && ok yes 'shell syntax' || ok no 'shell syntax'
echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
