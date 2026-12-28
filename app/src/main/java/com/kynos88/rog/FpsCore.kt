package com.kynos88.rog

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

// Pure FPS logic shared by FpsSession and the JVM regression tests (tests/fps/FpsCoreAudit.kt).
// Deliberately free of Android and org.json imports so it can be compiled and tested on a plain JVM.
//
// Validity is split into independent results per daemon tick (see Decision):
//   - tick validity   : tickNew (not a re-read of the same seq) and timeOk (uptime readable)
//   - package validity: pkgOk (measured package is concrete and equals the effective session package)
//   - FPS sample      : sample verdict (ACCEPT, INVALID, PACKAGE_MISMATCH, SPIKE, BURST, DUPLICATE_TICK)
//   - timestats window: frameWindowFor(), bound to the tick by the "# tick=<seq>" header
// Frame statistics depend on tick + package + time + window only. They are NOT tied to the FPS sample verdict.
object FpsCore {
    const val SPIKE_TOLERANCE_HZ = 5.0
    /** Time-based burst guard. Used only when the daemon publishes no tick sequence (older daemon). */
    const val MIN_TICK_GAP_MS = 500L
    /** Upper bound for the active time credited to one sample, so a stalled daemon never inflates duration. */
    const val MAX_ACTIVE_STEP_MS = 1500L

    /** PACKAGE_UNKNOWN: the measured package is blank or "auto", so the sample cannot be attributed to any package. */
    enum class Verdict { ACCEPT, INVALID, PACKAGE_UNKNOWN, PACKAGE_MISMATCH, SPIKE, DUPLICATE_TICK, BURST, CAPACITY }

    /**
     * Previous state. A null field means "unknown", not zero.
     * [seq] is the last NEW daemon tick seen, including ticks whose sample was rejected, so re-reads are detected.
     * [tsMs] and [pollMs] are advanced only by accepted samples, so active time is never credited for rejected time.
     */
    data class Cursor(
        val seq: Long? = null,
        val tsMs: Long? = null,
        val pollMs: Long = 0L
    )

    /**
     * Independent validity results for one daemon tick.
     * [tickNew]: false only for a duplicate of the last seq. A daemon restart (seq goes backwards) counts as new.
     * [timeOk]: the tick carries a readable uptime. Legacy daemons (no seq) are always false.
     * [pkgOk]: the measured package is concrete and equals [effectivePkg].
     * [sample]: verdict for the FPS value only.
     * [activeStepMs]: active time credited for this sample (0 unless [sample] is ACCEPT).
     * [adoptPackage]: non-null when an "auto" session resolves to a concrete package on this tick.
     */
    data class Decision(
        val sample: Verdict,
        val tickNew: Boolean,
        val timeOk: Boolean,
        val pkgOk: Boolean,
        val effectivePkg: String,
        val adoptPackage: String?,
        val activeStepMs: Long,
        val restarted: Boolean,
        val nextCursor: Cursor
    )

