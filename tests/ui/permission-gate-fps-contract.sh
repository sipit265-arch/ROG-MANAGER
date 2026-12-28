#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
G="$ROOT/app/src/main/java/com/kynos88/rog/PermissionGate.kt"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
F="$ROOT/app/src/main/java/com/kynos88/rog/FpsSession.kt"
P="$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt"
D="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
RPT="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
check() { grep -Fq "$2" "$1" || { echo "FAIL: missing $2 in $1"; exit 1; }; }
reject() { if grep -Fq "$2" "$1"; then echo "FAIL: obsolete reference '$2' remains in $1"; exit 1; fi; }
check "$G" 'WELCOME TO\n𝙍•𝙊•𝙂'
check "$G" 'ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ'
check "$G" 'onRequestStarted'
check "$M" 'openInstalledRootManager()'
check "$F" 'fun acquirePerfMonTarget()'
check "$F" 'fun releasePerfMonTarget()'
reject "$P" 'FpsDaemon.'
reject "$P" 'acquirePerfMonTarget'
reject "$P" 'releasePerfMonTarget'
check "$D" 'textSize = 18f * sc'
check "$D" 'val target = "auto"'
check "$D" 'val pkg = "auto"'
check "$D" 'FpsSession(pkg, dm.widthPixels'
check "$ROOT/app/src/main/java/com/kynos88/rog/FpsSession.kt" 'FpsCore.Ledger(pkg, refreshRateHz, MAX_SAMPLES)'
check "$RPT" 'formatDebugFileSize(file.length())'
check "$RPT" 'ROG MANAGER / Debug Reports / Beta 1.0'
check "$ROOT/app/src/main/java/com/kynos88/rog/DebugReportProvider.kt" 'Debug Reports/Beta 1.0'
echo 'PASS: Beta 1.0 targeted source contracts'
