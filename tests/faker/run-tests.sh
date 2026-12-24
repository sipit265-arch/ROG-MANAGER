#!/bin/bash
# Mock/dry-run tests for Device Faker registration and Force Stop (spoof.sh).
# Nothing touches the device: spoof.sh runs from a temp copy, pm/am are stubs, FAKER_DIR is a temp dir.
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
SRC="$HERE/../../app/src/main/assets/payload/rog"
W=$(mktemp -d "${TMPDIR:-/tmp}/faker-test.XXXXXX")
trap 'rm -rf "${W:?}"' EXIT
M="$W/mod"; FK="$W/faker"; BIN="$W/bin"
mkdir -p "$M/config" "$FK" "$BIN"
cp "$SRC/spoof.sh" "$SRC/game_lib.sh" "$SRC/util.sh" "$M/"
# Test-only PATH priority: keep pm/am mocks ahead of Android system binaries.
sed -i 's|PATH="$_ROG_BIN:/system/bin:/system/xbin:$PATH"|PATH="${ROG_TEST_BIN:+$ROG_TEST_BIN:}$_ROG_BIN:/system/bin:/system/xbin:$PATH"|' "$M/util.sh"
export ROG_TEST_BIN="$BIN"
# pm stub: "path PKG" succeeds only for packages listed in $W/installed
cat > "$BIN/pm" <<PMEOF
#!/bin/sh
[ "\$1" = path ] || exit 1
grep -qx "\$2" "$W/installed" 2>/dev/null && { echo "package:/data/app/\$2/base.apk"; exit 0; }
exit 1
PMEOF
# am stub: logs every call; AM_MODE=ok|denied|fail
cat > "$BIN/am" <<AMEOF
#!/bin/sh
echo "am \$*" >> "$W/am.log"
case "\${AM_MODE:-ok}" in
  ok) exit 0 ;;
  denied) echo "Permission denied" >&2; exit 1 ;;
  *) exit 1 ;;
