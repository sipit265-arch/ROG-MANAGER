#!/bin/sh
set -u

BASE=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
BACKEND="$BASE/app/src/main/assets/payload/rog/net_switcher.sh"
TMP=$(mktemp -d "${TMPDIR:-/tmp}/rog-net-test.XXXXXX") || { echo 'FAIL cannot create isolated test directory'; exit 1; }
PASS=0
FAIL=0

cleanup() {
    rm -rf "$TMP"
}
trap cleanup EXIT INT TERM HUP

cat > "$TMP/mock-firewall" <<'MOCK'
#!/bin/sh
DB="${MOCK_DB:-}"
[ -n "$DB" ] || exit 90
[ -f "$DB" ] || : > "$DB"

if [ "${1:-}" = "-w" ]; then
    [ "${MOCK_NO_WAIT:-0}" = "1" ] && exit 2
    shift 2
fi

if [ "${1:-}" = "-t" ]; then
    [ "${2:-}" = "filter" ] || exit 2
    shift 2
fi
printf '%s\n' "$*" >> "${MOCK_TRACE:-/dev/null}"

ACTION="${1:-}"
shift 2>/dev/null || :
TARGET="${1:-}"
shift 2>/dev/null || :

case "$ACTION:$TARGET" in
    -S:OUTPUT)
        awk -F'|' '$1=="OUTPUT" {print "-A OUTPUT -j " $2}' "$DB"
        exit 0
        ;;
    -S:ROG_NETSWITCH)
        grep -qx 'CHAIN|ROG_NETSWITCH' "$DB" || exit 1
        if [ "${MOCK_CRLF_OUTPUT:-0}" = "1" ]; then
            printf '%s\r\n' '-N ROG_NETSWITCH'
            awk -F'|' '$1=="RULE" {print "-A ROG_NETSWITCH -m owner --uid-owner " $2 " -j DROP"}' "$DB" | while IFS= read -r line; do printf '%s\r\n' "$line"; done
        else
            echo "-N ROG_NETSWITCH"
            awk -F'|' '$1=="RULE" {print "-A ROG_NETSWITCH -m owner --uid-owner " $2 " -j DROP"}' "$DB"
        fi
        exit 0
        ;;
    -N:ROG_NETSWITCH)
        grep -qx 'CHAIN|ROG_NETSWITCH' "$DB" && exit 1
        echo 'CHAIN|ROG_NETSWITCH' >> "$DB"
        exit 0
        ;;
    -I:OUTPUT)
        [ "${1:-}" = "1" ] || exit 2
        shift
        [ "${1:-}" = "-j" ] || exit 2
        CHAIN="${2:-}"
        [ "$CHAIN" = "ROG_NETSWITCH" ] || exit 2
        grep -qx 'OUTPUT|ROG_NETSWITCH' "$DB" && exit 1
        printf 'OUTPUT|ROG_NETSWITCH\n' >> "$DB"
        exit 0
        ;;
    -D:OUTPUT)
        [ "${1:-}" = "-j" ] || exit 2
        CHAIN="${2:-}"
        [ "$CHAIN" = "ROG_NETSWITCH" ] || exit 2
        grep -qx 'OUTPUT|ROG_NETSWITCH' "$DB" || exit 1
        awk '!($0=="OUTPUT|ROG_NETSWITCH")' "$DB" > "$DB.tmp" &&
            mv "$DB.tmp" "$DB"
        exit 0
        ;;
    -A:ROG_NETSWITCH)
        [ "${MOCK_FAMILY:-}" = "6" ] && [ "${MOCK_FAIL6_ADD:-0}" = "1" ] && exit 1
        if [ "${MOCK_MUTATE_STATE_ON_ADD:-0}" = "1" ] && [ ! -e "$ROG_NETSWITCH_STATE_DIR/.mock_mutated" ]; then
            : > "$ROG_NETSWITCH_STATE_DIR/.mock_mutated"
            printf '10299|com.external.writer\n' >> "$ROG_NETSWITCH_STATE_DIR/blocked_apps"
        fi
        [ "${1:-}" = "-m" ] || exit 2
        [ "${2:-}" = "owner" ] || exit 2
        [ "${3:-}" = "--uid-owner" ] || exit 2
        UID="${4:-}"
        [ "${5:-}" = "-j" ] && [ "${6:-}" = "DROP" ] || exit 2
        grep -qx "RULE|$UID" "$DB" && exit 1
        printf 'RULE|%s\n' "$UID" >> "$DB"
        exit 0
        ;;
    -C:ROG_NETSWITCH)
        [ "${1:-}" = "-m" ] && [ "${2:-}" = "owner" ] &&
        [ "${3:-}" = "--uid-owner" ] || exit 2
        UID="${4:-}"
        [ "${5:-}" = "-j" ] && [ "${6:-}" = "DROP" ] || exit 2
        grep -qx "RULE|$UID" "$DB"
        exit $?
        ;;
    -D:ROG_NETSWITCH)
        [ "${1:-}" = "-m" ] && [ "${2:-}" = "owner" ] &&
        [ "${3:-}" = "--uid-owner" ] || exit 2
        UID="${4:-}"
        [ "${5:-}" = "-j" ] && [ "${6:-}" = "DROP" ] || exit 2
        grep -qx "RULE|$UID" "$DB" || exit 1
        awk -v u="$UID" '!($0=="RULE|" u)' "$DB" > "$DB.tmp" &&
            mv "$DB.tmp" "$DB"
        exit 0
        ;;
    -F:ROG_NETSWITCH)
        awk '!/^RULE\|/' "$DB" > "$DB.tmp" && mv "$DB.tmp" "$DB"
        exit 0
        ;;
    -X:ROG_NETSWITCH)
        grep -qx 'CHAIN|ROG_NETSWITCH' "$DB" || exit 1
        awk '!($0=="CHAIN|ROG_NETSWITCH")' "$DB" > "$DB.tmp" &&
            mv "$DB.tmp" "$DB"
        exit 0
        ;;
