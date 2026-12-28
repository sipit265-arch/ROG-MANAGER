#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
RES="$ROOT/app/src/main/res/raw/welcome_intro.webp"
python3 - "$SRC" "$RES" <<'PY'
from pathlib import Path
import sys, re
s=Path(sys.argv[1]).read_text()
video=Path(sys.argv[2])
checks={
    'header card attached to HOME page only': 'val homeContainer = LinearLayout(this).apply {' in s and re.search(r'addView\(singleHeaderCard, LinearLayout\.LayoutParams\(-1, dp\(132\)\)', s[s.index('val homeContainer = LinearLayout(this).apply {'):s.index('pageHost.addView(homeContainer')]) and all(f'pages[{i}].addView(singleHeaderCard' not in s for i in (1,2,3)),
    'header version text is visible and styled': 'val versionTextView = TextView(this).apply {' in s and 'visibility = View.GONE' not in s[s.index('val versionTextView = TextView(this)'):s.index('val singleHeaderCard')],
    'header version text is part of HOME card': 'bannerInnerFrame.addView(versionTextView' in s and 'singleHeaderCard.addView(bannerInnerFrame' in s,
    'unused detached header frame removed': 'val headerFrame' not in s,
    'Permission gate is started from onCreate (replaces legacy welcome dialog chain)': re.search(r'PermissionGate\(\s*this', s) is not None and '.also { it.startIfNeeded() }' in s,
    'legacy welcome/first-launch dialog chain is no longer started': 'showWelcomeVideoSetupIfNeeded { showFirstLaunchSetupIfNeeded() }' not in s,
    'welcome animated WebP is a bundled resource': video.is_file() and video.stat().st_size > 100_000,
    'welcome animated WebP renderer is attached to slide one': 'WelcomeGifView(this)' in s and 'welcomeGif.visibility = if (slide == 0)' in s,
    'Qog_K artwork is layered on slide one': 'R.drawable.welcome_qogk_artwork' in s and 'qogArtwork.visibility = if (slide == 0)' in s,
    'intro does not launch a second permission flow': 'requestNotificationAndOverlayPermissions(autoViaRoot = true)' not in s[s.index('private fun showWelcomeVideoSetupIfNeeded'):s.index('private fun buildUi')],
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL') + ': ' + name)
print(f'HEADER_WELCOME_AUDIT: {sum(checks.values())} passed, {len(checks)-sum(checks.values())} failed')
if not all(checks.values()): raise SystemExit(1)
PY
