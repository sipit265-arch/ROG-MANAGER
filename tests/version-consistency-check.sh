#!/usr/bin/env bash
# Standalone ROG MANAGER APK/root-payload update compatibility contract.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
A="$ROOT/app/src/main/assets/payload"
K="$ROOT/app/src/main/java/com/kynos88/rog"
V="$ROOT/version.properties"
ENG="$A/rog/module.prop"
pass=0; fail=0
prop(){ sed -n "s/^$2=//p" "$1" | head -n 1 | tr -d '\r'; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
has(){ if grep -Fq -- "$2" "$1"; then echo "PASS $3"; pass=$((pass+1)); else echo "FAIL $3"; fail=$((fail+1)); fi; }
APK_CODE=$(prop "$V" APK_VERSION_CODE)
ENGINE_CODE=$(prop "$V" ENGINE_VERSION_CODE)
VERSION_NAME=$(prop "$V" VERSION_NAME)
PAYLOAD=$(sed -n 's/^VERSION=//p' "$A/install-root.sh" | head -n1)
eq apk_version_code_bumped "$APK_CODE" 5
eq canonical_app_version "$VERSION_NAME" 'ROG MANAGER 1.0'
eq engine_module_version_code "$ENGINE_CODE" 1
eq standalone_package_id "$(sed -n 's/.*applicationId = "\([^"]*\)".*/\1/p' "$ROOT/app/build.gradle.kts")" com.kynos88.rog
eq engine_module_id "$(prop "$ENG" id)" rog_manager_engine
eq engine_payload_version "$PAYLOAD" 018
eq kotlin_runtime_payload "$(sed -n 's/.*RUNTIME_VERSION = "\([0-9]*\)".*/\1/p' "$K/RootEngineInstaller.kt")" "$PAYLOAD"
eq kotlin_asset_bundle "$(sed -n 's/.*ASSET_BUNDLE_VERSION = "\([0-9]*\)".*/\1/p' "$K/RootEngineInstaller.kt")" "$PAYLOAD"
has "$ROOT/app/build.gradle.kts" 'getProperty("APK_VERSION_CODE")' 'Gradle reads APK versionCode from version.properties'
has "$ROOT/app/build.gradle.kts" 'getProperty("VERSION_NAME")' 'Gradle reads display version from version.properties'
has "$ROOT/scripts/build.sh" 'EXPECTED_SIGNER_SHA256="2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea"' 'release build pins existing signer'
has "$ROOT/scripts/build.sh" 'SIGNER_VERIFY=PASS' 'release build verifies signer before publishing'
has "$ROOT/scripts/build.sh" 'canonical release keystore missing' 'release build refuses to use an absent canonical keystore'
has "$ROOT/README.md" 'Installer/runtime payload | `018`' 'README documents current installer/runtime payload version'
has "$A/install-root.sh" 'CURRENT=$(cat "$ROOT/.payload-version"' 'installer detects old root payload version'
has "$A/install-root.sh" 'cp -pR "$path"/. "$BACKUP/$name/"' 'installer backs up existing runtime/configuration before migration'
has "$A/install-root.sh" 'for f in app_freezer.sh restore_defaults.sh backend.sh mode.sh' 'installer refreshes scripts without replacing app-owned config files'
has "$A/install-root.sh" 'Companion module for ROG MANAGER' 'installer syncs companion bridge module.prop cleanly'
has "$ROOT/app/src/main/java/com/kynos88/rog/RootEngineInstaller.kt" 'const val ASSET_BUNDLE_VERSION = "018"' 'APK installer refreshes packaged assets'
has "$ROOT/app/src/main/java/com/kynos88/rog/RootEngineInstaller.kt" 'const val RUNTIME_VERSION = "018"' 'APK installer verifies new root runtime version'
[ "$fail" -eq 0 ]
echo "STANDALONE VERSION CONSISTENCY: PASS=$pass FAIL=$fail"
