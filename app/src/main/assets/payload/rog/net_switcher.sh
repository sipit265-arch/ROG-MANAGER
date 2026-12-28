#!/system/bin/sh
# ROG Manager - Native Net Switcher
# Owns only ROG_NETSWITCH chains and their OUTPUT hooks.

CHAIN=ROG_NETSWITCH
ROOT="${ROG_ROOT:-/data/adb/rog_manager}"
STATE_DIR="${ROG_NETSWITCH_STATE_DIR:-$ROOT/rog/config/net_switcher}"
STATE="$STATE_DIR/blocked_apps"
LOCK="$STATE_DIR/net_switcher.lock"
# Kernel boot identity; overridable only so tests can run without depending on /proc access of the host user.
BOOT_ID_FILE="${ROG_NETSWITCH_BOOT_ID_FILE:-/proc/sys/kernel/random/boot_id}"
SNAPSHOT="$STATE_DIR/.pre.$$"
NEW_STATE="$STATE_DIR/.new.$$"
EXPECTED_STATE="$STATE_DIR/.expected.$$"
INPUT_STATE="$STATE_DIR/.input.$$"
SNAP_OK=0
STATE_COMMIT_REASON=""
STATE_SCAN_REASON=""
IP4=""
IP6=""
FW_WAIT4=0
FW_WAIT6=0
LOCKED=0
LOCK_REASON=""

say() { printf '%s\n' "$*"; }
finish() {
    _rc="$1"
    say "__ROG_NET_RC=$_rc"
    exit "$_rc"
}

valid_uid() {
    case "$1" in ''|*[!0-9]*|0*) return 1 ;; esac
    [ "${#1}" -le 10 ] || return 1
    [ "$1" -le 2147483647 ] 2>/dev/null || return 1
    [ "$1" -eq 0 ] 2>/dev/null && return 1
    [ "$1" -eq 1000 ] 2>/dev/null && return 1
    return 0
}

valid_package() {
    case "$1" in ''|*[!A-Za-z0-9_.]*) return 1 ;; esac
    case "$1" in *.*) return 0 ;; *) return 1 ;; esac
}

fw_run() {
    _fw_bin="$1"
    shift
    case "$_fw_bin" in
        "$IP4") _fw_wait="$FW_WAIT4" ;;
        "$IP6") _fw_wait="$FW_WAIT6" ;;
        *) _fw_wait=0 ;;
    esac
    if [ "$_fw_wait" = 1 ]; then
        "$_fw_bin" -w 5 "$@"
    else
        "$_fw_bin" "$@"
    fi
}

set_wait_support() {
    FW_WAIT4=0; FW_WAIT6=0
    "$IP4" -w 1 -t filter -S OUTPUT >/dev/null 2>&1 && FW_WAIT4=1
    "$IP6" -w 1 -t filter -S OUTPUT >/dev/null 2>&1 && FW_WAIT6=1
}

select_pair() {
    _v4="${ROG_NETSWITCH_IPTABLES4:-}"
    _v6="${ROG_NETSWITCH_IPTABLES6:-}"

    if [ -n "$_v4" ] || [ -n "$_v6" ]; then
        [ -n "$_v4" ] && [ -x "$_v4" ] || return 1
        [ -n "$_v6" ] && [ -x "$_v6" ] || return 1
        "$_v4" -t filter -S OUTPUT >/dev/null 2>&1 || return 1
        "$_v6" -t filter -S OUTPUT >/dev/null 2>&1 || return 1
        IP4="$_v4"
        IP6="$_v6"
        set_wait_support
        return 0
    fi

    for _base in iptables iptables-legacy iptables-nft; do
        _v4=$(command -v "$_base" 2>/dev/null)
        [ -n "$_v4" ] && [ -x "$_v4" ] || continue

        case "$_base" in
            iptables) _six=ip6tables ;;
            iptables-legacy) _six=ip6tables-legacy ;;
            iptables-nft) _six=ip6tables-nft ;;
        esac

        _v6=$(command -v "$_six" 2>/dev/null)
        [ -n "$_v6" ] && [ -x "$_v6" ] || continue
        "$_v4" -t filter -S OUTPUT >/dev/null 2>&1 || continue
        "$_v6" -t filter -S OUTPUT >/dev/null 2>&1 || continue

        IP4="$_v4"
        IP6="$_v6"
        set_wait_support
        return 0
    done

    for _v4 in /system/bin/iptables /system/bin/iptables-legacy /system/bin/iptables-nft; do
        [ -x "$_v4" ] || continue
        case "$_v4" in
            *-legacy) _v6=/system/bin/ip6tables-legacy ;;
            *-nft) _v6=/system/bin/ip6tables-nft ;;
            *) _v6=/system/bin/ip6tables ;;
        esac
        [ -x "$_v6" ] || continue
        "$_v4" -t filter -S OUTPUT >/dev/null 2>&1 || continue
        "$_v6" -t filter -S OUTPUT >/dev/null 2>&1 || continue
        IP4="$_v4"
        IP6="$_v6"
        set_wait_support
        return 0
    done
    return 1
}

