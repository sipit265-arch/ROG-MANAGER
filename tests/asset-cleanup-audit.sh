#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
pass=0; fail=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; fail=$((fail+1)); fi; }
absent(){ [ ! -e "$ROOT/$1" ] && echo absent || echo present; }
present(){ [ -s "$ROOT/$1" ] && echo present || echo missing; }
ok unused_rog_launcher_removed "$(absent app/src/main/res/drawable-nodpi/rog_launcher.png)" absent
ok unused_large_notification_removed "$(absent app/src/main/res/drawable-nodpi/rog_notification_large.png)" absent
ok duplicate_fastcharge_icon_removed "$(absent app/src/main/res/drawable/ic_qs_fastcharge.xml)" absent
ok unused_dashboard_icon_removed "$(absent app/src/main/res/drawable/rog_ic_monitor_dashboard.xml)" absent
ok unused_switcher_assets_removed "$(absent app/src/main/assets/rog-switcher)" absent
ok stale_welcome_readme_removed "$(absent app/src/main/assets/welcome/README.txt)" absent
ok active_welcome_animated_webp_retained "$(present app/src/main/res/raw/welcome_intro.webp)" present
ok welcome_qogk_art_retained "$(present app/src/main/res/drawable-nodpi/welcome_qogk_artwork.jpg)" present
ok welcome_banner_retained "$(present app/src/main/res/drawable-nodpi/rog_header_banner.jpg)" present
ok notification_icon_retained "$(present app/src/main/res/drawable/rog_notification.png)" present
ok qs_fastcharging_icon_retained "$(present app/src/main/res/drawable/ic_qs_fast_charging.xml)" present
ok launcher_round_xml_retained "$(present app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml)" present
ok round_icon_manifest_mapping "$(grep -F 'android:roundIcon="@mipmap/ic_launcher_round"' "$ROOT/app/src/main/AndroidManifest.xml" >/dev/null && echo correct || echo incorrect)" correct
ok active_namespace_preserved "$(grep -F 'namespace = "com.kynos88.rog"' "$ROOT/app/build.gradle.kts" >/dev/null && echo yes || echo no)" yes
ok installed_application_id_preserved "$(grep -F 'applicationId = "com.kynos88.rog"' "$ROOT/app/build.gradle.kts" >/dev/null && echo yes || echo no)" yes
echo "ASSET CLEANUP AUDIT: PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ]
