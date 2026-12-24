#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
BUILD="$ROOT/app/build.gradle.kts"
README="$ROOT/README.md"
check() { if eval "$2"; then printf 'PASS: %s\n' "$1"; else printf 'FAIL: %s\n' "$1"; exit 1; fi; }
VERSION_FILE="$ROOT/version.properties"
check 'APK display version is Beta 1.0 (canonical version.properties)' "grep -Fxq 'VERSION_NAME=ROG MANAGER Beta 1.0' '$VERSION_FILE'"
check 'Gradle versionName is driven by version.properties' "grep -Fq 'versionName = releaseVersion.getProperty(\"VERSION_NAME\")' '$BUILD'"
check 'README defines paired APK/AIO release identity' "grep -Fq 'APK dan AIO wajib menggunakan nama versi yang sama' '$README'"
check 'README defines log destinations' "grep -Fq '/data/adb/rog_manager/fc/fastcharge.log' '$README'"
check 'README documents bounded recovery and restore behavior' "grep -Fq 'recovery terbatas' '$README'"
check 'Debug report collects AIO log' "grep -Fq 'aio-service.log' '$MAIN'"
check 'Debug report collects FC service log' "grep -Fq 'fc-service.log' '$MAIN'"
check 'Debug report collects FC daemon and backend logs' "grep -Fq 'daemon.log' '$MAIN' && grep -Fq 'fastcharge.log' '$MAIN'"
check 'Missing logs are visible in report' "grep -Fq '[MISSING OR NOT READABLE]' '$MAIN'"