has_chain() {
    fw_run "$1" -t filter -S "$CHAIN" >/dev/null 2>&1
}

ensure_family() {
    _bin="$1"
    # Always verify the live chain and hook. A cached per-boot marker went stale after
    # cleanup or a firewall reload and made later blocks fail until reboot.
    if ! has_chain "$_bin"; then
        fw_run "$_bin" -t filter -N "$CHAIN" >/dev/null 2>&1 || return 1
    fi

    _rules=$(fw_run "$_bin" -t filter -S OUTPUT 2>/dev/null) || return 1
    _count=$(printf '%s\n' "$_rules" |
        grep -Fxc -- "-A OUTPUT -j $CHAIN" 2>/dev/null)
    case "$_count" in ''|*[!0-9]*) return 1 ;; esac

    # Keep the already-correct hook in place. Recreating it on every BLOCK
    # needlessly mutates OUTPUT and can look like a firewall reload/reorder.
    # Repair only missing or duplicate ROG-owned hooks; never flush foreign rules.
    if [ "$_count" -eq 1 ]; then
        return 0
    fi
    while [ "$_count" -gt 1 ]; do
        fw_run "$_bin" -t filter -D OUTPUT -j "$CHAIN" >/dev/null 2>&1 || return 1
        _count=$((_count - 1))
    done
    if [ "$_count" -eq 0 ]; then
        fw_run "$_bin" -t filter -I OUTPUT 1 -j "$CHAIN" >/dev/null 2>&1 || return 1
    fi
    _verify=$(fw_run "$_bin" -t filter -S OUTPUT 2>/dev/null) || return 1
    _verify_count=$(printf '%s\n' "$_verify" | grep -Fxc -- "-A OUTPUT -j $CHAIN" 2>/dev/null) || _verify_count=0
    [ "$_verify_count" = 1 ]
}

add_uid_rule() {
    _bin="$1"
    _uid="$2"

    fw_run "$_bin" -t filter -C "$CHAIN" \
        -m owner --uid-owner "$_uid" -j DROP >/dev/null 2>&1 &&
        return 0

    fw_run "$_bin" -t filter -A "$CHAIN" \
        -m owner --uid-owner "$_uid" -j DROP >/dev/null 2>&1
}

remove_uid_rule() {
    _bin="$1"
    _uid="$2"

    while fw_run "$_bin" -t filter -C "$CHAIN" \
        -m owner --uid-owner "$_uid" -j DROP >/dev/null 2>&1; do
        fw_run "$_bin" -t filter -D "$CHAIN" \
            -m owner --uid-owner "$_uid" -j DROP >/dev/null 2>&1 || return 1
    done
    return 0
}

verify_uid_rule_count() {
    _bin="$1"; _uid="$2"; _expected="$3"
    _rules=$(fw_run "$_bin" -t filter -S "$CHAIN" 2>/dev/null) || return 1
    _exact="-A $CHAIN -m owner --uid-owner $_uid -j DROP"
    _count=$(printf '%s\n' "$_rules" | grep -Fxc -- "$_exact" 2>/dev/null) || _count=0
    [ "$_count" = "$_expected" ]
}

rollback_new_uid() {
    _uid="$1"
    _rb4=0; _rb6=0
    remove_uid_rule "$IP4" "$_uid" || _rb4=1
    remove_uid_rule "$IP6" "$_uid" || _rb6=1
    verify_uid_rule_count "$IP4" "$_uid" 0 || _rb4=1
    verify_uid_rule_count "$IP6" "$_uid" 0 || _rb6=1
    [ "$_rb4" -eq 0 ] && [ "$_rb6" -eq 0 ]
}

rollback_removed_uid() {
    _uid="$1"
    _rb4=0; _rb6=0
    add_uid_rule "$IP4" "$_uid" || _rb4=1
    add_uid_rule "$IP6" "$_uid" || _rb6=1
    verify_uid_rule_count "$IP4" "$_uid" 1 || _rb4=1
    verify_uid_rule_count "$IP6" "$_uid" 1 || _rb6=1
    [ "$_rb4" -eq 0 ] && [ "$_rb6" -eq 0 ]
}


lock_release() {
    [ "$LOCKED" = 1 ] || return 0
    _release_owner=$(cat "$LOCK/pid" 2>/dev/null)
    if [ "$_release_owner" = "$$" ]; then
        rm -f "$SNAPSHOT" "$NEW_STATE" "$EXPECTED_STATE" "$INPUT_STATE" 2>/dev/null
        rm -f "$LOCK/pid" "$LOCK/boot_id" 2>/dev/null
        rmdir "$LOCK" 2>/dev/null
    fi
    LOCKED=0
}

