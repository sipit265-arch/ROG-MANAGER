#!/usr/bin/env bash
# Contract for round-4 fixes: firewall status, dialog sanitizing, mode apply detail, PerfMon threads,
# CPU card layout/telemetry, System/GPU card summaries.
R="$(cd "$(dirname "$0")/.." && pwd)"; K="$R/app/src/main/java/com/kynos88/rog"
M="$K/MainActivity.kt"; D="$K/DeviceDashboardReader.kt"; P="$K/PerfMonService.kt"; F="$K/FpsRecorderService.kt"; B="$R/app/src/main/assets/payload/rog/backend.sh"
PASS=0; FAIL=0
chk(){ if eval "$2"; then echo "PASS $1"; PASS=$((PASS+1)); else echo "FAIL $1"; FAIL=$((FAIL+1)); fi; }
# A firewall
chk "net status distinguishes su start failure" "grep -Fq 'unknown(\"su_start_failed\")' '$M'"
chk "net status logs real exception to debug log" "grep -Fq 'net_status su start failed: \${e.javaClass.name}: \${e.message}' '$M'"
chk "net status retries only start failures (backoff)" "grep -Fq 'longArrayOf(0L, 800L, 2000L)' '$M'"
chk "net status stays fail-closed (UNKNOWN text)" "grep -Fq 'Firewall status unknown' '$M'"
chk "net status shows reason code not raw exception" "grep -Fq 'netStatusReason(summary)' '$M' && ! grep 'FIREWALL STATUS UNKNOWN' '$M' | grep -Fq 'summary.substringAfter'"
chk "net status deferred re-check bounded to one" "grep -Fq 'refreshNetSwitcherStatus(false)' '$M'"
# B dialogs
chk "formatter routes through ActionResultFormatter" "grep -Fq 'ActionResultFormatter.netAction' '$M' && grep -Fq 'ActionResultFormatter.fastChargeOn' '$M'"
chk "raw backend output goes to log not dialog" "grep -Fq 'Log.i(\"ROG\", \"action=' '$M'"
chk "error path sanitized" "grep -Fq 'ActionResultFormatter.sanitize(englishText(output.trim()))' '$M'"
# C mode apply
chk "backend set reports APPLY + APPLY_DETAIL" "grep -Fq 'echo \"APPLY|' '$B' && grep -Fq 'echo \"APPLY_DETAIL|' '$B'"
chk "rog_set result built from ModeApplyDetail" "grep -Fq 'ModeApplyDetail.parse' '$M' && grep -Fq 'applied partially' '$M'"
chk "UI distinguishes Applying state" "grep -Fq 'modeApplying' '$M' && grep -Fq 'ModeApplyKind.APPLYING' '$K/ModeApplyDetail.kt'"
chk "success text only for explicit applied" "grep -Fq 'committed && r.kind == ModeApplyKind.APPLIED' '$M'"
# D PerfMon
chk "FPS daemon init owned by recorder executor" "grep -Fq 'private val worker = Executors.newSingleThreadScheduledExecutor()' '$F' && grep -Fq 'worker.execute { prepareLiveMonitor() }' '$F' && grep -Fq 'FpsDaemon.ensureRunning(this, mode)' '$F' && ! grep -Eq 'fpsInit|FpsDaemon|prepareLiveMonitor' '$P'"
chk "dashboard root read off the sampler thread" "grep -Fq 'dashWorker.scheduleWithFixedDelay' '$P' && ! grep -Fq 'DeviceDashboardReader.read(applicationContext) } catch' '$P'"
# E CPU card
chk "no duplicate System load row in CPU card" "! grep -Fq 'FkmRow(\"System load' '$M'"
# R8 FKM-style card: per-core CPU0..CPU7 grid followed by cluster summary.
chk "CPU card shows per-core cells in four-column rows" "grep -Fq 'sorted.chunked(4)' '$M' && grep -Fq 'CPU \${core.index}' '$M'"
chk "CPU card retains Little/Big/Prime summary" "grep -Fq 'Little \${index + 1}' '$M' && grep -Fq 'Big \${index + 1}' '$M' && grep -Fq 'Prime \${index + 1}' '$M'"
chk "cluster Max/Hardware/Governor rows kept" "grep -Fq 'Max freq: ' '$M' && grep -Fq 'Hardware Max (info)' '$M' && grep -Fq 'Governor: ' '$M'"
# F CPU frequency
chk "scaling_max never substituted for current (scaling_cur_freq accepted at cap)" "grep -Fq 'src=scaling' '$D' && grep -Fq 'scaling_cur_freq is the primary FKM live snapshot' '$D' && ! grep -Fq 'src=cap' '$D'"
chk "cpuinfo_cur/avg fallback only" "grep -Fq 'for n in cpuinfo_cur_freq cpuinfo_avg_freq' '$D'"
chk "per-core last-good hold 10 s" "grep -Fq 'LIVE_FREQUENCY_HOLD_MS = 10_000L' '$D'"
# G System/GPU
chk "kernel card uses short summary" "grep -Fq 'DisplayText.kernelSummary' '$M'"
chk "GPU card uses short driver summary" "grep -Fq 'DisplayText.gpuDriverSummary' '$M'"
chk "full GL/kernel strings kept in detail + debug report" "grep -Fq 'OpenGL ES (full)' '$M' && grep -Fq 'system_gpu_full.txt' '$M' && grep -Fq 'Kernel: \$it' '$M'"
chk "no periodic removeAllViews in refresh path" "! grep -n 'content.removeAllViews()' '$M' | grep -q ."
echo "RESULT PASS=$PASS FAIL=$FAIL"; [ $FAIL -eq 0 ]
