package com.kynos88.rog

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.os.Build

/** QS shortcut toggles the existing live FPS overlay only; it never starts a recording. */
class FpsRecordTileService : TileService() {
    private fun render() {
        // The attached Window is the source of truth. A persisted preference can
        // outlive a killed service and leave the QS tile falsely marked active.
        val visible = FpsRecorderService.isOverlayActive
        qsTile?.apply {
            label = "FPS OVERLAY"
            subtitle = if (visible) "ON · OVERLAY" else "OFF · OVERLAY"
            state = if (visible) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            contentDescription = if (visible) "FPS overlay ON. Tap to hide overlay." else "FPS overlay OFF. Tap to show overlay."
            updateTile()
        }
    }

    override fun onStartListening() { super.onStartListening(); render() }

    override fun onClick() {
        super.onClick()
        try {
            val intent = Intent(this, FpsRecorderService::class.java)
                .setAction(FpsRecorderService.ACTION_TILE_TOGGLE)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            qsTile?.state = Tile.STATE_UNAVAILABLE
            qsTile?.updateTile()
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Unable to toggle FPS overlay: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
