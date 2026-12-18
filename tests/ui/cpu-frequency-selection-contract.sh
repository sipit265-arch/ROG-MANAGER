#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok cluster_navigation "$(grep -c 'tabs.addView(secondaryButton(cluster.name)' "$MAIN")" 1
ok frequency_usage_bar "$(grep -c 'ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)' "$MAIN")" 2
ok per_cluster_selection "$(grep -c 'renderCluster(index)' "$MAIN")" 1
ok rare_frequency_filter "$(grep -c 'Show rarely used frequencies (<1%)' "$MAIN")" 1
printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
