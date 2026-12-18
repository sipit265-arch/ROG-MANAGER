#!/usr/bin/env bash
# Beta 1.0 onboarding + permission gate: static contract (no device).
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
G="$ROOT/app/src/main/java/com/kynos88/rog/PermissionGate.kt"
M="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
MF="$ROOT/app/src/main/AndroidManifest.xml"
pass=0; fail=0
ck(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
ck 'single Welcome slide title' "grep -Fq 'WELCOME TO ROG' '$G'"
ck 'Welcome shows the gift GIF' "grep -Fq 'WelcomeGifView(activity)' '$G'"
ck 'Welcome has NEXT button' "grep -Fq 'text = \"NEXT\"' '$G'"
ck 'six mandatory permissions' "[ \$(sed -n '/enum class Perm/,/^    }/p' '$G' | grep -c '^        [A-Z]*(\"') -eq 6 ]"
ck 'battery optimization checked via PowerManager' "grep -Fq 'isIgnoringBatteryOptimizations' '$G'"
ck 'notifications checked' "grep -Fq 'POST_NOTIFICATIONS' '$G'"
ck 'usage access checked via AppOps' "grep -Fq 'OPSTR_GET_USAGE_STATS' '$G'"
ck 'overlay checked' "grep -Fq 'Settings.canDrawOverlays' '$G'"
ck 'all-files access checked' "grep -Fq 'isExternalStorageManager' '$G'"
ck 'root verified by su -c id and uid=0' "grep -Fq '\"-c\", \"id\"' '$G' && grep -Fq 'uid=0' '$G'"
ck 'red X and green check badges' "grep -Fq '\"✓\"' '$G' && grep -Fq '\"✗\"' '$G'"
ck 'no Skip button in gate' "! grep -Eq 'text = \"(Skip|SKIP)\"' '$G'"
ck 'Continue enabled only when all granted' "grep -Fq 'isEnabled = all' '$G'"
ck 'completion persisted' "grep -Fq 'KEY_COMPLETE' '$G' && grep -Fq 'gate_complete_15' '$G'"
ck 'recovery path on resume' "grep -Fq 'startIfNeededAfterFinish' '$G' && grep -Fq 'permissionGate?.onResume()' '$M'"
ck 'gate attached synchronously in onCreate (no Home flicker)' "grep -Fq '.also { it.startIfNeeded() }' '$M' && grep -Fq 'addContentView' '$G'"
ck 'quiet root verification repaints the gate (Root card turns green after KernelSU approval, no app restart)' "awk '/private fun verifyRootQuietly/,/private var lastRootOkAt/' '$G' | grep -Fq 'if (root?.parent != null) refresh()'"
ck 'Back blocked while gate shows' "grep -Fq 'permissionGate?.isShowing == true' '$M'"
ck 'manifest declares battery optimization' "grep -Fq 'REQUEST_IGNORE_BATTERY_OPTIMIZATIONS' '$MF'"
ck 'manifest declares usage stats' "grep -Fq 'PACKAGE_USAGE_STATS' '$MF'"
ck 'manifest declares all files access' "grep -Fq 'MANAGE_EXTERNAL_STORAGE' '$MF'"
printf 'PERMISSION GATE CONTRACT: PASS=%s FAIL=%s\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
