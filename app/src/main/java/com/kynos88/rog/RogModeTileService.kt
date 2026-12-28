package com.kynos88.rog

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Renders the actual mode and the app-profile session published by gamed.sh.
 * Mode changes deliberately go through the same backend dispatcher as the app UI
 * (`backend.sh set`), so diagnostics, validation and mode commit semantics stay identical.
 */
class RogModeTileService : TileService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val clickPending = AtomicBoolean(false)
    private data class TileState(val active: Boolean, val packageName: String, val mode: String)

    private fun readState(): TileState {
        val command = """
            state=/data/adb/rog_manager/rog/config/profile_qs_state
            if [ -r "${'$'}state" ]; then
              active=0; pkg=; mode=unknown
              while IFS='=' read -r key value; do
                case "${'$'}key" in
                  active) active="${'$'}value" ;;
                  package) pkg="${'$'}value" ;;
                  mode) mode="${'$'}value" ;;
                esac
              done < "${'$'}state"
              live_mode=$(cat /data/adb/rog_manager/rog/config/current_mode 2>/dev/null || echo "${'$'}mode")
              case "${'$'}live_mode" in battery|balance|gaming) mode="${'$'}live_mode" ;; esac
              if [ "${'$'}active" = "1" ]; then
                _pid=$(cat /data/adb/rog_manager/rog/config/gamed.pid 2>/dev/null)
                _alive=0
                if [ -n "${'$'}_pid" ] && [ -r "/proc/${'$'}_pid/cmdline" ] && tr '\000' ' ' < "/proc/${'$'}_pid/cmdline" 2>/dev/null | grep -q 'gamed.sh'; then
                  _alive=1
                fi
                if [ "${'$'}_alive" != "1" ] || [ -z "${'$'}pkg" ] || ! grep -q "^${'$'}pkg|" /data/adb/rog_manager/rog/config/app_profiles 2>/dev/null; then
                  active=0
                  pkg=""
                fi
              fi
              printf '%s|%s|%s\n' "${'$'}active" "${'$'}pkg" "${'$'}mode"
            else
              mode=$(cat /data/adb/rog_manager/rog/config/current_mode 2>/dev/null || echo balance)
              printf '0||%s\n' "${'$'}mode"
            fi
        """.trimIndent()
        val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        if (!p.waitFor(8, TimeUnit.SECONDS)) { p.destroyForcibly(); throw IllegalStateException("Root state read timed out") }
        val output = p.inputStream.bufferedReader().readText()
        val line = output.lineSequence().map { it.trim() }.firstOrNull { it.count { ch -> ch == '|' } >= 2 }.orEmpty()
        val parts = line.split('|', limit = 3)
        val active = parts.getOrNull(0) == "1"
        val pkg = parts.getOrNull(1).orEmpty().take(180)
        val mode = parts.getOrNull(2)?.lowercase()?.takeIf { it in setOf("battery", "balance", "gaming") } ?: "unknown"
        return TileState(active && pkg.isNotBlank(), pkg, mode)
    }

    private fun modeLabel(mode: String): String = when (mode) {
        "battery" -> "BATTERY"
        "balance" -> "BALANCE"
        "gaming" -> "PERFORMANCE"
        else -> "UNKNOWN"
    }

    private fun appLabel(packageName: String): String {
        if (packageName.isBlank()) return "APP"
        return try {
            val info = packageManager.getApplicationInfo(packageName, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)
            packageManager.getApplicationLabel(info).toString().trim().ifBlank { packageName.substringAfterLast('.') }
        } catch (_: Exception) {
            packageName.substringAfterLast('.')
        }
    }

    private fun render(state: TileState) {
        val mode = modeLabel(state.mode)
        val app = if (state.active) appLabel(state.packageName) else ""
        // Android QS tile labels have a practical 18-character limit.
        val label = if (state.active) ("APP · " + app).take(18) else "ROG MODE"
        val subtitle = if (state.active) "APP PROFILE · $mode" else mode
        qsTile?.apply {
            this.label = label
            this.subtitle = subtitle
            this.state = if (state.mode != "unknown") Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
            contentDescription = if (state.active) "App Profile $app active; $mode mode" else "ROG performance mode: $mode"
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        worker.execute {
            val state = try { readState() } catch (_: Exception) { TileState(false, "", "unknown") }
            mainExecutor.execute { render(state) }
        }
    }

    override fun onClick() {
        super.onClick()
        if (!clickPending.compareAndSet(false, true)) return
        qsTile?.apply { state = Tile.STATE_UNAVAILABLE; updateTile() }
        worker.execute {
            try {
            val before = try { readState() } catch (_: Exception) { TileState(false, "", "balance") }
            val current = before.mode.takeIf { it in setOf("battery", "balance", "gaming") } ?: "balance"
            val next = when (current) { "battery" -> "balance"; "balance" -> "gaming"; else -> "battery" }
            val process = ProcessBuilder("su", "-c", "sh /data/adb/rog_manager/rog/backend.sh set $next")
                .redirectErrorStream(true).start()
            val finished = process.waitFor(25, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            val output = process.inputStream.bufferedReader().readText()
            val code = if (finished) process.exitValue() else 124
            val after = try { readState() } catch (_: Exception) { before.copy(mode = current) }
            val verified = after.mode == next
            mainExecutor.execute {
                render(after)
                val message = if (code == 0 && verified) "ROG Mode: ${modeLabel(next)}" else
                    "ROG mode failed: ${output.take(120).ifBlank { "Mode change was not confirmed" }}"
                android.widget.Toast.makeText(this, message, if (verified) android.widget.Toast.LENGTH_SHORT else android.widget.Toast.LENGTH_LONG).show()
                clickPending.set(false)
            }
            } catch (e: Exception) { mainExecutor.execute { render(TileState(false, "", "unknown")); android.widget.Toast.makeText(this, "ROG Mode failed: ${e.message ?: "root error"}", android.widget.Toast.LENGTH_LONG).show(); clickPending.set(false) } }
        }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