esac
exit 2
MOCK

cat > "$TMP/mock4" <<'WRAPPER'
#!/bin/sh
export MOCK_FAMILY=4
export MOCK_DB="$MOCK_DB4"
exec sh "$MOCK_IMPL" "$@"
WRAPPER

cat > "$TMP/mock6" <<'WRAPPER'
#!/bin/sh
export MOCK_FAMILY=6
export MOCK_DB="$MOCK_DB6"
exec sh "$MOCK_IMPL" "$@"
WRAPPER

chmod 700 "$TMP/mock-firewall" "$TMP/mock4" "$TMP/mock6"

# Hermetic boot identity: the lock-recovery cases must not depend on whether the user running
# this test (for example an unprivileged Termux shell) may read /proc/sys/kernel/random/boot_id.
printf 'current-boot-id-test\n' > "$TMP/boot-id"
TEST_BOOT_ID_FILE="$TMP/boot-id"
if [ -r /proc/sys/kernel/random/boot_id ] && [ -n "$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)" ]; then
    echo "INFO host_boot_id_readable=yes"
else
    echo "INFO host_boot_id_readable=no (hermetic boot id is used for lock tests)"
fi

new_case() {
    CASE_DIR="$TMP/$1"
    mkdir -p "$CASE_DIR/state"
    : > "$CASE_DIR/v4.db"
    : > "$CASE_DIR/v6.db"
}

run_backend() {
    env \
      MOCK_IMPL="$TMP/mock-firewall" \
      MOCK_DB="$CASE_DIR/v4.db" \
      MOCK_TRACE="$CASE_DIR/firewall.trace" \
      MOCK_DB4="$CASE_DIR/v4.db" \
      MOCK_DB6="$CASE_DIR/v6.db" \
      ROG_NETSWITCH_STATE_DIR="$CASE_DIR/state" \
      ROG_NETSWITCH_BOOT_ID_FILE="$TEST_BOOT_ID_FILE" \
      ROG_NETSWITCH_IPTABLES4="$TMP/mock4" \
      ROG_NETSWITCH_IPTABLES6="$TMP/mock6" \
      MOCK_FAIL6_ADD="${MOCK_FAIL6_ADD:-0}" \
      MOCK_MUTATE_STATE_ON_ADD="${MOCK_MUTATE_STATE_ON_ADD:-0}" \
      MOCK_NO_WAIT="${MOCK_NO_WAIT:-0}" \
      MOCK_CRLF_OUTPUT="${MOCK_CRLF_OUTPUT:-0}" \
      sh "$BACKEND" "$@"
}

