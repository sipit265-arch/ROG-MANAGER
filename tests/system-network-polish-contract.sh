#!/usr/bin/env bash
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
PASS=0; FAIL=0
chk(){ if eval "$2"; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1"; FAIL=$((FAIL+1)); fi; }
chk "System card uses CPU/GPU reference style arrow" "grep -Fq 'dashboard_system\", onClick = { showDashboardSystem() }, referenceStyle = true' '$MAIN'"
chk "System detail uses single full kernel line with fallback" "grep -Fq 'd.kernelVersion?.trim()?.takeIf { it.isNotEmpty() }' '$MAIN'"
chk "System detail omits duplicate build user host" "! sed -n '/private fun systemDetailText()/,/private fun batteryMonitorDetailText()/p' '$MAIN' | grep -Fq 'Build user / host'"
chk "System detail omits duplicate compiler" "! sed -n '/private fun systemDetailText()/,/private fun batteryMonitorDetailText()/p' '$MAIN' | grep -Fq 'Compiler:'"
chk "System detail omits duplicate build date" "! sed -n '/private fun systemDetailText()/,/private fun batteryMonitorDetailText()/p' '$MAIN' | grep -Fq 'Build date:'"
chk "Report history stable newest-first ordering" "[ \$(grep -c 'sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })' '$MAIN') -eq 2 ]"
chk "Network section simplified" "grep -Fq 'sectionTitle(\"NETWORK\", \"APP FIREWALL\")' '$MAIN' && grep -Fq 'text(\"NET SWITCHER\"' '$MAIN'"
chk "Network summary hides raw chain counters" "! sed -n '/private fun refreshNetSwitcherStatus/,/private fun netStatusReason/p' '$MAIN' | grep -Eq 'chain=|hook=|rules=|orphan=|malformed='"
chk "Blocked app sort pinned before alphabetic remainder" "grep -Fq 'compareByDescending<NetSwitcherApp> { app -> blocked[app.uid] == app.packageName }' '$MAIN' && grep -Fq 'thenBy { it.label.lowercase(Locale.ROOT) }' '$MAIN'"
echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
