#!/data/data/com.termux/files/usr/bin/bash
# Pinned, reproducible standalone release build for ROG MANAGER V25.78.
# The canonical release key is always taken from the user-designated Download folder.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

OUTDIR="${1:-/storage/emulated/0/Download}"
LOGDIR="${ROG_LOG_DIR:-$HOME/ROG-RELEASE-LOGS}"
mkdir -p "$OUTDIR" "$LOGDIR"
LOG="$(mktemp "$LOGDIR/ROG-V25.78-BUILD-XXXXXX.log")"
APK_OUT="$OUTDIR/ROGMANAGER v-1.0.apk"
BUILT_APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
EXPECTED_SIGNER_SHA256="2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea"
KEY_DIR="/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY"
KEYSTORE="$KEY_DIR/rog-manager-release.p12"
PASSFILE="$KEY_DIR/password"
KEY_ALIAS="rogmanager_release"
TMP_CERT=""

log() { printf '%s\n' "$*" | tee -a "$LOG"; }
run_logged() {
  "$@" 2>&1 | tee -a "$LOG"
  local -a _pipe_status=("${PIPESTATUS[@]}")
  return "${_pipe_status[0]}"
}
finish() {
  local rc=$?
  trap - EXIT
  log "BUILD_EXIT_CODE=$rc"
  log "REPORT=$LOG"
  log "REPORT_BYTES=$(wc -c < "$LOG" | tr -d ' ')"
  if command -v termux-clipboard-set >/dev/null 2>&1 && command -v termux-clipboard-get >/dev/null 2>&1; then
    if termux-clipboard-set < "$LOG" && termux-clipboard-get | cmp -s - "$LOG"; then
      printf '%s\n' 'CLIPBOARD_VERIFY=PASS'
    else
      printf '%s\n' 'CLIPBOARD_VERIFY=FAIL'
    fi
  else
    printf '%s\n' 'CLIPBOARD_VERIFY=UNAVAILABLE'
  fi
  [ -z "$TMP_CERT" ] || rm -f "$TMP_CERT"
}
trap finish EXIT

[ -f "$HOME/.rog_release.env" ] && . "$HOME/.rog_release.env"

version_value() { sed -n "s/^$1=//p" "$ROOT/version.properties" | head -n 1 | tr -d '\r'; }
VERSION_NAME="$(version_value VERSION_NAME)"
APK_VERSION_CODE="$(version_value APK_VERSION_CODE)"
ENGINE_VERSION_CODE="$(version_value ENGINE_VERSION_CODE)"
[ -n "$VERSION_NAME" ] && [ -n "$APK_VERSION_CODE" ] && [ -n "$ENGINE_VERSION_CODE" ] || {
  log 'ERROR: incomplete version.properties'; exit 1;
}

# Do not inherit a stale ~/.config key path, alias, or password from an older build environment.
# The Download folder is the single canonical release-key source for this project.
[ -s "$KEYSTORE" ] || { log "ERROR: canonical release keystore missing: $KEYSTORE"; exit 1; }
[ -s "$PASSFILE" ] || { log "ERROR: canonical release password file missing: $PASSFILE"; exit 1; }
export ROG_KEYSTORE_PATH="$KEYSTORE"
export ROG_KEYSTORE_PASSWORD="$(tr -d '\r\n' < "$PASSFILE")"
export ROG_KEY_ALIAS="$KEY_ALIAS"
export ROG_KEY_PASSWORD="$ROG_KEYSTORE_PASSWORD"
[ -n "$ROG_KEYSTORE_PASSWORD" ] || { log 'ERROR: release keystore password is empty.'; exit 1; }

