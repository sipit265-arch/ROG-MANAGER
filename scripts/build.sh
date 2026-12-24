#!/data/data/com.termux/files/usr/bin/bash
# ROG MANAGER Beta 1.0 release build: targeted checks + APK/AIO pairing.
rm -rf "$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/payload/rog/.bin"
set -Eeuo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUTDIR="${1:-/sdcard/Download}"
LOG_DIR="${2:-$HOME/ROG-RELEASE-LOGS}"
EXPECTED_SIGNER_SHA256="088927c763447ebbbefd7b86690db0a74850cfa1f24a43e22d1dd3a3e2b2f67b"
VERSION_FILE="$ROOT/version.properties"
[ -s "$VERSION_FILE" ] || { echo "ERROR: canonical version file missing: $VERSION_FILE"; exit 1; }
version_value() { sed -n "s/^$1=//p" "$VERSION_FILE" | head -n1 | tr -d '\r'; }
VERSION_NAME="$(version_value VERSION_NAME)"
APK_VERSION_CODE="$(version_value APK_VERSION_CODE)"
AIO_VERSION_CODE="$(version_value AIO_VERSION_CODE)"
ENGINE_VERSION_CODE="$(version_value ENGINE_VERSION_CODE)"
[ -n "$VERSION_NAME" ] && [ -n "$APK_VERSION_CODE" ] && [ -n "$AIO_VERSION_CODE" ] && [ -n "$ENGINE_VERSION_CODE" ] || { echo 'ERROR: incomplete canonical version contract'; exit 1; }
APK_NAME="ROGMANAGER-BETA-1.0.apk"
AIO_NAME="ROGMANAGER-AIO-KSU-BETA-1.0.zip"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
OUTAPK="$OUTDIR/$APK_NAME"
OUTAIO="$OUTDIR/$AIO_NAME"
STAGE_DIR=""
PUBLISHED_APK=0
PUBLISHED_AIO=0
PAIR_PUBLISHED=0

mkdir -p "$LOG_DIR" "$OUTDIR"
LOG="$(mktemp "$LOG_DIR/ROG-BETA1.0-BUILD-XXXXXX.log")"
exec > >(tee -a "$LOG") 2>&1
TEE_PID=$!

# The clipboard is set from $(cat file), which drops trailing newlines; compare the same way.
same_text() { cmp -s <(printf '%s' "$(cat "$1")") <(printf '%s' "$(cat "$2")"); }

