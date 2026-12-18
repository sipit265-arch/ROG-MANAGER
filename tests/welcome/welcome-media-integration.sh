#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PASS=0; FAIL=0
ok(){ if [ "$1" = true ]; then echo "PASS $2"; PASS=$((PASS+1)); else echo "FAIL $2"; FAIL=$((FAIL+1)); fi; }
GIF="$ROOT/app/src/main/res/raw/welcome_intro.gif"
ART="$ROOT/app/src/main/res/drawable-nodpi/welcome_qogk_artwork.jpg"
VIEW="$ROOT/app/src/main/java/com/kynos88/rog/WelcomeGifView.kt"
ACT="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
ok "$( [ -s "$GIF" ] && echo true || echo false )" "uploaded GIF bundled as raw resource"
ok "$( [ -s "$ART" ] && echo true || echo false )" "Qog_K artwork bundled"
ok "$( file -b "$GIF" | grep -qi 'GIF image data' && echo true || echo false )" "GIF resource format valid"
ok "$( grep -q 'WelcomeGifView(this)' "$ACT" && echo true || echo false )" "welcome activity instantiates animated renderer"
ok "$( grep -q 'R.drawable.welcome_qogk_artwork' "$ACT" && echo true || echo false )" "welcome uses Qog_K artwork, not ASUS ROG eye logo"
ok "$( grep -q 'postInvalidateDelayed(16L)' "$VIEW" && echo true || echo false )" "GIF animation advances while attached"
ok "$( grep -q 'ScaleType.FIT_CENTER' "$ACT" && echo true || echo false )" "welcome static slide remains fit-center"
ok "$( grep -Fq 'WELCOME TO\n𝙍•𝙊•𝙂' "$ACT" && grep -Fq 'ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ' "$ACT" && echo true || echo false )" "current welcome title and subtitle retained"
echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
