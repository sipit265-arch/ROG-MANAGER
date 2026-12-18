#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
python3 - "$SRC" <<'PY'
from pathlib import Path
import sys
s=Path(sys.argv[1]).read_text()
start=s.index('private fun syncDashboardView(')
end=s.index('private fun fillFkmRows(', start)
sync=s[start:end]
fill_end=s.index('\n    // FKM:', end)
fill=s[end:fill_end]
checks={
    'dashboard has recursive in-place view synchronization': 'syncDashboardView(existing.getChildAt(index), desired.getChildAt(index))' in sync,
    'TextView values update without replacing the view': 'existing.text = desired.text' in sync,
    'ProgressBar values update without replacing the view': 'existing.progress = desired.progress' in sync,
    'card rebuild is conditional on a structural mismatch': 'if (!sameShape)' in fill,
    'card signature is stored after successful update/rebuild': fill.rfind('dashboardCardSignatures[tag] = signature') > fill.rfind('if (!sameShape)'),
}
for name, ok in checks.items(): print(('PASS' if ok else 'FAIL') + ': ' + name)
print(f'DASHBOARD VIEW REUSE: PASS={sum(checks.values())} FAIL={len(checks)-sum(checks.values())}')
if not all(checks.values()): raise SystemExit(1)
PY
