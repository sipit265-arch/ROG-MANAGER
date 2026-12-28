#!/bin/bash
# QS shrink regression: theme / identity-spoof operations must never write global display
# density, size or font scale, and display state is restorable from a pre-recorded snapshot.
# Static source analysis + fake wm/settings stubs. Nothing touches a device.
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT="$HERE/.."
APP="$ROOT/app/src/main"
SRC="$APP/assets/payload/rog"
MAIN="$APP/java/com/kynos88/rog/MainActivity.kt"
W=$(mktemp -d "${TMPDIR:-/tmp}/qs-density.XXXXXX")
trap 'rm -rf "${W:?}"' EXIT
PASS=0; FAIL=0
ok() { PASS=$((PASS+1)); echo "PASS $1"; }
ng() { FAIL=$((FAIL+1)); echo "FAIL $1"; }
chk() { if eval "$2"; then ok "$1"; else ng "$1"; fi; }

# ---- static: Glass Studio stays app-local ----
BLOCK=$(sed -n '/private fun showGlassStudio()/,/private fun liquidGlassDrawable/p' "$MAIN")
chk "Glass Studio block found" '[ -n "$BLOCK" ]'
chk "Glass Studio has no display/root command" '! printf "%s\n" "$BLOCK" | grep -Eiq "wm[[:space:]]+(density|size)|display_density|font_scale|cmd[[:space:]]+overlay|systemui|ProcessBuilder|Runtime\.getRuntime|RootShellSession|settings[[:space:]]+(put|delete)"'
# ---- static: no literal global display mutation anywhere in app source/assets ----
chk "no literal wm density/size, display_density, font_scale writes in source" '! grep -RInE "wm[[:space:]]+(density|size)|settings[[:space:]]+(put|delete)[[:space:]]+(system|secure)[[:space:]]+.*(display_density|font_scale)|resetprop[[:space:]].*(density|size)|cmd[[:space:]]+overlay[[:space:]]+(enable|disable)" "$APP" --include=*.kt --include=*.sh --include=*.xml'
# only spoof.sh display_restore may touch wm/settings for display state
chk "Kotlin never invokes display_restore automatically" '! grep -RIn "display_restore" "$APP/java"'
chk "only spoof.sh disp_apply writes wm/settings" '[ "$(grep -RIlE "^[[:space:]]*(if .*then )?(wm \"|settings (put|delete))" "$SRC" --include=*.sh | xargs -n1 basename | sort -u | tr "\n" " ")" = "spoof.sh " ]'
# ---- static: sync strips engine density overrides ----
chk "spoof.sh sync strips density keys" 'grep -q "strip_density \"\$FCFG.tmp\"" "$SRC/spoof.sh"'
chk "spoof.sh never emits a density key" '! grep -nE "echo \"density = " "$SRC/spoof.sh"'

# ---- dynamic: stubs ----
M="$W/mod"; FK="$W/faker"; BIN="$W/bin"; STATE="$W/state"
mkdir -p "$M/config" "$FK" "$BIN" "$STATE"
cp "$SRC/spoof.sh" "$SRC/game_lib.sh" "$M/"
# Test-only util shim: do not prepend /system/bin, which could bypass wm/settings stubs.
cat > "$M/util.sh" <<'UTIL'
# Intentionally empty: keep the harness PATH and fake display commands.
UTIL
# Fake wm: reads/writes $STATE, logs every WRITE to $W/writes.log
cat > "$BIN/wm" <<WM
#!/bin/sh
S="$STATE"
case "\$1:\${2:-}" in
  size:|density:)
    echo "Physical \$1: \$(cat \$S/phys_\$1)"
    [ -s "\$S/\$1" ] && echo "Override \$1: \$(cat \$S/\$1)"; exit 0 ;;
  *:reset) echo "wm \$*" >> "$W/writes.log"; rm -f "\$S/\$1"; exit 0 ;;
  *) echo "wm \$*" >> "$W/writes.log"; echo "\$2" > "\$S/\$1"; exit 0 ;;
esac
WM
cat > "$BIN/settings" <<ST
#!/bin/sh
S="$STATE"
case "\$1" in
  get) [ -s "\$S/font_scale" ] && cat "\$S/font_scale" || echo null ;;
  put) echo "settings \$*" >> "$W/writes.log"; echo "\$4" > "\$S/font_scale" ;;
  delete) echo "settings \$*" >> "$W/writes.log"; rm -f "\$S/font_scale" ;;
esac
ST
cat > "$BIN/pm" <<'PM'
#!/bin/sh
exit 1
PM
chmod +x "$BIN"/*
echo "1080x2400" > "$STATE/phys_size"; echo 440 > "$STATE/phys_density"
echo 392 > "$STATE/density"; echo 1.15 > "$STATE/font_scale"   # pre-existing user state
export PATH="$BIN:$PATH" FAKER_DIR="$FK"
SP="sh $M/spoof.sh"
: > "$W/writes.log"
# legacy config carrying engine density overrides outside our block
cat > "$FK/config.toml" <<'T'
[[apps]]
package = "com.legacy.game"
model = "X"
density = 280

[templates]
density=240
# density = 100 (comment must survive)
T
$SP add com.example.game rog8 >/dev/null; $SP sync >/dev/null; $SP del com.example.game >/dev/null
chk "spoof add/sync/del perform zero wm/settings writes" '[ ! -s "$W/writes.log" ]'
chk "density keys removed from config.toml" '! grep -Eq "^[[:space:]]*density[[:space:]]*=" "$FK/config.toml"'
chk "commented density line and other keys preserved" 'grep -q "# density = 100" "$FK/config.toml" && grep -q "package = \"com.legacy.game\"" "$FK/config.toml"'
chk "config backup kept" '[ -f "$FK/config.toml.anymore.bak" ] && grep -q "density = 280" "$FK/config.toml.anymore.bak"'
chk "density/size/font_scale untouched after sync" '[ "$(cat $STATE/density)" = 392 ] && [ "$(cat $STATE/font_scale)" = 1.15 ] && [ ! -e $STATE/size ]'

# snapshot -> simulate external drift -> restore returns EXACT prior values
$SP display_snapshot | grep -q '^OK|display_snapshot' && ok "display_snapshot recorded" || ng "display_snapshot recorded"
chk "snapshot holds recorded values" 'grep -Fxq density=392 "$M/config/display_snapshot" && grep -Fxq font_scale=1.15 "$M/config/display_snapshot" && grep -Fxq size=none "$M/config/display_snapshot"'
chk "snapshot itself performs no writes" '[ ! -s "$W/writes.log" ]'
echo 280 > "$STATE/density"; echo 1080x2000 > "$STATE/size"; rm -f "$STATE/font_scale"
$SP display_restore | grep -q '^OK|display_restored' && ok "display_restore ok" || ng "display_restore ok"
chk "density restored exactly" '[ "$(cat $STATE/density)" = 392 ]'
chk "size override cleared (was none)" '[ ! -e $STATE/size ]'
chk "font_scale restored exactly" '[ "$(cat $STATE/font_scale)" = 1.15 ]'
: > "$W/writes.log"; $SP display_restore >/dev/null
chk "restore is a no-op when state already matches" '[ ! -s "$W/writes.log" ]'
rm -f "$M/config/display_snapshot"
chk "restore without snapshot refuses, no guess" '! $SP display_restore | grep -q "^OK" && [ ! -s "$W/writes.log" ]'

echo "RESULT: $PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
