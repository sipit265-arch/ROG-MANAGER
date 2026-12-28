#!/usr/bin/env bash
# Background power contract (static): idle work must stop when the screen is off or the feature is unused.
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
J="$ROOT/app/src/main/java/com/kynos88/rog"
B="$J/BatteryMonitorService.kt"; P="$J/PerfMonService.kt"; F="$J/FpsRecorderService.kt"; M="$J/MainActivity.kt"
fail=0
check(){ if eval "$2" >/dev/null 2>&1; then echo "PASS  $1"; else echo "FAIL  $1"; fail=1; fi; }
check 'Battery: slower interval while screen is off'            'grep -Fq "INTERVAL_SCREEN_OFF_MS = 120_000L" "$B" && grep -Fq "if (screenInteractive) INTERVAL_MS else INTERVAL_SCREEN_OFF_MS" "$B"'
check 'Battery: monitor is opt-in by default in preferences and boot receiver' 'grep -Fq service_enabled "$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorPreferences.kt" && grep -Fq false "$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorPreferences.kt" && grep -Fq service_enabled "$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt" && grep -Fq false "$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt" && grep -Fq "OFF by default" "$M"'
check 'Battery: telemetry lease released on screen off'          'grep -Fq "TelemetryIpc.stopConsumer(\"battery\")" "$B" && grep -Fq "telemetryDaemonReady = false" "$B"'
check 'Battery: root daemon only ensured while interactive'      'grep -Fq "if (interactiveNow)" "$B"'
check 'Battery: thermal/root/notification work skipped screen-off' 'awk "/if \(!screenOn\) return/{f=1} f&&/ThermalSnapshotReader.read\(\)/{print \"ok\"; exit}" "$B" | grep -q ok && ! awk "/if \(!screenOn\) return/{exit} /ThermalSnapshotReader.read\(\)/{print \"early\"}" "$B" | grep -q early'
check 'Battery: still samples (session accounting) screen-off'   'grep -Fq "sessionEngine.sample(" "$B"'
check 'PerfMon: pauses on screen off, resumes on screen on'      'grep -Fq "pauseForScreenOff" "$P" && grep -Fq "resumeForScreenOn" "$P" && grep -Fq "unregisterReceiver(screenReceiver)" "$P"'
check 'PerfMon: Automatic remains game-scoped while Manual may sample anywhere' 'grep -Fq "val shouldShow = shouldDisplayWindow(gameForeground)" "$P" && grep -Fq "val snap = if (shouldShow) collectSnapshot()" "$P" && grep -Fq "isManualMode() || gameForeground" "$P"'
check 'PerfMon: root dashboard read only while HUD wanted'       'grep -Fq "if (!hudWanted) return@scheduleWithFixedDelay" "$P"'
check 'FPS auto-monitor: released on screen off, never while recording' 'grep -Fq "autoOverlayMode && !gate.isActive()" "$F" && grep -Fq "pausedForScreenOff" "$F" && grep -Fq "unregisterReceiver(screenReceiver)" "$F" && grep -Fq "registerScreenReceiverOnce()" "$F"'
check 'Dashboard polling limited to Home and ROG tabs'            'grep -Fq "if (selectedMainPage == 0 || selectedMainPage == 2) refreshLiveFrequenciesAsync()" "$M" && grep -Fq "// Dashboard data feeds the Home cards and the ROG" "$M"'
check 'Activity loops stop in onPause'                           'grep -A4 "override fun onPause" "$M" | grep -Fq "handler.removeCallbacks(refresh)"'
exit $fail
