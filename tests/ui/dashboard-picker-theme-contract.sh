#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
THEME="$ROOT/app/src/main/java/com/kynos88/rog/RogTextTheme.kt"
BUILD="$ROOT/app/build.gradle.kts"
PASS=0; FAIL=0
ok(){ local n="$1"; shift; if "$@"; then echo "PASS $n"; PASS=$((PASS+1)); else echo "FAIL $n"; FAIL=$((FAIL+1)); fi; }
has(){ grep -Fq -- "$2" "$1"; }
# Home sticky banner is a sibling above, not a child of, the Home ScrollView.
ok home_banner_outside_scroll has "$MAIN" 'addView(singleHeaderCard, LinearLayout.LayoutParams(-1, dp(132)))'
ok home_sticky_container has "$MAIN" 'val homeContainer = LinearLayout(this).apply'
ok home_scroll_nested_below_banner has "$MAIN" 'addView(scrolls[0], LinearLayout.LayoutParams(-1, 0, 1f))'
ok home_only_visibility_switch has "$MAIN" 'homeContainer.visibility = if (index == 0) View.VISIBLE else View.GONE'
# Searchable picker for overlay, app profiles, and Device Faker.
ok overlay_picker_search_field has "$MAIN" 'Search installed apps or package name…'
ok overlay_picker_filters_live has "$MAIN" 'rows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }'
ok profiles_use_shared_search_picker has "$MAIN" 'showChoiceList(en("Choose an app for profile"'
ok profiles_list_searches_existing_apps has "$MAIN" 'val profileSearch = EditText(this)'
ok profiles_list_live_filter has "$MAIN" 'profileRows.forEach { (row, key) -> row.visibility = if (key.contains(q)) View.VISIBLE else View.GONE }'
ok faker_uses_shared_search_picker has "$MAIN" 'showChoiceList(en("Choose an app for Device Faker"'
ok faker_list_searches_existing_apps has "$MAIN" 'val fakerSearch = EditText(this)'
ok faker_list_live_filter has "$MAIN" 'val searchKey = "$label ${row.pkg} ${row.model} ${row.status}".lowercase(Locale.ROOT)'
ok faker_search_includes_installed_apps has "$MAIN" 'val installedCatalog = launcherApps().filter { it.first !in registeredPackages }'
ok faker_search_opens_identity_setup has "$MAIN" 'pickSpoofProfile(pkg)'
ok faker_search_no_matches has "$MAIN" 'No matching installed apps or Device Faker identities.'
ok shared_picker_searches_label_and_package has "$MAIN" 'hint = en("Search apps or package name…"'
# Color selection preview and dialog theme propagation.
ok color_rows_have_swatch has "$MAIN" 'setColor(preset.color); cornerRadius = dp(6).toFloat()'
ok color_rows_show_hex has "$MAIN" '"${preset.name}   ${RogTextTheme.hex(preset.color)}"'
ok dialog_theme_helper has "$MAIN" 'private fun applyDialogTextTheme(dialog: Dialog)'
ok shared_theme_applies_recursively has "$THEME" 'fun apply(root: View?, context: Context)'
# Report history page, capture-order numbering, and in-app ZIP browser.
ok report_history_fullscreen has "$MAIN" 'setLayout(-1, -1)'
ok report_history_capture_numbering has "$MAIN" '"#${String.format(Locale.US, "%02d", index + 1)}'
ok report_zip_opens_in_app has "$MAIN" 'private fun openDebugReportArchive(file: File)'
ok report_zip_entry_browser has "$MAIN" 'java.util.zip.ZipFile(file).use'
# Version pairing.
ok release_apk_identity has "$BUILD" 'VERSION_NAME'
ok release_apk_version_code has "$BUILD" 'APK_VERSION_CODE'
ok toolkit_sheet_uses_near_full_height_scroll has "$MAIN" 'val maxScrollHeight = (resources.displayMetrics.heightPixels - dp(120)).coerceAtLeast(dp(320))'
ok toolkit_sheet_uses_full_height_window has "$MAIN" 'setLayout(-1, WindowManager.LayoutParams.MATCH_PARENT)'
printf 'DASHBOARD PICKER/THEME CONTRACT: PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
