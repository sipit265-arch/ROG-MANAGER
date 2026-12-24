#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
python3 - "$MAIN" <<'PY2'
from pathlib import Path
import sys
s=Path(sys.argv[1]).read_text()
checks=[]
checks.append(("glassCard attaches itself to supplied parent", "parent.addView(this)" in s))
start=s.find("val rogThermalCard = glassCard(content, 16)")
end=s.find("// FPS — focused recorder panel", start)
block=s[start:end] if start >= 0 and end >= 0 else ""
checks.append(("ROG thermal card is created through auto-attaching glassCard", bool(block)))
checks.append(("ROG thermal card is not attached a second time", "content.addView(rogThermalCard)" not in block))
checks.append(("ROG thermal card children remain populated", "rogThermalCard.addView(rogThermalStatus)" in block and "rogThermalCard.addView(rogThermalRow)" in block))
for name, ok in checks:
    print(("PASS " if ok else "FAIL ") + name)
print(f"RESULT PASS={sum(ok for _,ok in checks)} FAIL={sum(not ok for _,ok in checks)}")
sys.exit(0 if all(ok for _,ok in checks) else 1)
PY2
