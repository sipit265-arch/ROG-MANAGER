package com.kynos88.rog

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FASTCHARGING quick-settings tile. It runs exactly the backend commands the in-app switch runs
 * (`backend.sh charge on|off`) and renders only what the backend reports back (`backend.sh applied`);
 * the saved toggle alone is never treated as proof. OFF restores the journaled ROM/kernel values;
 * Charge Limit and statistics are not touched. The default state is OFF. The app re-reads the backend in
 * onResume, so a change made from the tile shows in the app as soon as it is opened.
 */
class FastChargingTileService : TileService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val clickPending = AtomicBoolean(false)
    private data class FcState(val backendReady: Boolean, val curState: String, val boostState: String = "")

    private fun isOn(s: FcState) = s.curState in ON_STATES

    private fun readState(): FcState {
        val cmd = """
            B=/data/adb/rog_manager/fc/backend.sh
            if [ -r "${'$'}B" ]; then
              sh "${'$'}B" applied 2>/dev/null | tr '|' '\n' | sed -n 's/^cur_state=/STATE=/p' | head -n 1
              if [ -r /data/adb/rog_manager/fc/fc-thermal.status ]; then
                sed -n 's/^fc_boost_state=/BOOST=/p' /data/adb/rog_manager/fc/fc-thermal.status | head -n 1
              fi
            else
              echo STATE=MISSING
            fi
        """.trimIndent()
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        if (!p.waitFor(8, TimeUnit.SECONDS)) { p.destroyForcibly(); throw IllegalStateException("Root state read timed out") }
        val out = p.inputStream.bufferedReader().readText()
        val st = out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("STATE=") }
            ?.removePrefix("STATE=").orEmpty().ifBlank { "NOT_VERIFIED" }
        val boost = out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("BOOST=") }
            ?.removePrefix("BOOST=").orEmpty()
        return FcState(st != "MISSING", st, boost)
    }

    private fun render(s: FcState) {
        qsTile?.apply {
            label = "FAST CHARGING"
            when {
                !s.backendReady -> { state = Tile.STATE_UNAVAILABLE; subtitle = "NOT INSTALLED" }
                isOn(s) && s.boostState == "THERMAL_HOLD" -> { state = Tile.STATE_ACTIVE; subtitle = "HOLD" }
                isOn(s) && s.boostState == "ACTIVE" -> { state = Tile.STATE_ACTIVE; subtitle = "ON" }
                s.curState == "ARMED" || (isOn(s) && s.boostState == "STANDBY") -> { state = Tile.STATE_ACTIVE; subtitle = "STANDBY" }
                isOn(s) -> { state = Tile.STATE_ACTIVE; subtitle = "ON" }
                s.curState == "DISABLED" -> { state = Tile.STATE_INACTIVE; subtitle = "OFF" }
                else -> { state = Tile.STATE_UNAVAILABLE; subtitle = "UNVERIFIED" }
            }
            contentDescription = "FastCharging ${subtitle}"
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        worker.execute {
            val s = try { readState() } catch (_: Exception) { FcState(false, "ERROR") }
            mainExecutor.execute { render(s) }
        }
    }

    override fun onClick() {
        super.onClick()
        if (!clickPending.compareAndSet(false, true)) return
        qsTile?.apply { state = Tile.STATE_UNAVAILABLE; updateTile() }
        worker.execute {
            try {
            val before = try { readState() } catch (_: Exception) { FcState(false, "ERROR") }
            if (!before.backendReady) {
                mainExecutor.execute { render(before); toast("FastCharging backend is not installed"); clickPending.set(false) }
                return@execute
            }
            val turnOn = !isOn(before)
            val arg = if (turnOn) "on" else "off"
            val p = ProcessBuilder("su", "-c", "sh /data/adb/rog_manager/fc/backend.sh charge $arg")
                .redirectErrorStream(true).start()
            val finished = p.waitFor(20, TimeUnit.SECONDS)
            if (!finished) p.destroyForcibly()
            val output = p.inputStream.bufferedReader().readText()
            val code = if (finished) p.exitValue() else 124
            val after = try { readState() } catch (_: Exception) { before }
            val verified = if (turnOn) isOn(after) else after.curState == "DISABLED"
            mainExecutor.execute {
                render(after)
                val msg = if (code == 0 && verified) {
                    if (turnOn) { if (after.curState == "ARMED") "FastCharging ON (ARMED)" else "FastCharging ON" } else "FastCharging OFF · ROM/kernel controls charging"
                } else {
                    val why = output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("ERR|") }
                        ?.removePrefix("ERR|").orEmpty().ifBlank { "Change was not confirmed" }
                    "FastCharging ${if (turnOn) "ON" else "OFF"} failed: ${why.take(160)}"
                }
                toast(msg)
                clickPending.set(false)
            }
            } catch (e: Exception) { mainExecutor.execute { render(FcState(false, "ERROR")); toast("FastCharging failed: ${e.message ?: "root error"}"); clickPending.set(false) } }
        }
    }

    private fun toast(m: String) = android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_LONG).show()

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    companion object {
        private val ON_STATES = setOf("APPLIED", "REASSERTING", "ARMED")
        /** Called by the app after its own switch changed state so the tile re-reads the backend. */
        fun requestRefresh(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, FastChargingTileService::class.java))
            } catch (e: Exception) {
                android.util.Log.w("RogManager", "FastCharging tile refresh failed", e)
            }
        }
    }
}