    fun gate(
        fps: Double,
        refreshHz: Float,
        sessionPkg: String,
        measuredPkg: String,
        seq: Long?,
        tsMs: Long?,
        pollMs: Long,
        cursor: Cursor
    ): Decision {
        // Package isolation: a session belongs to one package. "auto" sessions adopt the first concrete package.
        val concrete = measuredPkg.isNotBlank() && measuredPkg != "auto" && measuredPkg != "-"
        val adopt = if (concrete && sessionPkg == "auto") measuredPkg else null
        val effectivePkg = adopt ?: sessionPkg
        val pkgOk = concrete && measuredPkg == effectivePkg
        val pkgMismatch = concrete && measuredPkg != effectivePkg

        val fpsValid = fps.isFinite() && fps > 0.0
        // Spike guard: a value above the panel refresh rate plus tolerance is a transition artefact, not present FPS.
        val safeRefresh = refreshHz.takeIf { it.isFinite() && it >= 30f }?.toDouble() ?: 60.0
        val spike = fpsValid && fps > safeRefresh + SPIKE_TOLERANCE_HZ

        fun sampleOf(timing: Verdict): Verdict = when {
            !fpsValid -> Verdict.INVALID
            // Without a concrete package the sample is never accepted, for fixed and auto sessions alike.
            !concrete -> Verdict.PACKAGE_UNKNOWN
            pkgMismatch -> Verdict.PACKAGE_MISMATCH
            spike -> Verdict.SPIKE
            else -> timing
        }

        fun decide(sample: Verdict, tickNew: Boolean, timeOk: Boolean, step: Long, restarted: Boolean, next: Cursor) =
            Decision(
                sample = sample,
                tickNew = tickNew,
                timeOk = timeOk,
                pkgOk = pkgOk,
                effectivePkg = effectivePkg,
                adoptPackage = adopt,
                activeStepMs = if (sample == Verdict.ACCEPT) step else 0L,
                restarted = restarted,
                nextCursor = next
            )

        if (seq != null) {
            // Tick-sequence path (new daemon).
            val lastSeq = cursor.seq
            if (lastSeq != null && seq == lastSeq) {
                // Re-read of the same daemon tick: nothing advances, nothing is counted.
                return decide(Verdict.DUPLICATE_TICK, tickNew = false, timeOk = false, step = 0L, restarted = false, next = cursor)
            }
            // Seq going backwards means the daemon restarted. Uptime keeps rising across a daemon restart,
            // so the time reference stays valid; only the sequence restarts. The tick is new and accepted.
            val restarted = lastSeq != null && seq < lastSeq
            // A negative uptime means /proc/uptime was unreadable: unknown, never a 0 ms burst.
            val ts = tsMs?.takeIf { it >= 0L }
            var timing = Verdict.ACCEPT
            var step = 0L
            if (!restarted && ts != null && cursor.tsMs != null) {
                val dt = ts - cursor.tsMs
                if (dt in 0 until MIN_TICK_GAP_MS) timing = Verdict.BURST
                else step = dt.coerceIn(0L, MAX_ACTIVE_STEP_MS)
            }
            val sample = sampleOf(timing)
            val accepted = sample == Verdict.ACCEPT
            // A tick that belongs to another or unknown package breaks the time reference: that time is never credited.
            val breaksTime = sample == Verdict.PACKAGE_UNKNOWN || sample == Verdict.PACKAGE_MISMATCH
            val next = Cursor(
                seq = seq,
                tsMs = if (accepted) ts else if (breaksTime) null else cursor.tsMs,
                pollMs = if (accepted) pollMs else if (breaksTime) 0L else cursor.pollMs
            )
            return decide(sample, tickNew = true, timeOk = ts != null, step = step, restarted = restarted, next = next)
        }

        // Legacy path (daemon without tick sequence): wall-clock gap between polls. Frame windows cannot be bound to a tick here.
        val delta = if (cursor.pollMs > 0L) (pollMs - cursor.pollMs).coerceAtLeast(0L) else null
        val timing = if (delta != null && delta < MIN_TICK_GAP_MS) Verdict.BURST else Verdict.ACCEPT
        val sample = sampleOf(timing)
        val accepted = sample == Verdict.ACCEPT
        val breaksTime = sample == Verdict.PACKAGE_UNKNOWN || sample == Verdict.PACKAGE_MISMATCH
        val next = Cursor(seq = null, tsMs = null, pollMs = if (accepted) pollMs else if (breaksTime) 0L else cursor.pollMs)
        return decide(sample, tickNew = true, timeOk = false, step = delta?.coerceAtMost(MAX_ACTIVE_STEP_MS) ?: 0L, restarted = false, next = next)
    }

    /** One published daemon tick: "<seq> <uptime_ms> <line>" from fps.tick. uptime_ms is -1 when unknown. */
    data class TickLine(val seq: Long, val tsMs: Long, val line: String, val pkg: String? = null)

