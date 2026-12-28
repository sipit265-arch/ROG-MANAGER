#!/usr/bin/env bash
# Round 4 UI contract: static checks for the nine owner findings (no device claims).
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
fail=0
check(){ if eval "$2" >/dev/null 2>&1; then echo "PASS  $1"; else echo "FAIL  $1"; fail=1; fi; }
check 'Home no longer has the ROOT ENGINE section'            '! grep -Fq "sectionTitle(\"ROOT ENGINE\"" "$M"'
check 'Root status lives in the Settings refresh card'         'grep -Fq "ROOT ENGINE STATUS" "$M" && grep -Fq "rootRefreshCard.addView(rootStatus)" "$M"'
check 'Refresh Root has a spinner shown while refreshing'      'grep -Fq "rootRefreshSpinner?.visibility = View.VISIBLE" "$M" && grep -Fq "rootRefreshSpinner?.visibility = View.GONE" "$M"'
check 'Back on any tab root exits the app (owner decision r7); Home detail returns to overview first' 'grep -Fq "selectedMainPage == 0 && dashboardMode != 0 -> { showDashboardOverview(); true }" "$M" && ! grep -Fq "lastMainPage" "$M" && ! grep -Fq "goes back to HOME first" "$M"'
check 'Home scroll position saved and restored around details' 'grep -Fq "homeOverviewScrollY" "$M" && grep -Fq "sv.scrollTo(0, target)" "$M"'
check 'Settings has no Indonesian helper strings'              '! grep -Fq "Periksa ulang" "$M" && ! grep -Fq "Ubah tampilan" "$M" && ! grep -Fq "Buat dan tinjau" "$M" && ! grep -Fq "Gagal membuka Themes" "$M"'
check 'Settings DIAGNOSTICS header appears once'               '[ "$(grep -c "sectionTitle(\"DIAGNOSTICS\"" "$M")" = 1 ]'
check 'Settings page heading does not repeat DIAGNOSTICS'      '! grep -Fq "ROOT  ·  PERSONALIZATION  ·  DIAGNOSTICS" "$M"'
check 'History card title is not truncated'                    'grep -Fq "DEBUG REPORT HISTORY" "$M"'
check 'Thermal helper labels removed'                          '! grep -Fq "Manages selected userspace" "$M" && ! grep -Fq "OFF restores ROM/kernel defaults" "$M"'
check 'Thermal switch re-syncs from backend on resume'         'grep -Fq "requestThermalStatusRefresh(sw, st, quiet = true)" "$M"'
check 'Thermal switch is polled while ROG tab is visible'      'grep -Fq "thermalTileSync" "$M" && grep -Fq "selectedMainPage == 2" "$M"'
check 'Firewall refresh gives visible feedback'                'grep -Fq "Checking firewall status…" "$M" && grep -Fq "netRefreshSpinner" "$M" && grep -Fq "Firewall status refreshed" "$M"'
check 'Firewall refresh cannot run concurrently'               'grep -Fq "netRefreshBusy.compareAndSet(false, true)" "$M"'
check 'Profile Settings changes apply in place (no rebuild)'   'grep -Fq "runBridgeQuiet(listOf(\"rog_profile_cfg\"" "$M" && ! grep -Fq "\"Profile Settings\") { showAppProfiles() }" "$M"'
exit $fail