lock_acquire() {
    LOCK_REASON=""
    mkdir -p "$STATE_DIR" 2>/dev/null || { LOCK_REASON=state_dir_unavailable; return 1; }
    _lock_try=0

    while [ "$_lock_try" -lt 10 ]; do
        if mkdir "$LOCK" 2>/dev/null; then
            if ! printf '%s\n' "$$" > "$LOCK/pid"; then
                rm -f "$LOCK/pid" "$LOCK/boot_id" 2>/dev/null
                rmdir "$LOCK" 2>/dev/null
                LOCK_REASON=lock_pid_write_failed
                return 1
            fi
            _current_boot_id=$(cat "$BOOT_ID_FILE" 2>/dev/null)
            if [ -n "$_current_boot_id" ] && ! printf '%s\n' "$_current_boot_id" > "$LOCK/boot_id"; then
                rm -f "$LOCK/pid" "$LOCK/boot_id" 2>/dev/null
                rmdir "$LOCK" 2>/dev/null
                LOCK_REASON=lock_boot_id_write_failed
                return 1
            fi
            LOCKED=1
            trap 'lock_release' 0
            trap 'exit 130' INT
            trap 'exit 143' TERM
            trap 'exit 129' HUP
            # The lock is exclusive, so abandoned snapshots from crashed owners are now safe to sweep.
            for _stale in "$STATE_DIR"/.pre.* "$STATE_DIR"/.new.* "$STATE_DIR"/.expected.* "$STATE_DIR"/.input.* "$STATE_DIR"/.normalize.*; do
                [ -e "$_stale" ] || continue
                case "$_stale" in "$SNAPSHOT"|"$NEW_STATE"|"$EXPECTED_STATE"|"$INPUT_STATE") ;; *) rm -f "$_stale" 2>/dev/null ;; esac
            done
            return 0
        fi

        _lock_pid=$(cat "$LOCK/pid" 2>/dev/null)
        case "$_lock_pid" in
            ''|*[!0-9]*)
                # Wait briefly for a concurrent creator to publish its PID.
                ;;
            *)
                _current_boot_id=$(cat "$BOOT_ID_FILE" 2>/dev/null)
                _lock_boot_id=$(cat "$LOCK/boot_id" 2>/dev/null)
                if [ -n "$_current_boot_id" ] && [ -n "$_lock_boot_id" ] && [ "$_lock_boot_id" != "$_current_boot_id" ]; then
                    if mkdir "$LOCK/recover" 2>/dev/null; then
                        _lock_check=$(cat "$LOCK/pid" 2>/dev/null)
                        _boot_check=$(cat "$LOCK/boot_id" 2>/dev/null)
                        if [ "$_lock_check" = "$_lock_pid" ] && [ "$_boot_check" = "$_lock_boot_id" ] && [ "$_boot_check" != "$_current_boot_id" ]; then
                            rm -f "$LOCK/pid" "$LOCK/boot_id" 2>/dev/null
                            rmdir "$LOCK/recover" 2>/dev/null
                            rmdir "$LOCK" 2>/dev/null
                        else
                            rmdir "$LOCK/recover" 2>/dev/null
                            LOCK_REASON=boot_recovery_race
                            return 1
                        fi
                    else
                        LOCK_REASON=boot_recovery_busy
                        return 1
                    fi
                elif kill -0 "$_lock_pid" 2>/dev/null; then
                    [ -r "/proc/$_lock_pid/cmdline" ] || { LOCK_REASON=owner_unverifiable; return 1; }
                    _lock_cmd=$(tr '\000' ' ' < "/proc/$_lock_pid/cmdline" 2>/dev/null)
                    case " $_lock_cmd " in
                        *" $0 "*) ;;
                        *) LOCK_REASON=owner_foreign_pid; return 1 ;;
                    esac
                else
                    if mkdir "$LOCK/recover" 2>/dev/null; then
                        _lock_check=$(cat "$LOCK/pid" 2>/dev/null)
                        if [ "$_lock_check" = "$_lock_pid" ] &&
                           ! kill -0 "$_lock_pid" 2>/dev/null; then
                            rm -f "$LOCK/pid" "$LOCK/boot_id" 2>/dev/null
                            rmdir "$LOCK/recover" 2>/dev/null
                            rmdir "$LOCK" 2>/dev/null
                        else
                            rmdir "$LOCK/recover" 2>/dev/null
                            LOCK_REASON=stale_recovery_race
                            return 1
                        fi
                    else
                        LOCK_REASON=stale_recovery_busy
                        return 1
                    fi
                fi
                ;;
        esac

        _lock_try=$((_lock_try + 1))
        [ "$_lock_try" -lt 10 ] && sleep 1
    done
    LOCK_REASON=lock_wait_timeout
    return 1
}

state_has_uid() {
    _want_uid="$1"
    while IFS='|' read -r _scan_uid _scan_pkg; do
        [ "$_scan_uid" = "$_want_uid" ] && return 0
    done < "$STATE"
    return 1
}

