#!/system/bin/sh
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "PASS: $*"; }
grep -Fq '.redirectOutput(rootOutput)' "$MAIN" || fail "root check output is not redirected to a file"
if grep -Fq 'rootProcess.inputStream' "$MAIN"; then fail "root check still drains stdout only after waitFor"; fi
grep -Fq 'rootProcess.waitFor(30, TimeUnit.SECONDS)' "$MAIN" || fail "root check timeout missing"
grep -Fq 'rootOutput.delete()' "$MAIN" || fail "root check temporary output cleanup missing"
pass "root authorization check uses file-backed output, timeout, and cleanup"
