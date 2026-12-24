#!/bin/sh
# Fast Charging logic regression suite (fake sysfs only; not a POCO hardware test).
HERE=$(cd "$(dirname "$0")" && pwd)
exec sh "$HERE/fc-logic-smoke.sh"
