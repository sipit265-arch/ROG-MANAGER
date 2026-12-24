#!/usr/bin/env bash
# cross-component runtime regression regression tests. Host-only: fake dumpsys/pm/sysfs. NOT a device test.
# Covers: fg_pkg fallback, FPS lease expiry, GPU OPP detection, exact spoof package matching,
# FC backend (single thermal_verify, export, unsupported nodes), uninstall with Charge Limit HOLD active.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
A="$ROOT/app/src/main/assets"
DAEMON="$A/fps/fps_daemon.sh"
PRESET="$A/payload/rog/preset.sh"
SPOOF="$A/payload/rog/spoof.sh"
BACKEND="$A/payload/fc/backend.sh"
UNINSTALL="$ROOT/aio-template/uninstall.sh"
TMP="$(mktemp -d)"
BGPIDS=""
cleanup() { for p in $BGPIDS; do kill "$p" 2>/dev/null; done; sleep 0.2; rm -rf "$TMP"; }
trap cleanup EXIT
pass=0; fail=0
eq() { if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
yes_() { if [ "$2" = 0 ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }

echo "== A. fg_pkg foreground fallback chain"
BIN="$TMP/bin_fg"; mkdir -p "$BIN"
cat > "$BIN/dumpsys" <<'EOF'
#!/bin/sh
case "$*" in
  window*) [ -n "${FAKE_FOCUSED:-}" ] && echo "  mFocusedApp=ActivityRecord{1 u0 $FAKE_FOCUSED t5}"
           [ -n "${FAKE_CURFOCUS:-}" ] && echo "  mCurrentFocus=Window{abc u0 $FAKE_CURFOCUS}" ;;
  "activity activities") [ -n "${FAKE_RES:-}" ] && echo "  topResumedActivity=ActivityRecord{def u0 $FAKE_RES t3}" ;;
  "activity top") [ -n "${FAKE_TOP:-}" ] && echo "  ACTIVITY $FAKE_TOP 1234 pid=5" ;;
esac
exit 0
EOF
chmod +x "$BIN/dumpsys"
{ sed -n '/^run_bounded() {/,/^}/p' "$DAEMON"; sed -n '/^rog_run_bounded() {/,/^}/p' "$DAEMON"; sed -n '/^pick_pkg() /p' "$DAEMON"; sed -n '/^fg_pkg() {/,/^}/p' "$DAEMON"; } > "$TMP/fg.sh"
fg() { ( export PATH="$BIN:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="$BIN/dumpsys" D="$TMP"; unset FAKE_FOCUSED FAKE_CURFOCUS FAKE_RES FAKE_TOP; eval "$1"; . "$TMP/fg.sh"; fg_pkg ); }
eq "A1 mFocusedApp present"              "$(fg 'export FAKE_FOCUSED=com.a.game/.Main')" com.a.game
eq "A2 mCurrentFocus used when no mFocusedApp" "$(fg 'export FAKE_CURFOCUS=com.b.game/com.b.game.Main')" com.b.game
eq "A3 topResumedActivity used"          "$(fg 'export FAKE_RES=com.c.game/.Main')" com.c.game
eq "A4 activity-top fallback returns the package (was empty/0x01)" "$(fg 'export FAKE_TOP=com.d.game/.Main')" com.d.game
eq "A5 no foreground activity"           "$(fg ':')" ""
eq "A6 transition A->B"                  "$(fg 'export FAKE_FOCUSED=com.a.game/.M'),$(fg 'export FAKE_FOCUSED=com.e.game/.M')" "com.a.game,com.e.game"
eq "A7 fallback output is never whitespace-only" "$(fg 'export FAKE_TOP=com.d.game/.Main' | tr -d ' \001')" com.d.game
yes_ "A8 no literal 0x01 byte left in fps_daemon.sh" "$(grep -c $'\x01' "$DAEMON" | grep -qx 0; echo $?)"

echo "== B. FPS lease expiry (fake dumpsys, real daemon)"
eq "B0 production SurfaceFlinger path uses bounded Android dumpsys" "$(grep -F -c 'run_bounded "$_srb_out" dumpsys SurfaceFlinger --timestats "$@"' "$DAEMON")" 1
BINB="$TMP/bin_lease"; mkdir -p "$BINB"
cat > "$BINB/dumpsys" <<'EOF'
#!/bin/sh
echo "$*" >> "$CALLS"
case "$*" in
  window*) echo "  mFocusedApp=ActivityRecord{1 u0 com.test.game/.MainActivity t5}" ;;
  *"--timestats -dump"*)
    echo "statsStart = 1000000000"; echo "statsEnd = 2000000000"
    echo "layerName = SurfaceView[com.test.game/com.test.game.MainActivity]#1"
    echo "packageName = com.test.game"; echo "totalFrames = 60"; echo "droppedFrames = 1"
    echo "jankyFrames = 2"; echo "averageFPS = 59.9"
    echo "present2present histogram is as below:"; echo "16ms=55, 50ms=5" ;;