check() {
    if [ "$1" = "0" ]; then
        PASS=$((PASS + 1))
        echo "PASS $2"
    else
        FAIL=$((FAIL + 1))
        echo "FAIL $2"
    fi
}

has_rule() {
    grep -qx "RULE|$1" "$2"
}

echo "===== ROG NET SWITCHER MOCK TEST ====="

# 1. Block both families
new_case block
OUT=$(run_backend block 10234 com.example.game 2>&1)
RC=$?
if [ "$RC" -eq 0 ] &&
   echo "$OUT" | grep -q '^OK|blocked|' &&
   has_rule 10234 "$CASE_DIR/v4.db" &&
   has_rule 10234 "$CASE_DIR/v6.db"; then
    check 0 "block creates IPv4 and IPv6 rules"
else
    check 1 "block creates IPv4 and IPv6 rules"
    echo "$OUT"
fi

# 2. Idempotent block
BEFORE_HOOK_MUTATIONS=$(grep -Ec '^-D OUTPUT|-I OUTPUT' "$CASE_DIR/firewall.trace" 2>/dev/null || true)
OUT=$(run_backend block 10234 com.example.game 2>&1)
RC=$?
N4=$(grep -c '^RULE|10234$' "$CASE_DIR/v4.db")
N6=$(grep -c '^RULE|10234$' "$CASE_DIR/v6.db")
AFTER_HOOK_MUTATIONS=$(grep -Ec '^-D OUTPUT|-I OUTPUT' "$CASE_DIR/firewall.trace" 2>/dev/null || true)
if [ "$RC" -eq 0 ] && [ "$N4" -eq 1 ] && [ "$N6" -eq 1 ] &&
   [ "$AFTER_HOOK_MUTATIONS" = "$BEFORE_HOOK_MUTATIONS" ]; then
    check 0 "repeated block does not duplicate rules or rewrite OUTPUT hook"
else
    check 1 "repeated block does not duplicate rules or rewrite OUTPUT hook"
    echo "$OUT"
fi

# 3. Unblock both families
BEFORE_UNBLOCK_HOOK_MUTATIONS=$(grep -Ec '^-D OUTPUT|-I OUTPUT' "$CASE_DIR/firewall.trace" 2>/dev/null || true)
OUT=$(run_backend unblock 10234 com.example.game 2>&1)
RC=$?
AFTER_UNBLOCK_HOOK_MUTATIONS=$(grep -Ec '^-D OUTPUT|-I OUTPUT' "$CASE_DIR/firewall.trace" 2>/dev/null || true)
if [ "$RC" -eq 0 ] &&
   ! has_rule 10234 "$CASE_DIR/v4.db" &&
   ! has_rule 10234 "$CASE_DIR/v6.db" &&
   [ "$AFTER_UNBLOCK_HOOK_MUTATIONS" = "$BEFORE_UNBLOCK_HOOK_MUTATIONS" ]; then
    check 0 "unblock removes only app rules without rewriting OUTPUT hook"
else
    check 1 "unblock removes only app rules without rewriting OUTPUT hook"
    echo "$OUT"
fi

# 3b. The final unblock leaves an inert empty ROG chain/hook; zero saved apps is healthy.
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && echo "$OUT" | grep -q '^OK|state=0|' && ! echo "$OUT" | grep -q '^DRIFT|'; then
    check 0 "empty saved state after final unblock is verified healthy"
else
    check 1 "empty saved state after final unblock is verified healthy"
    echo "$OUT"
fi

# 4. IPv6 add failure rolls back IPv4 rule
new_case rollback
MOCK_FAIL6_ADD=1
OUT=$(run_backend block 10235 com.example.fail 2>&1)
RC=$?
MOCK_FAIL6_ADD=0
if [ "$RC" -ne 0 ] &&
   ! has_rule 10235 "$CASE_DIR/v4.db" &&
   ! has_rule 10235 "$CASE_DIR/v6.db" &&
   ! grep -q '^10235|' "$CASE_DIR/state/blocked_apps"; then
    check 0 "IPv6 failure rolls back IPv4 and does not persist state"
