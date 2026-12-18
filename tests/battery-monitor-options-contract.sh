#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
python3 - "$MAIN" <<'PY'
from pathlib import Path
import sys
s=Path(sys.argv[1]).read_text()
def section(start, end):
    a=s.index(start); b=s.index(end,a)
    return s[a:b]
opts=section("private fun showOptions()", "private fun showBatteryHistory()")
detail=section("private fun memoryDetailText()", "private fun systemDetailText()")
checks={
    "Options dialog has no duplicate statistics navigation": "Open Battery Monitor statistics" not in opts,
    "Options dialog has no duplicate reset action": "Reset statistics now" not in opts,
    "Battery Monitor detail keeps statistics content": "private fun batteryMonitorDetailText()" in s,
    "Battery Monitor detail exposes session history": 'batteryMonitorDetail.addView(secondaryButton("SESSION HISTORY") { showBatteryHistory() })' in s,
    "Battery Monitor detail exposes reset action": 'batteryMonitorDetail.addView(secondaryButton("RESET STATISTICS") { confirmResetBatteryStats() })' in s,
    "Session history is available from the main detail page": "private fun showBatteryHistory()" in s,
    "Memory detail uses GiB": "GiB" in detail and "MiB" not in detail,
    "RAM detail uses the same one-decimal GiB display": 'String.format(Locale.US, "%.1f GiB", mib / 1024.0)' in detail,
    "ZRAM detail also uses GiB": 'gib(it)' in detail and 'gib(value)' in detail,
}
for name,ok in checks.items(): print(("PASS" if ok else "FAIL")+": "+name)
print(f"RESULT PASS={sum(checks.values())} FAIL={len(checks)-sum(checks.values())}")
if not all(checks.values()): raise SystemExit(1)
PY
