#!/usr/bin/env bash
# Runtime feature regression contracts (source-level; device behaviour is verified separately on hardware).
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
K="$ROOT/app/src/main/java/com/kynos88/rog"; P="$ROOT/app/src/main/assets/payload"
pass=0; fail=0
ck(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
ck '#4 debug report marks EMPTY/PARTIAL sections' "grep -Fq 'text.isBlank() -> \"EMPTY\"' '$K/MainActivity.kt' && grep -Fq 'PARTIAL (exit' '$K/MainActivity.kt'"
ck '#2 daemon.pid written atomically' "grep -Fq 'write_pid_atomic' '$P/fc/service.sh' && grep -Fq 'mv -f \"\$_pt\" \"\$PID_FILE\"' '$P/fc/service.sh'"
ck '#1 net switcher scan diagnostic detail' "grep -Fq 'STATE_SCAN_DETAIL' '$P/rog/net_switcher.sh'"
ck '#5 header refresh retries and runs on resume' "grep -Fq 'headerRetry' '$K/MainActivity.kt' && grep -Fq 'refreshHeaderVersions()' '$K/MainActivity.kt'"
ck '#6 PerfMon takes CPU/GPU load from root dashboard' "grep -Fq 'DeviceDashboardReader.read(applicationContext)' '$K/PerfMonService.kt' && grep -Fq 'gpuClockValue' '$K/PerfMonService.kt' && ! grep -Fq '/proc/stat' '$K/PerfMonService.kt'"
ck '#8 App Profiles de-duplicated by package' "grep -Fq '.distinctBy { it[0] }' '$K/MainActivity.kt'"
ck '#10 adaptive scrim for bright custom wallpaper' "grep -Fq 'applyAdaptiveScrim' '$K/MainActivity.kt'"
ck '#11 charge card secondary text uses Home muted colour' "! grep -Fq '0xFF9AA394' '$K/MainActivity.kt'"
ck '#12 telemetry carried across recreate()' "grep -Fq 'carryTelemetryOver()' '$K/MainActivity.kt' && grep -Fq 'restoreCarriedTelemetry()' '$K/MainActivity.kt'"
ck '#14 GAMING label shown as PERFORMANCE, backend id kept' "grep -Fq 'modeButton(\"gaming\", \"PERFORMANCE\"' '$K/MainActivity.kt' && grep -Fq 'listOf(\"rog_set\", \"gaming\")' '$K/MainActivity.kt'"
ck '#17-19 collapsed bubble is readable and never invents a placeholder' "grep -Fq 'applyBubbleSize' '$K/FpsRecorderService.kt' && grep -Fq 'textSize = 18f * sc' '$K/FpsRecorderService.kt' && grep -Fq 'fpsText?.visibility = View.VISIBLE' '$K/FpsRecorderService.kt'"
ck '#16 charge-limit active state does not flap on unknown' "grep -Fq 'readChargeLimitActive' '$K/BatteryMonitorService.kt'"
ck '#20 versions' "grep -Fq 'VERSION_NAME' '$ROOT/app/build.gradle.kts' && grep -Fq 'APK_VERSION_CODE' '$ROOT/app/build.gradle.kts'"
ck '#13 CPU freq reader keeps hardware-current preference' "grep -Fq 'CpuFrequencySelection.actualKhz' '$K/DeviceDashboardReader.kt'"
ck 'AIO full purge is deferred to service.d recovery' "grep -Fq 'UNINSTALL_DEFERRED_TO_SERVICE_D' '$ROOT/aio-template/uninstall.sh' && grep -Fq 'purge_all' '$ROOT/aio-template/fc-recovery.sh' && ! grep -Fq 'uninstall -k' '$ROOT/aio-template/fc-recovery.sh'"
printf 'RUNTIME FEATURE CONTRACT: PASS=%s FAIL=%s\n' "$pass" "$fail"; [ "$fail" -eq 0 ]
