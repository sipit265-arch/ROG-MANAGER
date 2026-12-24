#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
ok net_switcher_card "$(grep -c 'NET SWITCHER' "$MAIN")" 1
ok manager_action "$(grep -c 'private fun showNetSwitcherManager()' "$MAIN")" 1
ok manager_busy_guard "$(grep -c 'netSwitcherUiBusy.compareAndSet(false, true)' "$MAIN")" 1
ok manager_loading_feedback "$(grep -c 'Checking IPv4/IPv6 firewall status' "$MAIN")" 1
ok compact_searchable_app_rows "$(grep -c 'private fun showNetSwitcherRows' "$MAIN")" 1
ok composite_key_icon_package_resolution "$(grep -c "val iconPackage = item.first.substringAfter('|', item.first)" "$MAIN")" 1
ok net_switcher_icon_uses_resolved_package "$(grep -c 'getApplicationIcon(iconPackage)' "$MAIN")" 1
ok status_route "$(grep -c '"net_status" ->' "$MAIN")" 1
ok block_route "$(grep -c '"net_block" ->' "$MAIN")" 1
ok unblock_route "$(grep -c '"net_unblock" ->' "$MAIN")" 1
ok firewall_ipv4_ipv6_copy "$(grep -c 'OUTPUT firewall rules for both IPv4 and IPv6' "$MAIN")" 1
ok system_uid_filter "$(grep -c 'ApplicationInfo.FLAG_SYSTEM' "$ROOT/app/src/main/java/com/kynos88/rog/AppListCache.kt")" 1
ok system_flag_reaches_ui "$(grep -c 'isSystem = entry.isSystem' "$MAIN")" 1
ok system_app_toggle "$(grep -Fc 'SYSTEM APPS ($sysCount)' "$MAIN")" 1
ok net_switcher_rog_position "$(awk '/ROG TOOLKIT/{r=NR} /NET SWITCHER/{if(!n)n=NR} /FPS — focused recorder panel/{f=NR} END{print (r>0 && n>r && f>n)?1:0}' "$MAIN")" 1
ok installed_app_visibility "$(grep -c 'android.permission.QUERY_ALL_PACKAGES' "$MANIFEST")" 1
ok unknown_not_healthy "$(sed -n '/private fun refreshNetSwitcherStatus/,/private fun netStatusReason/p' "$MAIN" | grep -c 'Firewall status unknown')" 1
ok unknown_status_keeps_saved_unblock "$(grep -c 'UNBLOCK SAVED RULE' "$MAIN")" 1
ok unknown_status_disables_new_block "$(grep -c 'Blocking is disabled until the status parser can confirm' "$MAIN")" 1
ok drift_explicit "$(grep -c 'Firewall warning' "$MAIN")" 2
ok drift_apps_not_assumed_allowed "$(grep -c 'if (drift) {' "$MAIN")" 1
ok drift_can_clear_orphan "$(grep -c 'CLEAR ORPHAN' "$MAIN")" 1
ok drift_can_repair_saved_block "$(grep -c 'REPAIR BLOCK' "$MAIN")" 1
ok status_uses_unique_temp_file "$(grep -c 'File.createTempFile("net-switcher-status-' "$MAIN")" 1
ok xtables_wait_read_only_notice "$(grep -c 'Net Switcher read-only' "$MAIN")" 1
ok xtables_wait_read_only_status "$(grep -c 'lock-wait unavailable' "$MAIN")" 2
ok xtables_wait_drift_read_only "$(grep -c 'Firewall warning · read-only' "$MAIN")" 1
ok no_uid_deduplication "$(grep -c '\.distinctBy { it.uid }' "$MAIN" || true)" 0
ok shared_uid_owner_guard_message "$(grep -c 'shares UID' "$MAIN")" 1
ok shared_uid_action_guard "$(grep -c 'Shared UID is already blocked' "$MAIN")" 1
ok stale_saved_uid_visible "$(grep -c 'NetSwitcherApp(uid, pkg, "\$pkg (not installed)"' "$MAIN")" 1
ok stale_saved_uid_cleanup "$(grep -c 'UNBLOCK / CLEAN RULE' "$MAIN")" 1
ok composite_uid_package_keys "$(grep -c '\${it.uid}|\${it.packageName}' "$MAIN")" 3
ok only_declared_tmpfile_read "$(grep -c 'val output = tmpFile.takeIf' "$MAIN")" 1
ok outputfile_reads_restored "$(grep -c 'val output = outputFile.takeIf' "$MAIN")" 3
ok blocked_apps_pinned_first "$(grep -c 'compareByDescending<NetSwitcherApp> { app -> blocked\[app.uid\] == app.packageName }' "$MAIN")" 1
ok blocked_apps_alphabetical "$(grep -c 'thenBy { it.label.lowercase(Locale.ROOT) }' "$MAIN")" 1
ok compact_network_status "$(grep -c 'IPv4/IPv6 verified' "$MAIN")" 1

printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
