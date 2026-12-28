#!/usr/bin/env bash
# Round 7 static contract for the owner's video-audit findings. NOT a device test.
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
J="$ROOT/app/src/main/java/com/kynos88/rog"; M="$J/MainActivity.kt"; F="$J/FpsRecorderService.kt"; T="$J/ThermalDisableTileService.kt"; B="$J/BatteryMonitorService.kt"; P="$J/PerfMonService.kt"
fail=0
check(){ if eval "$2" >/dev/null 2>&1; then echo "PASS  $1"; else echo "FAIL  $1"; fail=1; fi; }
check 'A1 FPS START uses the show action shared with the QS path'  'grep -Fq ".setAction(FpsRecorderService.ACTION_SHOW_OVERLAY)" "$M" && grep -Fq "ACTION_SHOW_OVERLAY ->" "$F"'
check 'A1 PerfMon HUD also shows for apps selected in FPS overlay'  'grep -Fq "auto_overlay_packages" "$P" && grep -Fq "if (pkg in selected) return true" "$P"'
check 'A1/A5 root command output files are per-call (no shared file)' '! grep -Fq "root-backend-read.txt" "$M" && ! grep -Fq "root-backend-command.txt" "$M" && grep -Fq "createTempFile(\"rb-read-\"" "$M"'
check 'A1/A5 action dialog dismissal always completes the action'    'grep -Fq ".setOnDismissListener { onComplete?.invoke() }" "$M"'
check 'A3 Back exits from any tab root'                              'bash "$ROOT/tests/ui/round4-ui-contract.sh" | grep -q "PASS  Back on any tab root exits"'
check 'A4 memory used% and free% always sum to 100'                  'grep -Fq "val freePercent = 100 - usedPercent" "$M"'
check 'A5 thermal card shows one unavailable line + auto retry'      '[ "$(grep -c "Thermal status unavailable · root/backend check required" "$M")" = 2 ] && grep -Fq "thermalRetried" "$M"'
check 'A6 applied is shown only after live values were re-read'      'grep -Fq "dashboardFreshAt < modeAppliedAtMs" "$M" && grep -Fq "reading live CPU/GPU values" "$M"'
check 'A6 GPU read failure keeps last good line'                      'grep -Fq "lastGpuActual" "$M" && ! grep -Fq "\${dash.gpuMhz ?: \"—\"}/\${dash.gpuMaxMhz ?: \"—\"} MHz" "$M"'
check 'A7 FPS pill shows -- when no valid sample'                     'grep -Fq "text = if (shown.isEmpty()) \"--\" else shown" "$F"'
check 'A8 current and MIN/AVG/MAX come from one snapshot'             'grep -Fq "val th = latestThermals" "$M" && grep -Fq "val thermals = latestThermals" "$M"'
check 'A9 debug dialog names incomplete sections'                     'grep -Fq "Not complete: " "$M" && grep -Fq "statuses.filter { it.value != \"OK\" }" "$M"'
check 'A11 ZRAM keeps last good value over transient failures'        'grep -Fq "zramMissStreak" "$M"'
check 'A12 charge page current is signed'                             'grep -Fq "String.format(Locale.US, \"%+.0f mA\", it.toDouble() / 1000.0)" "$M"'
check 'A12 health above 100 percent is clamped cleanly'  'grep -Fq "100% (\${englishText(batteryHealth())})" "$M"'
check 'A12 notification labels drain as last session while charging'  'grep -Fq "Last discharge session · " "$B"'
check 'A12 settings root check resets module lines'                   'grep -Fq "Checking ROG backend and Fast Charging backend…" "$M"'
check 'B1 FPS notification title has no duplicated FPS'               'grep -Fq ".setContentTitle(\"ROG MANAGER\")" "$F"'
check 'B2 force stop shows friendly message'                          'grep -Fq "has been force stopped." "$M"'
check 'B3 stacked modals use a solid surface and heavy scrim'         'grep -Fq "setDimAmount(0.85f)" "$M" && grep -Fq "setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))" "$M"'
check 'B4 debug dialog button label is short'                         '! grep -Fq "Save to Downloads…" "$M"'
check 'B5 profile card: one cluster per line, non-breaking spaces'    'grep -Fq "u00A0MHz" "$M"'
check 'B7 device list sorted naturally'                               'grep -Fq "naturalLabelComparator" "$M"'
check 'B8 thermal tile label is short'                                'grep -Fq "label = \"Thermal\"" "$T"'
check 'A2 Battery, Balance and Gaming use distinct CPU/GPU targets' 'grep -Fq "battery) echo TIER:40" "$ROOT/app/src/main/assets/payload/rog/preset.sh" && grep -Fq "balance) echo TIER:72" "$ROOT/app/src/main/assets/payload/rog/preset.sh" && grep -Fq "gaming) echo MAX" "$ROOT/app/src/main/assets/payload/rog/preset.sh" && grep -Fq "gpu_max_target" "$ROOT/app/src/main/assets/payload/rog/preset.sh"'
check 'A10 charge controls dispatch on worker thread without Activity rebuild' 'sed -n "/private fun fcSwitchRow(/,/private fun fcInputRow(/p" "$M" | grep -Fq "runBridge(" && ! sed -n "/private fun fcSwitchRow(/,/private fun fcInputRow(/p" "$M" | grep -Eq "recreate\(|removeAllViews\("'
check 'B6 capacity card uses readable high-contrast text' 'grep -Fq "0xFFE4F2F7" "$M"'
exit $fail