else
    check 1 "IPv6 failure rolls back IPv4 and does not persist state"
    echo "$OUT"
fi

# 5. Cleanup only removes owned chain and hook
new_case cleanup
OUT=$(run_backend block 10236 com.example.cleanup 2>&1)
RC=$?
OUT2=$(run_backend cleanup 2>&1)
RC2=$?
if [ "$RC" -eq 0 ] && [ "$RC2" -eq 0 ] &&
   ! grep -q '^OUTPUT|ROG_NETSWITCH$' "$CASE_DIR/v4.db" &&
   ! grep -q '^OUTPUT|ROG_NETSWITCH$' "$CASE_DIR/v6.db" &&
   ! grep -q '^CHAIN|ROG_NETSWITCH$' "$CASE_DIR/v4.db" &&
   ! grep -q '^CHAIN|ROG_NETSWITCH$' "$CASE_DIR/v6.db" &&
   ! grep -q '^RULE|' "$CASE_DIR/v4.db" &&
   ! grep -q '^RULE|' "$CASE_DIR/v6.db"; then
    check 0 "cleanup removes only ROG-owned test chains and hooks"
else
    check 1 "cleanup removes only ROG-owned test chains and hooks"
    echo "$OUT"
    echo "$OUT2"
fi

# 6. State survives status and restore
new_case restore
OUT=$(run_backend block 10237 com.example.restore 2>&1)
OUT2=$(run_backend restore 2>&1)
RC2=$?
if [ "$RC2" -eq 0 ] &&
   has_rule 10237 "$CASE_DIR/v4.db" &&
   has_rule 10237 "$CASE_DIR/v6.db"; then
    check 0 "restore re-applies persisted rules in both families"
else
    check 1 "restore re-applies persisted rules in both families"
    echo "$OUT"
    echo "$OUT2"
fi

# 7. Fresh installation status initializes missing state safely
new_case fresh_status
rm -rf "$CASE_DIR/state"
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 0 ] &&
   echo "$OUT" | grep -q '^OK|state=0|' &&
   [ -f "$CASE_DIR/state/blocked_apps" ]; then
    check 0 "fresh status initializes missing state"
else
    check 1 "fresh status initializes missing state"
    echo "$OUT"
fi

# 8. Empty restore must not create firewall chains or hooks
new_case empty_restore
OUT=$(run_backend restore 2>&1)
RC=$?
if [ "$RC" -eq 0 ] &&
   ! grep -q '^CHAIN|' "$CASE_DIR/v4.db" &&
   ! grep -q '^CHAIN|' "$CASE_DIR/v6.db" &&
   ! grep -q '^OUTPUT|' "$CASE_DIR/v4.db" &&
   ! grep -q '^OUTPUT|' "$CASE_DIR/v6.db"; then
    check 0 "empty restore makes no firewall changes"
else
    check 1 "empty restore makes no firewall changes"
    echo "$OUT"
fi

