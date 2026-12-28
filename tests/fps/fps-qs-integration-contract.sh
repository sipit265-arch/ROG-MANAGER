#!/system/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
FPS="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecordTileService.kt"
FC="$ROOT/app/src/main/java/com/kynos88/rog/FastChargingTileService.kt"
SVC="$ROOT/app/src/main/java/com/kynos88/rog/FpsRecorderService.kt"
MAN="$ROOT/app/src/main/AndroidManifest.xml"
check(){ if eval "$2"; then echo "PASS $1"; else echo "FAIL $1"; exit 1; fi; }
check 'FPS QS tile is overlay-only' "grep -Fq 'ACTION_TILE_TOGGLE' '$FPS' && grep -Fq 'FPS overlay ON' '$FPS' && ! grep -Eqi 'ACTION_RECORD|ACTION_STOP_RECORD|FpsHistory.insert' '$FPS'"
check 'FPS tile uses current attached overlay as truth' "grep -Fq 'FpsRecorderService.isOverlayActive' '$FPS'"
check 'Fast Charging tile has bolt icon registered' "grep -Fq 'android:icon=\"@drawable/ic_qs_fast_charging\"' '$MAN' && test -s '$ROOT/app/src/main/res/drawable/ic_qs_fast_charging.xml'"
check 'Fast Charging tile exposes ON and OFF labels' "grep -Fq 'subtitle = \"ON\"' '$FC' && grep -Fq 'subtitle = \"OFF\"' '$FC'"
check 'FPS notification canceled when manual bubble is hidden and no recording remains' "grep -A24 'ACTION_TILE_TOGGLE ->' '$SVC' | grep -Fq 'cancel(8703)'"
check 'FPS notification canceled when service is destroyed' "grep -A30 'override fun onDestroy()' '$SVC' | grep -Fq 'cancel(8703)'"
check 'PerfMon notification explicitly removed on service exit' "grep -A20 'override fun onDestroy()' '$ROOT/app/src/main/java/com/kynos88/rog/PerfMonService.kt' | grep -Fq 'cancel(8704)'"
