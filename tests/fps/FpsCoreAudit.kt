// Regression tests for Patch 03A REV2 (FPS history audit). Plain JVM, no Android. Run via tests/fps/run-core-audit.sh.
import com.kynos88.rog.FpsCore
import com.kynos88.rog.FpsCore.Cursor
import com.kynos88.rog.FpsCore.Verdict
import com.kynos88.rog.FpsHistoryStore
import com.kynos88.rog.FpsTimeStatsParser
import com.kynos88.rog.FrameHistogram
import com.kynos88.rog.TextStore
import kotlin.math.abs

private var pass = 0
private var fail = 0
private fun check(label: String, ok: Boolean) {
    if (ok) { pass++; println("PASS $label") } else { fail++; println("FAIL $label") }
}
private fun near(a: Double, b: Double, eps: Double = 1e-6) = abs(a - b) <= eps

private fun gate(
    fps: Double = 60.0, refresh: Float = 60f, session: String = "com.game", measured: String = "com.game",
    seq: Long? = null, ts: Long? = null, poll: Long = 0L, cursor: Cursor = Cursor()
) = FpsCore.gate(fps, refresh, session, measured, seq, ts, poll, cursor)

// Cursor after tick 4 was accepted at uptime 10 s. Tests below look at tick 5 unless stated.
private val base = Cursor(seq = 4L, tsMs = 10_000L, pollMs = 10_000L)
private fun tick5(fps: Double = 60.0, ts: Long? = 11_000L, measured: String = "com.game", session: String = "com.game", cursor: Cursor = base) =
    gate(fps = fps, session = session, measured = measured, seq = 5L, ts = ts, cursor = cursor)

// Minimal timestats dump in the layout FpsTimeStatsParser reads, with the "# tick=<seq>" binding header.
private fun dump(tick: Long?, pkg: String = "com.game", dropped: Long = 2, janky: Long = 4, hist: String = "16ms=55, 50ms=5"): String {
    val header = if (tick != null) "# tick=$tick\n" else ""
    return header + "displayRefreshRate = 60\n" +
        "layerName = SurfaceView[$pkg/$pkg.MainActivity](BLAST)#1\n" +
        "packageName = $pkg\nuid = 1\ntotalFrames = 60\ndroppedFrames = $dropped\njankyFrames = $janky\n" +
        "averageFPS = 59.8\npresent2present histogram is as below: $hist\n"
}

// ---- In-memory TextStore and a tiny record type for the history store tests ------------------
private class MemStore : TextStore {
    val map = HashMap<String, String>()
    var failPut = false
    override operator fun get(key: String): String? = map[key]
    operator fun set(key: String, value: String) { map[key] = value }
    override fun put(key: String, value: String): Boolean {
        if (failPut) return false
        map[key] = value
        return true
    }
}
private data class Rec(val id: Long, val label: String)
private fun parseRecs(raw: String): List<Rec>? = try {
    raw.lines().filter { it.isNotBlank() }.map { line ->
        val (a, b) = line.split(",", limit = 2)
        Rec(a.toLong(), b)
    }
} catch (_: Exception) { null }
private fun serializeRecs(list: List<Rec>) = list.joinToString("\n") { "${it.id},${it.label}" }
private fun store(mem: MemStore) = FpsHistoryStore(
    store = mem, parse = ::parseRecs, serialize = ::serializeRecs, idOf = { it.id },
    max = 7, key = "k", backupPrefix = "bk_", backupSlots = 3
)


// One layer block in the timestats layout. [pkgField] null omits the packageName line (layer name only).
private fun layerBlock(layer: String, pkgField: String?, frames: Long, avg: Double, dropped: Long = 2, janky: Long = 4): String =
    "layerName = $layer\n" + (if (pkgField != null) "packageName = $pkgField\n" else "") +
        "uid = 1\ntotalFrames = $frames\ndroppedFrames = $dropped\njankyFrames = $janky\n" +
        "averageFPS = $avg\npresent2present histogram is as below: 16ms=55, 50ms=5\n"

private fun runSnapshot(files: Map<String, String>): FpsCore.RawSnapshot? {
    val dir = java.nio.file.Files.createTempDirectory("rog_snap").toFile()
    try {
        for ((name, body) in files) java.io.File(dir, name).writeText(body)
        val proc = ProcessBuilder("sh", "-c", FpsCore.snapshotCommand(dir.absolutePath)).start()
        val out = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        return FpsCore.parseSnapshot(out)
    } finally {
        dir.deleteRecursively()
    }
}

