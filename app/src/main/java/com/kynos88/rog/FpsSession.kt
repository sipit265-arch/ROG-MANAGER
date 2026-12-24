package com.kynos88.rog

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.io.ByteArrayOutputStream

// Daemon FPS berjalan sebagai root (assets/fps/fps_daemon.sh). Siklus hidupnya:
// - start: dipasang dan dijalankan sekali, lalu standby.
// - startRecording: pastikan daemon hidup, tulis paket ke target_pkg.txt.
// - stopRecording: hanya hapus target_pkg.txt. Daemon TIDAK dimatikan dan timestats tidak diubah.
// - onDestroy aplikasi: kill() (daemon mematikan timestats sendiri saat menerima TERM).
// UI tidak pernah memanggil dumpsys --timestats secara langsung.
object FpsDaemon {
    const val DIR = "/data/local/tmp/rogmanager_fps"

    // seq/tsMs: nomor tick daemon dan uptime (ms) dari fps.tick. Keduanya null untuk daemon lama (hanya fps.txt).
    data class FpsSnapshot(val line: String, val pkg: String, val statsDump: String, val seq: Long? = null, val tsMs: Long? = null)

    // Baca stdout di thread terpisah agar waitFor(timeout) benar-benar membatasi proses root.
    // Implementasi lama memanggil readText() lebih dulu sehingga dapat menggantung tanpa batas.
    fun rootOut(cmd: String): String? = try {
        val process = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val output = ByteArrayOutputStream()
        val reader = Thread({
            try { process.inputStream.use { input -> input.copyTo(output) } } catch (_: Exception) { }
        }, "rog-fps-root-output").apply { isDaemon = true; start() }
        if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly()
            reader.join(250)
            null
        } else {
            reader.join(500)
            output.toString(Charsets.UTF_8.name())
        }
    } catch (_: Exception) { null }

    fun rootAvailable(): Boolean = rootOut("id -u")?.trim() == "0"

    fun isRunning(): Boolean =
        rootOut("pid=\$(cat $DIR/fps.txt.pid 2>/dev/null); [ -n \"\$pid\" ] && [ -r /proc/\$pid/cmdline ] && tr '\\000' ' ' < /proc/\$pid/cmdline | grep -q '[f]ps_daemon.sh' && echo YES || echo NO")?.trim() == "YES"

    // Pasang skrip dari assets dan jalankan dengan setsid.
    fun start(context: Context, mode: String): Result<Unit> = try {
        val cache = File(context.cacheDir, "fps_daemon.sh")
        TelemetryIpc.start(context)
        context.assets.open("fps/fps_daemon.sh").use { i -> cache.outputStream().use { o -> i.copyTo(o) } }
        val safeMode = if (mode == "MINIMAL") "MINIMAL" else "FULL"
        val ipcDir = File(context.cacheDir, "ipc").absolutePath
        val appUid = context.applicationInfo.uid
        val setup = "mkdir -p $DIR '$ipcDir' && chown $appUid:$appUid '$ipcDir' && chmod 700 '$ipcDir' && " +
            "cp '${cache.absolutePath}' $DIR/fps_daemon.sh && chmod 755 $DIR $DIR/fps_daemon.sh && " +
            "{ command -v restorecon >/dev/null && restorecon -R $DIR '$ipcDir' || true; } && " +
            "echo $safeMode > $DIR/mode.txt && touch $DIR/running.flag"
        val launch = "if command -v setsid >/dev/null 2>&1; then ROG_TELEMETRY_IPC='$ipcDir' ROG_TELEMETRY_UID='$appUid' setsid sh $DIR/fps_daemon.sh $DIR </dev/null >/dev/null 2>&1 & " +
            "else ROG_TELEMETRY_IPC='$ipcDir' ROG_TELEMETRY_UID='$appUid' sh $DIR/fps_daemon.sh $DIR </dev/null >/dev/null 2>&1 & fi; " +
            "sleep 1; pid=\$(cat $DIR/fps.txt.pid 2>/dev/null); " +
            "if [ -n \"\$pid\" ] && [ -r /proc/\$pid/cmdline ] && tr '\\000' ' ' < /proc/\$pid/cmdline | grep -q '[f]ps_daemon.sh'; then echo STARTED; else echo START_FAILED; fi"
        val out = rootOut("if $setup; then $launch; else echo SETUP_FAILED; fi")
        when {
            out == null -> Result.failure(IllegalStateException("root is unavailable"))
            out.contains("STARTED") -> Result.success(Unit)
            else -> Result.failure(IllegalStateException("daemon failed dipasang"))
        }
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun ensureRunning(context: Context, mode: String): Result<Unit> {
        TelemetryIpc.start(context)
        if (isRunning()) {
            val ipcReady = rootOut("cat $DIR/ipc.version 2>/dev/null")?.trim() == "3"
            // A stale telemetry.state file is not proof that the daemon is alive.
            // latest() validates schema, atomic end marker and a <=5s wall-clock age.
            if (ipcReady && TelemetryIpc.latest() != null) return Result.success(Unit)
            // Restart any stale daemon whose IPC directory or version does not match the current process.
            rootOut(
                "pid=\$(cat $DIR/fps.txt.pid 2>/dev/null); " +
                    "if [ -n \"\$pid\" ] && [ -r /proc/\$pid/cmdline ] && " +
                    "tr '\\000' ' ' < /proc/\$pid/cmdline | grep -q '[f]ps_daemon.sh'; then " +
                    "kill -TERM \$pid 2>/dev/null; i=0; while [ \$i -lt 4 ] && [ -d /proc/\$pid ]; do sleep 1; i=\$((i+1)); done; " +
                    "[ ! -d /proc/\$pid ] || kill -KILL \$pid 2>/dev/null; fi; rm -rf $DIR/daemon.lock $DIR/ipc.version"
            )
        }
        return start(context, mode)
    }

    @Volatile private var activeTargetPkg: String? = null
    @Volatile private var recorderTargetActive: Boolean = false
    @Volatile private var perfMonTargetLease: Boolean = false
    @Volatile private var perfMonOwnsTarget: Boolean = false
    @Volatile private var lastTargetReassertMs: Long = 0L

    fun setMode(mode: String): Boolean =
        mode in setOf("FULL", "MINIMAL") && rootOut("echo $mode > $DIR/mode.txt") != null

    fun setTarget(pkg: String): Boolean {
        if (pkg != "auto" && !pkg.matches(Regex("[A-Za-z0-9_.]+"))) return false
        // Renew leases BEFORE creating target_pkg.txt so fps_daemon.sh never deletes target_pkg.txt on a stale heartbeat.
        TelemetryIpc.heartbeat("fps")
        TelemetryIpc.heartbeatFpsTarget()
        val ok = rootOut("echo $pkg > $DIR/target_pkg.txt") != null
        if (ok) {
            activeTargetPkg = pkg
            recorderTargetActive = true
            perfMonOwnsTarget = false
        }
        return ok
    }

    /** PerfMon is an independent FPS consumer. Use auto foreground tracking only when the FPS service has no target. */
    fun acquirePerfMonTarget(): Boolean {
        perfMonTargetLease = true
        // Renew the target lease BEFORE publishing the auto target. The daemon may
        // have removed target_pkg.txt after its previous heartbeat expired; writing
        // the target first creates a race where the next daemon tick deletes it.
        TelemetryIpc.heartbeatFpsTarget()
        if (recorderTargetActive) return true
        val ok = rootOut("echo auto > $DIR/target_pkg.txt") != null
        if (ok) {
            activeTargetPkg = "auto"
            perfMonOwnsTarget = true
            // Reassert immediately after a successful target write as well, so the
            // daemon sees a fresh lease even if the first IPC write was delayed.
            TelemetryIpc.heartbeatFpsTarget()
        }
        return ok
    }

    /** Release only PerfMon's auto target; do not disturb a target owned by the FPS recorder. */
    fun releasePerfMonTarget() {
        perfMonTargetLease = false
        if (!perfMonOwnsTarget || recorderTargetActive) return
        perfMonOwnsTarget = false
        activeTargetPkg = null
        Thread {
            rootOut("rm -f $DIR/target_pkg.txt")
        }.apply { isDaemon = true; name = "rog-perfmon-target-release"; start() }
    }

    fun clearTarget(): Boolean {
        activeTargetPkg = null
        recorderTargetActive = false
        perfMonOwnsTarget = false
        val ok = rootOut("rm -f $DIR/target_pkg.txt") != null
        return ok
    }

    // Paket foreground untuk awal rekaman (mFocusedApp / mCurrentFocus). systemui diabaikan.
    // Paket game di depan. ROG MANAGER sendiri dan systemui diabaikan. Null berarti pakai mode "auto".
    fun focusedPackage(self: String): String? {
        val out = rootOut("dumpsys window 2>/dev/null | grep -E 'mFocusedApp|mCurrentFocus'") ?: return null
        val regex = Regex("[\\s{]([A-Za-z][A-Za-z0-9_.]+)/[^\\s}]*")
        for (line in out.lines()) {
            val pkg = regex.find(line)?.groupValues?.get(1)
            if (!pkg.isNullOrBlank() && pkg != "com.android.systemui" && pkg != self) return pkg
        }
        return null
    }

    // Snapshot FPS dibaca dari file IPC atomik. Tidak ada su -c atau RootShellSession di jalur polling.
    fun readLatest(): FpsSnapshot? {
        TelemetryIpc.heartbeat("fps")
        TelemetryIpc.heartbeatFpsTarget()
        val snap = TelemetryIpc.latest() ?: return null
        val wanted = activeTargetPkg
        if (wanted != null && snap.pkg == "-") {
            val now = SystemClock.elapsedRealtime()
            if (now - lastTargetReassertMs > 3_000L) {
                lastTargetReassertMs = now
                Thread {
                    try {
                        ProcessBuilder("su", "-c", "echo $wanted > $DIR/target_pkg.txt")
                            .start().waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                    } catch (_: Exception) { }
                }.start()
            }
        }
        // "-" is the daemon placeholder for "no tracked package". Exposing it as a package made a
        // recording started with no game in front adopt "-" (auto) or fail setTarget("-").
        val pkg = if (snap.pkg == "-") "" else snap.pkg
        return FpsSnapshot(snap.line, pkg, snap.statsDump, snap.seq, snap.tsMs)
    }

    /** Release only the FPS consumer. The daemon exits itself after every consumer lease expires. */
    fun releaseConsumer() {
        recorderTargetActive = false
        if (perfMonTargetLease) {
            val ok = rootOut("echo auto > $DIR/target_pkg.txt") != null
            activeTargetPkg = if (ok) "auto" else null
            perfMonOwnsTarget = ok
        } else {
            clearTarget()
        }
        TelemetryIpc.stopConsumer("fps")
    }

}