esac
AMEOF
chmod +x "$BIN/pm" "$BIN/am"
export PATH="$BIN:$PATH" FAKER_DIR="$FK"
SP="sh $M/spoof.sh"
SAPPS="$M/config/spoof_apps"
PASS=0; FAIL=0
ok() { PASS=$((PASS+1)); echo "PASS $1"; }
ng() { FAIL=$((FAIL+1)); echo "FAIL $1: $2"; }
eq() { if [ "$2" = "$3" ]; then ok "$1"; else ng "$1" "got [$2] expected [$3]"; fi; }
reg()  { printf '%s\n' "$@" > "$W/installed"; }
rows() { $SP list | grep -c "^appprofile=$1|\|^appcustom=$1|" ; }
regcount() { awk -F'|' -v p="$1" '$1==p' "$SAPPS" | wc -l | tr -d ' '; }
reset() { rm -rf "$FK"/* "$M/config/spoof_apps" "$M/config/spoof_cfg" "$W/am.log" "$M/config/spoof_custom_apps" 2>/dev/null; : > "$M/config/spoof_custom_apps"; : > "$W/am.log" 2>/dev/null; reg com.whatsapp com.tencent.ig com.mobile.legends; }

echo "== 1. register apps and list them"
reset
$SP add com.whatsapp rog9 >/dev/null; $SP add com.tencent.ig rog8 >/dev/null
eq "1a both listed" "$(rows com.whatsapp)$(rows com.tencent.ig)" "11"
eq "1b installed flag set" "$($SP list | grep '^appprofile=com.whatsapp|' | cut -d'|' -f7)" 1

echo "== 2. list survives a new process (ROG MANAGER reopened)"
eq "2a still listed in fresh process" "$(rows com.whatsapp)" 1

echo "== 3. engine restart (boot sync) keeps list and config"
$SP sync >/dev/null
eq "3a list after sync" "$(rows com.tencent.ig)" 1
eq "3b config.toml has both packages" "$(grep -c '^package = ' "$FK/config.toml")" 2

echo "== 4. reboot model: file unchanged, sync rebuilds config"
cp "$SAPPS" "$W/before-reboot"; rm -f "$FK/config.toml"; $SP sync >/dev/null
eq "4a registry file identical after reboot sync" "$(cmp -s "$SAPPS" "$W/before-reboot" && echo same)" same
eq "4b config rebuilt from registry" "$(grep -c '^package = ' "$FK/config.toml")" 2

echo "== 5. same package registered twice -> one row"
$SP add com.whatsapp mi15u >/dev/null
eq "5a single registry row" "$(regcount com.whatsapp)" 1
eq "5b new profile replaces old in place" "$($SP list | grep '^appprofile=com.whatsapp|' | cut -d'|' -f2)" mi15u
eq "5c single UI row" "$(rows com.whatsapp)" 1

echo "== 6. registry without trailing newline (regression: last app vanished)"
reset
printf 'com.first.app|rog9\ncom.last.app|rog8' > "$SAPPS"
eq "6a last app listed" "$(rows com.last.app)" 1
$SP add com.new.app rog9 >/dev/null
eq "6b last app kept after add" "$(regcount com.last.app)" 1
eq "6c new app is its own row" "$(regcount com.new.app)" 1
eq "6d rows not glued" "$(grep -c 'com.last.app|rog8com' "$SAPPS")" 0
eq "6e sync includes all three" "$($SP sync >/dev/null; grep -c '^package = ' "$FK/config.toml")" 3

echo "== 7. uninstalled package stays registered, shown as not installed"
reset
$SP add com.gone.app rog9 >/dev/null
eq "7a still in registry" "$(regcount com.gone.app)" 1
eq "7b installed flag 0" "$($SP list | grep '^appprofile=com.gone.app|' | cut -d'|' -f7)" 0
eq "7c config keeps the identity" "$(grep -c 'com.gone.app' "$FK/config.toml")" 1

echo "== 8. Force Stop one installed app"
reset
$SP add com.whatsapp rog9 >/dev/null; $SP add com.tencent.ig rog8 >/dev/null
cp "$FK/config.toml" "$W/cfg-before"; cp "$SAPPS" "$W/reg-before"
out=$(AM_MODE=ok $SP restart com.whatsapp); rc=$?
eq "8a success output" "$out" "OK|force_stopped|com.whatsapp"
eq "8b exit 0" "$rc" 0
eq "8c am called with that package only" "$(cat "$W/am.log")" "am force-stop com.whatsapp"
eq "8d other app not stopped" "$(grep -c 'com.tencent.ig' "$W/am.log")" 0
eq "8e registry unchanged" "$(cmp -s "$SAPPS" "$W/reg-before" && echo same)" same
eq "8f spoof config unchanged" "$(cmp -s "$FK/config.toml" "$W/cfg-before" && echo same)" same

echo "== 9. Force Stop validation"
: > "$W/am.log"
for bad in "" "com.x;rm" "com.x y" "../etc" "com\$(id)" "nodot"; do
  out=$($SP restart "$bad" 2>&1); rc=$?
  [ "$rc" -ne 0 ] && [ ! -s "$W/am.log" ] && ok "9 rejected [$bad]" || ng "9 rejected [$bad]" "rc=$rc out=$out"
done

echo "== 10. Force Stop not-installed package refused"
$SP add com.gone.app rog9 >/dev/null
out=$($SP restart com.gone.app); rc=$?
eq "10a error" "$out" "ERR|package_not_installed|com.gone.app"
eq "10b exit non-zero" "$([ $rc -ne 0 ] && echo y)" y
eq "10c registration kept" "$(regcount com.gone.app)" 1

echo "== 11. Force Stop permission denied"
cp "$SAPPS" "$W/reg-11"; cp "$FK/config.toml" "$W/cfg-11"
out=$(AM_MODE=denied $SP restart com.whatsapp); rc=$?
eq "11a reports failure" "$out" "ERR|force_stop_failed|com.whatsapp"
eq "11b exit non-zero" "$([ $rc -ne 0 ] && echo y)" y

echo "== 12. Force Stop does not touch registration or config"
eq "12a registry intact after failed force stop" "$(cmp -s "$SAPPS" "$W/reg-11" && echo same)" same
eq "12b config intact after failed force stop" "$(cmp -s "$FK/config.toml" "$W/cfg-11" && echo same)" same

echo "== 13. custom identity registers for the package (no duplicate row)"
reset
$SP setcustom_app com.whatsapp "Acme" "AcmeBr" "M1" "D1" "Acme One" >/dev/null
eq "13a one registry row" "$(regcount com.whatsapp)" 1
eq "13b appcustom row shown" "$($SP list | grep -c '^appcustom=com.whatsapp|')" 1
eq "13c no duplicate appprofile row" "$($SP list | grep -c '^appprofile=com.whatsapp|')" 0
eq "13d custom identity reaches config" "$(grep -c 'manufacturer = "Acme"' "$FK/config.toml")" 1

echo "== 14. force stop restart flow leaves engine config valid"
eq "14a config toml has balanced markers" "$(grep -c '^# >>> ANYMORE_ROG BEGIN' "$FK/config.toml")$(grep -c '^# <<< ANYMORE_ROG END' "$FK/config.toml")" 11

echo
echo "RESULT: $PASS passed, $FAIL failed"
[ "$FAIL" = 0 ]
