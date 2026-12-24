#!/system/bin/sh
# Compatibility entry point; complete AIO uninstall coverage now lives in one suite.
set -eu
exec bash "$(dirname "$0")/aio-complete-uninstall-test.sh" "$@"
