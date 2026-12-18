#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
BACKEND="$ROOT/app/src/main/assets/payload/fc/backend.sh"
python3 - "$BACKEND" <<'PY'
import pathlib, re, sys
s = pathlib.Path(sys.argv[1]).read_text()
def section(start, end):
    a=s.index(start); b=s.index(end,a); return s[a:b]
checks=[]
checks.append(("original node value is read live, not guessed",
    bool(re.search(r'orig_default\(\)\s*\{[^}]*rd "\$1"',s,re.S)) and
    not any(x in s[s.index('orig_default()'):s.index('own_put()')] for x in ('3500000','5900000'))))
charge=section('    "charge")','    "climit")')
off=charge.split('"off"|"0"|"def"|""',1)[1].split(';;',1)[0]
checks.append(("OFF only disables manual current cap",
    'set_conf cur_on 0' in off and 'set_conf smart_on' not in off and 'set_conf thermal_on' not in off))
checks.append(("ON does not toggle independent policies",
    'set_conf cur_on 1' in charge and 'set_conf smart_on' not in charge and 'set_conf thermal_on' not in charge))
reapply=section('    "reapply")','    # dipanggil service.sh tiap beberapa detik')
checks.append(("legacy config migration forces OFF before apply",
    'set_conf cur_on 0' in reapply and 'fc_policy_version' in reapply and
    reapply.index('set_conf cur_on 0') < reapply.index('apply_cfg')))
checks.append(("missing cur_on defaults to OFF", 'get_conf cur_on 0' in s and 'effective_limit()' in s))
for label, ok in checks: print(("PASS " if ok else "FAIL ")+label)
print(f"FC OFF DEFAULT POLICY: PASS={sum(v for _,v in checks)} FAIL={sum(not v for _,v in checks)}")
sys.exit(0 if all(v for _,v in checks) else 1)
PY