esac
exit 0
EOF
chmod +x "$BINB/dumpsys"
# run_lease NAME TARGET_CONTENT FPS_HB(fresh|stale|none) SECS [late_reopen]
run_lease() {
  local n="$1" tgt="$2" hb="$3" secs="$4" reopen="${5:-}"
  local w="$TMP/w_$n" ipc="$TMP/ipc_$n"; mkdir -p "$w" "$ipc"
  export CALLS="$TMP/calls_$n"; : > "$CALLS"
  touch "$w/running.flag" "$ipc/battery.heartbeat"
  [ -n "$tgt" ] && printf '%s\n' "$tgt" > "$w/target_pkg.txt"
  case "$hb" in
    fresh) touch "$ipc/fps_target.heartbeat" ;;
    stale) touch -d '3 minutes ago' "$ipc/fps_target.heartbeat" ;;
  esac
  ( PATH="$BINB:$PATH" ROG_TEST_MODE=1 ROG_TEST_DUMPSYS_BIN="$BINB/dumpsys" ROG_TELEMETRY_IPC="$ipc" ROG_SF_TIMESTATS_LOCK_DIR="$TMP/sf_lock_$n" timeout -k 2 $((secs+40)) sh "$DAEMON" "$w" >/dev/null 2>&1 ) &
  local dp=$!

  # Keep the battery consumer lease fresh while the daemon is under test.
  (
    while kill -0 "$dp" 2>/dev/null; do
      touch "$ipc/battery.heartbeat"
      sleep 2
    done
  ) &
  local hp=$!

  if [ -n "$reopen" ]; then
    # Wait for the daemon to process the expired lease before reopening.
    local waited=0
    while [ -s "$w/target_pkg.txt" ] && [ "$waited" -lt 12 ]; do
      sleep 1
      waited=$((waited + 1))
    done

    touch "$ipc/fps_target.heartbeat"
    printf 'com.test.game\n' > "$w/target_pkg.txt"

    # Wait for an actual SurfaceFlinger dump instead of assuming a fixed delay.
    waited=0
    while [ "$(grep -c 'timestats -dump' "$CALLS" 2>/dev/null)" -eq 0 ] && [ "$waited" -lt 15 ]; do
      sleep 1
      waited=$((waited + 1))
    done
    sleep "$secs"
  else
    sleep "$secs"
  fi
  [ -f "$w/fps.txt.pid" ] && kill -TERM "$(cat "$w/fps.txt.pid")" 2>/dev/null
  wait "$dp" 2>/dev/null
  kill "$hp" 2>/dev/null || true
  wait "$hp" 2>/dev/null || true
}
run_lease active com.test.game fresh 4
eq "B1 HUD active: SurfaceFlinger timestats is polled" "$([ "$(grep -c 'timestats -dump' "$TMP/calls_active")" -gt 0 ] && echo yes || echo no)" yes
run_lease stale auto stale 4
eq "B2 expired FPS lease: no timestats calls at all" "$(grep -c 'timestats' "$TMP/calls_stale")" 0
eq "B3 expired FPS lease: stale target removed, never replaced by auto" "$([ ! -s "$TMP/w_stale/target_pkg.txt" ] && echo gone || cat "$TMP/w_stale/target_pkg.txt")" gone
eq "B4 expired lease + battery lease valid: daemon keeps publishing ticks" "$([ -s "$TMP/w_stale/fps.tick" ] || [ -s "$TMP/ipc_stale/telemetry.state" ] && echo yes || echo no)" yes
eq "B5 expired lease: no foreground dumpsys polling after the lease check" "$(grep -c '^window' "$TMP/calls_stale")" 0
run_lease nolease "" none 3
eq "B6 no FPS lease and no target: no timestats calls" "$(grep -c 'timestats' "$TMP/calls_nolease")" 0
run_lease reopen auto stale 3 reopen
eq "B7 HUD reopened after expiry: polling resumes" "$([ "$(grep -c 'timestats -dump' "$TMP/calls_reopen")" -gt 0 ] && echo yes || echo no)" yes