load_state() {
    if [ ! -e "$STATE" ]; then
        (umask 077; : > "$STATE") || return 1
        chmod 600 "$STATE" 2>/dev/null || return 1
    fi
    [ -f "$STATE" ] || return 1
    [ ! -L "$STATE" ] || return 1

    # Older builds may have stored a display label as a third field.
    # Firewall ownership is UID-based; preserve the original bytes, then atomically
    # canonicalize only rows with a valid UID and package. Never discard invalid rows.
    _normalize_tmp="$STATE_DIR/.normalize.$$"
    _normalize_backup="$STATE_DIR/blocked_apps.legacy.$(date +%s).$$"
    _normalize_needed=0
    _seen_uids='|'
    (umask 077; : > "$_normalize_tmp") || return 1
    while :; do
        IFS= read -r _state_line
        _read_rc=$?
        if [ "$_read_rc" -ne 0 ]; then
            [ -z "$_state_line" ] || { rm -f "$_normalize_tmp"; return 1; }
            break
        fi
        [ -n "$_state_line" ] || { rm -f "$_normalize_tmp"; return 1; }
        case "$_state_line" in *'|'*) ;; *) rm -f "$_normalize_tmp"; return 1 ;; esac
        # Use the Android toybox cut implementation for delimiter parsing.
        # Keep the original row in the legacy backup before canonicalizing a
        # known old display-label field to UID|package.
        _uid=$(printf '%s\n' "$_state_line" | cut -d'|' -f1) || { rm -f "$_normalize_tmp"; return 1; }
        _rest=$(printf '%s\n' "$_state_line" | cut -d'|' -f2-) || { rm -f "$_normalize_tmp"; return 1; }
        _pkg=$(printf '%s\n' "$_state_line" | cut -d'|' -f2) || { rm -f "$_normalize_tmp"; return 1; }
        [ "$_rest" = "$_pkg" ] || _normalize_needed=1
        valid_uid "$_uid" && valid_package "$_pkg" || { rm -f "$_normalize_tmp"; return 1; }
        case "$_seen_uids" in *"|$_uid|"*) rm -f "$_normalize_tmp"; return 1 ;; esac
        _seen_uids="$_seen_uids$_uid|"
        printf '%s|%s\n' "$_uid" "$_pkg" >> "$_normalize_tmp" || { rm -f "$_normalize_tmp"; return 1; }
    done < "$STATE"

    if [ "$_normalize_needed" = 1 ]; then
        [ ! -e "$_normalize_backup" ] || { rm -f "$_normalize_tmp"; return 1; }
        cp -p "$STATE" "$_normalize_backup" 2>/dev/null || { rm -f "$_normalize_tmp"; return 1; }
        chmod 600 "$_normalize_tmp" 2>/dev/null || { rm -f "$_normalize_tmp"; return 1; }
        mv -f "$_normalize_tmp" "$STATE" || { rm -f "$_normalize_tmp"; return 1; }
    else
        rm -f "$_normalize_tmp"
    fi
    return 0
}

