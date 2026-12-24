#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
TMP="${TMPDIR:-/tmp}/rog-v893-test-$$"
mkdir -p "$TMP"
trap 'rm -rf "$TMP"' EXIT
GAMED="$ROOT/app/src/main/assets/payload/rog/gamed.sh"
awk '/^game_task_in_recents\(\) \{/ { p=1 } p { print } p && /^}/ { exit }' "$GAMED" > "$TMP/function.sh"
cat >> "$TMP/function.sh" <<'EOF'
dumpsys() { cat "$FIXTURE"; }
EOF
# Hidden task metadata must not keep a swiped-away game alive.
cat > "$TMP/hidden.txt" <<'EOF'
mHiddenTasks=[Task{669b2e #113 type=standard A=10367:com.mobile.legends}]
Recent tasks:
  * Recent #0: Task{abc #114 type=standard A=10333:com.termux}
EOF
FIXTURE="$TMP/hidden.txt"; export FIXTURE
. "$TMP/function.sh"
if game_task_in_recents com.mobile.legends; then HIDDEN=yes; else HIDDEN=no; fi
ok hidden_task_ignored "$HIDDEN" no
# Actual Recent task entry must be detected.
cat > "$TMP/active.txt" <<'EOF'
mHiddenTasks=[]
Recent tasks:
  * Recent #0: Task{abc #113 type=standard A=10367:com.mobile.legends}
EOF
FIXTURE="$TMP/active.txt"; export FIXTURE
if game_task_in_recents com.mobile.legends; then ACTIVE=yes; else ACTIVE=no; fi
ok active_recent_detected "$ACTIVE" yes
# Exact package matching must reject similarly named packages.
sed 's/com.mobile.legends/com.mobile.legends.lite/' "$TMP/active.txt" > "$TMP/similar.txt"
FIXTURE="$TMP/similar.txt"; export FIXTURE
if game_task_in_recents com.mobile.legends; then EXACT=no; else EXACT=yes; fi
ok exact_package_match "$EXACT" yes
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
READER="$ROOT/app/src/main/java/com/kynos88/rog/DeviceDashboardReader.kt"
ok independent_frequency_sampler "$(grep -c 'fun readLiveFrequencies()' "$READER")" 1
ok independent_frequency_worker "$(grep -c 'frequencyWorker' "$MAIN")" 3
ok nav_selected_state_animator "$(grep -c 'applyNavState' "$MAIN")" 2
ok clear_wallpaper_action "$(grep -c 'secondaryButton("Clear (Wallpaper)")' "$MAIN")" 0
ok wallpaper_pending_stage "$(grep -c 'glassStudioPendingWallpaperPath' "$MAIN")" 9
ok wallpaper_cancel_restore "$(grep -c 'if (!studioChangesCommitted)' "$MAIN")" 1
ok wallpaper_atomic_commit "$(grep -c 'android.system.Os.rename' "$MAIN")" 1
ok custom_wallpaper_palette_reset "$(grep -c 'palette = if (backdropMode == "palette") (palette + 1) % wpCount else 0' "$MAIN")" 1
ok app_version_code "$(sed -n 's/^APK_VERSION_CODE=//p' "$ROOT/version.properties")" 1
ok standalone_payload_version "$(grep '^VERSION=' "$ROOT/app/src/main/assets/payload/install-root.sh" | cut -d= -f2)" 39
ok installer_asset_bundle_version "$(sed -n 's/.*ASSET_BUNDLE_VERSION = "\([0-9]*\)".*/\1/p' "$ROOT/app/src/main/java/com/kynos88/rog/RootEngineInstaller.kt")" 39
ok installer_runtime_payload_version "$(sed -n 's/.*RUNTIME_VERSION = "\([0-9]*\)".*/\1/p' "$ROOT/app/src/main/java/com/kynos88/rog/RootEngineInstaller.kt")" 39
ok aio_package_module_code "$(sed -n 's/^AIO_VERSION_CODE=//p' "$ROOT/version.properties")" 1
ok aio_template_module_code "$(grep '^versionCode=' "$ROOT/aio-template/module.prop" | cut -d= -f2)" "$(sed -n 's/^AIO_VERSION_CODE=//p' "$ROOT/version.properties")"

# FC integrity manifest must match the final payload.
FC_DIR="$ROOT/app/src/main/assets/payload/fc"
EXPECTED_BACKEND=$(sha256sum "$FC_DIR/backend.sh" | cut -d' ' -f1)
RECORDED_BACKEND=$(sed -n 's/  backend.sh$//p' "$FC_DIR/integrity.sha256")
ok fc_integrity_manifest "${RECORDED_BACKEND}" "$EXPECTED_BACKEND"

printf 'RESULT PASS=%s FAIL=%s\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