# 9. Successful operation releases its lock
new_case lock_release
OUT=$(run_backend restore 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && [ ! -e "$CASE_DIR/state/net_switcher.lock" ]; then
    check 0 "successful operation releases lock"
else
    check 1 "successful operation releases lock"
    echo "$OUT"
fi

# 10. A dead owner PID is recovered safely
new_case lock_stale
STALE_PID=99999999
while kill -0 "$STALE_PID" 2>/dev/null; do
    STALE_PID=$((STALE_PID - 1))
done
mkdir "$CASE_DIR/state/net_switcher.lock"
printf '%s\n' "$STALE_PID" > "$CASE_DIR/state/net_switcher.lock/pid"
OUT=$(run_backend restore 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && [ ! -e "$CASE_DIR/state/net_switcher.lock" ]; then
    check 0 "stale lock is recovered and released"
else
    check 1 "stale lock is recovered and released"
    echo "$OUT"
fi

# 11. A live unrelated process must not have its lock stolen
new_case lock_foreign_live
mkdir "$CASE_DIR/state/net_switcher.lock"
printf '%s\n' "$$" > "$CASE_DIR/state/net_switcher.lock/pid"
OUT=$(run_backend restore 2>&1)
RC=$?
if [ "$RC" -eq 75 ] &&
   echo "$OUT" | grep -q '^ERR|lock_busy|owner_foreign_pid' &&
   [ -f "$CASE_DIR/state/net_switcher.lock/pid" ]; then
    check 0 "live foreign PID is rejected without lock removal"
else
    check 1 "live foreign PID is rejected without lock removal"
    echo "$OUT"
fi

# 12. A malformed owner PID must fail closed and preserve the lock
new_case lock_malformed
mkdir "$CASE_DIR/state/net_switcher.lock"
: > "$CASE_DIR/state/net_switcher.lock/pid"
OUT=$(run_backend restore 2>&1)
RC=$?
if [ "$RC" -eq 75 ] &&
   echo "$OUT" | grep -q '^ERR|lock_busy|lock_wait_timeout' &&
   [ -d "$CASE_DIR/state/net_switcher.lock" ] &&
   [ -f "$CASE_DIR/state/net_switcher.lock/pid" ]; then
    check 0 "malformed PID fails closed and preserves lock"
else
    check 1 "malformed PID fails closed and preserves lock"
    echo "$OUT"
fi

# 13. Status verifies that persisted entries still have exact rules in both families.
new_case status_healthy
OUT=$(run_backend block 10238 com.example.status 2>&1)
OUT2=$(run_backend status 2>&1)
RC2=$?
if [ "$RC2" -eq 0 ] && echo "$OUT2" | grep -q '^OK|ipv4|chain=present|hook=1|rules=1|orphan=0|missing=0|malformed=0' && echo "$OUT2" | grep -q '^OK|ipv6|chain=present|hook=1|rules=1|orphan=0|missing=0|malformed=0'; then
    check 0 "status verifies IPv4 and IPv6 firewall rules"
else
    check 1 "status verifies IPv4 and IPv6 firewall rules"
    echo "$OUT2"
fi

# 14. Missing firewall rule is reported as DRIFT, not healthy state.
awk '!($0=="RULE|10238")' "$CASE_DIR/v4.db" > "$CASE_DIR/v4.tmp" && mv "$CASE_DIR/v4.tmp" "$CASE_DIR/v4.db"
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 76 ] && echo "$OUT" | grep -q '^DRIFT|ipv4|' && echo "$OUT" | grep -q '^DRIFT|state=1|xtables_wait4=1|xtables_wait6=1|drift_proven=yes'; then
    check 0 "status detects a missing IPv4 rule"
else
    check 1 "status detects a missing IPv4 rule"
    echo "$OUT"
fi

# 15. An orphan rule is reported as DRIFT.
new_case status_orphan
OUT=$(run_backend block 10239 com.example.status 2>&1)
printf 'RULE|10999\n' >> "$CASE_DIR/v6.db"
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 76 ] && echo "$OUT" | grep -q '^DRIFT|ipv6|.*orphan=1'; then
    check 0 "status detects an orphan IPv6 rule"
else
    check 1 "status detects an orphan IPv6 rule"
    echo "$OUT"
fi

# 16. A state file whose final record lacks a newline is rejected.
new_case state_no_newline
printf '10240|com.example.bad' > "$CASE_DIR/state/blocked_apps"
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 65 ] && echo "$OUT" | grep -q '^ERR|state_invalid'; then
    check 0 "state without final newline fails closed"
else
    check 1 "state without final newline fails closed"
    echo "$OUT"
fi

# 17. Root UID cannot be blocked.
new_case privileged_uid
OUT=$(run_backend block 0 com.example.root 2>&1); RC=$?
if [ "$RC" -eq 64 ] && echo "$OUT" | grep -q '^ERR|invalid_uid_or_package'; then
    check 0 "root UID is rejected"
else
    check 1 "root UID is rejected"
    echo "$OUT"
fi

