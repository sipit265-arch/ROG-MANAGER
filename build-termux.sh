#!/data/data/com.termux/files/usr/bin/bash
# Canonical entry point for the ROG MANAGER Beta 1.0 APK + KernelSU AIO release pair.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
exec bash "$ROOT/scripts/build.sh" "$@"
