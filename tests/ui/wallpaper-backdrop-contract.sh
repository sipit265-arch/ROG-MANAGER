#!/usr/bin/env bash
# Every screen must take the applied wallpaper from RogBackdrop (static source contract).
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
K="$ROOT/app/src/main/java/com/kynos88/rog"
B="$K/RogBackdrop.kt"; M="$K/MainActivity.kt"; A="$K/AppFreezeActivity.kt"; F="$K/fps/FpsHistoryActivity.kt"
pass=0; fail=0
check(){ if eval "$2"; then echo "PASS $1"; pass=$((pass+1)); else echo "FAIL $1"; fail=$((fail+1)); fi; }
check 'one priority rule: custom, then palette, then system' 'R=$(grep -A5 "fun resolve(mode: String" "$B"); [ "$(grep -oE "Kind\.(CUSTOM|BUNDLED|SYSTEM|NONE)" <<<"$R" | tr "\n" " ")" = "Kind.CUSTOM Kind.BUNDLED Kind.SYSTEM Kind.NONE " ]'
check 'custom image is read from the applied preference' 'grep -Fq "\"backdrop_custom_path\"" "$B"'
check 'App Freezer loads the applied wallpaper' 'grep -Fq "RogBackdrop.load(this)" "$A"'
check 'FPS History loads the applied wallpaper' 'grep -Fq "RogBackdrop.load(this)" "$F"'
check 'App Freezer has no private wallpaper selection' '! grep -Eq "R\.drawable\.wp_|glass_custom_wallpaper|BitmapFactory|WallpaperManager" "$A"'
check 'FPS History has no private wallpaper selection' '! grep -Eq "BitmapFactory\.decode|WallpaperManager" "$F"'
check 'Home, App Freezer and FPS History share the tint layers' 'grep -Fq "RogBackdrop.themeLayers(" "$M" && grep -Fq "RogBackdrop.themeDrawable(" "$A" && grep -Fq "RogBackdrop.themeDrawable(" "$F"'
check 'Home decodes through the shared loader' 'grep -Fq "RogBackdrop.decodeStream(" "$M" && grep -Fq "RogBackdrop.decodeBundled(" "$M" && grep -Fq "RogBackdrop.readSystem(" "$M"'
echo "WALLPAPER BACKDROP CONTRACT: PASS=$pass FAIL=$fail"; [ "$fail" -eq 0 ]