fun main() {
    // ---- A. Sample validity (FPS value only) ----------------------------------------------------
    check("A1 invalid fps (0, -1, NaN) gives sample INVALID", listOf(0.0, -1.0, Double.NaN).all { gate(fps = it, seq = 1L, ts = 1_000L).sample == Verdict.INVALID })
    check("A2 spike above refresh+5 (240 on 120Hz) gives sample SPIKE", gate(fps = 240.0, refresh = 120f, seq = 1L, ts = 1_000L).sample == Verdict.SPIKE)
    check("A3 exactly refresh+5 (125 on 120Hz) is accepted", gate(fps = 125.0, refresh = 120f, seq = 1L, ts = 1_000L).sample == Verdict.ACCEPT)
    check("A4 invalid refresh falls back to 60 Hz (80 is a spike)", gate(fps = 80.0, refresh = 0f, seq = 1L, ts = 1_000L).sample == Verdict.SPIKE)

    // ---- B. Package isolation --------------------------------------------------------------------
    val foreign = gate(session = "com.game", measured = "com.other", seq = 1L, ts = 1_000L)
    check("B1 fixed session: foreign package gives PACKAGE_MISMATCH and pkgOk=false", foreign.sample == Verdict.PACKAGE_MISMATCH && !foreign.pkgOk)
    val adopted = gate(session = "auto", measured = "com.game", seq = 1L, ts = 1_000L)
    check("B2 auto session adopts the first concrete package", adopted.adoptPackage == "com.game" && adopted.effectivePkg == "com.game" && adopted.pkgOk && adopted.sample == Verdict.ACCEPT)
    // REV4 P0: a sample without a concrete package is never accepted, for auto and fixed sessions alike.
    val blankAuto = gate(session = "auto", measured = "", seq = 1L, ts = 1_000L)
    check("B3 auto session, blank package: PACKAGE_UNKNOWN, no adoption, effective package stays 'auto'",
        blankAuto.sample == Verdict.PACKAGE_UNKNOWN && blankAuto.adoptPackage == null && !blankAuto.pkgOk && blankAuto.effectivePkg == "auto")
    val autoAuto = gate(session = "auto", measured = "auto", seq = 1L, ts = 1_000L)
    check("B4 auto session, measured 'auto' is not a concrete package: PACKAGE_UNKNOWN, no adoption",
        autoAuto.sample == Verdict.PACKAGE_UNKNOWN && autoAuto.adoptPackage == null && !autoAuto.pkgOk)
    val fixedBlank = gate(session = "com.game", measured = "", seq = 1L, ts = 1_000L)
    check("B5 fixed session, blank package: PACKAGE_UNKNOWN, pkgOk=false, zero active step",
        fixedBlank.sample == Verdict.PACKAGE_UNKNOWN && !fixedBlank.pkgOk && fixedBlank.adoptPackage == null && fixedBlank.activeStepMs == 0L)
    val fixedAuto = gate(session = "com.game", measured = "auto", seq = 1L, ts = 1_000L)
    check("B6 fixed session, measured 'auto': PACKAGE_UNKNOWN, not adopted, not accepted",
        fixedAuto.sample == Verdict.PACKAGE_UNKNOWN && fixedAuto.adoptPackage == null && !fixedAuto.pkgOk)
    check("B7 whitespace-only package is not concrete (fixed session: PACKAGE_UNKNOWN)",
        gate(session = "com.game", measured = "   ", seq = 1L, ts = 1_000L).sample == Verdict.PACKAGE_UNKNOWN)
    val legacyBlank = gate(session = "com.game", measured = "", poll = 1_000L, cursor = Cursor(pollMs = 0L))
    check("B8 legacy path, blank package: PACKAGE_UNKNOWN and zero step", legacyBlank.sample == Verdict.PACKAGE_UNKNOWN && legacyBlank.activeStepMs == 0L)
    val afterUnknown = gate(seq = 6L, ts = 12_000L, cursor = Cursor(seq = 5L, tsMs = null, pollMs = 0L))
    check("B9 time reference cleared by an unknown package is not used: next accepted tick has zero step",
        afterUnknown.sample == Verdict.ACCEPT && afterUnknown.activeStepMs == 0L)

    // ---- C. Tick sequence path ----------------------------------------------------------------
    val dup = gate(seq = 4L, ts = 10_900L, cursor = base)
    check("C1 duplicate seq: DUPLICATE_TICK, tickNew=false, cursor unchanged", dup.sample == Verdict.DUPLICATE_TICK && !dup.tickNew && dup.nextCursor == base)
    val next = tick5()
    check("C2 advancing seq accepted with 1000 ms step and cursor advanced", next.sample == Verdict.ACCEPT && next.activeStepMs == 1_000L && next.nextCursor == Cursor(5L, 11_000L, 0L).copy(pollMs = 0L))
    check("C3 active step capped at 1500 ms for a stalled daemon", gate(seq = 5L, ts = 14_000L, cursor = base).activeStepMs == 1_500L)
    val burst = tick5(ts = 10_300L)
    check("C4 tick closer than 500 ms: BURST, tickNew=true, timeOk=true", burst.sample == Verdict.BURST && burst.tickNew && burst.timeOk)
    check("C5 burst advances seq but not the time reference", burst.nextCursor.seq == 5L && burst.nextCursor.tsMs == 10_000L && burst.activeStepMs == 0L)
    val restart = gate(seq = 1L, ts = 500L, cursor = Cursor(seq = 900L, tsMs = 900_000L, pollMs = 1L))
    check("C6 daemon restart (seq backwards) accepted, flagged, tickNew=true", restart.sample == Verdict.ACCEPT && restart.restarted && restart.tickNew && restart.activeStepMs == 0L)
    check("C7 after restart the cursor follows the new seq and uptime", restart.nextCursor.seq == 1L && restart.nextCursor.tsMs == 500L)
    check("C8 after restart the next tick uses the uptime reference (1000 ms step)",
        gate(seq = 2L, ts = 1_500L, cursor = restart.nextCursor).activeStepMs == 1_000L)
    // Known limit: a restarted daemon whose first seq equals the last pre-restart seq gets that one tick rejected.
    val pre = Cursor(seq = 900L, tsMs = 900_000L, pollMs = 900_000L)
    val collide = gate(seq = 900L, ts = 901_000L, cursor = pre)
    check("C9 restart whose first seq equals the last seq: that single tick is rejected (DUPLICATE)", collide.sample == Verdict.DUPLICATE_TICK && !collide.tickNew)
    check("C10 the next tick after that rejection is accepted (cursor unchanged, not blocked)",
        gate(seq = 901L, ts = 902_000L, cursor = pre).sample == Verdict.ACCEPT)

    // Long run after a daemon restart: every new tick must be accepted, never rejected forever.
    var cur = Cursor(seq = 900L, tsMs = 900_000L, pollMs = 900_000L)
    var accepted = 0
    var restarts = 0
    var stepSum = 0L
    for (i in 1..1000) {
        val d = gate(seq = i.toLong(), ts = 900_000L + i * 1_000L, cursor = cur)
        if (d.sample == Verdict.ACCEPT) accepted++
        if (d.restarted) restarts++
        stepSum += d.activeStepMs
        cur = d.nextCursor
    }
    check("C11 1000 consecutive ticks after a seq reset: all accepted", accepted == 1000)
    check("C12 exactly one restart detected in that run", restarts == 1)
    check("C13 active time over the run equals 999 steps of 1000 ms", stepSum == 999_000L)

    val unknownTs = gate(seq = 6L, ts = -1L, cursor = Cursor(seq = 5L, tsMs = -1L, pollMs = 10_000L))
    check("C14 unreadable uptime (-1) is unknown: timeOk=false, accepted, zero step", !unknownTs.timeOk && unknownTs.sample == Verdict.ACCEPT && unknownTs.activeStepMs == 0L)
    check("C15 unknown uptime does not become the time reference", unknownTs.nextCursor.tsMs == null)
    check("C16 first sample of a session has zero active step", gate(seq = 1L, ts = 1_000L, cursor = Cursor()).activeStepMs == 0L)
    check("C17 first sample after a pause (ts unknown) has zero active step",
        gate(seq = 7L, ts = 20_000L, cursor = Cursor(seq = 6L, tsMs = null, pollMs = 0L)).activeStepMs == 0L)

    // ---- D. Legacy path (daemon without fps.tick) ----------------------------------------------
    val legacy = Cursor(seq = null, tsMs = null, pollMs = 10_000L)
    val legacyBurst = gate(poll = 10_300L, cursor = legacy)
    check("D1 legacy: poll gap < 500 ms is BURST", legacyBurst.sample == Verdict.BURST)
    val legacyOk = gate(poll = 11_300L, cursor = legacy)
    check("D2 legacy: 1300 ms gap accepted with 1300 ms step, timeOk=false", legacyOk.sample == Verdict.ACCEPT && legacyOk.activeStepMs == 1_300L && !legacyOk.timeOk)

    // ---- E. Timestats window: bound to the tick, independent of the FPS sample verdict --------
    val acceptWin = FpsCore.frameWindowFor(tick5(), 5L, dump(5))
    check("E1 accepted tick with a bound window gives frame stats (dropped 2, janky 4, 60 frames)",
        acceptWin != null && acceptWin.dropped == 2L && acceptWin.janky == 4L && acceptWin.histogram.values.sum() == 60L)
    val spikeTick = tick5(fps = 240.0)
    check("E2 SPIKE sample does not block a valid window", spikeTick.sample == Verdict.SPIKE && FpsCore.frameWindowFor(spikeTick, 5L, dump(5)) != null)
    val burstTick = tick5(ts = 10_300L)
    check("E3 BURST sample does not block a valid window", burstTick.sample == Verdict.BURST && FpsCore.frameWindowFor(burstTick, 5L, dump(5)) != null)
    val invalidTick = tick5(fps = 0.0)
    check("E4 INVALID FPS value does not block a valid window", invalidTick.sample == Verdict.INVALID && FpsCore.frameWindowFor(invalidTick, 5L, dump(5)) != null)
    check("E5 foreign package (pkgOk=false) never adds frame stats",
        FpsCore.frameWindowFor(tick5(measured = "com.other"), 5L, dump(5)) == null)
    check("E6 duplicate tick never adds frame stats even with a matching header",
        FpsCore.frameWindowFor(gate(seq = 4L, ts = 11_000L, cursor = base), 4L, dump(4)) == null)
    check("E7 invalid timestamp never adds frame stats", FpsCore.frameWindowFor(tick5(ts = -1L), 5L, dump(5)) == null)
    check("E8 stale window (header tick 3 at tick 5) is rejected", FpsCore.frameWindowFor(tick5(), 5L, dump(3)) == null)
    check("E9 window without a tick header is rejected", FpsCore.frameWindowFor(tick5(), 5L, dump(null)) == null)
    check("E10 legacy tick (no seq) never gets frame stats", FpsCore.frameWindowFor(legacyOk, null, dump(5)) == null)
    check("E11 window that only contains another package is rejected",
        FpsCore.frameWindowFor(tick5(), 5L, dump(5, pkg = "com.other")) == null)
    check("E12 window with no frames is rejected", FpsCore.frameWindowFor(tick5(), 5L, dump(5, hist = "")) == null)
    check("E13 window with a negative counter is rejected", FpsCore.frameWindowFor(tick5(), 5L, dump(5, dropped = -1L)) == null)
    val staleBg = gate(seq = 6L, ts = 12_000L, cursor = Cursor(seq = 5L, tsMs = 11_000L, pollMs = 11_000L))
    check("E14 window left over from an earlier tick is not reused for tick 6", FpsCore.frameWindowFor(staleBg, 6L, dump(5)) == null)

    // ---- F. Frame accumulator ------------------------------------------------------------------
    val acc = FpsCore.FrameAccumulator()
    acceptWin?.let { acc.add(it) }
    val dupAgain = gate(seq = 5L, ts = 11_500L, cursor = next.nextCursor)
    FpsCore.frameWindowFor(dupAgain, 5L, dump(5))?.let { acc.add(it) }
    check("F1 a re-read of tick 5 adds no second window", acc.windows == 1 && acc.totalFrames() == 60L)
    FpsCore.frameWindowFor(tick5(cursor = base).let { gate(seq = 6L, ts = 12_000L, cursor = next.nextCursor) }, 6L, dump(6))?.let { acc.add(it) }
    check("F2 two windows accumulate frames and dropped/janky counters", acc.windows == 2 && acc.totalFrames() == 120L && acc.dropped == 4L && acc.janky == 8L)

    // ---- G. Per-sample statistics ---------------------------------------------------------------
    val series = (1..200).map { it.toDouble() }
    val s = FpsCore.summarize(series)!!
    check("G1 MAX/MIN on 1..200", s.max == 200.0 && s.min == 1.0)
    check("G2 AVERAGE on 1..200 is 100.5", near(s.avg, 100.5))
    check("G3 VARIANCE (population) on 1..200 is (n^2-1)/12 = 3333.25", near(s.varPop, 3333.25))
    check("G4 VARIANCE (sample) equals population * n/(n-1)", near(s.varSample, 3333.25 * 200.0 / 199.0, 1e-6))
    check("G5 STD equals sqrt(population variance)", near(s.std, Math.sqrt(3333.25), 1e-9))
    check("G6 5% low = mean of lowest 10 values = 5.5", near(s.p5, 5.5))
    check("G7 1% low = mean of lowest 2 values = 1.5", near(s.p1, 1.5))
    check("G8 0.1% low = lowest value = 1.0", near(s.p01, 1.0))
    check("G9 summarize returns null for empty input", FpsCore.summarize(emptyList()) == null)
    check("G10 summarize ignores non-positive and NaN samples",
        FpsCore.summarize(listOf(0.0, -1.0, Double.NaN, 50.0))?.let { it.min == 50.0 && it.max == 50.0 } == true)

    // ---- H. Frame-time lows: session histogram, not averaged window percentiles ----------------
    val windows = (1..20).map { mapOf(16 to 55L, 50 to 5L) }
    check("H1 per-window 1% low is undefined (60 frames < 100 required)", FrameHistogram.lowPercentile(windows[0], 1.0) == null)
    val session = HashMap<Int, Long>()
    windows.forEach { FrameHistogram.merge(session, it) }
    check("H2 session histogram totals 1200 frames", session.values.sum() == 1200L)
    check("H3 session 1% low = 20.0 FPS (slowest 12 frames at 50 ms)", FrameHistogram.lowPercentile(session, 1.0)?.let { near(it, 20.0) } == true)
    check("H4 session 0.1% low = 20.0 FPS (needs 1000 frames, has 1200)", FrameHistogram.lowPercentile(session, 0.1)?.let { near(it, 20.0) } == true)
    check("H5 session 5% low = 20.0 FPS", FrameHistogram.lowPercentile(session, 5.0)?.let { near(it, 20.0) } == true)

    // Session P5 must come from actual frame counts. Window A: 200 frames at 16 ms (62.5 FPS, P5 62.5).
    // Window B: 20 frames at 50 ms (20 FPS, P5 20). Averaging the two window P5 values gives 41.25.
    // Session P5 over 220 frames = slowest 11 frames, all at 50 ms, so the answer is 20.0.
    val a = mapOf(16 to 200L)
    val b = mapOf(50 to 20L)
    val combined = HashMap<Int, Long>()
    FrameHistogram.merge(combined, a)
    FrameHistogram.merge(combined, b)
    val sessionP5 = FrameHistogram.lowPercentile(combined, 5.0)
    check("H6 session P5 weights actual frames: 20.0, not the averaged window P5 of 41.25",
        sessionP5 != null && near(sessionP5, 20.0) && abs(sessionP5 - 41.25) > 1.0)
    val mixed = mapOf(16 to 1000L, 33 to 100L)
    check("H7 mixed session: 1% low weights the slowest 11 frames at 33 ms",
        FrameHistogram.lowPercentile(mixed, 1.0)?.let { near(it, 1000.0 / 33.0, 1e-9) } == true)
    check("H8 0.1% low is undefined with fewer than 1000 frames", FrameHistogram.lowPercentile(mapOf(16 to 500L), 0.1) == null)
    val merged = HashMap<Int, Long>()
    FrameHistogram.merge(merged, mapOf(16 to 3L, 0 to 9L, 50 to 0L, -4 to 2L))
    check("H9 merge ignores zero counts and non-positive buckets", merged == mapOf(16 to 3L))
    check("H10 encode is sorted and stable", FrameHistogram.encode(mapOf(50 to 5L, 16 to 55L)) == "16:55,50:5")

    // ---- I. fps.tick parsing ------------------------------------------------------------------
    val t = FpsCore.parseTickLine("12 345678 59.9|41|-|38|1000:1100")
    check("I1 tick line parses seq, uptime and the full FULL-mode payload", t == FpsCore.TickLine(12L, 345678L, "59.9|41|-|38|1000:1100"))
    check("I2 tick line with unknown uptime (-1) keeps the line", FpsCore.parseTickLine("3 -1 bg")?.tsMs == -1L)
    check("I3 legacy fps.txt content without a sequence is not a tick", FpsCore.parseTickLine("59.9|41|-|38|1000") == null)
    check("I4 tick line with a non-numeric sequence is rejected", FpsCore.parseTickLine("x 1 59.9") == null)
    check("I5 tick line parses the package bound to that exact tick", FpsCore.parseTickLine("12 345678 59.9|41|-|38|1000:1100 com.game")?.pkg == "com.game")
    check("I6 dash package marker means explicitly unknown, not a legacy fallback", FpsCore.parseTickLine("12 345678 bg -")?.pkg == null)

    // ---- J. History store: corruption, backup protection, delete ------------------------------
    val m1 = MemStore()
    val s1 = store(m1)
    check("J1 empty store loads as an empty list", s1.load() == emptyList<Rec>())
    check("J2 insert into an empty store succeeds", s1.insertFirst(Rec(1L, "a")) && s1.load() == listOf(Rec(1L, "a")))
    for (i in 2L..9L) s1.insertFirst(Rec(i, "x"))
    val full = s1.load()!!
    check("J3 history keeps at most 7 records, newest first", full.size == 7 && full.first().id == 9L && full.last().id == 3L)

    val m2 = MemStore()
    val s2 = store(m2)
    m2["k"] = "CORRUPT1"
    check("J4 corrupt primary: load reports corrupt (null)", s2.load() == null)
    check("J5 corrupt primary: insert copies raw text to backup slot 1, then writes a valid store",
        s2.insertFirst(Rec(10L, "new")) && m2["bk_1"] == "CORRUPT1" && s2.load() == listOf(Rec(10L, "new")))

    m2["k"] = "CORRUPT2"
    check("J6 second corruption goes to slot 2; slot 1 is not overwritten",
        s2.insertFirst(Rec(11L, "newer")) && m2["bk_1"] == "CORRUPT1" && m2["bk_2"] == "CORRUPT2")

    m2["k"] = "CORRUPT2"
    check("J7 identical corrupt text already in a backup slot is not copied again",
        s2.insertFirst(Rec(12L, "again")) && m2["bk_1"] == "CORRUPT1" && m2["bk_2"] == "CORRUPT2" && m2["bk_3"] == null)

    m2["k"] = "CORRUPT3"
    check("J8 third corruption uses the last free slot", s2.insertFirst(Rec(13L, "third")) && m2["bk_3"] == "CORRUPT3")

    m2["k"] = "CORRUPT4"
    check("J9 all backup slots used: insert refused, primary left untouched",
        !s2.insertFirst(Rec(14L, "lost")) && m2["k"] == "CORRUPT4" && m2["bk_1"] == "CORRUPT1" && m2["bk_2"] == "CORRUPT2" && m2["bk_3"] == "CORRUPT3")

    val m3 = MemStore()
    val s3 = store(m3)
    m3["k"] = "CORRUPT5"
    check("J10 delete on corrupt data returns false and does not write the primary", !s3.delete(1L) && m3["k"] == "CORRUPT5")
    check("J11 delete on corrupt data still preserves the raw text in a backup slot", m3["bk_1"] == "CORRUPT5")

    val m4 = MemStore()
    val s4 = store(m4)
    s4.insertFirst(Rec(1L, "a")); s4.insertFirst(Rec(2L, "b")); s4.insertFirst(Rec(3L, "c"))
    check("J12 delete on valid data removes only the matching record", s4.delete(2L) && s4.load() == listOf(Rec(3L, "c"), Rec(1L, "a")))

    val m5 = MemStore()
    val s5 = store(m5)
    s5.insertFirst(Rec(1L, "a"))
    m5.failPut = true
    check("J13 failed commit: insert returns false and the stored value is unchanged",
        !s5.insertFirst(Rec(2L, "b")) && s5.load() == listOf(Rec(1L, "a")))
    check("J14 failed commit: delete returns false and the stored value is unchanged",
        !s5.delete(1L) && s5.load() == listOf(Rec(1L, "a")))

    val m6 = MemStore()
    m6["k"] = "CORRUPT6"
    m6.failPut = true
    check("J15 backup write failure: insert refused, corrupt primary untouched",
        !store(m6).insertFirst(Rec(1L, "a")) && m6["k"] == "CORRUPT6" && m6["bk_1"] == null)

    // ---- K. Snapshot read: window bound to the tick it is printed with (runs the real shell command) ----
    val k1 = runSnapshot(mapOf("fps.tick" to "5 11000 59.9|41|-|38|1000:1100 com.game\n", "fps.txt" to "59.9|41|-|38|1000:1100\n",
        "pkg.txt" to "com.stale\n", "stats.5" to dump(5, dropped = 2)))
    check("K1 steady state: tick 5 is read with stats.5 and its header",
        k1 != null && k1.tickLine.startsWith("5 11000") && k1.statsDump.lineSequence().first() == "# tick=5" && k1.pkg == "com.game")
    // Race: the daemon has already written the window of tick 6 (stats.6) but has not published tick 6 yet.
    val k2 = runSnapshot(mapOf("fps.tick" to "5 11000 59.9\n", "fps.txt" to "59.9\n", "pkg.txt" to "com.game\n",
        "stats.5" to dump(5, dropped = 2), "stats.6" to dump(6, dropped = 9)))
    check("K2 mid-publish race: tick 5 still gets its own window (dropped 2), never tick 6's (dropped 9)",
        k2 != null && k2.statsDump.lineSequence().first() == "# tick=5" && k2.statsDump.contains("droppedFrames = 2"))
    val d5 = FpsCore.gate(60.0, 60f, "com.game", "com.game", 5L, 11_000L, 0L, FpsCore.Cursor(seq = 4L, tsMs = 10_000L, pollMs = 0L))
    check("K3 the window read during the race is accepted for tick 5 (not rejected as stale)",
        k2 != null && FpsCore.frameWindowFor(d5, 5L, k2.statsDump)?.dropped == 2L)
    val k4 = runSnapshot(mapOf("fps.tick" to "6 12000 bg -\n", "fps.txt" to "bg\n", "pkg.txt" to "com.game\n", "stats.5" to dump(5)))
    check("K4 bg tick with no window for tick 6: the stale stats.5 is not used",
        k4 != null && k4.tickLine.startsWith("6 ") && k4.statsDump.isEmpty())
    val k5 = runSnapshot(mapOf("fps.tick" to "5 11000 59.9\n", "fps.txt" to "59.9\n", "pkg.txt" to "com.game\n"))
    check("K5 window already removed by retention: empty window, no exception", k5 != null && k5.statsDump.isEmpty())
    val k6 = runSnapshot(mapOf("fps.tick" to "x y 59.9\n", "fps.txt" to "59.9\n", "pkg.txt" to "com.game\n", "stats.x" to dump(1)))
    check("K6 non-numeric seq never opens a window file", k6 != null && k6.statsDump.isEmpty())
    val k7 = runSnapshot(mapOf("fps.txt" to "59.9|41\n", "pkg.txt" to "com.game\n"))
    check("K7 legacy daemon (no fps.tick): fps.txt is still read, no window", k7 != null && k7.tickLine.isEmpty() && k7.fpsLine == "59.9|41" && k7.statsDump.isEmpty())
    check("K8 output without markers is rejected", FpsCore.parseSnapshot("59.9\n") == null)
    val k9 = runSnapshot(mapOf("fps.tick" to "7 13000 59.9\n", "fps.txt" to "59.9\n", "pkg.txt" to "com.legacy\n"))
    check("K9 legacy three-field tick falls back to pkg.txt", k9?.pkg == "com.legacy")
    val k10 = runSnapshot(mapOf("fps.tick" to "8 14000 59.9 com.current\n", "fps.txt" to "59.9\n", "pkg.txt" to "com.stale"))
    check("K10 four-field tick package wins over stale pkg.txt", k10?.pkg == "com.current")
    val k11 = runSnapshot(mapOf("fps.tick" to "9 15000 bg -\n", "fps.txt" to "bg\n", "pkg.txt" to "com.stale"))
    check("K11 explicit dash package does not fall back to stale pkg.txt", k11?.pkg == "")

    // ---- L. Package matching is exact: com.game must not match com.game.lite --------------------
    val lite = layerBlock("SurfaceView[com.game.lite/com.game.lite.Main](BLAST)#1", "com.game.lite", frames = 300, avg = 30.0)
    val game = layerBlock("SurfaceView[com.game/com.game.Main](BLAST)#2", "com.game", frames = 60, avg = 59.9, dropped = 1, janky = 3)
    val both = "# tick=5\n$lite$game"
    val best = FpsTimeStatsParser.bestLayer(FpsTimeStatsParser.parse(both), "com.game")
    check("L1 target com.game picks com.game, not the busier com.game.lite layer", best?.packageName == "com.game" && best.averageFps == 59.9)
    check("L2 target com.game.lite picks its own layer", FpsTimeStatsParser.bestLayer(FpsTimeStatsParser.parse(both), "com.game.lite")?.averageFps == 30.0)
    val liteOnly = "# tick=5\n$lite"
    check("L3 com.game with only com.game.lite present gives no window",
        FpsCore.frameWindowFor(d5, 5L, liteOnly) == null)
    check("L4 layer name only (no packageName field): com.game.lite layer is not com.game",
        FpsTimeStatsParser.bestLayer(FpsTimeStatsParser.parse("# tick=5\nlayerName = SurfaceView[com.game.lite/com.game.lite.Main]#1\ntotalFrames = 10\naverageFPS = 30\n"), "com.game") == null)
    check("L5 window for com.game uses only the com.game layer counters (dropped 1, janky 3)",
        FpsCore.frameWindowFor(d5, 5L, both)?.let { it.dropped == 1L && it.janky == 3L } == true)

    // ---- M. Ledger: unknown and foreign packages never add samples, time or frames (REV4 P0) ----
    val ledA = FpsCore.Ledger("com.game", 60f, 900)
    val o1 = ledA.ingest(60.0, 1L, 1_000L, "com.game", dump(1L), 1_000L)
    check("M1 first tick of a fixed session is accepted and adds one sample", o1.accepted && ledA.count == 1 && ledA.frames.windows == 1)
    val o2 = ledA.ingest(60.0, 2L, 2_000L, "", dump(2L, pkg = "com.game"), 2_000L)
    check("M2 blank package tick: PACKAGE_UNKNOWN, no sample, no active time, no frame window",
        o2.verdict == Verdict.PACKAGE_UNKNOWN && !o2.accepted && ledA.count == 1 && ledA.activeMs == 0L && ledA.frames.windows == 1 && ledA.skipUnknown == 1)
    val o3 = ledA.ingest(60.0, 3L, 3_000L, "com.game", dump(3L), 3_000L)
    check("M3 next valid tick is accepted with zero active step (1 s across the unknown tick is not credited)",
        o3.accepted && ledA.activeMs == 0L && ledA.count == 2)
    val o4 = ledA.ingest(60.0, 4L, 4_000L, "com.game", dump(4L), 4_000L)
    check("M4 active time after the unknown gap grows only by the valid 1000 ms step", o4.accepted && ledA.activeMs == 1_000L && ledA.count == 3)
    check("M5 frame windows came only from accepted ticks 1, 3 and 4", ledA.frames.windows == 3)
    val o5 = ledA.ingest(60.0, 5L, 5_000L, "com.other", dump(5L, pkg = "com.other"), 5_000L)
    check("M6 foreign package tick: PACKAGE_MISMATCH, no sample, no frames, no active time",
        o5.verdict == Verdict.PACKAGE_MISMATCH && ledA.count == 3 && ledA.activeMs == 1_000L && ledA.frames.windows == 3 && ledA.skipPackage == 1)
    ledA.pause(4_500L)
    check("M7 pause after a package break credits nothing (the break cleared the poll reference)", ledA.activeMs == 1_000L)
    val o6 = ledA.ingest(60.0, 6L, 6_000L, "com.game", dump(6L), 6_000L)
    check("M8 first tick after that pause adds no active time", o6.accepted && ledA.activeMs == 1_000L)

    val ledD = FpsCore.Ledger("com.game", 60f, 900)
    ledD.ingest(60.0, 1L, 1_000L, "com.game", dump(1L), 1_000L)
    ledD.ingest(60.0, 2L, 2_000L, "com.game", dump(2L), 2_000L)
    check("M13 two valid ticks: 1000 ms credited", ledD.activeMs == 1_000L)
    ledD.pause(2_500L)
    check("M14 pause after valid ticks credits up to the last accepted poll (500 ms)", ledD.activeMs == 1_500L)
    val d3 = ledD.ingest(60.0, 3L, 3_000L, "com.game", dump(3L), 3_000L)
    check("M15 first tick after a clean pause adds no active time", d3.accepted && ledD.activeMs == 1_500L)

    val ledB = FpsCore.Ledger("auto", 60f, 900)
    val b1 = ledB.ingest(60.0, 1L, 1_000L, "", dump(1L), 1_000L)
    check("M9 auto session, blank package: no adoption, no sample, package stays 'auto'",
        b1.verdict == Verdict.PACKAGE_UNKNOWN && ledB.pkg == "auto" && ledB.count == 0 && ledB.frames.windows == 0)
    val b2 = ledB.ingest(60.0, 2L, 2_000L, "auto", dump(2L), 2_000L)
    check("M10 auto session, measured 'auto': same rejection, package still unadopted",
        b2.verdict == Verdict.PACKAGE_UNKNOWN && ledB.pkg == "auto" && ledB.count == 0 && ledB.activeMs == 0L)
    val b3 = ledB.ingest(60.0, 3L, 3_000L, "com.game", dump(3L), 3_000L)
    check("M11 auto session adopts the package only from the first concrete tick", b3.accepted && ledB.pkg == "com.game" && ledB.count == 1)

    val ledC = FpsCore.Ledger("com.game", 60f, 2)
    ledC.ingest(60.0, 1L, 1_000L, "com.game", null, 1_000L)
    ledC.ingest(60.0, 2L, 2_000L, "com.game", null, 2_000L)
    val oc = ledC.ingest(60.0, 3L, 3_000L, "com.game", null, 3_000L)
    check("M12 capacity: third sample refused with CAPACITY and truncated=true", oc.verdict == Verdict.CAPACITY && ledC.count == 2 && ledC.truncated)

    // ---- R. Recording gate: one start, one finish, under concurrent callers (REV4 P2) ----------
    val rg = FpsCore.RecordingGate()
    check("R1 start once succeeds; a second start while active is refused", rg.tryStart() && !rg.tryStart() && rg.isActive())
    check("R2 finish once succeeds; a second finish is refused (single save)", rg.tryFinish() && !rg.tryFinish() && !rg.isActive())
    check("R3 finish without a start is refused", !FpsCore.RecordingGate().tryFinish())
    val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
    var finishBad = 0
    var startBad = 0
    repeat(300) {
        val g = FpsCore.RecordingGate()
        g.tryStart()
        val go = java.util.concurrent.CountDownLatch(1)
        val fin = (1..8).map { pool.submit(java.util.concurrent.Callable { go.await(); g.tryFinish() }) }
        go.countDown()
        if (fin.count { it.get() } != 1) finishBad++

        val g2 = FpsCore.RecordingGate()
        val go2 = java.util.concurrent.CountDownLatch(1)
        val st = (1..8).map { pool.submit(java.util.concurrent.Callable { go2.await(); g2.tryStart() }) }
        go2.countDown()
        if (st.count { it.get() } != 1) startBad++
    }
    pool.shutdown()
    check("R4 eight threads finishing one recording: exactly one wins, every round (300 rounds)", finishBad == 0)
    check("R5 eight threads starting one recording: exactly one wins, every round (300 rounds)", startBad == 0)

    // ---- S. History store under concurrent callers (REV4 P3) -----------------------------------
    val ms = MemStore()
    val ss = store(ms)
    val insertedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    val errS1 = java.util.concurrent.atomic.AtomicInteger(0)
    val writers = (0 until 8).map { t ->
        Thread {
            try {
                for (i in 0 until 50) {
                    val id = t * 1000L + i
                    insertedIds += id
                    if (!ss.insertFirst(Rec(id, "t$t"))) errS1.incrementAndGet()
                    Thread.yield()
                }
            } catch (_: Throwable) { errS1.incrementAndGet() }
        }
    }
    writers.forEach { it.start() }
    writers.forEach { it.join() }
    val finalS1 = ss.load()
    check("S1 eight threads x 50 inserts: no exception and no refused insert", errS1.get() == 0 && finalS1 != null)
    check("S2 final history: exactly 7 records, all distinct, all from the inserted set",
        finalS1 != null && finalS1.size == 7 && finalS1.map { it.id }.toSet().size == 7 && finalS1.all { it.id in insertedIds })

    val ms2 = MemStore()
    val ss2 = store(ms2)
    for (i in 1..7L) ss2.insertFirst(Rec(9_000L + i, "seed"))
    val errS2 = java.util.concurrent.atomic.AtomicInteger(0)
    val inserter = Thread {
        try { for (i in 0 until 200) { if (!ss2.insertFirst(Rec(i.toLong(), "ins"))) errS2.incrementAndGet(); Thread.yield() } }
        catch (_: Throwable) { errS2.incrementAndGet() }
    }
    val deleter = Thread {
        try { for (i in 0 until 200) { ss2.delete(9_000L + (i % 7) + 1); Thread.yield() } }
        catch (_: Throwable) { errS2.incrementAndGet() }
    }
    inserter.start(); deleter.start(); inserter.join(); deleter.join()
    val finalS2 = ss2.load()
    check("S3 concurrent insert and delete: no exception, store still valid",
        errS2.get() == 0 && finalS2 != null && finalS2.size <= 7)
    check("S4 concurrent insert and delete: no duplicate record ids in the store",
        finalS2 != null && finalS2.map { it.id }.toSet().size == finalS2.size)

    // ---- P. Daemon restart with uptime-based sequence base (REV4 P4) -------------------------
    // The daemon starts seq at uptime_ms, so a restarted daemon's seq jumps FORWARD and no epoch is needed.
    val preRestart = Cursor(seq = 900_000L, tsMs = 900_000L, pollMs = 900_000L)
    val jumped = gate(seq = 1_000_000L, ts = 1_000_000L, cursor = preRestart)
    check("P1 restart with uptime-based seq: seq jumps forward, tick accepted, not flagged as restart", jumped.sample == Verdict.ACCEPT && jumped.tickNew && !jumped.restarted)
    check("P2 uptime-based restart: active step is the uptime delta (time is continuous across the restart)",
        gate(seq = 1_000_001L, ts = 1_001_000L, cursor = jumped.nextCursor).activeStepMs == 1_000L)
    val unreadableBase = gate(seq = 1L, ts = 1_000_000L, cursor = preRestart)
    check("P3 known limit: base 0 (uptime unreadable at start) makes a restart look like a seq reset; flagged and accepted",
        unreadableBase.restarted && unreadableBase.sample == Verdict.ACCEPT && unreadableBase.activeStepMs == 0L)

    println("RESULT PASS=$pass FAIL=$fail")
    if (fail > 0) kotlin.system.exitProcess(1)
}
