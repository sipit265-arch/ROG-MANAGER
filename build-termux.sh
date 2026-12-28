#!/data/data/com.termux/files/usr/bin/bash
# Canonical entry point for building the ROG MANAGER Release 1.0 standalone APK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
exec bash "$ROOT/scripts/build.sh" "$@"
