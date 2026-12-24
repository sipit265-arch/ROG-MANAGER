#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
UI="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
check 'compact bubble drag expands after ACTION_UP' 'grep -q "if (event.actionMasked == MotionEvent.ACTION_UP) setBubbleExpanded(true)" "$FPS"'
check 'expanded bubble retains 3-second idle collapse' 'grep -q "postDelayed(collapseBubble, 3_000L)" "$FPS"'
check 'welcome slide 1 no longer uses CENTER_CROP' '! grep -q "banner.scaleType = if (slide == 0) ImageView.ScaleType.CENTER_CROP" "$UI"'
check 'welcome uses FIT_CENTER for both slides' 'grep -q "banner.scaleType = ImageView.ScaleType.FIT_CENTER" "$UI"'
check 'requested welcome title' 'grep -Fq '"'"'WELCOME TO\n𝙍•𝙊•𝙂'"'"' "$UI"'
check 'requested ROG mark' 'grep -Fq "ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ" "$UI"'
echo "FPS OVERLAY/WELCOME CONTRACT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