    private val TICK_LINE = Regex("""^(\d+) (-?\d+) (\S+)(?: (\S+))?$""")
    private val TICK_HEADER = Regex("""^# tick=(\d+)$""")

    fun parseTickLine(raw: String): TickLine? {
        val m = TICK_LINE.find(raw.trim()) ?: return null
        val seq = m.groupValues[1].toLongOrNull() ?: return null
        val ts = m.groupValues[2].toLongOrNull() ?: return null
        return TickLine(seq, ts, m.groupValues[3], m.groupValues.getOrNull(4)?.takeIf { it.isNotEmpty() && it != "-" })
    }

    /** Frame statistics of one timestats window, already bound to a tick. */
    data class FrameWindow(val dropped: Long, val janky: Long, val histogram: Map<Int, Long>)

    /**
     * Returns the timestats window for this tick, or null. It does not look at the FPS sample verdict.
     * Requires: new tick, readable uptime, concrete package equal to the session package, a stats header
     * "# tick=<seq>" equal to this tick (so a stale window from a bg or failed tick is never reused), a layer for
     * the package, non-negative counters and at least one frame.
     */
    fun frameWindowFor(d: Decision, tickSeq: Long?, statsDump: String?): FrameWindow? {
        if (!d.tickNew || !d.timeOk || !d.pkgOk || tickSeq == null || statsDump.isNullOrBlank()) return null
        val header = statsDump.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        val bound = TICK_HEADER.find(header)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        if (bound != tickSeq) return null
        val layer = FpsTimeStatsParser.bestLayer(FpsTimeStatsParser.parse(statsDump), d.effectivePkg) ?: return null
        if (layer.droppedFrames < 0L || layer.jankyFrames < 0L) return null
        val hist = layer.presentHistogram.filter { it.key > 0 && it.value > 0L }
        if (hist.values.sum() <= 0L) return null
        return FrameWindow(layer.droppedFrames, layer.jankyFrames, hist)
    }

    /**
     * Session-wide frame accumulator. Low percentiles come from the merged histogram of ALL frames in the session,
     * so they are weighted by actual frame counts, never by averaging per-window percentiles.
     */
    class FrameAccumulator {
        var windows: Int = 0
            private set
        var dropped: Long = 0L
            private set
        var janky: Long = 0L
            private set
        private val histogram = HashMap<Int, Long>()

        fun add(w: FrameWindow) {
            windows++
            dropped += w.dropped
            janky += w.janky
            FrameHistogram.merge(histogram, w.histogram)
        }

        fun totalFrames(): Long = histogram.values.sum()

        fun low(percent: Double): Double? =
            FrameHistogram.lowPercentile(histogram, percent)?.takeIf { it.isFinite() && it > 0.0 }

        fun encoded(): String = FrameHistogram.encode(histogram)
    }

    // ---- Snapshot read: one root read of fps.tick, legacy fps.txt/pkg.txt, and stats.<seq> -----------------
    private const val MARK_FPS = "@@FPS@@"
    private const val MARK_PKG = "@@PKG@@"
    private const val MARK_STATS = "@@STATS@@"

    /** Raw output of one read. [statsDump] is the window of the tick in [tickLine] (empty when none exists). */
    data class RawSnapshot(val tickLine: String, val fpsLine: String, val pkg: String, val statsDump: String)

    /**
     * Shell command for one read. fps.tick is read FIRST; its seq chooses stats.<seq>, and its optional fourth field
     * binds the package to the same atomic tick. Three-field legacy ticks fall back to pkg.txt for compatibility.
     */
    fun snapshotCommand(dir: String): String =
        "t=\$(cat $dir/fps.tick 2>/dev/null); printf '%s\\n' \"\$t\"; " +
            "printf '\\n$MARK_FPS\\n'; cat $dir/fps.txt 2>/dev/null; " +
            "printf '\\n$MARK_PKG\\n'; set -- \$t; if [ \"\$#\" -ge 4 ]; then [ \"\$4\" = \"-\" ] || printf '%s\\n' \"\$4\"; else cat $dir/pkg.txt 2>/dev/null; fi; " +
            "printf '\\n$MARK_STATS\\n'; s=\${t%% *}; case \"\$s\" in ''|*[!0-9]*) ;; *) cat $dir/stats.\$s 2>/dev/null ;; esac"