// Satu sesi perekaman. Setiap tick daemon diproses oleh FpsCore.gate, lalu tiga hasil divalidasi terpisah:
// - sampel FPS (sample verdict): menentukan apakah nilai FPS masuk daftar per-detik.
// - jendela timestats (FpsCore.frameWindowFor): menentukan apakah statistik frame ditambahkan.
// Statistik frame TIDAK bergantung pada verdict sampel: SPIKE/BURST/INVALID tetap bisa menambah frame bila jendelanya valid.
// Sesi hanya menerima paket yang sama; sesi "auto" mengambil paket konkret pertama.
class FpsSession(pkg: String, private val widthPx: Int, private val heightPx: Int, private val startMs: Long, private val refreshRateHz: Float = 60f) {
    companion object { const val MAX_SAMPLES = 12000 }

    // Semua aturan validitas dan statistik FPS ada di FpsCore.Ledger (diuji JVM). Kelas ini hanya menyimpan data pendamping.
    private val ledger = FpsCore.Ledger(pkg, refreshRateHz, MAX_SAMPLES)
    private val temps = ArrayList<Int>()
    private val cpuTemps = ArrayList<Int>()
    private val gpuFreqs = ArrayList<String>()
    private val cpuFreqs = ArrayList<String>()
    private val wattPoints = ArrayList<Double>()
    private val watts = ArrayList<Double>()