finish() {
  RC=$?
  trap - EXIT
  set +e
  if [ "$PAIR_PUBLISHED" -ne 1 ]; then
    [ "$PUBLISHED_APK" -eq 1 ] && rm -f -- "$OUTAPK"
    [ "$PUBLISHED_AIO" -eq 1 ] && rm -f -- "$OUTAIO"
  fi
  [ -n "$STAGE_DIR" ] && [ -d "$STAGE_DIR" ] && rm -rf -- "$STAGE_DIR"
  echo
  echo '========== BETA 1.0 RELEASE BUILD FINISH =========='
  echo "BUILD_EXIT_CODE=$RC"
  echo "LOG=$LOG"
echo "RELEASE_VERSION=$VERSION_NAME"
echo "APK_VERSION_CODE=$APK_VERSION_CODE"
echo "AIO_VERSION_CODE=$AIO_VERSION_CODE"
echo "ENGINE_VERSION_CODE=$ENGINE_VERSION_CODE"
  if [ "$RC" -eq 0 ] && [ "$PAIR_PUBLISHED" -eq 1 ]; then
    echo 'RESULT=APK_AIO_PAIR_VERIFIED'
    echo "APK=$OUTAPK"
    echo "AIO=$OUTAIO"
    sha256sum "$OUTAPK" "$OUTAIO"
  else
    echo 'RESULT=STOPPED_DO_NOT_INSTALL'
  fi
  echo '======================================='
  REPORT="${LOG%.log}-REPORT.txt"
  {
    echo '========== BETA 1.0 SHORT REPORT =========='
    echo "EXIT_CODE=$RC"
    if [ "$RC" -eq 0 ] && [ "$PAIR_PUBLISHED" -eq 1 ]; then
      echo 'RELEASE_PAIR=PASS'
      echo "APK=$OUTAPK"
      echo "AIO=$OUTAIO"
      [ -s "$OUTAPK" ] && echo "APK_SHA256=$(sha256sum "$OUTAPK" | cut -d' ' -f1)"
      [ -s "$OUTAIO" ] && echo "AIO_SHA256=$(sha256sum "$OUTAIO" | cut -d' ' -f1)"
    else
      echo 'RELEASE_PAIR=FAIL_DO_NOT_INSTALL'
    fi
    echo "LOG=$LOG"
    echo "REPORT=$REPORT"
    echo 'CLIPBOARD_VERIFY=PENDING'
  } > "$REPORT"
  cat "$REPORT"
  VERIFY="${REPORT%.txt}-CLIPBOARD-VERIFY.txt"
  if command -v termux-clipboard-set >/dev/null 2>&1 && command -v termux-clipboard-get >/dev/null 2>&1; then
    # Use command substitution for moderate reports; stdin redirection is unreliable
    # on some Termux clipboard versions. Verify the final report byte-for-byte.
    if termux-clipboard-set "$(cat "$REPORT")" &&
       termux-clipboard-get > "$VERIFY" &&
       same_text "$REPORT" "$VERIFY"; then
      sed -i 's/^CLIPBOARD_VERIFY=PENDING$/CLIPBOARD_VERIFY=PASS/' "$REPORT"
      if termux-clipboard-set "$(cat "$REPORT")" &&
         termux-clipboard-get > "$VERIFY" &&
         same_text "$REPORT" "$VERIFY"; then
        echo 'CLIPBOARD_VERIFY=PASS'
      else
        sed -i 's/^CLIPBOARD_VERIFY=PASS$/CLIPBOARD_VERIFY=FAIL/' "$REPORT"
        termux-clipboard-set "$(cat "$REPORT")" >/dev/null 2>&1 || true
        echo 'CLIPBOARD_VERIFY=FAIL'
      fi
    else
      sed -i 's/^CLIPBOARD_VERIFY=PENDING$/CLIPBOARD_VERIFY=FAIL/' "$REPORT"
      termux-clipboard-set "$(cat "$REPORT")" >/dev/null 2>&1 || true
      echo 'CLIPBOARD_VERIFY=FAIL'
    fi
    rm -f "$VERIFY"
  else
    sed -i 's/^CLIPBOARD_VERIFY=PENDING$/CLIPBOARD_VERIFY=UNAVAILABLE/' "$REPORT"
    echo 'CLIPBOARD_VERIFY=UNAVAILABLE'
  fi
  # Flush the full log only after the concise report and clipboard check are complete.
  exec 1>&- 2>&-
  wait "$TEE_PID" 2>/dev/null
  exit "$RC"
}
trap finish EXIT

cd "$ROOT"
echo '========== ROG MANAGER BETA 1.0 RELEASE BUILD =========='
date
echo "SOURCE_ROOT=$ROOT"
echo "OUTDIR=$OUTDIR"
echo "LOG=$LOG"

# Preflight: never reuse or overwrite prior release artifacts.
[ ! -e "$OUTAPK" ] || { echo "ERROR: output exists; refusing overwrite: $OUTAPK"; exit 1; }
[ ! -e "$OUTAIO" ] || { echo "ERROR: output exists; refusing overwrite: $OUTAIO"; exit 1; }
[ -s SOURCE-TREE-SHA256.txt ] || { echo 'ERROR: source manifest missing'; exit 1; }

for c in java gradle unzip zip sha256sum tee cmp python3; do
  command -v "$c" >/dev/null 2>&1 || { echo "ERROR: missing dependency: $c"; exit 1; }
done
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
[ -d "$ANDROID_HOME/platforms/android-36" ] || { echo "ERROR: Android SDK platform 36 missing: $ANDROID_HOME"; exit 1; }
for d in "$ANDROID_HOME"/build-tools/* "$ANDROID_HOME"/cmdline-tools/*/bin; do
  [ -d "$d" ] && PATH="$d:$PATH"
done
export PATH
command -v apkanalyzer >/dev/null 2>&1 || { echo 'ERROR: apkanalyzer missing from Android SDK'; exit 1; }
command -v apksigner >/dev/null 2>&1 || { echo 'ERROR: apksigner missing from Android SDK'; exit 1; }

printf '\n[1/7] Verify source manifest\n'
sha256sum -c SOURCE-TREE-SHA256.txt

