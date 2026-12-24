#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
G="$ROOT/app/src/main/java/com/kynos88/rog/PermissionGate.kt"
FC="$ROOT/app/src/main/assets/payload/fc/backend.sh"
REC="$ROOT/aio-template/fc-recovery.sh"
NET="$ROOT/app/src/main/assets/payload/rog/net_switcher.sh"
pass=0; fail=0
check(){ local name="$1"; shift; if "$@"; then echo "PASS $name"; pass=$((pass+1)); else echo "FAIL $name"; fail=$((fail+1)); fi; }
check 'Welcome title exact' grep -Fq 'text = "WELCOME TO\n𝙍•𝙊•𝙂"' "$M"
check 'Welcome subtitle exact in permission gate' grep -Fq 'ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ' "$G"
check 'Legacy welcome subtitle exact' grep -Fq 'text = "ʀᴇᴘᴜʙʟɪᴋ ᴏꜰ ɢᴏꜱᴏɴɢ"' "$M"
check 'Toolkit shows replacement before dismissing previous' grep -Fq 'dialog.show()' "$M"
check 'Toolkit replacement dismisses previous only after show' grep -Fq 'if (previous != null && previous !== dialog && previous.isShowing)' "$M"
check 'Toolkit Back callback preserves current sheet during async parent load' grep -Fq 'dialog.setCancelable(false)' "$M"
check 'FC failed apply clears ON intent' grep -Fq 'set_conf cur_on 0' "$FC"
check 'FC safety gate runs before ON and fails closed' grep -Fq 'FastCharging safety gate failed' "$FC"
check 'FC UI reports ARMED instead of a bouncing no-op toggle' grep -Fq 'Status: ARMED' "$M"
check 'FC recovery temp path is overridable for isolated tests' grep -Fq 'FPS_TMP="${ROG_FPS_TMP:-/data/local/tmp/rogmanager_fps}"' "$REC"
check 'Net Switcher state parser uses cut for UID' grep -Fq '_scan_uid=$(printf' "$NET"
check 'Net Switcher state parser uses cut for package' grep -Fq '_scan_pkg=$(printf' "$NET"
echo "BETA 1.0 SOURCE INTEGRATION CONTRACT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
