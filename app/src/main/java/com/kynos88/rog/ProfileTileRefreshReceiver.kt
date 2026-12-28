package com.kynos88.rog

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/** Receives a state-change ping from the root profile daemon and refreshes QS. */
class ProfileTileRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_PROFILE_TILE_REFRESH) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(context, ComponentName(context, RogModeTileService::class.java))
            } catch (error: Exception) {
                android.util.Log.w("RogManager", "App Profile QS refresh failed", error)
            }
        }
    }
    companion object {
        const val ACTION_PROFILE_TILE_REFRESH = "com.kynos88.rog.action.PROFILE_TILE_REFRESH"
    }
}