printf '\n[2/7] Run focused Beta 1.0 contracts (previous full regression results are not repeated)\n'
bash tests/ui/dashboard-picker-theme-contract.sh
bash tests/ui/wallpaper-backdrop-contract.sh
bash tests/version-consistency-check.sh
bash tests/asset-cleanup-audit.sh
bash tests/source-size-payload-contract.sh
bash tests/release-signer-pin-contract.sh
bash tests/aio-packager-source-only-contract.sh
bash tests/aio-release-safety-regression.sh
bash tests/installer/standalone-install-snapshot-order-test.sh
bash tests/source-merge-regression.sh
python3 tests/manifest-wellformed-test.py
bash tests/ui/dashboard-refresh-view-reuse-contract.sh
bash tests/ui/startup-view-parent-contract.sh
bash tests/settings-tab-contract.sh
bash tests/battery-monitor-options-contract.sh
bash tests/battery-background-power-contract.sh
bash tests/battery-cpu-rog-contract.sh
bash tests/cpu/live-root-frequency-contract.sh
bash tests/ui/battery-cpu-ui-regression-audit.sh
bash tests/ui/background-power-contract.sh
bash tests/ui/round4-ui-contract.sh
bash tests/ui/round7-findings-contract.sh
bash tests/app-freezer-contract.sh
bash tests/app-freezer-runtime-test.sh
bash tests/app-freezer-batch-ui-contract.sh
bash tests/rog/restore-defaults-runtime-test.sh
bash tests/rog/restore-defaults-contract.sh
bash tests/fps/overlay-welcome-regression.sh
bash tests/fps/fps-retention-observer-test.sh
bash tests/net-switcher-backend-test.sh
bash tests/thermal-disable-restore-test.sh
bash tests/thermal-hot-sensor-validation-test.sh
bash tests/thermal-sensor-lowf-contract.sh
bash tests/fps/thermal-snapshot-test.sh
bash tests/rog/qs-profile-tile-sync-test.sh
bash tests/rog/run-service-supervisor-regression.sh
bash tests/root-permission-resume-sync-test.sh
bash tests/thermal-disable-qs-tile-contract.sh
bash tests/thermal-ultimatum-safety-contract.sh
bash tests/qs-icon-contract.sh
timeout 300s bash tests/fps/daemon-tick-test.sh
bash tests/fps/stage9-hardening-test.sh
bash tests/fps/telemetry-ipc-contract.sh
bash tests/fps/retry-init-contract.sh
bash tests/fps/battery-producer-test.sh
bash tests/fps/auto-overlay-contract.sh
bash tests/rog/run-app-profile-regression.sh
bash tests/rog/run-app-profile-restore-audit.sh
bash tests/faker/run-tests.sh
bash tests/perfmon/run-feature-contract.sh
bash tests/perfmon/manual-automatic-mode-contract.sh
bash tests/perfmon/rogmanager-dashboard-contract.sh
bash tests/net-switcher-beta10-snapshot-contract.sh
bash tests/net-switcher-legacy-state-test.sh
bash tests/ui/permission-gate-fps-contract.sh
bash tests/ui/welcome-and-fc-safety-contract.sh
bash tests/ui/mode-sync-contract.sh
bash tests/net-switcher-ui-contract.sh
bash tests/net-switcher-lifecycle-contract.sh
bash tests/ui/perfmon-snapshot-contract.sh
bash tests/perfmon/independent-fps-target-contract.sh
bash tests/perfmon/beta10-telemetry-contract.sh
bash tests/ui/runtime-feature-regression-contract.sh
bash tests/ui/permission-gate-contract.sh
sh tests/fps/fps-qs-integration-contract.sh
bash tests/fc-uninstall-recovery-test.sh
bash tests/runtime-regression-contract.sh
bash tests/aio-complete-uninstall-test.sh
bash tests/fps/overlay-state-regression.sh
bash tests/debug-report-contract.sh
bash tests/logging-release-contract.sh
bash tests/beta10-device-findings-contract.sh
bash tests/beta10-fps-notification-perfmon-contract.sh
bash tests/beta10-round4-contract.sh
bash tests/beta10-user-fixes-contract.sh
bash tests/fps/fps-overlay-welcome-contract.sh
bash tests/welcome/welcome-media-integration.sh
bash tests/fc/run-off-default-policy-tests.sh
bash tests/fc/run-fc-reset-isolation-tests.sh
bash tests/fc/run-fc-logic-tests.sh
bash tests/fc/run-fc-legacy-compatibility-tests.sh
bash tests/fc/run-legacy-profile-migration-tests.sh
bash tests/cpu/run-cpu-restore-tests.sh
bash tests/build10-regression.sh
bash tests/ui/cpu-frequency-selection-contract.sh
bash tests/cpu/cluster-current-frequency-range-test.sh
bash tests/cpu/live-root-frequency-contract.sh
bash tests/fc/run-fastcharge-tests.sh
bash tests/fc/run-readonly-fcc-fallback-tests.sh
bash tests/fc-runtime-cleanup-contract.sh
bash tests/fc/run-fastcharge-ui-contract.sh
bash tests/fc/run-ce-verification-window.sh
bash tests/fc/run-hold-external-override-tests.sh
bash tests/fc/run-hold-leak-verification-tests.sh
timeout 90s bash tests/fc/run-hold-input-suspend-fallback-tests.sh