echo "== C. GPU OPP detection (preset.sh detect, fake sysfs)"
mkgpu() { # name avail max gov min
  local sys="$TMP/sys_$1"; local g="$sys/class/kgsl/kgsl-3d0/devfreq"; mkdir -p "$g"
  [ -n "$2" ] && echo "$2" > "$g/available_frequencies"
  echo "$3" > "$g/max_freq"; echo "$4" > "$g/governor"; echo "${5:-150000000}" > "$g/min_freq"
  echo "cdspl3 compute msm-adreno-tz userspace powersave performance simple_ondemand" > "$g/available_governors"
  echo "$3" > "$g/cur_freq"
  echo "$sys"
}
gpu_note() { ROG_SYS_ROOT="$1" ROG_PROC_ROOT="$TMP/proc" ROG_DATA_DIR="$TMP/data" timeout 30 sh "$PRESET" detect battery 2>&1 | awk -F'|' '$1=="GPU" {print $0}'; }
mkdir -p "$TMP/proc/sys/vm" "$TMP/data"
S1=$(mkgpu exact "150000000 257000000 345000000 427000000 499200000 585000000" 427000000 msm-adreno-tz)
S2=$(mkgpu lower "150000000 257000000 345000000 400000000 499200000 585000000" 400000000 msm-adreno-tz)
S3=$(mkgpu higher "150000000 257000000 345000000 400000000 499200000 585000000" 585000000 msm-adreno-tz)
S4=$(mkgpu notable "" 427000000 msm-adreno-tz)
S5=$(mkgpu rejected "150000000 257000000 345000000 400000000 499200000 585000000" 400000000 simple_ondemand)
S6=$(mkgpu lowest "500000000 600000000" 500000000 msm-adreno-tz 500000000)
S7=$(mkgpu mismatch "150000000 257000000 345000000 400000000 499200000 585000000" 345000000 msm-adreno-tz)
has_v() { case "$1" in *Battery-ceiling-readback-verified*) echo verified;; *) echo unverified;; esac; }
echo "   sample: $(gpu_note "$S2" | cut -c1-200)"
eq "C1 exact OPP 427 MHz is verified"             "$(has_v "$(gpu_note "$S1")")" verified
eq "C2 OPP-adjusted ceiling (400 MHz) is verified" "$(has_v "$(gpu_note "$S2")")" verified
eq "C3 unsafe higher max (585 MHz) is rejected"   "$(has_v "$(gpu_note "$S3")")" unverified
eq "C4 no OPP table, readback equals target"      "$(has_v "$(gpu_note "$S4")")" verified
eq "C5 rejected governor is not reported verified" "$(has_v "$(gpu_note "$S5")")" unverified
eq "C6 request below every OPP: lowest OPP accepted" "$(has_v "$(gpu_note "$S6")")" verified
eq "C7 readback differs from the picked OPP: rejected" "$(has_v "$(gpu_note "$S7")")" unverified

