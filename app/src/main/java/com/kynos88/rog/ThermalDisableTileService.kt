package com.kynos88.rog

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Quick Settings control for the reversible userspace-only Disable Thermal switch. */
class ThermalDisableTileService : TileService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val clickPending = AtomicBoolean(false)
    private data class ThermalState(val available: Boolean, val state: String, val detail: String)

    private fun readState(): ThermalState {
        val command = "sh /data/adb/rog_manager/rog/backend.sh thermal_status 2>&1"
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        // Bounded wait: a hung root shell must never pin the worker thread forever.
        if (!process.waitFor(8, TimeUnit.SECONDS)) { process.destroyForcibly(); throw IllegalStateException("Root state read timed out") }
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.exitValue()
        val state = output.lineSequence().firstOrNull { it.startsWith("state=") }?.substringAfter('=') ?: "unknown"
        return ThermalState(exit == 0 && state in setOf("on", "off", "partial"), state, output.take(300))
    }

    private fun render(value: ThermalState) {
        qsTile?.apply {
            label = "Thermal"
            when (value.state) {
                "on" -> { state = Tile.STATE_ACTIVE; subtitle = "STOPPED" }
                "off" -> { state = Tile.STATE_INACTIVE; subtitle = "RUNNING" }
                "partial" -> { state = Tile.STATE_ACTIVE; subtitle = "PARTIAL · RESTORE" }
                else -> { state = Tile.STATE_UNAVAILABLE; subtitle = "UNAVAILABLE" }
            }
            contentDescription = "Disable Thermal ${value.state}"
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        worker.execute {
            val state = try { readState() } catch (_: Exception) { ThermalState(false, "unknown", "root/backend unavailable") }
            mainExecutor.execute { render(state) }
        }
    }

    override fun onClick() {
        super.onClick()
        // Serialize taps: a second tap while a change is in flight must not issue a competing ON/OFF.
        if (!clickPending.compareAndSet(false, true)) return
        qsTile?.apply { state = Tile.STATE_UNAVAILABLE; subtitle = "APPLYING"; updateTile() }
        worker.execute {
          try {
            val before = try { readState() } catch (_: Exception) { ThermalState(false, "unknown", "root/backend unavailable") }
            if (!before.available) {
                mainExecutor.execute { render(before); android.widget.Toast.makeText(this, "Thermal backend unavailable", android.widget.Toast.LENGTH_LONG).show(); clickPending.set(false) }
                return@execute
            }
            // A partial state must always take the restore path, never issue another ON.
            val turnOn = before.state == "off"
            val target = if (turnOn) "on" else "off"
            val process = ProcessBuilder("su", "-c", "sh /data/adb/rog_manager/rog/backend.sh thermal_set $target")
                .redirectErrorStream(true).start()
            // thermal_set verifies for up to ~5 s per direction; 25 s bounds the whole call.
            val finished = process.waitFor(25, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            val output = process.inputStream.bufferedReader().readText()
            val code = if (finished) process.exitValue() else 124
            val after = try { readState() } catch (_: Exception) { ThermalState(false, "unknown", output) }
            val verified = if (turnOn) after.state == "on" else after.state == "off"
            mainExecutor.execute {
                render(after)
                val message = if (code == 0 && verified) "Disable Thermal ${target.uppercase()} verified · HAL/kernel protection untouched"
                    else "Disable Thermal failed · ${output.lineSequence().firstOrNull { it.startsWith("ERR|") } ?: "state not verified"}"
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
                clickPending.set(false)
            }
          } catch (e: Exception) {
            mainExecutor.execute {
                render(ThermalState(false, "unknown", ""))
                android.widget.Toast.makeText(this, "Disable Thermal failed: ${e.message ?: "root error"}", android.widget.Toast.LENGTH_LONG).show()
                clickPending.set(false)
            }
          }
        }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    companion object {
        fun requestRefresh(context: Context) {
            try { requestListeningState(context, ComponentName(context, ThermalDisableTileService::class.java)) }
            catch (e: Exception) { android.util.Log.w("ROG", "Disable Thermal tile refresh failed", e) }
        }
    }
}