# Canonical state scan: every record must be valid, unique, ASCII-compatible and newline-terminated.
# wc byte/line counts independently verify that the final newline and full file were read.
state_scan() {
    _scan_file="$1"
    STATE_SCAN_REASON=""
    STATE_SCAN_DETAIL=""
    [ -f "$_scan_file" ] && [ ! -L "$_scan_file" ] || { STATE_SCAN_REASON=file_missing_or_symlink; return 1; }
    _scan_lines=0
    _scan_bytes=0
    _scan_seen='|'
    while :; do
        IFS= read -r _scan_line
        _scan_rc=$?
        if [ "$_scan_rc" -ne 0 ]; then
            [ -z "$_scan_line" ] || { STATE_SCAN_REASON=final_line_missing_newline; return 1; }
            break
        fi
        [ -n "$_scan_line" ] || { STATE_SCAN_REASON=empty_record; return 1; }
        case "$_scan_line" in *'|'*) ;; *) STATE_SCAN_REASON=missing_uid_package_separator; return 1 ;; esac
        _scan_uid=$(printf '%s\n' "$_scan_line" | cut -d'|' -f1) || { STATE_SCAN_REASON=uid_parse_failed; return 1; }
        _scan_pkg=$(printf '%s\n' "$_scan_line" | cut -d'|' -f2-) || { STATE_SCAN_REASON=package_parse_failed; return 1; }
        # Diagnostic only (no '|' so the ERR line stays parseable): record number, uid text and package length.
        STATE_SCAN_DETAIL="rec=$((_scan_lines + 1)),uid=${_scan_uid},pkglen=${#_scan_pkg}"
        case "$_scan_pkg" in *'|'*) STATE_SCAN_REASON=extra_field_separator; return 1 ;; esac
        valid_uid "$_scan_uid" && valid_package "$_scan_pkg" || { STATE_SCAN_REASON=invalid_uid_or_package; return 1; }
        STATE_SCAN_DETAIL=""
        case "$_scan_seen" in *"|$_scan_uid|"*) STATE_SCAN_REASON=duplicate_uid; return 1 ;; esac
        _scan_seen="$_scan_seen$_scan_uid|"
        _scan_lines=$((_scan_lines + 1))
        _scan_bytes=$((_scan_bytes + ${#_scan_line} + 1))
    done < "$_scan_file"
    command -v wc >/dev/null 2>&1 || { STATE_SCAN_REASON=wc_unavailable; return 1; }
    _actual_lines=$(wc -l < "$_scan_file" 2>/dev/null) || { STATE_SCAN_REASON=line_count_failed; return 1; }
    _actual_bytes=$(wc -c < "$_scan_file" 2>/dev/null) || { STATE_SCAN_REASON=byte_count_failed; return 1; }
    [ "$_actual_lines" -eq "$_scan_lines" ] 2>/dev/null || { STATE_SCAN_REASON=line_count_mismatch; return 1; }
    [ "$_actual_bytes" -eq "$_scan_bytes" ] 2>/dev/null || { STATE_SCAN_REASON=byte_count_mismatch; return 1; }
    return 0
}

state_same() {
    _same_a="$1"; _same_b="$2"
    state_scan "$_same_a" && state_scan "$_same_b" || return 1
    command -v cmp >/dev/null 2>&1 || return 1
    _same_a_bytes=$(wc -c < "$_same_a" 2>/dev/null) || return 1
    _same_b_bytes=$(wc -c < "$_same_b" 2>/dev/null) || return 1
    [ "$_same_a_bytes" = "$_same_b_bytes" ] || return 1
    cmp -s "$_same_a" "$_same_b" || return 1
    return 0
}

state_prepare() {
    SNAP_OK=0
    STATE_COMMIT_REASON=""
    rm -f "$SNAPSHOT" "$NEW_STATE" "$EXPECTED_STATE" "$INPUT_STATE" 2>/dev/null
    cp -p "$STATE" "$SNAPSHOT" 2>/dev/null || return 1
    state_same "$STATE" "$SNAPSHOT" || {
        rm -f "$SNAPSHOT" 2>/dev/null
        return 1
    }
    SNAP_OK=1
    return 0
}

state_commit() {
    _input_state="$1"
    [ "$SNAP_OK" = 1 ] || { STATE_COMMIT_REASON=snapshot_not_verified; return 1; }
    state_same "$SNAPSHOT" "$STATE" || {
        STATE_COMMIT_REASON=state_changed_or_unverifiable
        return 1
    }
    umask 077
    cp -p "$_input_state" "$NEW_STATE" 2>/dev/null || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=candidate_copy_failed
        return 1
    }
    state_scan "$NEW_STATE" || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON="candidate_invalid:${STATE_SCAN_REASON:-unknown}${STATE_SCAN_DETAIL:+($(printf %s "$STATE_SCAN_DETAIL" | tr -c "A-Za-z0-9=,._-" "_"))}"
        return 1
    }
    chmod 600 "$NEW_STATE" 2>/dev/null || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=candidate_chmod_failed
        return 1
    }
    cp -p "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=candidate_snapshot_failed
        return 1
    }
    state_same "$NEW_STATE" "$EXPECTED_STATE" && state_same "$SNAPSHOT" "$STATE" || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=precommit_verification_failed
        return 1
    }
    mv -f "$NEW_STATE" "$STATE" || {
        rm -f "$NEW_STATE" "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=atomic_rename_failed
        return 1
    }
    if state_same "$STATE" "$EXPECTED_STATE"; then
        rm -f "$EXPECTED_STATE" 2>/dev/null
        STATE_COMMIT_REASON=committed_verified
        return 0
    fi
    rm -f "$EXPECTED_STATE" 2>/dev/null
    STATE_COMMIT_REASON=state_committed_unverified
    return 1
}

ACTION="${1:-status}"
case "$ACTION" in
    status|block|unblock|restore|cleanup) ;;
    *) say 'ERR|unknown_action'; finish 64 ;;
esac

if [ "$ACTION" = block ] || [ "$ACTION" = unblock ]; then
    UID_ARG="${2:-}"
    PKG_ARG="${3:-}"
    valid_uid "$UID_ARG" && valid_package "$PKG_ARG" || {
        say 'ERR|invalid_uid_or_package'
        finish 64
    }
fi

lock_acquire || {
    say "ERR|lock_busy|${LOCK_REASON:-unknown}"
    finish 75
}

select_pair || {
    say 'ERR|ipv4_ipv6_pair_unavailable'
    finish 69
}

if [ "$ACTION" != status ] && { [ "$FW_WAIT4" != 1 ] || [ "$FW_WAIT6" != 1 ]; }; then
    say "ERR|xtables_wait_unavailable_mutation_denied|ipv4=$FW_WAIT4|ipv6=$FW_WAIT6"
    finish 69
fi

load_state || {
    say 'ERR|state_invalid'
    finish 65
}

