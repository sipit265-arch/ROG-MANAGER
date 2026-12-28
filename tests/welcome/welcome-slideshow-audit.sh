#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
BANNER="$ROOT/app/src/main/res/drawable-nodpi/rog_header_banner.jpg"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; ((pass+=1)); else echo "FAIL $1"; ((fail+=1)); fi; }
check 'existing ROG header banner is bundled' "test -s '$BANNER'"
check 'welcome uses the existing banner drawable' "grep -Fq 'rog_header_banner' '$MAIN'"
check 'requested current welcome title is present' "grep -Fq 'WELCOME TO' '$MAIN' && grep -Fq '𝙍•𝙊•𝙂' '$MAIN'"
check 'Republic of Gosong subtitle is present' "grep -Fq 'ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ' '$MAIN'"
check 'two-slide navigation is present' "grep -Fq 'Slide 1 of 2' '$MAIN' && grep -Fq 'nextButton.setOnClickListener' '$MAIN' && grep -Fq 'backButton.setOnClickListener' '$MAIN'"
check 'Skip and Continue actions remain' "grep -Fq 'makeWelcomeButton(\"Skip\")' '$MAIN' && grep -Fq 'makeWelcomeButton(\"Continue\", true)' '$MAIN'"
check 'welcome is first-launch-only' "grep -Fq 'welcome_shown_881_beta05' '$MAIN' && grep -Fq 'showWelcomeVideoSetupIfNeeded' '$MAIN'"
check 'welcome uses the bundled animated WebP renderer' "grep -Fq 'WelcomeGifView(this)' '$MAIN' && test -s '$ROOT/app/src/main/res/raw/welcome_intro.webp'"
check 'Qog_K artwork is the Welcome overlay' "grep -Fq 'R.drawable.welcome_qogk_artwork' '$MAIN' && test -s '$ROOT/app/src/main/res/drawable-nodpi/welcome_qogk_artwork.jpg'"
check 'obsolete MP4 removed from app resources' "test ! -e '$ROOT/app/src/main/res/raw/welcome_intro.mp4'"
printf 'WELCOME SLIDESHOW AUDIT: PASS=%s FAIL=%s\\n' "$pass" "$fail"
(( fail == 0 ))
