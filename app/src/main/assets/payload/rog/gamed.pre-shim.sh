#!/system/bin/sh
# Compatibility entry point: all App Profile transitions are owned by gamed.sh.
# Keeping this wrapper prevents a second, older Game Ended handler from applying
# a different restore target or emitting a conflicting toast.
_ROG_SCRIPT_DIR=${0%/*}
[ "$_ROG_SCRIPT_DIR" = "$0" ] && _ROG_SCRIPT_DIR=.
exec sh "$_ROG_SCRIPT_DIR/gamed.sh" "$@"