    fun parseSnapshot(out: String): RawSnapshot? {
        val fpsAt = out.indexOf(MARK_FPS)
        val pkgAt = out.indexOf(MARK_PKG)
        val statsAt = out.indexOf(MARK_STATS)
        if (fpsAt < 0 || pkgAt < fpsAt || statsAt < pkgAt) return null
        return RawSnapshot(
            tickLine = out.substring(0, fpsAt).trim(),
            fpsLine = out.substring(fpsAt + MARK_FPS.length, pkgAt).trim(),
            pkg = out.substring(pkgAt + MARK_PKG.length, statsAt).trim(),
            statsDump = out.substring(statsAt + MARK_STATS.length).trim()
        )
    }

    /**
     * Ledger of one recording: FPS samples, active time, frame statistics and skip counters.
     * Every rule about which tick may change these values lives here, so the rules are tested on a plain JVM.
     * Only ACCEPT samples change fpsSamples and activeMs. Frame statistics additionally need pkgOk.
     */
    class Ledger(initialPkg: String, private val refreshHz: Float, private val maxSamples: Int) {
        var pkg: String = initialPkg
            private set
        val fpsSamples = ArrayList<Double>()
        var activeMs: Long = 0L
            private set
        val frames = FrameAccumulator()
        var cursor: Cursor = Cursor()
            private set
        var skipDuplicate: Int = 0
            private set
        var skipBurst: Int = 0
            private set
        var skipSpike: Int = 0
            private set
        var skipPackage: Int = 0
            private set
        var skipUnknown: Int = 0
            private set
        var daemonRestarts: Int = 0
            private set
        var truncated: Boolean = false
            private set

        val count: Int get() = fpsSamples.size

        data class Outcome(val verdict: Verdict, val accepted: Boolean)

        fun ingest(
            fpsValue: Double,
            tickSeq: Long?,
            tickTsMs: Long?,
            measuredPkg: String,
            statsDump: String?,
            pollMs: Long
        ): Outcome {
            if (fpsSamples.size >= maxSamples) {
                truncated = true
                return Outcome(Verdict.CAPACITY, false)
            }
            val d = gate(fpsValue, refreshHz, pkg, measuredPkg, tickSeq, tickTsMs, pollMs, cursor)
            d.adoptPackage?.let { pkg = it }
            cursor = d.nextCursor
            if (d.tickNew && d.restarted) daemonRestarts++
            // The window is judged on its own: a rejected FPS sample does not block it, and an unknown package never gets one.
            frameWindowFor(d, tickSeq, statsDump)?.let { frames.add(it) }
            when (d.sample) {
                Verdict.ACCEPT -> Unit
                Verdict.DUPLICATE_TICK -> skipDuplicate++
                Verdict.BURST -> skipBurst++
                Verdict.SPIKE -> skipSpike++
                Verdict.PACKAGE_MISMATCH -> skipPackage++
                Verdict.PACKAGE_UNKNOWN -> skipUnknown++
                Verdict.INVALID, Verdict.CAPACITY -> Unit
            }
            if (d.sample != Verdict.ACCEPT) return Outcome(d.sample, false)
            activeMs += d.activeStepMs
            fpsSamples += fpsValue
            return Outcome(Verdict.ACCEPT, true)
        }

        /** Pause (background, nofps, stop): credit active time up to the last accepted sample, capped. */
        fun pause(nowMs: Long) {
            if (cursor.pollMs > 0L) {
                val delta = (nowMs - cursor.pollMs).coerceAtLeast(0L)
                activeMs += delta.coerceAtMost(MAX_ACTIVE_STEP_MS)
            }
            cursor = cursor.copy(tsMs = null, pollMs = 0L)
        }
    }

