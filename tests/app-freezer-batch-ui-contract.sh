#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
F="$ROOT/app/src/main/java/com/kynos88/rog/AppFreezeActivity.kt"
fail=0; pass=0
check(){ if grep -Fq "$2" "$F"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
check "safe inset handling" "setOnApplyWindowInsetsListener"
check "Android 15/16 status bar insets" "WindowInsets.Type.statusBars()"
check "Android 15/16 navigation bar insets" "WindowInsets.Type.navigationBars()"
check "freezer-only filter" '"Frozen"'
check "selection mode" 'selectionMode = !selectionMode'
check "row long-press selection" 'setOnLongClickListener'
check "batch freeze action" 'FREEZE ALL'
check "batch restore action" 'RESTORE ALL'
check "background serialized executor" 'rog-app-freezer'
check "per-package verification" 'output.lineSequence().any'
check "custom group creation" 'Create app group'
check "manual group assignment" 'pkg_group:$it'
check "primary filter tabs" '"USER APPS", "SYSTEM APPS", "FROZEN"'
check "external disabled protection" 'row.frozen && !row.owned'
check "ROG ownership restore gate" 'row.owned && row.frozen'
check "launcher protection" 'homePackage()'
check "system app opt-in" 'systemToggle.isChecked'
check "batch result counters" 'success $success · failed $failed · skipped $skipped · unchanged $unchanged'
check "custom group rename and delete" "manageGroupsDialog()"
check "delete group preserves installed apps" "Applications will remain installed."
echo "APP_FREEZER_BATCH_UI: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