status_family() {
    _sf_bin="$1"
    _sf_family="$2"
    _sf_out=$(fw_run "$_sf_bin" -t filter -S OUTPUT 2>/dev/null) || {
        printf 'UNKNOWN|%s|chain=unknown|hook=unknown|rules=unknown|orphan=unknown|reason=output_query_failed\n' "$_sf_family"
        return 2
    }
    _sf_out=$(printf '%s\n' "$_sf_out" | tr -d '\r')
    _sf_hooks=$(printf '%s\n' "$_sf_out" | grep -Fxc -- "-A OUTPUT -j $CHAIN" 2>/dev/null) || _sf_hooks=0
    case "$_sf_hooks" in ''|*[!0-9]*) printf 'UNKNOWN|%s|reason=hook_parse_failed\n' "$_sf_family"; return 2;; esac

    _sf_chain_out=$(fw_run "$_sf_bin" -t filter -S "$CHAIN" 2>/dev/null)
    _sf_chain_rc=$?
    _sf_chain_out=$(printf '%s' "$_sf_chain_out" | tr -d '\r')
    if [ "$_sf_chain_rc" -ne 0 ]; then
        if [ -s "$STATE" ] || [ "$_sf_hooks" -ne 0 ]; then
            printf 'DRIFT|%s|chain=missing|hook=%s|rules=0|orphan=0|reason=chain_missing\n' "$_sf_family" "$_sf_hooks"
            return 1
        fi
        printf 'OK|%s|chain=missing|hook=0|rules=0|orphan=0|reason=empty\n' "$_sf_family"
        return 0
    fi

    # Parse only ROG_NETSWITCH rules with shell builtins. Some Android Toybox
    # awk builds returned an empty counter string for this getline/state-file
    # pattern, which surfaced as rule_count_invalid even when rules were valid.
    _sf_rules=0; _sf_orphans=0; _sf_bad=0
    while IFS=' 	' read -r _sf_a _sf_b _sf_c _sf_d _sf_e _sf_uid _sf_g _sf_h _sf_extra; do
        [ "$_sf_a $_sf_b" = "-A $CHAIN" ] || continue
        _sf_rules=$((_sf_rules + 1))
        case "$_sf_uid" in ''|*[!0-9]*) _sf_bad=$((_sf_bad + 1)); continue ;; esac
        if [ "$_sf_c" = "-m" ] && [ "$_sf_d" = "owner" ] && \
           [ "$_sf_e" = "--uid-owner" ] && [ "$_sf_g" = "-j" ] && \
           [ "$_sf_h" = "DROP" ] && [ -z "$_sf_extra" ]; then
            state_has_uid "$_sf_uid" || _sf_orphans=$((_sf_orphans + 1))
        else
            _sf_bad=$((_sf_bad + 1))
        fi
    done <<EOF_RULES
$_sf_chain_out
EOF_RULES
    _sf_counts="$_sf_rules $_sf_orphans $_sf_bad"
    set -- $_sf_counts
    if [ "$#" -ne 3 ]; then
        printf 'UNKNOWN|%s|reason=rule_count_invalid|raw=%s\n' "$_sf_family" "$(printf '%s' "$_sf_counts" | tr -c 'A-Za-z0-9 _-' '_')"
        return 2
    fi
    _sf_rules="$1"; _sf_orphans="$2"; _sf_bad="$3"
    case "$_sf_rules" in ''|*[!0-9]*) printf 'UNKNOWN|%s|reason=rule_count_invalid|field=rules\n' "$_sf_family"; return 2;; esac
    case "$_sf_orphans" in ''|*[!0-9]*) printf 'UNKNOWN|%s|reason=rule_count_invalid|field=orphans\n' "$_sf_family"; return 2;; esac
    case "$_sf_bad" in ''|*[!0-9]*) printf 'UNKNOWN|%s|reason=rule_count_invalid|field=malformed\n' "$_sf_family"; return 2;; esac

    _sf_missing=0
    while IFS='|' read -r _sf_uid _sf_pkg; do
        [ -n "$_sf_uid" ] || continue
        _sf_exact="-A $CHAIN -m owner --uid-owner $_sf_uid -j DROP"
        _sf_n=$(printf '%s\n' "$_sf_chain_out" | grep -Fxc -- "$_sf_exact" 2>/dev/null) || _sf_n=0
        case "$_sf_n" in ''|*[!0-9]*) printf 'UNKNOWN|%s|reason=uid_rule_count_invalid\n' "$_sf_family"; return 2;; esac
        [ "$_sf_n" -eq 1 ] || _sf_missing=$((_sf_missing + 1))
    done < "$STATE"

    if [ "$_sf_bad" -ne 0 ]; then
        printf 'UNKNOWN|%s|chain=present|hook=%s|rules=%s|orphan=%s|malformed=%s|reason=unparsed_chain_rule\n' "$_sf_family" "$_sf_hooks" "$_sf_rules" "$_sf_orphans" "$_sf_bad"
        return 2
    fi
    _sf_verdict=OK
    if [ -s "$STATE" ]; then
        # With saved blocked apps, exactly one OUTPUT hook and one rule per UID are required.
        if [ "$_sf_hooks" -ne 1 ] || [ "$_sf_orphans" -ne 0 ] || [ "$_sf_missing" -ne 0 ]; then
            _sf_verdict=DRIFT
        fi
    else
        # An empty ROG chain behind its single hook is inert after the last app is unblocked.
        # Do not report false drift for this valid zero-app state; still detect residual rules
        # and duplicate hooks, which can indicate stale or externally-mutated firewall state.
        if [ "$_sf_rules" -ne 0 ] || [ "$_sf_orphans" -ne 0 ] || [ "$_sf_hooks" -gt 1 ]; then
            _sf_verdict=DRIFT
        fi
    fi
    case "$_sf_bin" in "$IP4") _sf_wait="$FW_WAIT4" ;; "$IP6") _sf_wait="$FW_WAIT6" ;; *) _sf_wait=0 ;; esac
    printf '%s|%s|chain=present|hook=%s|rules=%s|orphan=%s|missing=%s|malformed=%s|xtables_wait=%s\n' "$_sf_verdict" "$_sf_family" "$_sf_hooks" "$_sf_rules" "$_sf_orphans" "$_sf_missing" "$_sf_bad" "$_sf_wait"
    [ "$_sf_verdict" = OK ]
}