    /** Start/finish state of one recording. Each operation is atomic, so a session can be finished exactly once. */
    class RecordingGate {
        private var active = false

        @Synchronized
        fun tryStart(): Boolean {
            if (active) return false
            active = true
            return true
        }

        @Synchronized
        fun tryFinish(): Boolean {
            if (!active) return false
            active = false
            return true
        }

        @Synchronized
        fun isActive(): Boolean = active
    }

    data class Summary(
        val max: Double,
        val min: Double,
        val avg: Double,
        val varPop: Double,
        val varSample: Double,
        val std: Double,
        val p5: Double,
        val p1: Double,
        val p01: Double
    )

    /**
     * Statistics over per-second FPS samples. Low metrics are the mean of the lowest ceil(p * n) samples
     * (method "mean_low_percent"). Variance is population variance; varSample uses n-1.
     */
    fun summarize(values: List<Double>): Summary? {
        val active = values.filter { it.isFinite() && it > 0.0 }.sorted()
        if (active.isEmpty()) return null
        val n = active.size
        val avg = active.average()
        val sq = active.sumOf { (it - avg) * (it - avg) }
        val varPop = sq / n
        val varSample = if (n > 1) sq / (n - 1) else 0.0
        return Summary(
            max = active.last(),
            min = active.first(),
            avg = avg,
            varPop = varPop,
            varSample = varSample,
            std = sqrt(varPop),
            p5 = lowMean(active, 0.05),
            p1 = lowMean(active, 0.01),
            p01 = lowMean(active, 0.001)
        )
    }

    private fun lowMean(sortedAsc: List<Double>, percentile: Double): Double {
        if (sortedAsc.isEmpty()) return 0.0
        val count = max(1, ceil(percentile * sortedAsc.size).toInt()).coerceAtMost(sortedAsc.size)
        return sortedAsc.take(count).average().takeIf { it.isFinite() && it > 0.0 } ?: sortedAsc.first()
    }
}

/**
 * Frame-time histograms from SurfaceFlinger present2present, keyed by frame time in ms, valued by frame count.
 * One timestats window covers about one second (roughly 60–144 frames), which is too few to define 1% or 0.1% lows.
 * Histograms are therefore accumulated over the whole session before low percentiles are computed.
 */
object FrameHistogram {
    fun merge(into: MutableMap<Int, Long>, add: Map<Int, Long>) {
        for ((ms, count) in add) {
            if (ms > 0 && count > 0L) into[ms] = (into[ms] ?: 0L) + count
        }
    }

    /** Same algorithm as FpsLayerStats.lowPercentile: mean FPS of the slowest [percent]% of frames. */
    fun lowPercentile(histogram: Map<Int, Long>, percent: Double): Double? {
        if (percent <= 0.0 || percent > 100.0) return null
        val samples = histogram
            .filter { it.key > 0 && it.value > 0 }
            .toSortedMap(compareByDescending { it })
        val total = samples.values.sum()
        val required = ceil(100.0 / percent).toLong()
        if (total < required) return null
        var remaining = ceil(total * percent / 100.0).toLong().coerceAtLeast(1L)
        var weightedMs = 0.0
        var used = 0L
        for ((frameMs, count) in samples) {
            if (remaining <= 0L) break
            val take = minOf(count, remaining)
            weightedMs += frameMs.toDouble() * take
            used += take
            remaining -= take
        }
        if (used == 0L || weightedMs <= 0.0) return null
        return 1000.0 / (weightedMs / used)
    }

    /** Compact, stable text form stored in session JSON: "16:990,50:10" sorted by frame time. */
    fun encode(histogram: Map<Int, Long>): String =
        histogram.filter { it.key > 0 && it.value > 0 }.toSortedMap()
            .entries.joinToString(",") { "${it.key}:${it.value}" }
}
