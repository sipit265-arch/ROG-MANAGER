package com.kynos88.rog

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BatteryBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(
            "battery_monitor_options_v1",
            Context.MODE_PRIVATE
        )

        when (intent.action) {
            Intent.ACTION_SHUTDOWN -> {
                if (prefs.getBoolean("reset_on_reboot", false)) {
                    BatterySessionEngine.getInstance(context).reset()
                    BatteryMonitorMetrics(context).reset()
                }
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                // Start app-owned FC/ROG root backends when they have been staged by the WebUI.
                // The boot hook installed under /data/adb/service.d is an additional fallback.
                try {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "[ -x /data/adb/rog_manager/boot-service.sh ] && sh /data/adb/rog_manager/boot-service.sh"))
                    Thread {
                        try { p.waitFor() } catch (_: Exception) { }
                    }.start()
                } catch (e: Exception) {
                    android.util.Log.w("RogManager", "Standalone root backend boot start skipped", e)
                }
                if (prefs.getBoolean("reset_on_reboot", false)) {
                    BatterySessionEngine.getInstance(context).reset()
                    BatteryMonitorMetrics(context).reset()
                    prefs.edit().putBoolean("threshold_latched", false).apply()
                }

                // Plugged state harus dibaca ulang setelah boot.
                prefs.edit().remove("last_plugged_state").apply()

                // Restore CPU Core Control states if enabled by the user.
                try {
                    CoreControlHelper.applyOnBoot(context)
                } catch (e: Exception) {
                    android.util.Log.w("RogManager", "Core control boot restore skipped", e)
                }

                // Restore Sound Control gains if enabled by the user (silently skips if unsupported).
                try {
                    SoundControlHelper.applyOnBoot(context)
                } catch (e: Exception) {
                    android.util.Log.w("RogManager", "Sound control boot restore skipped", e)
                }

                if (prefs.getBoolean("service_enabled", false)) {
                    try {
                        val serviceIntent = Intent(
                            context,
                            BatteryMonitorService::class.java
                        )
                        if (Build.VERSION.SDK_INT >= 26) {
                            context.startForegroundService(serviceIntent)
                        } else {
                            context.startService(serviceIntent)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e(
                            "RogManager",
                            "Service could not start at boot",
                            e
                        )
                    }
                }
                // Restore the explicitly enabled PerfMon monitor after reboot. Restore the explicitly enabled Game Floating HUD monitor only when requested. Manual mode
                // restores its panel anywhere; Automatic mode waits for a fresh game foreground sample.
                val perfPrefs = context.getSharedPreferences(PerfMonService.PREFS, Context.MODE_PRIVATE)
                if (perfPrefs.getBoolean("enabled", false) &&
                    android.provider.Settings.canDrawOverlays(context)) {
                    try {
                        val perfIntent = Intent(context, PerfMonService::class.java)
                            .setAction(PerfMonService.ACTION_START)
                        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(perfIntent)
                        else context.startService(perfIntent)
                    } catch (e: Exception) {
                        android.util.Log.e("RogManager", "Game Floating HUD monitor could not start at boot", e)
                    }
                }

                // Restore the user-enabled automatic FPS overlay monitor after reboot.
                val fpsPrefs = context.getSharedPreferences("rog_fps_overlay", Context.MODE_PRIVATE)
                val autoApps = fpsPrefs.getStringSet("auto_overlay_packages", emptySet()) ?: emptySet()
                if (fpsPrefs.getBoolean("auto_overlay_enabled", false) && autoApps.isNotEmpty() &&
                    android.provider.Settings.canDrawOverlays(context)) {
                    try {
                        val fpsIntent = Intent(context, FpsRecorderService::class.java)
                            .setAction(FpsRecorderService.ACTION_AUTO_MONITOR)
                        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(fpsIntent)
                        else context.startService(fpsIntent)
                    } catch (e: Exception) {
                        android.util.Log.e("RogManager", "Automatic FPS overlay could not start at boot", e)
                    }
                }
            }
        }
    }
}
