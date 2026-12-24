#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
SERVICE="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
BOOT="$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; ((pass+=1)); else echo "FAIL $1"; ((fail+=1)); fi; }
check 'automatic overlay controls are inside FPS overlay settings' "grep -Fq 'private fun showFpsHudSettings()' '$MAIN' && grep -Fq 'AUTOMATIC FPS OVERLAY' '$MAIN'"
check 'master toggle persists enabled state' "grep -Fq 'auto_overlay_enabled' '$MAIN' && grep -Fq 'autoOverlaySwitch.isChecked' '$MAIN'"
check 'app picker stores selected package names' "grep -Fq 'auto_overlay_packages' '$MAIN' && grep -Fq 'setOnCheckedChangeListener' '$MAIN' && grep -Fq 'Search installed apps or package name' '$MAIN'"
CACHE="$ROOT/app/src/main/java/com/kynos88/rog/AppListCache.kt"
check 'selected apps exclude ROG MANAGER itself' "grep -Fq 'val launchableApps = try { launcherApps() }' '$MAIN' && grep -Fq '.filter { it.packageName != selfPkg }' '$CACHE'"
check 'manual and automatic FPS modes both follow the foreground target auto' "grep -Fq 'FpsDaemon.setTarget(\"auto\")' '$SERVICE' && grep -Fq 'val target = \"auto\"' '$SERVICE'"
check 'overlay visibility follows selected foreground package' "grep -Fq 'snap?.pkg?.let { it in selected }' '$SERVICE' && grep -Fq 'foregroundSample' '$SERVICE'"
check 'background state hides overlay when returning to launcher' "grep -Fq 'snap?.line?.substringBefore(\"|\") != \"bg\"' '$SERVICE'"
check 'manual FPS service start path remains available' "grep -Fq 'initializeMonitor(showManualOverlay = true)' '$SERVICE'"
check 'auto mode can be disabled independently' "grep -Fq 'ACTION_DISABLE_AUTO_MONITOR' '$SERVICE' && grep -Fq 'ACTION_DISABLE_AUTO_MONITOR' '$MAIN'"
check 'auto overlay preference is restored at boot' "grep -Fq 'auto_overlay_enabled' '$BOOT' && grep -Fq 'ACTION_AUTO_MONITOR' '$BOOT'"
check 'permission return resumes saved automatic mode' "grep -Fq 'isAutoMonitorRunning' '$MAIN' && grep -Fq 'override fun onResume()' '$MAIN'"
check 'service survives task removal for automatic monitoring' "grep -A3 -F 'android:name=\".FpsRecorderService\"' '$MANIFEST' | grep -Fq 'android:stopWithTask=\"false\"'"
check 'no second UsageStats or Accessibility polling path added' "! grep -R -E 'UsageStatsManager|AccessibilityService|dumpsys window' '$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt'"
printf 'AUTO OVERLAY CONTRACT: PASS=%s FAIL=%s\n' "$pass" "$fail"
(( fail == 0 ))