echo "== D. exact package matching (spoof.sh cfg_has_pkg)"
sed -n '/^cfg_has_pkg() {/,/^}/p' "$SPOOF" > "$TMP/cfg.sh"
cfg() { ( FCFG="$TMP/cfg.toml"; printf '%s\n' "$1" > "$FCFG"; . "$TMP/cfg.sh"; cfg_has_pkg "$2" && echo yes || echo no ); }
eq "D1 com.game vs only com.game.lite"          "$(cfg '[[apps]]
package = "com.game.lite"' com.game)" no
eq "D2 com.game.lite present"                    "$(cfg '[[apps]]
package = "com.game.lite"' com.game.lite)" yes
eq "D3 com.game vs com.example.game"             "$(cfg 'package = "com.example.game"' com.game)" no
eq "D4 dot is literal, not regex (comXgame)"     "$(cfg 'package = "comXgame"' com.game)" no
eq "D5 plus sign is literal"                     "$(cfg 'package = "com.aab"' 'com.a+b')" no
eq "D6 plus sign exact match"                    "$(cfg 'package = "com.a+b"' 'com.a+b')" yes
eq "D7 comment lines ignored"                    "$(cfg '# package = "com.game"' com.game)" no
eq "D8 packages array entry"                     "$(cfg 'packages = ["com.x", "com.game"]' com.game)" yes
eq "D9 empty package refused"                    "$(cfg 'package = "com.game"' '')" no
eq "D10 grep -q \"\$pkg\" no longer used for status" "$(grep -c 'grep -q "\$pkg" "\$FCFG"' "$SPOOF")" 0

