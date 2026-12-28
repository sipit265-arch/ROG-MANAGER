#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
CPU="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
HIST="$ROOT/app/src/main/java/com/kynos88/rog/fps/FpsHistoryActivity.kt"
BUILD="$ROOT/app/build.gradle.kts"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; ((pass+=1)); else echo "FAIL $1"; ((fail+=1)); fi; }
check 'APK display identity is ROG MANAGER Beta 1.0' "grep -Fq 'VERSION_NAME' '$BUILD'"
check 'duplicate HOME session card removed' "! grep -Fq 'val sessionCard = glassCard(dashboardOverview' '$MAIN'"
check 'session history remains accessible in Battery Monitor stats' "grep -Fq 'SESSION HISTORY' '$MAIN' && grep -Fq 'showBatteryMonitorDetail()' '$MAIN'"
check 'Battery Monitor statistics returns to its Options parent on dismissal' "grep -Fq 'dialog.setOnDismissListener' '$MAIN' && grep -Fq 'showOptions()' '$MAIN'"
check 'Device Faker child sheet returns to parent list' "grep -Fq 'showToolkitSheet(appLabel(row.pkg), actions, onBack = { showSpoofProfiles() })' '$MAIN'"
check 'toolkit CLOSE/Back dismiss the sheet and never rebuild a parent' "grep -Fq 'sheet.addView(secondaryButton(\"CLOSE\") { closeSheet() })' '$MAIN' && grep -Fq 'fun closeSheet() { try { dialog.dismiss() }' '$MAIN' && ! grep -Fq 'returnToParent' '$MAIN'"
check 'toolkit child sheet has explicit BACK TO LIST navigation' "grep -Fq 'secondaryButton(\"BACK TO LIST\") { onBack.invoke() }' '$MAIN'"
check 'empty ROG/FPS/Settings placeholder containers are pruned' "grep -Fq 'listOf(pages[2], pages[3], pages[4])' '$MAIN'"
check 'FC action titles are concise' "grep -Fq 'runBridge(listOf(\"fc_climit\"' '$MAIN' && ! grep -Fq 'Updating Charge Limit' '$MAIN'"
check 'FC results normalized to English' "grep -Fq 'Charge Limit enabled: stop at' '$MAIN' && grep -Fq 'Statistics capacity set to' '$MAIN' && grep -Fq 'ROM/kernel controls charging current' '$MAIN'"
check 'mode result uses professional wording' "grep -Fq 'mode applied successfully.' '$MAIN' && ! grep -Fq 'acktive' '$MAIN'"
check 'CPU actual clock prefers hardware node' "grep -Fq 'cpuinfo_cur_freq' '$CPU' && grep -Fq 'CpuFrequencySelection.actualKhz' '$CPU'"
check 'FPS HUD compact gradient and cyan outline' "grep -Fq 'GradientDrawable.Orientation.TOP_BOTTOM' '$FPS' && grep -Fq '0x9979E8DA' '$FPS'"
check 'FPS service visible strings are English' "! grep -Eiq 'disimpan|belum ada|failed mengatur|menampilkan FPS|merekam FPS' '$FPS'"
check 'FPS history visible strings are English' "! grep -Eiq 'belum ada|hapus rekaman|Batal|laporan disimpan|Gagal:' '$HIST'"
printf 'RESULT PASS=%s FAIL=%s\n' "$pass" "$fail"
(( fail == 0 ))