# 18. Repeated block repairs a missing kernel rule instead of trusting saved state.
new_case block_repair
OUT=$(run_backend block 10241 com.example.repair 2>&1)
awk '!($0=="RULE|10241")' "$CASE_DIR/v4.db" > "$CASE_DIR/v4.tmp" && mv "$CASE_DIR/v4.tmp" "$CASE_DIR/v4.db"
OUT=$(run_backend block 10241 com.example.repair 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && has_rule 10241 "$CASE_DIR/v4.db" && has_rule 10241 "$CASE_DIR/v6.db" && echo "$OUT" | grep -q 'already_blocked_repaired'; then
    check 0 "repeated block repairs missing IPv4 rule"
else
    check 1 "repeated block repairs missing IPv4 rule"
    echo "$OUT"
fi

# 19. Unblock removes orphan rules even when the state record is absent.
new_case unblock_orphan
OUT=$(run_backend block 10242 com.example.orphan 2>&1)
: > "$CASE_DIR/state/blocked_apps"
OUT=$(run_backend unblock 10242 com.example.orphan 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && ! has_rule 10242 "$CASE_DIR/v4.db" && ! has_rule 10242 "$CASE_DIR/v6.db"; then
    check 0 "unblock removes orphan IPv4 and IPv6 rules"
else
    check 1 "unblock removes orphan IPv4 and IPv6 rules"
    echo "$OUT"
fi

# 20. system_server UID cannot be blocked.
new_case system_uid
OUT=$(run_backend block 1000 com.android.system 2>&1); RC=$?
if [ "$RC" -eq 64 ] && echo "$OUT" | grep -q '^ERR|invalid_uid_or_package'; then
    check 0 "system_server UID is rejected"
else
    check 1 "system_server UID is rejected"
    echo "$OUT"
fi

# 21. Verified snapshots and candidate files are removed on successful state commit.
new_case snapshot_cleanup
OUT=$(run_backend block 10243 com.example.snapshot 2>&1)
leftovers=$(find "$CASE_DIR/state" -maxdepth 1 \( -name '.pre.*' -o -name '.new.*' -o -name '.expected.*' -o -name '.input.*' \) -type f | wc -l | tr -d ' ')
if [ "$leftovers" = 0 ] && grep -Fqx '10243|com.example.snapshot' "$CASE_DIR/state/blocked_apps"; then
    check 0 "state snapshot and commit temporaries are cleaned after commit"
else
    check 1 "state snapshot and commit temporaries are cleaned after commit"
    echo "$OUT"
fi

# 22. Non-canonical leading-zero UIDs are rejected rather than aliasing another UID.
new_case uid_leading_zero
OUT=$(run_backend block 010244 com.example.leadingzero 2>&1); RC=$?
if [ "$RC" -eq 64 ] && echo "$OUT" | grep -q '^ERR|invalid_uid_or_package'; then
    check 0 "leading-zero UID is rejected"
else
    check 1 "leading-zero UID is rejected"
    echo "$OUT"
fi

# 23. An uncooperative external state writer is detected; firewall is not rolled back blindly.
new_case external_state_writer
MOCK_MUTATE_STATE_ON_ADD=1
OUT=$(run_backend block 10245 com.example.external 2>&1)
RC=$?
MOCK_MUTATE_STATE_ON_ADD=0
if [ "$RC" -eq 74 ] && echo "$OUT" | grep -q 'state_changed_or_unverifiable_firewall_untouched' && \
   grep -Fqx '10299|com.external.writer' "$CASE_DIR/state/blocked_apps" && \
   has_rule 10245 "$CASE_DIR/v4.db" && has_rule 10245 "$CASE_DIR/v6.db"; then
    check 0 "external state mutation is detected without blind firewall rollback"
else
    check 1 "external state mutation is detected without blind firewall rollback"
    echo "$OUT"
fi

# 24. Without xtables wait support, status remains read-only and all mutations are denied.
new_case xtables_wait_unsupported
MOCK_NO_WAIT=1
OUT=$(run_backend status 2>&1); STATUS_RC=$?
OUT2=$(run_backend block 10246 com.example.no_wait 2>&1); BLOCK_RC=$?
MOCK_NO_WAIT=0
if [ "$STATUS_RC" -eq 0 ] && echo "$OUT" | grep -q 'xtables_wait4=0' && \
   [ "$BLOCK_RC" -eq 69 ] && echo "$OUT2" | grep -q '^ERR|xtables_wait_unavailable_mutation_denied' && \
   [ ! -s "$CASE_DIR/v4.db" ] && [ ! -s "$CASE_DIR/v6.db" ]; then
    check 0 "missing xtables wait support denies mutations without firewall changes"
else
    check 1 "missing xtables wait support denies mutations without firewall changes"
    echo "$OUT"
    echo "$OUT2"
fi

# 25. A lock recorded under another boot ID is stale even if its PID was reused and is alive.
new_case stale_boot_lock
mkdir -p "$CASE_DIR/state/net_switcher.lock"
printf '%s\n' "$$" > "$CASE_DIR/state/net_switcher.lock/pid"
printf 'old-boot-id\n' > "$CASE_DIR/state/net_switcher.lock/boot_id"
OUT=$(run_backend status 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && echo "$OUT" | grep -q '^OK|state=0' && [ ! -d "$CASE_DIR/state/net_switcher.lock" ]; then
    check 0 "lock from a previous boot is recovered despite live reused PID"
else
    check 1 "lock from a previous boot is recovered despite live reused PID"
    echo "$OUT"
fi

# 26. If the boot identity is unavailable, a live foreign PID must still be treated as a busy lock
#     (never recovered blindly), and no lock files may be removed.
new_case unreadable_boot_id_live_pid
mkdir -p "$CASE_DIR/state/net_switcher.lock"
printf '%s\n' "$$" > "$CASE_DIR/state/net_switcher.lock/pid"
printf 'old-boot-id\n' > "$CASE_DIR/state/net_switcher.lock/boot_id"
TEST_BOOT_ID_FILE="$TMP/no-such-boot-id"
OUT=$(run_backend status 2>&1)
RC=$?
TEST_BOOT_ID_FILE="$TMP/boot-id"
if [ "$RC" -eq 75 ] && echo "$OUT" | grep -q '^ERR|lock_busy|owner_foreign_pid' && \
   [ -f "$CASE_DIR/state/net_switcher.lock/pid" ]; then
    check 0 "unreadable boot id never recovers a lock owned by a live foreign PID"
else
    check 1 "unreadable boot id never recovers a lock owned by a live foreign PID"
    echo "$OUT"
fi

# Status parser accepts CRLF output from firewall frontends without inventing drift.
new_case status_crlf
OUT=$(run_backend block 10243 com.example.crlf 2>&1)
RC=$?
MOCK_CRLF_OUTPUT=1 OUT=$(run_backend status 2>&1) || RC=$?
if [ "$RC" -eq 0 ] && echo "$OUT" | grep -q 'OK|ipv4|chain=present' && echo "$OUT" | grep -q 'OK|ipv6|chain=present'; then
    check 0 "status parser accepts CRLF firewall output for IPv4 and IPv6"
else
    check 1 "status parser accepts CRLF firewall output for IPv4 and IPv6"
    echo "$OUT"
fi

# Status parsing must remain valid when the vendor awk behavior that previously
# emitted an empty rule counter is reproduced. The new parser uses shell reads.
new_case status_awk_empty_counter
OUT=$(run_backend block 10244 com.example.awkquirk 2>&1)
RC=$?
REAL_AWK=$(command -v awk)
mkdir -p "$TMP/awk-quirk"
cat > "$TMP/awk-quirk/awk" <<'AWK'
#!/bin/sh
for arg in "$@"; do
    case "$arg" in state=*) exit 0 ;; esac
done
exec "$REAL_AWK" "$@"
AWK
chmod +x "$TMP/awk-quirk/awk"
export REAL_AWK
PATH="$TMP/awk-quirk:$PATH" OUT=$(run_backend status 2>&1) || RC=$?
if [ "$RC" -eq 0 ] && echo "$OUT" | grep -q '^OK|state=1|' && \
   echo "$OUT" | grep -q '^OK|ipv4|chain=present' && echo "$OUT" | grep -q '^OK|ipv6|chain=present'; then
    check 0 "status rule counts do not depend on vendor awk getline behavior"
else
    check 1 "status rule counts do not depend on vendor awk getline behavior"
    echo "$OUT"
fi

echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