echo "== E. FC backend cleanup"
eq "E1 exactly one thermal_verify definition"    "$(grep -c '^thermal_verify()' "$BACKEND")" 1
eq "E2 no undefined MODE_NODES reference"        "$(grep -c 'MODE_NODES' "$BACKEND")" 0
eq "E3 dead cap_node_verified removed"           "$(grep -c 'cap_node_verified' "$BACKEND")" 0
sh -n "$BACKEND"; yes_ "E4 backend.sh syntax" "$?"
setup_fc() { # name
  local W="$TMP/fc_$1"; local F="$W/fake"; local P="$F/sys/class/power_supply"; local Q="$F/sys/class/qcom-battery"
  local D="$F/data/adb/rog_manager/fc"
  mkdir -p "$P/battery" "$P/usb" "$P/bms" "$Q" "$D" "$W/exp"
  sed 's#/sys/class/power_supply#'"$P"'#g; s#/sys/class/qcom-battery#'"$Q"'#g; s#/data/adb/rog_manager/fc#'"$D"'#g' "$BACKEND" > "$D/backend.sh"
  echo 8000000 > "$P/battery/constant_charge_current_max"; echo 1 > "$P/battery/battery_charging_enabled"
  echo 0 > "$P/battery/input_suspend"; echo 50 > "$P/battery/capacity"; echo Charging > "$P/battery/status"
  echo -3000000 > "$P/battery/current_now"; echo 4000000 > "$P/battery/voltage_now"; echo 250 > "$P/battery/temp"
  echo 1 > "$P/usb/present"; echo 1 > "$P/usb/online"; echo 450 > "$P/bms/temp_warm"
  echo 1000000 > "$Q/restrict_cur"; echo 0 > "$Q/restrict_chg"
  echo "$W"
}
W=$(setup_fc exp); F="$W/fake"; D="$F/data/adb/rog_manager/fc"
( cd "$W"; FAKE="$F" FC_EXPORT_DIR="$W/exp" timeout 60 sh "$D/backend.sh" export > "$W/export.out" 2>&1 )
exf=$(ls "$W"/exp/rog-fc-export-*.txt 2>/dev/null | head -1)
eq "E5 export returns OK|path"                   "$(grep -c '^OK|' "$W/export.out")" 1
yes_ "E6 export file has APPLIED/CONFIG/NODES/SYSFS sections" "$( [ -n "$exf" ] && grep -q '== APPLIED' "$exf" && grep -q '== CONFIG' "$exf" && grep -q '== NODES' "$exf" && grep -q '== SYSFS' "$exf"; echo $?)"
eq "E7 export no longer prints the empty MODE section" "$(grep -c '== MODE (mode file' "$exf" 2>/dev/null)" 0
# unsupported nodes: no QCOM pair and no FCC node -> refuse, write nothing
W=$(setup_fc unsup); F="$W/fake"; D="$F/data/adb/rog_manager/fc"; P="$F/sys/class/power_supply"
rm -rf "$F/sys/class/qcom-battery"; rm -f "$P/battery/constant_charge_current_max"
( cd "$W"; timeout 60 sh "$D/backend.sh" charge on:3000 > "$W/on.out" 2>&1 )
eq "E8 unsupported node: charge ON is refused"   "$(grep -c '^OK' "$W/on.out")" 0
eq "E9 unsupported node: constant_charge_current never created" "$([ -e "$P/battery/constant_charge_current" ] && echo created || echo none)" none
# QCOM nodes are not used by the supported FCC path; kernel-owned values remain unchanged.
W=$(setup_fc qcom); F="$W/fake"; D="$F/data/adb/rog_manager/fc"; Q="$F/sys/class/qcom-battery"; P="$F/sys/class/power_supply"
( cd "$W"; timeout 60 sh "$D/backend.sh" charge on:4000 > /dev/null 2>&1; timeout 60 sh "$D/backend.sh" charge off > /dev/null 2>&1 )
eq "E10 QCOM restrict_cur remains kernel-owned"  "$(cat "$Q/restrict_cur")" 1000000
eq "E11 QCOM restrict_chg remains kernel-owned"  "$(cat "$Q/restrict_chg")" 0
eq "E12 supported FCC path restores battery FCC node" "$(cat "$P/battery/constant_charge_current_max")" 8000000

echo "== F. uninstall with Charge Limit HOLD active"
UW="$TMP/un"; UF="$UW/fake"; UR="$UF/data/adb/rog_manager"; UD="$UR/fc"; UP="$UF/sys/class/power_supply"; UB="$UP/battery"
mkdir -p "$UB" "$UP/usb" "$UP/bms" "$UF/sys/class/qcom-battery" "$UD" "$UR/rog" "$UW/fpstmp" "$UW/bin"
sed 's#/sys/class/power_supply#'"$UP"'#g; s#/sys/class/qcom-battery#'"$UF/sys/class/qcom-battery"'#g; s#/data/adb/rog_manager/fc#'"$UD"'#g' "$BACKEND" > "$UD/backend.sh"
cp "$UD/backend.sh" "$UW/backend.real"
printf 'limit_on=1\nlimit_stop=89\nlimit_resume=70\nlimit_gap=19\ncur_on=0\nlimit=4000\n' > "$UD/config"
echo 1 > "$UB/battery_charging_enabled"; echo 0 > "$UB/input_suspend"; echo 89 > "$UB/capacity"
echo Charging > "$UB/status"; echo -3000000 > "$UB/current_now"; echo 4000000 > "$UB/voltage_now"; echo 250 > "$UB/temp"
echo 1 > "$UP/usb/present"; echo 1 > "$UP/usb/online"; echo 450 > "$UP/bms/temp_warm"
echo 8000000 > "$UB/constant_charge_current_max"
# fake charger: current follows battery_charging_enabled
( while :; do if [ "$(cat "$UB/battery_charging_enabled" 2>/dev/null)" = 0 ]; then echo 0 > "$UB/current_now"; echo "Not charging" > "$UB/status"; else echo -3000000 > "$UB/current_now"; echo Charging > "$UB/status"; fi; sleep 0.3; done ) &
BGPIDS="$BGPIDS $!"
( cd "$UW"; timeout 60 sh "$UD/backend.sh" tick >/dev/null 2>&1 )
eq "F1 precondition: HOLD is active (charging disabled)" "$(cat "$UB/battery_charging_enabled")" 0
eq "F2 precondition: HOLD journal says ce"       "$(cat "$UD/hold" 2>/dev/null)" ce
# fake daemons whose command lines match the uninstall patterns, plus a fake pm
for d in "$UD/service.sh" "$UR/rog/service.sh" "$UR/rog/gamed.sh"; do printf '#!/bin/sh\nwhile :; do sleep 1; done\n' > "$d"; sh "$d" & BGPIDS="$BGPIDS $!"; done
mkdir -p "$UW/service.d"; touch "$UW/pm_installed"; echo stale > "$UW/fpstmp/x"; echo 451 > "$UR/.aio-module-version"; echo rog_manager > "$UR/.aio-module-id"
cat > "$UW/bin/pm" <<EOF
#!/bin/sh
case "\$1" in
  path)
    if [ "\$2" = android ]; then echo package:/system/framework/framework-res.apk; exit 0; fi
    if [ -f "$UW/pm_installed" ]; then echo package:/data/app/com.kynos88.rog/base.apk; exit 0; fi
    echo "Unable to find package: \$2" >&2; exit 1 ;;
  list)
    if [ -f "$UW/pm_installed" ]; then echo package:com.kynos88.rog; fi
    exit 0 ;;
  uninstall) echo "\$*" >> "$UW/pm.log"; rm -f "$UW/pm_installed" ;;
