package com.kynos88.rog

import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * Persistence helper for /sys/kernel/sound_control values when "Set on boot" is enabled.
 * Silently skips if the current kernel does not expose /sys/kernel/sound_control.
 */
object SoundControlHelper {
    private const val PREFS = "rog_sound_control"
    private const val KEY_SET_ON_BOOT = "set_on_boot"
    private const val KEY_PREFIX = "node_"
    const val BASE_DIR = "/sys/kernel/sound_control"
    val SUPPORTED_NODES = listOf("headphone_gain", "speaker_gain", "mic_gain", "earpiece_gain")

    fun isSetOnBoot(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SET_ON_BOOT, false)

    fun setOnBoot(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SET_ON_BOOT, enabled).apply()
    }

    fun saveNode(context: Context, name: String, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PREFIX + name, value.trim()).apply()
    }

    fun getSavedNodes(context: Context): Map<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val out = LinkedHashMap<String, String>()
        for (name in SUPPORTED_NODES) {
            val v = prefs.getString(KEY_PREFIX + name, null)?.trim()
            if (!v.isNullOrEmpty()) out[name] = v
        }
        return out
    }

    fun applyOnBoot(context: Context) {
        if (!isSetOnBoot(context)) return
        val saved = getSavedNodes(context)
        if (saved.isEmpty()) return
        val script = buildString {
            append("[ -d ").append(BASE_DIR).append(" ] || exit 0\n")
            saved.forEach { (name, value) ->
                if (!SUPPORTED_NODES.contains(name)) return@forEach
                val safe = value.replace(Regex("[^0-9\\s-]"), "").trim()
                if (safe.isEmpty()) return@forEach
                append("[ -w ").append(BASE_DIR).append("/").append(name).append(" ] && ")
                append("echo '").append(safe).append("' > ").append(BASE_DIR).append("/").append(name).append(" 2>/dev/null || :\n")
            }
        }
        Thread {
            try {
                val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
                if (!p.waitFor(6, TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (_: Exception) {
                // Never disrupt boot if root/sysfs is unavailable
            }
        }.start()
    }
}