    /** Paket sesi saat ini: konkret setelah adopsi "auto", atau tetap seperti saat dibuat. */
    val pkg: String get() = ledger.pkg
    val count: Int get() = ledger.count

    /**
     * Menerima satu tick daemon. statsDump adalah isi stats.<seq> milik tick ini.
     * Mengembalikan verdict sampel FPS. Data pendamping (suhu, daya, frekuensi) hanya ditulis untuk sampel ACCEPT.
     */
    fun addSecond(
        fpsValue: Double, batteryTempC: Double?, cpuTempC: Int?, gpuMhz: String?,
        cores: String?, watt: Double?,
        tickSeq: Long? = null, tickTsMs: Long? = null, measuredPkg: String = "",
        statsDump: String? = null,
        pollMs: Long = SystemClock.elapsedRealtime()
    ): FpsCore.Verdict {
        val outcome = ledger.ingest(fpsValue, tickSeq, tickTsMs, measuredPkg, statsDump, pollMs)
        if (!outcome.accepted) return outcome.verdict
        temps += batteryTempC?.takeIf { it in 5.0..85.0 }?.let { Math.round(it * 10.0).toInt() } ?: -1
        cpuTemps += cpuTempC?.takeIf { it in 0..150 }?.times(10) ?: -1
        gpuFreqs += gpuMhz?.takeIf { it.toIntOrNull() != null } ?: "-1"
        cpuFreqs += (cores ?: "").replace(":", ",")
        val validWatt = watt?.takeIf { it.isFinite() && it in 0.0..100.0 }
        wattPoints += validWatt ?: -1.0
        validWatt?.let { watts += it }
        return FpsCore.Verdict.ACCEPT
    }

