#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
K="$ROOT/app/src/main/java/com/kynos88/rog"
M="$K/MainActivity.kt"
D="$K/DeviceDashboardReader.kt"
C="$K/CpuFrequencySelection.kt"
F="$K/FpsRecorderService.kt"
G="$K/fps/FpsTelemetryChartView.kt"
B="$ROOT/app/src/main/assets/payload/fc/backend.sh"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
check 'CPU live scaling value accepted even at max' "grep -Fq 'scalingCurrent?.takeIf { it > 0L }?.let { return it }' '$C'"
check 'CPU max node never substituted as current' "grep -Fq 'scaling_max_freq is never a current-frequency substitute' '$D'"
check 'FPS waiting notification removed' "! grep -Fq 'Waiting for selected app' '$F'"
check 'FPS Close notification action removed' "! grep -Fq '.addAction(android.R.drawable.ic_menu_close_clear_cancel, \"Close\"' '$F'"
check 'FPS graph scale follows observed maximum' "grep -Fq 'observed = s.values.filter' '$G' && grep -Fq 'observed) * 1.10f' '$G'"
check 'Network Control under ROG toolkit' "grep -Fq 'ROG TOOLKIT' '$M' && grep -Fq 'NET SWITCHER' '$M' && grep -Fq 'FPS — focused recorder panel' '$M'"
check 'Network status check triggered on opening ROG page' "grep -Fq 'if (index == 2) refreshNetSwitcherStatus()' '$M'"
check 'Network initial status says checking' "grep -Fq 'Checking firewall status…' '$M'"
check 'App Profile / Device Faker toolkit uses near-full height' "grep -Fq 'heightPixels - dp(120)' '$M' && grep -Fq 'WindowManager.LayoutParams.MATCH_PARENT' '$M'"
check 'Welcome ROG mark exact' "grep -Fq 'WELCOME TO\\n𝙍•𝙊•𝙂' '$M' && grep -Fq 'ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ' '$M'"
check 'FC ON only applies FCC cap nodes' "sed -n '/ult_apply()/,/^}/p' '$B' | grep -Fq 'ult_force_cap' && ! sed -n '/ult_apply()/,/^}/p' '$B' | grep -Eq 'ult_force_node|system_temp_level|restrict_chg|restrict_cur|restricted_charging'"
check 'FC OFF restores ROG-owned nodes' "grep -A14 '\"reset_fastcharge\")' '$B' | grep -Fq 'restore_stock'"
check 'FC policy v5' "grep -Fq 'FastCharging policy v5' '$B'"
echo "BETA 1.0 USER FIXES: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
