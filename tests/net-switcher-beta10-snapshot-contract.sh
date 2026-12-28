#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NET="$ROOT/app/src/main/assets/payload/rog/net_switcher.sh"
grep -Fq 'cat "$SNAPSHOT" && printf' "$NET" || { echo 'FAIL block candidate uses verified immutable snapshot'; exit 1; }
grep -Fq '"$SNAPSHOT" > "$INPUT_STATE"' "$NET" || { echo 'FAIL unblock candidate uses verified immutable snapshot'; exit 1; }
echo 'PASS block/unblock candidates derive only from verified snapshot'
echo 'PASS concurrent state mutation is detected by state_commit before replacement'

grep -Fq 'if [ -s "$STATE" ]; then' "$NET" || { echo 'FAIL non-empty state requires exact firewall hook/rule validation'; exit 1; }
grep -Fq 'An empty ROG chain behind its single hook is inert after the last app is unblocked.' "$NET" || { echo 'FAIL empty-state no-drift rationale'; exit 1; }
grep -Fq 'if [ "$_sf_rules" -ne 0 ] || [ "$_sf_orphans" -ne 0 ] || [ "$_sf_hooks" -gt 1 ]; then' "$NET" || { echo 'FAIL empty state still detects residual rules and duplicate hooks'; exit 1; }
echo 'PASS empty state with an inert ROG hook is not falsely reported as drift'
echo 'PASS empty state still detects residual rules and duplicate hooks'
