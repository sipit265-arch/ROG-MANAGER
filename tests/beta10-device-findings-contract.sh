#!/bin/sh
# Regression contract for the device-test findings fixed after the first on-device run (Beta 1.0).
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KT="$ROOT/app/src/main/java/com/kynos88/rog"
PL="$ROOT/app/src/main/assets/payload"
pass=0; fail=0
ok() { if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }

# F1: a failed sysfs redirect must not leak "can't create ... Permission denied" to stderr (it ended up in the UI dialog).
ok fc_node_write_braced "$(grep -c '{ echo "\$2" > "\$1"; } 2>/dev/null || return 1' "$PL/fc/backend.sh")" 1
ok no_unbraced_node_write "$(grep -c 'echo "\$2" > "\$1" 2>/dev/null' "$PL/fc/backend.sh")" 0
ok rog_preset_braced "$(grep -c '{ printf .* > "\$_wr_f"; } 2>/dev/null\|{ printf .* > "\$_node"; } 2>/dev/null' "$PL/rog/preset.sh")" 3
ok rog_tuning_common_braced "$(grep -c '{ printf .* > "\$_tc_p"; } 2>/dev/null' "$PL/rog/tuning_common.sh")" 1
# Behavioural proof: run the real node_write as an unprivileged user against a 0444 node; stderr must stay empty.
T=$(mktemp -d); chmod 755 "$T"; echo 5 > "$T/node"; chmod 0444 "$T/node"
sed -n '/^node_write() {/,/^}/p' "$PL/fc/backend.sh" > "$T/fn.sh"
printf 'rd() { cat "$1" 2>/dev/null; }\n. "%s/fn.sh"\nnode_write "%s/node" 9; echo "rc=$?"\n' "$T" "$T" > "$T/run.sh"
chmod 644 "$T/fn.sh" "$T/run.sh"
if [ "$(id -u)" = 0 ]; then
  ERR=$(python3 -I -c 'import os,subprocess,sys;p=subprocess.run(["sh",sys.argv[1]],capture_output=True,text=True,preexec_fn=lambda:(os.setgid(65534),os.setuid(65534)));sys.stdout.write(p.stderr)' "$T/run.sh")
else ERR=$(sh "$T/run.sh" 2>&1 >/dev/null); fi
ok node_write_stderr_clean "$ERR" ""
rm -rf "$T"

# F2: direct sysfs probe is memoized (no per-poll avc denial).
ok sensor_probe_memoized "$(grep -c 'directSysfsProbe' "$KT/BatterySensorReader.kt" | awk '{print ($1>=3)}')" 1
# F5: PerfMon never shows an empty black box while the first root sample is pending.
ok perfmon_placeholder "$(grep -c 'text = "Reading sensors…"' "$KT/PerfMonService.kt")" 1
# F9: stored mode "gaming" is shown as Performance everywhere.
ok profile_mode_label "$(grep -c 'profileModeLabel(' "$KT/MainActivity.kt" | awk '{print ($1>=5)}')" 1
# F10: launcher label list is cached/warmed off the main thread.
ok launcher_apps_warm "$(grep -c 'warmLauncherApps()' "$KT/MainActivity.kt" | awk '{print ($1>=2)}')" 1
# F8: first Net Switcher status retries once on IOException.
ok netswitcher_retry "$(grep -c 'readNetSwitcherStatusOnce()' "$KT/MainActivity.kt" | awk '{print ($1>=3)}')" 1
# F11: degraded dashboard snapshot keeps last-known-good CPU/GPU values.
ok dashboard_last_good "$(grep -c 'base.cpuCores' "$KT/DeviceDashboardReader.kt" | awk '{print ($1>=1)}')" 1
ok dashboard_no_blanking "$(sed -n '/fun degraded()/,/^        }/p' "$KT/DeviceDashboardReader.kt" | grep -c 'cpuTempC = null')" 0
# Payload changed -> AIO must re-stage on already-updated devices.
ok stage_version_bumped "$(sed -n 's/^STAGE_VERSION=//p' "$ROOT/aio-template/service.sh")" 50
( cd "$PL/fc" && sha256sum -c integrity.sha256 >/dev/null 2>&1 ); ok fc_integrity_current "$?" 0

echo "BETA 1.0 DEVICE FINDINGS CONTRACT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
