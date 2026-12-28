#!/bin/sh
set -eu
ROOT_SRC=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
HELPER="$ROOT_SRC/app/src/main/assets/payload/rog/restore_defaults.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/rog-default-restore.XXXXXX")
trap 'rm -rf "$T"' EXIT INT TERM
mkdir -p "$T/sys/module/cpu_boost/parameters" "$T/sys/block/sda/queue" "$T/proc/sys/kernel/random" "$T/root"
printf 'boot-A\n' > "$T/proc/sys/kernel/random/boot_id"
printf '80\n' > "$T/sys/module/cpu_boost/parameters/input_boost_ms"
printf '[mq-deadline] bfq kyber\n' > "$T/sys/block/sda/queue/scheduler"
export ROG_ROOT="$T/root" ROG_DATA_DIR="$T/root" ROG_SYS_ROOT="$T/sys" ROG_PROC_ROOT="$T/proc"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
# Source functions and simulate one ROG-owned write.
sh -c '. "$1"; rog_track_before "$2"; printf 20 > "$2"; rog_track_after "$2"' sh "$HELPER" "$T/sys/module/cpu_boost/parameters/input_boost_ms"
ok captured_original "$(awk -F '\t' 'NR==2 {print $2}' "$T/root/rom_restore/owned_nodes.tsv")" 80
ok captured_last_value "$(awk -F '\t' 'NR==2 {print $3}' "$T/root/rom_restore/owned_nodes.tsv")" 20
sh "$HELPER" restore_all | grep -q '^OK|RESTORE_ALL|1' && v=1 || v=0
ok restore_all_reports_success "$v" 1
ok node_restored_to_original "$(cat "$T/sys/module/cpu_boost/parameters/input_boost_ms")" 80
[ ! -e "$T/root/rom_restore/owned_nodes.tsv" ] && v=1 || v=0
ok successful_restore_removes_journal "$v" 1
# External change after ROG write must be preserved, not overwritten.
sh -c '. "$1"; rog_track_before "$2"; printf 20 > "$2"; rog_track_after "$2"; printf 55 > "$2"' sh "$HELPER" "$T/sys/module/cpu_boost/parameters/input_boost_ms"
sh "$HELPER" restore_all | grep -q 'external_changes_preserved=1' && v=1 || v=0
ok external_change_reported "$v" 1
ok external_value_preserved "$(cat "$T/sys/module/cpu_boost/parameters/input_boost_ms")" 55
# New boot invalidates old volatile sysfs ownership; it must not replay stale values.
sh -c '. "$1"; rog_track_before "$2"; printf 30 > "$2"; rog_track_after "$2"' sh "$HELPER" "$T/sys/module/cpu_boost/parameters/input_boost_ms"
printf 'boot-B\n' > "$T/proc/sys/kernel/random/boot_id"
sh "$HELPER" restore_all | grep -q 'stale_previous_boot_journal_discarded' && v=1 || v=0
ok stale_previous_boot_journal_discarded "$v" 1
[ ! -e "$T/root/rom_restore/owned_nodes.tsv" ] && v=yes || v=no
ok stale_journal_removed "$v" yes
# Paths outside managed kernel/runtime namespaces are rejected.
sh -c '. "$1"; rog_track_before "$2"' sh "$HELPER" "$T/root/should-not-track" >/dev/null 2>&1 && v=0 || v=1
ok arbitrary_path_rejected "$v" 1
# Scheduler nodes expose a list with brackets; journal only the selected scheduler token.
sh -c '. "$1"; rog_track_before "$2"; printf "bfq\n" > "$2"; rog_track_after "$2"' sh "$HELPER" "$T/sys/block/sda/queue/scheduler"
sh "$HELPER" restore_all | grep -q '^OK|RESTORE_ALL|1' && v=1 || v=0
ok scheduler_restore_verified "$v" 1
ok scheduler_original_selected_value "$(cat "$T/sys/block/sda/queue/scheduler")" mq-deadline
# Missing node is an unresolved restore, not an external change; retain its journal entry.
mkdir -p "$T/sys/module/missing/parameters"
MISSING="$T/sys/module/missing/parameters/value"
printf '#BOOT\t%s\n%s\t7\t9\t%s\n' "$(cat "$T/proc/sys/kernel/random/boot_id")" "$MISSING" "$(cat "$T/proc/sys/kernel/random/boot_id")" > "$T/root/rom_restore/owned_nodes.tsv"
sh "$HELPER" restore_all >/dev/null 2>&1 && v=0 || v=1
ok missing_node_restore_fails_closed "$v" 1
[ -s "$T/root/rom_restore/owned_nodes.tsv" ] && v=1 || v=0
ok missing_node_journal_retained "$v" 1
printf 'ROG_DEFAULT_RESTORE_RUNTIME: %d PASS / %d FAIL\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
