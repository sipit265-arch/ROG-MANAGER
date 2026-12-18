#!/usr/bin/env bash
# App Profile supervisor regression: real process test (original gamed.sh + supervisor function
# diekstrak dari service.sh) dan lock .applying milik mode.sh. Tidak menyentuh /data/adb.
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ROG="$ROOT/app/src/main/assets/payload/rog"
T="$(mktemp -d)"
PASS=0; FAIL=0
ok(){ if [ "$2" = "$3" ]; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1 expected=[$3] got=[$2]"; FAIL=$((FAIL+1)); fi; }
cleanup(){ pkill -f "$T/rt/gamed.sh" 2>/dev/null; pkill -f "$T/rt/mode-hold" 2>/dev/null; rm -rf "$T"; }
trap cleanup EXIT

# Runtime sandbox memakai skrip asli; ROG_MANAGER_RUNTIME mengarahkan game_lib.sh ke sini.
RT="$T/rt"; mkdir -p "$RT/config"
for f in util.sh game_lib.sh gamed.sh mode.sh backend.sh; do cp "$ROG/$f" "$RT/$f"; done
export ROG_MANAGER_RUNTIME="$RT"
# Daemon palsu butuh dumpsys; tanpa dumpsys, get_fg kosong dan loop tetap hidup. Matikan profil.
printf 'ON=0\nRESTORE=balance\nTOAST=0\n' > "$RT/config/app_profiles"
echo balance > "$RT/config/current_mode"

# Ambil fungsi supervisor persis dari service.sh.
sed -n '/^# BEGIN gamed supervision/,/^# END gamed supervision/p' "$ROG/service.sh" > "$T/supervision.sh"
MODDIR="$RT"; DATA="$RT/config"
. "$T/supervision.sh"
count_gamed(){ gamed_pids | wc -l | tr -d ' '; }

# 1. Tidak ada referensi lock di $MODDIR; semuanya di $DATA.
ok lock_path_uses_DATA "$(grep -c 'MODDIR/.gamed.lock' "$ROG/service.sh")" 0
ok lock_var_defined "$(grep -c '^GAMED_LOCKDIR="\$DATA/.gamed.lock"' "$ROG/service.sh")" 1

# 2. Matcher tahan spasi: daemon nyata terdeteksi.
start_gamed; rc=$?
ok start_rc "$rc" 0
ok one_daemon_after_start "$(count_gamed)" 1
P1=$(cat "$DATA/gamed.pid")
ok pidfile_equals_lock "$(cat "$DATA/.gamed.lock/pid")" "$P1"
ok exact_cmdline_matches_real_daemon "$(gamed_cmdline_is_exact "$P1" && echo yes)" yes
ok gamed_alive_true "$(gamed_alive && echo yes)" yes

# 3. Daemon sehat tidak dibunuh atau di-restart oleh panggilan start_gamed berulang.
for _ in 1 2 3; do start_gamed; done
ok same_pid_after_repeat "$(cat "$DATA/gamed.pid")" "$P1"
ok still_one_daemon "$(count_gamed)" 1
ok daemon_not_killed "$(kill -0 "$P1" 2>/dev/null && echo alive)" alive

# 4. PID file dipulihkan dari pemilik lock terverifikasi.
rm -f "$DATA/gamed.pid"; gamed_alive
ok pidfile_repaired "$(cat "$DATA/gamed.pid")" "$P1"
echo 99999 > "$DATA/gamed.pid"; gamed_alive
ok pidfile_stale_corrected "$(cat "$DATA/gamed.pid")" "$P1"

# 5. Proses lain bernama mirip tidak dianggap daemon (exact match).
cp "$ROG/gamed.sh" "$T/other-gamed.sh"; printf '#!/bin/sh\nsleep 30\n' > "$T/other-gamed.sh"
sh "$T/other-gamed.sh" & OTHER=$!
sleep 0.3
ok lookalike_not_matched "$(gamed_cmdline_is_exact "$OTHER" && echo yes || echo no)" no
kill "$OTHER" 2>/dev/null

# 6. Duplikat (argv tepat, tanpa lock) dihentikan; pemilik lock dipertahankan.
printf '#!/bin/sh\ntrap "exit 0" TERM\nwhile :; do sleep 1; done\n' > "$T/dup.sh"
cp "$T/dup.sh" "$RT/gamed-dup-src.sh"
# Duplikat sejati = proses 'sh $RT/gamed.sh' kedua; gamed.sh asli keluar sendiri karena lock aktif.
sh "$RT/gamed.sh" >/dev/null 2>&1 & sleep 2
ok second_instance_exits_by_itself "$(count_gamed)" 1
stop_gamed_duplicates "$P1"
ok owner_kept_after_stop_dups "$(kill -0 "$P1" 2>/dev/null && echo alive)" alive

# 7. Daemon mati (SIGKILL, lock stale): supervisor memulihkan tepat satu daemon baru.
kill -9 "$P1"; sleep 0.5
ok stale_lock_means_not_alive "$(gamed_alive && echo yes || echo no)" no
start_gamed; rc=$?
ok restart_rc "$rc" 0
P2=$(cat "$DATA/gamed.pid")
ok new_pid_differs "$([ "$P2" != "$P1" ] && echo yes)" yes
ok one_daemon_after_recovery "$(count_gamed)" 1
ok lock_matches_new_pid "$(cat "$DATA/.gamed.lock/pid")" "$P2"

# 8. SIGTERM membersihkan lock dan PID file (trap EXIT dijalankan).
kill "$P2"; sleep 1.5
ok no_daemon_after_term "$(count_gamed)" 0
ok pidfile_removed_after_term "$([ -e "$DATA/gamed.pid" ] && echo present || echo gone)" gone
ok lockdir_removed_after_term "$([ -d "$DATA/.gamed.lock" ] && echo present || echo gone)" gone

# 9. Penanda .uninstalling menghentikan start.
touch "$RT/.uninstalling"
ok no_start_when_uninstalling "$(start_gamed; echo $?)" 1
rm -f "$RT/.uninstalling"

# 10. mode.sh: lock .applying menunggu pemilik yang sah, mencatat PID, dan tidak dicuri.
LOCK="$RT/.applying"
mkdir "$LOCK"; echo 4242 > "$LOCK/pid"
ok lock_wait_is_long "$(grep -c '"\$tries" -ge 75' "$ROG/mode.sh")" 1
ok lock_owner_recorded "$(grep -c "printf '%s\\\\n' \"\\\$\\\$\" > \"\\\$LOCK/pid\"" "$ROG/mode.sh")" 1
# Lepas lock setelah 2 detik: mode.sh harus menunggu (bukan failed di 2 detik) lalu berhasil mengambil lock.
mkdir -p "$RT/preset-stub"
cat > "$RT/preset.sh" <<'STUB'
#!/bin/sh
case "${1:-}" in detect) echo 'GPU|none|N/A|0|0|0|N/A|test-stub' ;; apply) echo 'OK|stub' ;; *) echo 'OK|stub' ;; esac
exit 0
STUB
cat > "$RT/tuning.sh" <<'STUB'
#!/bin/sh
[ "${1:-}" = snapshot ] && { echo 'OK|snapshot'; exit 0; }
[ "${1:-}" = restore_all ] && { echo 'OK|restore_all'; exit 0; }
echo 'ERR|test-stub'
exit 1
STUB
cp "$ROG/tuning_common.sh" "$RT/" 2>/dev/null
cp "$ROG/restore_defaults.sh" "$RT/" 2>/dev/null
printf '#!/bin/sh\necho SKIPPED\n' > "$RT/tuning_engine.sh"
( sleep 2; rm -f "$LOCK/pid"; rmdir "$LOCK" ) &
START=$(date +%s)
ROG_SYS_ROOT="$T/sys" sh "$RT/mode.sh" balance >"$T/mode.out" 2>&1; MRC=$?
ELAPSED=$(( $(date +%s) - START ))
ok mode_waited_for_lock_then_applied_rc "$MRC" 0
ok mode_waited_more_than_old_2s "$([ "$ELAPSED" -ge 2 ] && echo yes)" yes
ok lock_released_after_mode "$([ -e "$LOCK" ] && echo present || echo gone)" gone

# 11. Lock yang tidak pernah dilepas: mode.sh menyerah (tanpa mencuri) dan melaporkan owner.
mkdir "$LOCK"; echo 4242 > "$LOCK/pid"
ROG_SYS_ROOT="$T/sys" timeout 60 sh "$RT/mode.sh" balance >"$T/mode2.out" 2>&1; MRC2=$?
ok mode_gives_up_rc "$MRC2" 1
ok mode_reports_owner "$(grep -c 'owner=4242' "$T/mode2.out")" 1
ok lock_not_stolen "$([ -d "$LOCK" ] && cat "$LOCK/pid")" 4242

for f in "$ROG/service.sh" "$ROG/mode.sh" "$ROG/gamed.sh"; do sh -n "$f" || { echo "FAIL syntax $f"; FAIL=$((FAIL+1)); }; done
echo "RESULT PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