    /** Jeda (background/nofps): waktu aktif hanya dikreditkan sampai tick terakhir, dibatasi FpsCore.MAX_ACTIVE_STEP_MS. */
    fun pause(nowMs: Long = SystemClock.elapsedRealtime()) = ledger.pause(nowMs)

    private fun frameLow(percent: Double): Double = ledger.frames.low(percent)?.let { r1(it) } ?: -1.0

    fun toJson(endMs: Long): JSONObject {
        require(ledger.fpsSamples.isNotEmpty()) { "Sesi FPS kosong" }
        val fps = ledger.fpsSamples
        val n = fps.size
        val s = FpsCore.summarize(fps) ?: throw IllegalStateException("Sesi FPS kosong")
        val frames = ledger.frames
        val t = temps.filter { it >= 0 }.map { it / 10.0 }
        val step = if (n > 1) Math.round(ledger.activeMs.toDouble() / (n - 1)) else 0L
        val hasFrames = frames.windows > 0

        return JSONObject()
            .put("pkg", ledger.pkg).put("startMs", startMs).put("endMs", endMs)
            .put("w", widthPx).put("h", heightPx).put("refreshRate", refreshRateHz.toDouble())
            .put("fps", fps.joinToString(",") { String.format(Locale.US, "%.1f", it) })
            .put("stepMs", step).put("max", r1(s.max)).put("min", r1(s.min))
            .put("avg", r1(s.avg)).put("var", r2(s.varPop)).put("varSample", r2(s.varSample))
            .put("std", r2(s.std)).put("p5", r1(s.p5))
            .put("p5Method", "mean_low_percent")
            .put("p1", r1(s.p1)).put("p01", r1(s.p01))
            .put("jankFrames", if (hasFrames) frames.janky else -1L)
            .put("dropFrames", if (hasFrames) frames.dropped else -1L)
            .put("frameStatsSamples", frames.windows)
            .put("frameTotal", frames.totalFrames())
            .put("frameP5Low", frameLow(5.0))
            .put("frameP1Low", frameLow(1.0))
            .put("frameP01Low", frameLow(0.1))
            .put("frameMethod", "session_histogram")
            .put("frameHist", frames.encoded())
            .put("activeDurationMs", ledger.activeMs)
            .put("skipDuplicate", ledger.skipDuplicate)
            .put("skipBurst", ledger.skipBurst)
            .put("skipSpike", ledger.skipSpike)
            .put("skipPackage", ledger.skipPackage)
            .put("skipUnknown", ledger.skipUnknown)
            .put("daemonRestarts", ledger.daemonRestarts)
            .put("truncated", ledger.truncated)
            .put("watts", wattPoints.joinToString(",") { if (it < 0) "-1" else String.format(Locale.US, "%.2f", it) })
            .put("tmin", t.minOrNull()?.let { r1(it) } ?: -1.0)
            .put("tmax", t.maxOrNull()?.let { r1(it) } ?: -1.0)
            .put("tavg", t.average().takeIf { t.isNotEmpty() }?.let { r1(it) } ?: -1.0)
            .put("tpoints", t.lastOrNull()?.let { r1(it) } ?: -1.0)
            .put("temps", temps.joinToString(","))
            .put("cpuTemps", cpuTemps.joinToString(","))
            .put("cpuFreqs", cpuFreqs.joinToString(";"))
            .put("gpuFreqs", gpuFreqs.joinToString(","))
            .put("pavg", watts.average().takeIf { watts.isNotEmpty() }?.let { r2(it) } ?: -1.0)
    }