esac
EOF
chmod +x "$UW/bin/pm"
cat > "$UW/bin/getprop" <<'EOF'
#!/bin/sh
[ "$1" = sys.boot_completed ] && { echo 1; exit 0; }
exit 0
EOF
chmod +x "$UW/bin/getprop"
run_un() { ( PATH="$UW/bin:$PATH" ROG_PM="$UW/bin/pm" ROG_ROOT="$UR" ROG_FPS_TMP="$UW/fpstmp" ROG_APK_PKG=com.kynos88.rog ROG_RECOVERY_HOOK="$UW/service.d/rogmanager-fc-recovery.sh" timeout 90 sh "$UNINSTALL" >/dev/null 2>&1 ); echo $?; }
# 1st run: restore is made to fail (interrupted/unsafe restore) -> journals must be kept, nothing deleted
printf '#!/bin/sh\necho "ERR|simulated restore failure"; exit 1\n' > "$UD/backend.sh"
eq "F3 uninstall exits 0 even when restore fails" "$(run_un)" 0
eq "F4 marker created"                           "$([ -f "$UR/rog/.uninstalling" ] && echo yes || echo no)" yes
eq "F5 FC and ROG daemons stopped"               "$(pgrep -f "$UR/rog/gamed.sh|$UR/rog/service.sh|$UD/service.sh" | wc -l | tr -d ' ')" 0
eq "F6 failed restore: HOLD journal kept for retry" "$(cat "$UD/hold" 2>/dev/null)" ce
eq "F7 failed restore: charging still held (never half-restored)" "$(cat "$UB/battery_charging_enabled")" 0
eq "F8 failed restore is logged as incomplete"   "$(grep -c 'SHUTDOWN_RESTORE_INCOMPLETE' "$UR/logs/aio-uninstall.log")" 1
eq "F9a failed restore: AIO ownership markers kept" "$([ -f "$UR/.aio-module-version" ] && echo kept || echo gone)" kept
eq "F9b failed restore: APK remains installed" "$([ -f "$UW/pm_installed" ] && echo kept || echo gone)" kept
eq "F9c failed restore: persistent recovery hook installed" "$([ -x "$UW/service.d/rogmanager-fc-recovery.sh" ] && echo kept || echo gone)" kept
eq "F9 data under rogbattery root is not deleted" "$([ -d "$UD" ] && [ -f "$UD/config" ] && echo kept || echo lost)" kept
# 2nd run with the real backend: HOLD released through the ownership journal
cp "$UW/backend.real" "$UD/backend.sh"
mkdir -p "$UW/fpstmp"; echo stale > "$UW/fpstmp/y"
eq "F10 retry exits 0"                           "$(run_un)" 0
eq "F10a service.d recovery completes deferred PM work" "$(PATH="$UW/bin:$PATH" ROG_PM="$UW/bin/pm" ROG_ROOT="$UR" ROG_FPS_TMP="$UW/fpstmp" ROG_APK_PKG=com.kynos88.rog ROG_RECOVERY_HOOK="$UW/service.d/rogmanager-fc-recovery.sh" sh "$UW/service.d/rogmanager-fc-recovery.sh" >/dev/null 2>&1; echo $?)" 0
eq "F11 HOLD released: charging re-enabled"      "$(cat "$UB/battery_charging_enabled")" 1
eq "F12 HOLD journal cleared"                    "$([ -e "$UD/hold" ] && echo present || echo gone)" gone
eq "F13 original FCC node untouched"             "$(cat "$UB/constant_charge_current_max")" 8000000
eq "F14 FPS temp dir cleaned"                    "$([ -d "$UW/fpstmp" ] && echo present || echo gone)" gone
eq "F15 verified restore then full purge: ROG root removed" "$([ -e "$UR" ] && echo present || echo gone)" gone
eq "F15a successful restore: AIO ownership markers removed (standalone installer no longer blocked)" "$([ -f "$UR/.aio-module-version" ] || [ -f "$UR/.aio-module-id" ] && echo present || echo gone)" gone
eq "F15b successful direct retry: recovery hook removed after APK uninstall" "$([ -e "$UW/service.d/rogmanager-fc-recovery.sh" ] && echo present || echo gone)" gone
eq "F16 app uninstalled exactly once"            "$(wc -l < "$UW/pm.log" | tr -d ' ')" 1
# idempotent third run
eq "F17 third run is idempotent (rc 0)"          "$(run_un)" 0
eq "F18 third run does not call pm uninstall again" "$(wc -l < "$UW/pm.log" | tr -d ' ')" 1
eq "F19 uninstall.sh syntax (sh -n)"             "$(sh -n "$UNINSTALL" && echo ok)" ok