printf '\n[3/7] Build APK from this exact Beta 1.0 source\n'
gradle --no-daemon :app:assembleDebug
[ -s "$APK" ] || { echo 'ERROR: APK not generated'; exit 1; }

printf '\n[4/7] Verify APK identity and signature\n'
PKG="$(apkanalyzer manifest application-id "$APK" | tail -n1 | tr -d '\r')"
CODE="$(apkanalyzer manifest version-code "$APK" | tail -n1 | tr -d '\r')"
NAME="$(apkanalyzer manifest version-name "$APK" | tail -n1 | tr -d '\r')"
printf 'PACKAGE=%s\nVERSION_CODE=%s\nVERSION_NAME=%s\n' "$PKG" "$CODE" "$NAME"
[ "$PKG" = 'com.kynos88.rog' ] && [ "$CODE" = "$APK_VERSION_CODE" ] && [ "$NAME" = "$VERSION_NAME" ] || { echo 'ERROR: APK identity mismatch'; exit 1; }
apksigner verify --verbose "$APK"
CERT_LINES="$(apksigner verify --print-certs "$APK" | awk '/certificate SHA-256 digest:/ { value=$NF; if (length(value)==64 && value ~ /^[[:xdigit:]]+$/) print tolower(value) }')"
CERT_COUNT="$(printf '%s\n' "$CERT_LINES" | sed '/^[[:space:]]*$/d' | wc -l | tr -d '[:space:]')"
CERT="$(printf '%s\n' "$CERT_LINES" | sed -n '1p')"
echo "EXPECTED_SIGNER=$EXPECTED_SIGNER_SHA256"
echo "ACTUAL_SIGNER=$CERT"
[ "$CERT_COUNT" = '1' ] && [ "$CERT" = "$EXPECTED_SIGNER_SHA256" ] || { echo 'ERROR: signing certificate pin mismatch or signer count invalid'; exit 1; }

printf '\n[5/7] Verify APK payload is byte-identical to Beta 1.0 source\n'
bash tests/apk-source-pairing-check.sh "$APK"

printf '\n[6/7] Build and validate AIO from same source + APK\n'
STAGE_DIR="$(mktemp -d "$OUTDIR/.rog-beta1.0-stage.XXXXXX")"
STAGED_APK="$STAGE_DIR/$APK_NAME"
STAGED_AIO="$STAGE_DIR/$AIO_NAME"
cp "$APK" "$STAGED_APK"
[ "$(sha256sum "$APK" | cut -d' ' -f1)" = "$(sha256sum "$STAGED_APK" | cut -d' ' -f1)" ] || { echo 'ERROR: staged APK SHA mismatch'; exit 1; }
bash scripts/package-aio.sh "$STAGED_APK" "$STAGED_AIO"
[ -s "$STAGED_AIO" ] || { echo 'ERROR: AIO not generated'; exit 1; }
unzip -tq "$STAGED_AIO"
EMBEDDED_APK_SHA="$(unzip -p "$STAGED_AIO" rog-manager.apk | sha256sum | cut -d' ' -f1)"
STAGED_APK_SHA="$(sha256sum "$STAGED_APK" | cut -d' ' -f1)"
[ "$EMBEDDED_APK_SHA" = "$STAGED_APK_SHA" ] || { echo 'ERROR: AIO embedded APK mismatch'; exit 1; }
echo "AIO_EMBEDDED_APK_SHA256=$EMBEDDED_APK_SHA"

printf '\n[7/7] Publish verified pair without overwriting\n'
[ ! -e "$OUTAPK" ] && [ ! -e "$OUTAIO" ] || { echo 'ERROR: destination appeared during build'; exit 1; }
mv -n "$STAGED_APK" "$OUTAPK"
[ ! -e "$STAGED_APK" ] || { echo 'ERROR: APK publish refused'; exit 1; }
PUBLISHED_APK=1
mv -n "$STAGED_AIO" "$OUTAIO"
[ ! -e "$STAGED_AIO" ] || { echo 'ERROR: AIO publish refused'; exit 1; }
PUBLISHED_AIO=1
[ -s "$OUTAPK" ] && [ -s "$OUTAIO" ] || { echo 'ERROR: final pair incomplete'; exit 1; }
PAIR_PUBLISHED=1
echo 'RELEASE_PAIR=PASS'