    private fun r1(v: Double) = Math.round(v * 10.0) / 10.0
    private fun r2(v: Double) = Math.round(v * 100.0) / 100.0
}

// Riwayat rekaman: JSONArray di SharedPreferences, indeks 0 = terbaru, maksimal 7 entri.
// Aturan penyimpanan ada di FpsHistoryStore (pure, diuji JVM). Di sini hanya adaptor SharedPreferences.
object FpsHistory {
    private const val PREF = "rog_fps_history_v79"
    private const val KEY = "fps_history_records_v1"
    private const val LEGACY_PREF = "fps_history"
    private const val LEGACY_KEY = "records"
    const val MAX = 7
    const val ACTION_UPDATED = "com.kynos88.rog.FPS_HISTORY_UPDATED"

    private class PrefsStore(private val context: Context) : TextStore {
        // Pengecualian TIDAK ditelan di sini: pemanggil menganggap operasi failed, sehingga not found penimpaan diam-diam.
        override fun get(key: String): String? {
            val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val value = prefs.getString(key, null)
            if (value != null || key != KEY) return value
            // Migrasi: data format lama dibaca bila kunci baru belum ada.
            return context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE).getString(LEGACY_KEY, null)
        }

        override fun put(key: String, value: String): Boolean =
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(key, value).commit()
    }

    private fun parseRecords(raw: String): List<JSONObject>? = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.getJSONObject(it) }
    } catch (_: Exception) { null }

    private fun serializeRecords(list: List<JSONObject>): String {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun store(context: Context) = FpsHistoryStore(
        store = PrefsStore(context),
        parse = ::parseRecords,
        serialize = ::serializeRecords,
        idOf = { it.optLong("startMs", Long.MIN_VALUE) },
        max = MAX,
        key = KEY
    )

    private fun commit(context: Context, block: (FpsHistoryStore<JSONObject>) -> Boolean): Boolean {
        val ok = try { block(store(context)) } catch (_: Exception) { false }
        if (ok) context.sendBroadcast(Intent(ACTION_UPDATED).setPackage(context.packageName))
        return ok
    }

    /** Data rusak menghasilkan daftar kosong untuk tampilan; data mentahnya tetap tersimpan di kunci cadangan. */
    fun load(context: Context): JSONArray {
        val list = try { store(context).load() } catch (_: Exception) { null }
        val arr = JSONArray()
        list?.forEach { arr.put(it) }
        return arr
    }

    fun delete(context: Context, startMs: Long): Boolean = commit(context) { it.delete(startMs) }

    fun insertFirst(context: Context, record: JSONObject): Boolean = commit(context) { it.insertFirst(record) }
}
