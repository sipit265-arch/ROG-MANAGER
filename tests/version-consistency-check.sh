#!/usr/bin/env bash
# ROG MANAGER Beta 1.0 canonical version contract and payload compatibility checks.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
A="$ROOT/app/src/main/assets/payload"
K="$ROOT/app/src/main/java/com/kynos88/rog"
VERSION_FILE="$ROOT/version.properties"
pass=0; fail=0

eq() { if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
gt() { if [ "$2" -gt "$3" ] 2>/dev/null; then echo "PASS $1 ($2 > $3)"; pass=$((pass+1)); else echo "FAIL $1 value=[$2] must be > $3"; fail=$((fail+1)); fi; }
prop() { sed -n "s/^$2=//p" "$1" | head -n 1 | tr -d '\r'; }

APK_CODE=$(prop "$VERSION_FILE" APK_VERSION_CODE)
AIO_CODE=$(prop "$VERSION_FILE" AIO_VERSION_CODE)
ENGINE_CODE=$(prop "$VERSION_FILE" ENGINE_VERSION_CODE)
VERSION_NAME=$(prop "$VERSION_FILE" VERSION_NAME)
AIO="$ROOT/aio-template/module.prop"
ENG="$A/rog/module.prop"

eq "canonical APK versionCode" "$APK_CODE" 1
eq "canonical AIO versionCode" "$AIO_CODE" 1
eq "canonical engine versionCode" "$ENGINE_CODE" 1
eq "canonical display version" "$VERSION_NAME" 'ROG MANAGER Beta 1.0'
eq "Gradle reads canonical APK code" "$(grep -c 'getProperty("APK_VERSION_CODE")' "$ROOT/app/build.gradle.kts")" 1
eq "Gradle reads canonical display version" "$(grep -c 'getProperty("VERSION_NAME")' "$ROOT/app/build.gradle.kts")" 1
eq "AIO template code matches canonical" "$(prop "$AIO" versionCode)" "$AIO_CODE"
eq "AIO template name matches canonical" "$(prop "$AIO" version)" "$VERSION_NAME"
eq "engine payload code matches canonical" "$(prop "$ENG" versionCode)" "$ENGINE_CODE"
eq "engine payload name matches canonical" "$(prop "$ENG" version)" "$VERSION_NAME"
eq "AIO packager reads APK code" "$(grep -c 'version_value APK_VERSION_CODE' "$ROOT/scripts/package-aio.sh")" 1
eq "AIO packager reads AIO code" "$(grep -c 'version_value AIO_VERSION_CODE' "$ROOT/scripts/package-aio.sh")" 1
eq "AIO packager reads engine code" "$(grep -c 'version_value ENGINE_VERSION_CODE' "$ROOT/scripts/package-aio.sh")" 1
eq "release runner reads APK code" "$(grep -c 'version_value APK_VERSION_CODE' "$ROOT/scripts/build.sh")" 1
eq "release runner reads AIO code" "$(grep -c 'version_value AIO_VERSION_CODE' "$ROOT/scripts/build.sh")" 1
eq "release runner reads engine code" "$(grep -c 'version_value ENGINE_VERSION_CODE' "$ROOT/scripts/build.sh")" 1
eq "README names canonical version source" "$(grep -Fq 'version.properties' "$ROOT/README.md" && echo yes || echo no)" yes
eq "Gradle root project uses current product identity" "$(sed -n 's/^rootProject.name = "\(.*\)"/\1/p' "$ROOT/settings.gradle.kts")" ROGManager
eq "launcher label is canonical ROG MANAGER" "$(sed -n 's/.*android:label="\([^"]*\)".*/\1/p' "$ROOT/app/src/main/AndroidManifest.xml" | head -n1)" 'ROG MANAGER'
eq "active runtime has no stale release iteration labels" "$(grep -rEic 'Beta 1\.[1-9]|Beta-0\.[0-9]|DEV[0-9]+|Hotfix[0-9]+' "$ROOT/app/src/main" "$ROOT/aio-template" "$ROOT/scripts" 2>/dev/null | awk -F: '{s+=$2} END{print s+0}')" 0
eq "rollback usage matches standalone backup naming" "$(grep -Fq 'pre-v041-TIMESTAMP' "$ROOT/app/src/main/assets/payload/rollback-root.sh" && grep -Fq 'pre-v041-$STAMP' "$ROOT/app/src/main/assets/payload/install-root.sh" && echo yes || echo no)" yes

eq "runtime B7 waits for expired lease cleanup" "$(grep -Fq 'Wait for the daemon to process the expired lease' "$ROOT/tests/runtime-regression-contract.sh" && echo yes || echo no)" yes
eq "runtime B7 waits for real polling event" "$(grep -Fq 'Wait for an actual SurfaceFlinger dump' "$ROOT/tests/runtime-regression-contract.sh" && echo yes || echo no)" yes
eq "AIO module id unchanged" "$(prop "$AIO" id)" rog_manager
eq "engine module id unchanged" "$(prop "$ENG" id)" rog_manager_engine
eq "no DEV/STAGE development tag in active module.prop" "$(grep -ciE 'DEV[0-9]|STAGE[0-9]|HOTFIX' "$AIO" "$ENG" | awk -F: '{s+=$2} END{print s+0}')" 0

STAGE=$(sed -n 's/^STAGE_VERSION=//p' "$ROOT/aio-template/service.sh")
eq "AIO STAGE_VERSION" "$STAGE" 50
gt "STAGE_VERSION compatibility marker above floor" "$STAGE" 32
eq "Net Switcher backend exists in APK payload" "$(test -s "$A/rog/net_switcher.sh" && echo yes || echo no)" yes
eq "AIO stages Net Switcher backend" "$(grep -c 'rog/net_switcher.sh' "$ROOT/aio-template/service.sh")" 1
eq "Standalone installer includes Net Switcher backend" "$(grep -c 'net_switcher.sh' "$A/install-root.sh")" 2

eq "install-root VERSION" "$(sed -n 's/^VERSION=//p' "$A/install-root.sh")" 39
gt "install-root payload compatibility marker above floor" "$(sed -n 's/^VERSION=//p' "$A/install-root.sh")" 29
eq "Kotlin runtime payload version = install-root" "$(sed -n 's/.*RUNTIME_VERSION = "\([0-9]*\)".*/\1/p' "$K/RootEngineInstaller.kt")" "$(sed -n 's/^VERSION=//p' "$A/install-root.sh")"
eq "Kotlin asset bundle version is versioned separately" "$(sed -n 's/.*ASSET_BUNDLE_VERSION = "\([0-9]*\)".*/\1/p' "$K/RootEngineInstaller.kt")" 39
eq "packager validates standalone APK payload version" "$(grep -c APK_INSTALL_VERSION "$ROOT/scripts/package-aio.sh")" 2
eq "FC_PAYLOAD_VERSION" "$(sed -n 's/^FC_PAYLOAD_VERSION=//p' "$A/fc/service.sh")" 41
gt "FC payload compatibility marker above floor" "$(sed -n 's/^FC_PAYLOAD_VERSION=//p' "$A/fc/service.sh")" 32
eq "fc_policy_version schema check uses policy v5" "$(grep -c 'get_conf fc_policy_version 0)" != "5"' "$A/fc/backend.sh")" 1
eq "fc_policy_version migrates to policy v5" "$(grep -c 'set_conf fc_policy_version 5' "$A/fc/backend.sh")" 1

eq "FC integrity manifest: backend.sh" "$(sed -n 's/^\([0-9a-f]*\)  backend.sh$/\1/p' "$A/fc/integrity.sha256")" "$(sha256sum "$A/fc/backend.sh" | cut -d' ' -f1)"
eq "FC integrity manifest: service.sh" "$(sed -n 's/^\([0-9a-f]*\)  service.sh$/\1/p' "$A/fc/integrity.sha256")" "$(sha256sum "$A/fc/service.sh" | cut -d' ' -f1)"

eq "legacy package cleanup retained" "$(grep -c 'LEGACY_PKG=com.kynos88.rog' "$ROOT/aio-template/service.sh")" 1
eq "legacy service.d hook retirement retained (AIO)" "$(grep -c 'SERVICE_D_HOOK_RETIRED' "$ROOT/aio-template/service.sh")" 1
eq "legacy service.d hook retirement retained (standalone)" "$(grep -c 'service.d/rogbattery.sh' "$A/install-root.sh" | awk '{print ($1>0)?"retained":"missing"}')" retained
eq "Kotlin namespace canonical" "$(sed -n 's/.*namespace = "\(.*\)".*/\1/p' "$ROOT/app/build.gradle.kts")" com.kynos88.rog
eq "applicationId unchanged" "$(sed -n 's/.*applicationId = "\(.*\)".*/\1/p' "$ROOT/app/build.gradle.kts")" com.kynos88.rog

eq "no Ultimate wording in Fast Charging UI/backend/docs (legacy identifiers excepted)" "$(grep -rIi ultimate "$ROOT/app/src/main/java" "$ROOT/app/src/main/assets/payload" "$ROOT/README.md" 2>/dev/null | grep -v 'Mate 70 RS Ultimate Design' | grep -v 'ultimate\.journal\|ultimate\.state\|ultimate_fast_on' | grep -c .)" 0

eq "AIO installer banner shows canonical VERSION_NAME" "$(grep -c "^ui_print \".*$VERSION_NAME" "$ROOT/aio-template/customize.sh")" 1
eq "AIO installer has no stale Beta 1.x banner" "$(grep -c '^ui_print.*Beta 1\.[1-9]' "$ROOT/aio-template/customize.sh")" 0

echo "VERSION CONSISTENCY: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