KEYTOOL="$(command -v keytool 2>/dev/null || true)"
if [ -z "$KEYTOOL" ] && [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/keytool" ]; then
  KEYTOOL="$JAVA_HOME/bin/keytool"
fi
[ -n "$KEYTOOL" ] && [ -x "$KEYTOOL" ] || { log 'ERROR: keytool unavailable; cannot preflight release certificate.'; exit 1; }
TMP_CERT="$(mktemp "$HOME/.rog-v25.78-cert-XXXXXX")"
log '========== ROG MANAGER V25.78 STANDALONE RELEASE BUILD =========='
log "SOURCE_ROOT=$ROOT"
log "OUTDIR=$OUTDIR"
log "VERSION_NAME=$VERSION_NAME (APK=$APK_VERSION_CODE ENGINE=$ENGINE_VERSION_CODE)"
log "SIGN_MODE=RELEASE ($ROG_KEY_ALIAS)"
log "KEYSTORE_PATH=$ROG_KEYSTORE_PATH"
log "KEYSTORE_PASSWORD_FILE=$PASSFILE"
log "EXPECTED_SIGNER_SHA256=$EXPECTED_SIGNER_SHA256"

if ! run_logged "$KEYTOOL" -exportcert -keystore "$ROG_KEYSTORE_PATH" -storetype PKCS12 \
    -storepass:file "$PASSFILE" -alias "$ROG_KEY_ALIAS" -file "$TMP_CERT"; then
  log 'ERROR: release keystore alias/password preflight failed.'; exit 1
fi
KEYSTORE_CERT_SHA256="$(sha256sum "$TMP_CERT" | awk '{print tolower($1)}')"
log "KEYSTORE_CERT_SHA256=$KEYSTORE_CERT_SHA256"
[ "$KEYSTORE_CERT_SHA256" = "$EXPECTED_SIGNER_SHA256" ] || {
  log 'ERROR: canonical keystore certificate does not match the pinned release identity; refusing to build.'
  exit 1
}
log 'KEYSTORE_PIN_VERIFY=PASS'

# Verify the checked-in source manifest and release-critical contracts before compiling.
if ! run_logged sha256sum -c "$ROOT/SOURCE-TREE-SHA256.txt"; then
  log 'ERROR: source-tree checksum verification failed.'; exit 1
fi
for _test in \
  tests/release-signer-pin-contract.sh \
  tests/release-runner-termux-contract.sh \
  tests/release-metadata-sync-contract.sh \
  tests/version-consistency-check.sh \
  tests/rog-manager-identity-contract.sh \
  tests/rog/v2573-audit-repair-contract.sh \
  tests/cpu/run-cpu-restore-tests.sh \
  tests/cpu-frequency-baseline-contract.sh \
  tests/rog/performance-transaction-contract.sh \
  tests/fc/run-fastcharge-tests.sh \
  tests/fc/fc-logic-smoke.sh \
  tests/fc/run-fc-reset-isolation-tests.sh \
  tests/thermal-hot-sensor-validation-test.sh \
  tests/debug-report-contract.sh \
  tests/temperature-live-refresh-contract.sh \
  tests/ui/thermal-perfmon-display-contract.sh \
  tests/thermal-sensor-lowf-contract.sh \
  tests/rog/v2573-adaptive-opp-runtime-test.sh; do
  if ! run_logged bash "$ROOT/$_test"; then
    log "ERROR: release pre-build contract failed: $_test"; exit 1
  fi
done

if ! run_logged gradle --no-daemon :app:assembleRelease; then
  log 'ERROR: Gradle release build failed.'; exit 1
fi
[ -s "$BUILT_APK" ] || { log "ERROR: APK output missing: $BUILT_APK"; exit 1; }

APKSIGNER="$(command -v apksigner 2>/dev/null || true)"
if [ -z "$APKSIGNER" ] && [ -n "${ANDROID_HOME:-}" ]; then
  for _candidate in "$ANDROID_HOME"/build-tools/*/apksigner; do [ -x "$_candidate" ] && APKSIGNER="$_candidate"; done
fi
[ -n "$APKSIGNER" ] && [ -x "$APKSIGNER" ] || { log 'ERROR: apksigner unavailable; cannot verify release certificate.'; exit 1; }
if ! VERIFY_OUT="$("$APKSIGNER" verify --verbose --print-certs "$BUILT_APK" 2>&1)"; then
  printf '%s\n' "$VERIFY_OUT" | tee -a "$LOG"
  log 'ERROR: APK signature verification failed.'; exit 1
fi
printf '%s\n' "$VERIFY_OUT" | tee -a "$LOG"
CERT="$(printf '%s\n' "$VERIFY_OUT" | sed -n 's/.*certificate SHA-256 digest:[[:space:]]*//Ip' | head -n 1 | tr -d ':[:space:]' | tr 'A-F' 'a-f')"
[ -n "$CERT" ] || { log 'ERROR: signer certificate digest not found.'; exit 1; }
log "ACTUAL_SIGNER_SHA256=$CERT"
[ "$CERT" = "$EXPECTED_SIGNER_SHA256" ] || { log 'ERROR: APK signer mismatch; refusing to publish update.'; exit 1; }

cp -f "$BUILT_APK" "$APK_OUT"
APK_SHA="$(sha256sum "$APK_OUT" | awk '{print $1}')"
log "APK=$APK_OUT"
log "APK_SHA256=$APK_SHA"
log "SIGNER_VERIFY=PASS"
log 'RESULT=STANDALONE_APK_READY'
log '==============================================================='
