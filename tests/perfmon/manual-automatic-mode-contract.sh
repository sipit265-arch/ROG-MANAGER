#!/usr/bin/env bash
# PerfMon must support explicit manual-anywhere and automatic-game-only modes.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PERF="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
BOOT="$ROOT/app/src/main/java/com/kynos88/rog/BatteryBootReceiver.kt"
P=0; F=0
check() {
  if eval "$1"; then echo "PASS $2"; P=$((P+1)); else echo "FAIL $2"; F=$((F+1)); fi
}
check "grep -Fq 'const val MODE_MANUAL = \"manual\"' '$PERF' && grep -Fq 'const val MODE_AUTOMATIC = \"automatic\"' '$PERF'" "PerfMon exposes explicit Manual and Automatic modes"
check "grep -Fq 'prefs.getString(\"display_mode\", MODE_AUTOMATIC) == MODE_MANUAL' '$PERF'" "existing installations safely default to game-scoped Automatic mode"
check "grep -Fq 'private fun shouldDisplayWindow(gameForeground: Boolean): Boolean = isManualMode() || gameForeground' '$PERF'" "Manual ignores game foreground; Automatic requires game foreground"
check "grep -A8 'hudWanted = isManualMode()' '$PERF' | grep -Fq 'showWindow()'" "Manual mode can attach immediately during service creation"
check "grep -Fq 'val shouldShow = shouldDisplayWindow(gameForeground) && !hideForRecording' '$PERF' && grep -A13 'val shouldShow = shouldDisplayWindow(gameForeground)' '$PERF' | grep -Fq 'if (shouldShow)'" "sampler preserves Manual visibility and hides Automatic outside games"
check "grep -A30 'override fun onStartCommand' '$PERF' | grep -Fq 'if (manual) showWindow()' && ! grep -A30 'override fun onStartCommand' '$PERF' | grep -Fq 'panel?.let { wm?.removeView(it) }'" "repeated START does not remove/recreate the panel and Manual START is unconditional"
check "grep -Fq 'Manual — show anywhere (launcher and apps)' '$MAIN' && grep -Fq 'Automatic — show only while a game is foreground' '$MAIN'" "settings clearly expose both requested modes"
check "grep -Fq '.putString(\"display_mode\", selectedMode)' '$MAIN'" "selected display mode is persisted"
check "grep -Fq 'PerfMonService.ACTION_START' '$BOOT' && grep -Fq 'perfPrefs.getBoolean(\"enabled\", false)' '$BOOT'" "boot restore remains opt-in and reuses the saved mode"
check "grep -Fq 'PerfMon window not shown: overlay permission is missing' '$PERF' && grep -Fq 'PerfMon window failed to attach' '$PERF'" "overlay permission and WindowManager attachment failures are logged"
check "grep -Fq 'prefs.edit().putBoolean(\"enabled\", false).apply()' '$PERF' && grep -Fq 'stopSelf()' '$PERF'" "explicit STOP disables persistence and stops the service"
echo "PERFMON MANUAL/AUTOMATIC CONTRACT: PASS=$P FAIL=$F"
[ "$F" -eq 0 ]
