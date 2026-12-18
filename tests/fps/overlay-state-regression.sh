#!/usr/bin/env bash
# FPS Record remains an independent recorder bubble; HUD metrics now live in PerfMon.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check() { if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
check 'FPS value is only numeric when valid; \"--\" placeholder (owner request) remains visible when unavailable' 'grep -Fq "fpsText?.visibility = View.VISIBLE" "$FPS" && grep -Fq "fps == null || fps <= 0.0 || fps.isNaN()" "$FPS" && grep -Fq "text = if (shown.isEmpty()) \"--\" else shown" "$FPS"'
check 'collapsed mode hides FPS label' 'grep -Fq "fpsLabel?.visibility = if (show) View.VISIBLE else View.GONE" "$FPS"'
check 'collapsed mode shows only the FPS number (status dot hidden while a number exists)' 'grep -Eq "statusDot\?\.visibility = if \(expanded \|\| shown.isEmpty\(\)\)" "$FPS"'
check 'FPS recorder bubble no longer contains a HUD metrics view' '! grep -Fq "metricText" "$FPS"'
check 'FPS recorder remains independent from PerfMon metrics' '! grep -Fq "visibility = if (expanded && metricLines.isNotBlank()) View.VISIBLE else View.GONE" "$FPS"'
check 'idle collapse remains exactly three seconds' 'grep -Fq "postDelayed(collapseBubble, 3_000L)" "$FPS"'
check 'expanded tap restarts idle countdown without collapsing immediately' 'grep -Fq "if (!expanded) setBubbleExpanded(true)" "$FPS" && grep -Fq "main.postDelayed(collapseBubble, 3_000L)" "$FPS"'
check 'touch-down cancels stale collapse timer' 'grep -A2 "MotionEvent.ACTION_DOWN ->" "$FPS" | grep -Fq "main.removeCallbacks(collapseBubble)"'
check 'drag release expands the overlay' 'grep -Fq "if (event.actionMasked == MotionEvent.ACTION_UP) setBubbleExpanded(true)" "$FPS"'
check 'HUD metric toggles are exposed in PerfMon settings' 'grep -Fq "show_frame_time" "$MAIN" && grep -Fq "show_cpu_temp" "$MAIN" && grep -Fq "show_gpu_temp" "$MAIN" && grep -Fq "show_peak_temps" "$MAIN"'
check 'drag layout updates are coalesced to display frames' 'grep -Fq "pill.postOnAnimation(dragFrameUpdate)" "$FPS" && grep -Fq "dragUpdatePending" "$FPS"'
check 'Small and Large overlay sizes have distinct physical scale factors' 'grep -Fq "\"small\" -> 0.78f; \"large\" -> 1.25f" "$FPS"'
echo "FPS OVERLAY STATE: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
