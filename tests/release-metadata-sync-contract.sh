#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
V="$ROOT/version.properties"
README="$ROOT/README.md"
CHANGELOG="$ROOT/CHANGELOG.md"
RELEASE_CHANGELOG="$ROOT/CHANGELOG.md"
BUILD="$ROOT/app/build.gradle.kts"
ENGINE="$ROOT/app/src/main/assets/payload/rog/module.prop"
INSTALLER="$ROOT/app/src/main/assets/payload/install-root.sh"
INSTALLER_KT="$ROOT/app/src/main/java/com/kynos88/rog/RootEngineInstaller.kt"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
prop(){ sed -n "s/^$2=//p" "$1" | head -n1 | tr -d '\r'; }
ok readme_has_no_stale_v2573_current_note "$(grep -Eic 'V25\.73 APK versionCode|V25\.73.*current version' "$README" || true)" 0
ok readme_has_current_source_revision "$(grep -Fq 'ROG MANAGER 1.0' "$README" && echo yes || echo no)" yes
ok readme_apk_code_current "$(grep -Fq 'ROG MANAGER 1.0` / `5' "$README" && echo yes || echo no)" yes
ok readme_engine_code_current "$(grep -Fq 'rog_manager_engine' "$README" && grep -Fq '`1`' "$README" && echo yes || echo no)" yes
ok readme_payload_current "$(grep -Fq '`018`' "$README" && echo yes || echo no)" yes
ok changelog_records_signer_repair "$(grep -Fq 'canonical Download keystore' "$CHANGELOG" && echo yes || echo no)" yes
ok release_changelog_records_initial_release "$(grep -Fq 'ROG MANAGER 1.0 — Initial Release' "$RELEASE_CHANGELOG" && echo yes || echo no)" yes
ok apk_code_metadata "$(prop "$V" APK_VERSION_CODE)" 5
ok engine_code_metadata "$(prop "$V" ENGINE_VERSION_CODE)" 1
ok gradle_uses_canonical_app_id "$(grep -Fq 'applicationId = "com.kynos88.rog"' "$BUILD" && echo yes || echo no)" yes
ok gradle_alias_defaults_to_release_alias "$(grep -Fq '?: "rogmanager_release"' "$BUILD" && echo yes || echo no)" yes
ok gradle_reads_canonical_password_file "$(grep -Fq 'File(defaultReleaseKeyDir, "password")' "$BUILD" && echo yes || echo no)" yes
ok engine_id "$(sed -n 's/^id=//p' "$ENGINE")" rog_manager_engine
ok engine_version_code "$(sed -n 's/^versionCode=//p' "$ENGINE")" 1
ok installer_payload_version "$(sed -n 's/^VERSION=//p' "$INSTALLER" | head -n1)" 018
ok installer_runtime_version "$(sed -n 's/.*RUNTIME_VERSION = "\([0-9]*\)".*/\1/p' "$INSTALLER_KT" | head -n1)" 018
ok installer_asset_bundle_version "$(sed -n 's/.*ASSET_BUNDLE_VERSION = "\([0-9]*\)".*/\1/p' "$INSTALLER_KT" | head -n1)" 018
ok device_faker_readme_config_path "$(grep -Fq '/data/adb/device_faker/config/config.toml' "$ROOT/native/cpu_gpu_spoof/README.md" && echo yes || echo no)" yes
ok cpu_gpu_spoof_script_removed "$([ ! -e "$ROOT/app/src/main/assets/payload/rog/cpu_gpu_spoof.sh" ] && echo yes || echo no)" yes
ok stale_spoofer_readme_paths_absent "$(grep -Ec '/data/adb/rog_manager/rog/(cpu_gpu_spoof\.conf|cpuinfo_templates/)' "$ROOT/native/cpu_gpu_spoof/README.md" || true)" 0
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
