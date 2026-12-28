#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
K="$ROOT/app/src/main/java/com/kynos88/rog"
R="$ROOT/app/src/main/assets/payload/rog"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
contains(){ grep -Fq "$2" "$1" && echo 1 || echo 0; }
# Thermal sampling and AVG semantics.
ok thermal_avg_primary "$(contains "$K/ThermalSnapshotReader.kt" 'ThermalRange(avg, valid.minOrNull()!!, avg, max, valid.size)')" 1
ok thermal_shared_one_second_cache "$(contains "$K/ThermalSnapshotReader.kt" 'SAMPLE_INTERVAL_MS = 1_000L')" 1
ok thermal_gpu_only_usr_zones "$(contains "$K/ThermalSnapshotReader.kt" 'gpuss-[0-9]+-usr')" 1
ok thermal_subsystem_not_averaged "$(contains "$K/ThermalSnapshotReader.kt" 'cpuSubsystem')" 0
# PerfMon fixed one-second sampler, no user-facing refresh interval.
ok perfmon_fixed_1s "$(contains "$K/PerfMonService.kt" '1_000L, TimeUnit.MILLISECONDS')" 1
ok perfmon_interval_control_removed "$(contains "$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt" 'Refresh interval (ms)')" 0
ok fps_daemon_one_second_thermal "$(contains "$ROOT/app/src/main/assets/fps/fps_daemon.sh" 'thermal_snapshot')" 1
ok battery_temp_one_second_fps_recorder "$(contains "$K/FpsRecorderService.kt" 'Battery temperature shares the one-second telemetry cadence.')" 1
# Dynamic OPP targets and no fixed RE404/old cluster frequency constants.
ok cpu_opp_tier "$(contains "$R/preset.sh" 'resolve_opp_tier')" 1
ok cpu_static_targets_removed "$(contains "$R/preset.sh" 'battery:LITTLE) echo 1036800')" 0
ok boost_static_opp_targets_removed "$(contains "$R/preset.sh" '1305600')" 0
ok gpu_dynamic_opp_tier "$(contains "$R/preset.sh" 'gpu_max_target() { case "$1" in battery) echo TIER:40')" 1
# CPU/GPU spoofing fully removed; Device Faker retained.
ok cpu_gpu_spoof_script_removed "$([ ! -e "$R/cpu_gpu_spoof.sh" ] && echo 1 || echo 0)" 1
ok device_faker_script_retained "$([ -f "$R/spoof.sh" ] && echo 1 || echo 0)" 1
ok zygisk_bridge_retained "$([ -s "$R/zygisk/arm64-v8a.so" ] && echo 1 || echo 0)" 1
ok installer_removes_old_cpu_gpu_spoof "$(contains "$ROOT/app/src/main/assets/payload/install-root.sh" 'rm -f "$ROOT/rog/cpu_gpu_spoof.sh"')" 1
ok installer_has_no_apply_boot_mounts "$(contains "$ROOT/app/src/main/assets/payload/install-root.sh" 'apply_boot_mounts')" 0
ok release_build_signer_pin "$(contains "$ROOT/scripts/build.sh" 'EXPECTED_SIGNER_SHA256=')" 1
# Report now includes actual capability/readback diagnostics.
ok debug_thermal_policy_detail "$(contains "$K/MainActivity.kt" 'scaling_available_frequencies')" 1
ok debug_app_namespace_detail "$(contains "$K/MainActivity.kt" 'app_visibility.txt')" 1
ok debug_mode_capability_detail "$(contains "$K/MainActivity.kt" 'mode_capabilities.txt')" 1
ok debug_temperature_sensor_counts "$(contains "$K/MainActivity.kt" 'CPU_VALID_SENSOR_COUNT')" 1
ok debug_temperature_partial_status "$(contains "$K/MainActivity.kt" 'PARTIAL (CPU or GPU sensor group unavailable)')" 1
ok app_icon_framework_default_fallback "$(contains "$K/AppListCache.kt" 'frameworkDefaultIcon')" 1
ok app_icon_archive_fallback "$(contains "$K/AppListCache.kt" 'resolveViaRootApk(pm, pkg)')" 1
ok apk_update_code_bumped "$(grep -c '^APK_VERSION_CODE=5$' "$ROOT/version.properties")" 1
ok root_asset_bundle_version_bumped "$(contains "$K/RootEngineInstaller.kt" 'ASSET_BUNDLE_VERSION = "018"')" 1
ok root_runtime_version_bumped "$(contains "$K/RootEngineInstaller.kt" 'RUNTIME_VERSION = "018"')" 1
ok root_installer_version_bumped "$(contains "$ROOT/app/src/main/assets/payload/install-root.sh" 'VERSION=018')" 1
ok app_update_identity_preserved "$(contains "$ROOT/app/build.gradle.kts" 'applicationId = "com.kynos88.rog"')" 1
# Shell parser checks.
sh -n "$R/preset.sh" && echo 'PASS preset_shell_syntax' || { echo 'FAIL preset_shell_syntax'; FAIL=$((FAIL+1)); }
sh -n "$R/spoof.sh" && echo 'PASS spoof_shell_syntax' || { echo 'FAIL spoof_shell_syntax'; FAIL=$((FAIL+1)); }
PASS=$((PASS+2))
# V25.74 correction: shell quotes inside Kotlin string must remain escaped.
ok debug_dt_sensor_shell_quotes_escaped "$(grep -F -c 'od -An -tx1 \"\$f\"' "$K/MainActivity.kt")" 1
printf 'V25.74 AUDIT REPAIR CONTRACT: PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