if [ "$ACTION" = status ]; then
    command -v grep >/dev/null 2>&1 || {
        say 'UNKNOWN|state=unknown|drift_proven=unknown|reason=grep_unavailable'
        finish 70
    }
    state_scan "$STATE" || {
        say 'UNKNOWN|state=unknown|drift_proven=unknown|reason=state_scan_failed'
        finish 70
    }
    _s4=$(status_family "$IP4" ipv4); _r4=$?
    _s6=$(status_family "$IP6" ipv6); _r6=$?
    printf '%s\n' "$_s4" "$_s6"
    _state_count=$(wc -l < "$STATE" 2>/dev/null | tr -d ' ')
    case "$_state_count" in ''|*[!0-9]*) _state_count=0;; esac
    while IFS='|' read -r _uid _pkg; do
        [ -n "$_uid" ] && say "APP|$_uid|$_pkg"
    done < "$STATE"
    if [ "$_r4" -eq 2 ] || [ "$_r6" -eq 2 ]; then
        say "UNKNOWN|state=$_state_count|xtables_wait4=$FW_WAIT4|xtables_wait6=$FW_WAIT6|drift_proven=unknown"
        finish 70
    elif [ "$_r4" -ne 0 ] || [ "$_r6" -ne 0 ]; then
        say "DRIFT|state=$_state_count|xtables_wait4=$FW_WAIT4|xtables_wait6=$FW_WAIT6|drift_proven=yes"
        finish 76
    fi
    say "OK|state=$_state_count|ipv4=available|ipv6=available|xtables_wait4=$FW_WAIT4|xtables_wait6=$FW_WAIT6|drift_proven=no"
    finish 0
fi