echo "== G. service.sh PackageManager ordering"
SV="$ROOT/aio-template/service.sh"
eq "G1 no top-level pm path/uninstall before the worker" "$(awk '/^wait_pm_ready\(\)/{exit} /pm (path|uninstall) com.kynos88.rogbattery/{n++} END{print n+0}' "$SV")" 0
eq "G2 APK install worker gates legacy cleanup in background chain" "$(awk '/^  if apk_install_worker; then/{a=NR} /^    legacy_pkg_cleanup \|\|/{b=NR} END{print (a>0 && b>a)?"ordered":"missing"}' "$SV")" ordered
eq "G3 cleanup waits for PackageManager first"   "$(sed -n '/^legacy_pkg_cleanup()/,/^}/p' "$SV" | grep -c 'wait_pm_ready')" 1
eq "G4 cleanup never targets the current package" "$(sed -n '/^legacy_pkg_cleanup()/,/^}/p' "$SV" | grep -c '\[ "\$LEGACY_PKG" != "\$CURRENT_PKG" \]')" 1
eq "G5 wait is bounded"                          "$(sed -n '/^wait_pm_ready()/,/^}/p' "$SV" | grep -c -- '-lt 12')" 1
eq "G6 new package verification guards legacy cleanup" "$(sed -n '/^legacy_pkg_cleanup()/,/^}/p' "$SV" | grep -c 'apk_verified')" 1

echo
echo "RESULT PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
