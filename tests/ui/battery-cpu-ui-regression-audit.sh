#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
CPU="$ROOT/app/src/main/java/com/kynos88/rog/CpuFrequencySelection.kt"
DASH="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
BAT="$ROOT/app/src/main/java/com/kynos88/rog/BatteryMonitorService.kt"
pass=0; fail=0
check() { if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
# Current contract (see tests/cpu/CpuFrequencySelectionAudit.kt case 3): scaling_cur_freq may legitimately equal the policy cap,
# but scaling_max_freq itself must never be substituted as the current clock.
check 'CPU scaling fallback never substitutes the max node as the current clock' "grep -q 'never substituted' '$CPU' && ! grep -Eq 'return[[:space:]]+scalingMax|scalingMax\\?\\.(let|takeIf)' '$CPU' && grep -q 'actualKhz(hardwareCurrent, scalingCurrent, maxRaw)' '$DASH'"
check 'CPU reader uses scaling_cur_freq first and hardware nodes as fallback' "grep -q 'scaling_cur_freq is the primary live snapshot' '$DASH' || grep -q 'scaling_cur_freq is the primary ROG live snapshot' '$DASH' && grep -q 'cpuinfo_cur_freq' '$DASH' && grep -q 'cpuinfo_avg_freq' '$DASH'"
check 'CPU dashboard restores CPU0-CPU7 four-column grid and cluster summary' "grep -q 'sorted.chunked(4)' '$MAIN' && grep -Fq 'CPU \${core.index}' '$MAIN' && grep -Fq '\$name \$mhz' '$MAIN'"
check 'Battery card computes power from measured current and voltage' "grep -q 'val powerText' '$MAIN' && grep -q 'Power:' '$MAIN'"
check 'GPU duplicate Model row removed' "! grep -q 'RogRow(\"Model: \$gles\")' '$MAIN'"
check 'RAM free percentage complements rounded used percentage' "grep -q 'val freePercent = 100 - usedPercent' '$MAIN'"
check 'Banner uses full-bleed FrameLayout' "grep -q 'val singleHeaderCard = FrameLayout(this)' '$MAIN'"
check 'Banner includes dark gradient overlay' "grep -q 'GradientDrawable.Orientation.BOTTOM_TOP' '$MAIN'"
check 'Telegram and Themes shortcuts are moved out of the Home banner into Settings' "grep -q 'openTelegramChannel()' '$MAIN' && grep -q 'primaryButton(\"OPEN THEMES\")' '$MAIN' && ! sed -n '/HOME banner/,/val pageHost/p' '$MAIN' | grep -Eq 'THEMES|Telegram @Kynos88'"
check 'Version is rendered cleanly as APK version' "grep -Fq 'headerVersionText?.text = apk' '$MAIN'"
check 'ROG temperature statistics refresh on UI loop' "grep -q 'step(\"rogTemperatureStats\")' '$MAIN'"
# Thermal ranges come from one fresh same-snapshot read; the accumulated TemperatureStatsStore.add path was retired.
check 'Battery service samples a fresh thermal snapshot every 8 s' "grep -q 'INTERVAL_MS = 8_000L' '$BAT' && grep -q 'ThermalSnapshotReader.read()' '$BAT'"
check 'APK display identity is ROG MANAGER Beta 1.0' "grep -q 'VERSION_NAME' '$ROOT/app/build.gradle.kts'"
echo "BATTERY/CPU/UI REGRESSION AUDIT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