case "$ACTION" in
    block)
        if grep -Fqx "$UID_ARG|$PKG_ARG" "$STATE" 2>/dev/null; then
            ensure_family "$IP4" && ensure_family "$IP6" &&
                add_uid_rule "$IP4" "$UID_ARG" && add_uid_rule "$IP6" "$UID_ARG" || {
                say 'ERR|already_owned_but_firewall_repair_failed'
                finish 70
            }
            say "OK|already_blocked_repaired|$UID_ARG|$PKG_ARG"
            finish 0
        fi

        if state_has_uid "$UID_ARG"; then
            say 'ERR|uid_already_owned_by_other_package'
            finish 65
        fi

        state_prepare || {
            say 'ERR|state_snapshot_unverifiable_mutation_denied'
            finish 74
        }

        ensure_family "$IP4" && ensure_family "$IP6" || {
            say 'ERR|chain_setup_failed'
            finish 70
        }

        add_uid_rule "$IP4" "$UID_ARG" || {
            say 'ERR|ipv4_owner_rule_failed'
            finish 70
        }

        if ! add_uid_rule "$IP6" "$UID_ARG"; then
            if rollback_new_uid "$UID_ARG"; then
                say 'ERR|ipv6_owner_rule_failed_firewall_rollback_verified'
            else
                say 'ERR|ipv6_owner_rule_failed_rollback_unverified'
            fi
            finish 70
        fi

        {
            # Build from the immutable snapshot verified by state_prepare(). A concurrent
            # writer must be detected by state_commit(), never copied into our candidate.
            cat "$SNAPSHOT" && printf '%s|%s\n' "$UID_ARG" "$PKG_ARG"
        } > "$INPUT_STATE" || {
            if rollback_new_uid "$UID_ARG"; then say 'ERR|state_candidate_write_failed_firewall_rollback_verified'; else say 'ERR|state_candidate_write_failed_rollback_incomplete'; fi
            finish 74
        }
        state_commit "$INPUT_STATE" || {
            if state_same "$SNAPSHOT" "$STATE"; then
                if rollback_new_uid "$UID_ARG"; then
                    say "ERR|state_commit_failed|$STATE_COMMIT_REASON|firewall_rollback_verified"
                else
                    say "ERR|state_commit_failed|$STATE_COMMIT_REASON|firewall_rollback_incomplete"
                fi
            else
                say "ERR|state_commit_failed|$STATE_COMMIT_REASON|state_changed_or_unverifiable_firewall_untouched"
            fi
            finish 74
        }

        say "OK|blocked|$UID_ARG|$PKG_ARG"
        ;;

    unblock)
        command -v awk >/dev/null 2>&1 || {
            say 'ERR|awk_unavailable_state_mutation_denied'
            finish 69
        }
        state_prepare || {
            say 'ERR|state_snapshot_unverifiable_mutation_denied'
            finish 74
        }
        if ! grep -Fqx "$UID_ARG|$PKG_ARG" "$STATE" 2>/dev/null; then
            remove_uid_rule "$IP4" "$UID_ARG" && remove_uid_rule "$IP6" "$UID_ARG" || {
                say 'ERR|orphan_rule_cleanup_failed'
                finish 70
            }
            say "OK|already_unblocked_orphan_checked|$UID_ARG|$PKG_ARG"
            finish 0
        fi

        remove_uid_rule "$IP4" "$UID_ARG" || {
            say 'ERR|ipv4_unblock_failed'
            finish 70
        }

        if ! remove_uid_rule "$IP6" "$UID_ARG"; then
            if rollback_removed_uid "$UID_ARG"; then
                say 'ERR|ipv6_unblock_failed_firewall_rollback_verified'
            else
                say 'ERR|ipv6_unblock_failed_rollback_unverified'
            fi
            finish 70
        fi

        # Filter the immutable verified snapshot. state_commit() compares it with live
        # state before atomic replacement and refuses to overwrite concurrent changes.
        awk -F'|' -v u="$UID_ARG" -v p="$PKG_ARG" \
            '!($1==u && $2==p)' "$SNAPSHOT" > "$INPUT_STATE" || {
                if rollback_removed_uid "$UID_ARG"; then say 'ERR|state_filter_failed_firewall_restore_verified'; else say 'ERR|state_filter_failed_firewall_restore_incomplete'; fi
                finish 74
            }
        state_commit "$INPUT_STATE" || {
            if state_same "$SNAPSHOT" "$STATE"; then
                if rollback_removed_uid "$UID_ARG"; then
                    say "ERR|state_commit_failed|$STATE_COMMIT_REASON|firewall_restore_verified"
                else
                    say "ERR|state_commit_failed|$STATE_COMMIT_REASON|firewall_restore_incomplete"
                fi
            else
                say "ERR|state_commit_failed|$STATE_COMMIT_REASON|state_changed_or_unverifiable_firewall_untouched"
            fi
            finish 74
        }

        say "OK|unblocked|$UID_ARG|$PKG_ARG"
        ;;

    restore)
        if [ ! -s "$STATE" ]; then
            say 'OK|restored|empty_state|no_firewall_changes'
            finish 0
        fi

        ensure_family "$IP4" && ensure_family "$IP6" || {
            say 'ERR|chain_setup_failed'
            finish 70
        }

        while IFS='|' read -r _uid _pkg; do
            [ -n "$_uid" ] || continue
            valid_uid "$_uid" && valid_package "$_pkg" || {
                say 'ERR|state_invalid'
                finish 65
            }

            add_uid_rule "$IP4" "$_uid" || {
                say "ERR|restore_ipv4_failed|$_uid"
                finish 70
            }

            if ! add_uid_rule "$IP6" "$_uid"; then
                if remove_uid_rule "$IP4" "$_uid"; then
                    say "ERR|restore_ipv6_failed_ipv4_rollback_verified|$_uid"
                else
                    say "ERR|restore_ipv6_failed_rollback_incomplete|$_uid"
                fi
                finish 70
            fi
        done < "$STATE"

        say 'OK|restored|ipv4=available|ipv6=available'
        ;;

    cleanup)
        state_prepare || {
            say 'ERR|state_snapshot_unverifiable_mutation_denied'
            finish 74
        }
        cleanup_family() {
            _bin="$1"
            has_chain "$_bin" || return 0

            _rules=$(fw_run "$_bin" -t filter -S OUTPUT 2>/dev/null) || return 1
            _count=$(printf '%s\n' "$_rules" |
                grep -Fxc -- "-A OUTPUT -j $CHAIN" 2>/dev/null)
            case "$_count" in ''|*[!0-9]*) return 1 ;; esac

            while [ "$_count" -gt 0 ]; do
                fw_run "$_bin" -t filter -D OUTPUT -j "$CHAIN" >/dev/null 2>&1 || return 1
                _count=$((_count - 1))
            done

            fw_run "$_bin" -t filter -F "$CHAIN" >/dev/null 2>&1 || return 1
            fw_run "$_bin" -t filter -X "$CHAIN" >/dev/null 2>&1 || return 1
        }

        cleanup_family "$IP4" || {
            say 'ERR|ipv4_cleanup_failed'
            finish 70
        }
        cleanup_family "$IP6" || {
            say 'ERR|ipv6_cleanup_failed'
            finish 70
        }

        : > "$INPUT_STATE" || {
            say 'ERR|state_cleanup_candidate_failed'
            finish 74
        }
        state_commit "$INPUT_STATE" || {
            say "ERR|state_cleanup_commit_failed|$STATE_COMMIT_REASON"
            finish 74
        }

        say 'OK|cleaned|ipv4=removed|ipv6=removed'
        ;;
esac

finish 0
