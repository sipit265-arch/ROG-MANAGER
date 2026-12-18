#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
pass(){ printf 'PASS %s\n' "$1"; }
fail(){ printf 'FAIL %s\n' "$1"; exit 1; }
for pair in \
  '.RogModeTileService:@drawable/ic_qs_mode' \
  '.FastChargingTileService:@drawable/ic_qs_fast_charging' \
  '.ThermalDisableTileService:@drawable/ic_qs_thermal_disable' \
  '.FpsRecordTileService:@drawable/ic_qs_fps'; do
  service="${pair%%:*}"; icon="${pair#*:}"
  grep -A4 "android:name=\"$service\"" "$MANIFEST" | grep -Fq "android:icon=\"$icon\"" || fail "$service maps to $icon"
  file="$ROOT/app/src/main/res/drawable/${icon#@drawable/}.xml"
  [[ -s "$file" ]] || fail "$file exists"
  grep -Fq 'android:width="24dp"' "$file" || fail "$file is 24dp"
  grep -Fq '#FFFFFFFF' "$file" || fail "$file uses white monochrome artwork"
  pass "$service icon mapping and vector"
done
! grep -A4 'android:name=\".ThermalDisableTileService\"' "$MANIFEST" | grep -Fq '@drawable/ic_qs_mode' || fail 'thermal tile does not reuse ROG icon'
pass 'thermal icon is distinct from ROG icon'
# The FPS glyph must spell F-P-S. The third glyph is built from five bars (S shape), not the former F-like shape.
FPS_XML="$ROOT/app/src/main/res/drawable/ic_qs_fps.xml"
grep -Fq 'M16.6,7h2.8v1.5h-2.8z' "$FPS_XML" || fail 'FPS icon third glyph is an S'
! grep -Fq 'M16,7h3v1.8h-1.2v.9H19' "$FPS_XML" || fail 'FPS icon no longer contains the F-like third glyph'
pass 'FPS icon spells FPS'
# Every tile service must bound root waits and ignore overlapping taps.
for svc in ThermalDisableTileService FastChargingTileService RogModeTileService; do
  f="$ROOT/app/src/main/java/com/kynos88/rog/$svc.kt"
  grep -Fq 'waitFor(' "$f" && grep -Fq 'TimeUnit.SECONDS' "$f" || fail "$svc bounds root waits"
  grep -Fq 'clickPending.compareAndSet(false, true)' "$f" || fail "$svc serializes taps"
  pass "$svc root waits bounded and taps serialized"
done
