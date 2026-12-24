package com.kynos88.rog

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Root-backed CPU hotplug controller (ROG Core Control).
 * Reads/writes /sys/devices/system/cpu/cpuX/online and optionally restores on boot.
 */
object CoreControlHelper {
    const val PREFS = "rog_core_control"
    private const val KEY_SET_ON_BOOT = "set_on_boot"
    private const val KEY_CORE_PREFIX = "core_online_"

    data class CoreState(
        val index: Int,
        val online: Boolean,
        val cluster: String,
        val writable: Boolean
    )

    fun isSetOnBoot(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SET_ON_BOOT, false)

    fun setOnBoot(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putBoolean(KEY_SET_ON_BOOT, enabled)
        if (enabled) {
            // Snapshot current online states immediately when user enables Set on boot.
            readAll().forEach { core ->
                editor.putBoolean(KEY_CORE_PREFIX + core.index, core.online)
            }
        }
        editor.apply()
    }

    fun saveCorePreference(context: Context, coreIndex: Int, online: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CORE_PREFIX + coreIndex, online)
            .apply()
    }

    fun clusterName(index: Int, totalCores: Int): String = when {
        totalCores >= 8 && index <= 3 -> "LITTLE"
        totalCores >= 8 && index <= 6 -> "BIG"
        totalCores >= 8 && index == 7 -> "PRIME"
        index < totalCores / 2 -> "LITTLE"
        else -> "BIG"
    }

    fun countCores(): Int {
        val sysDir = File("/sys/devices/system/cpu")
        val found = sysDir.listFiles { f ->
            f.isDirectory && Regex("^cpu[0-9]+$").matches(f.name)
        }?.mapNotNull { it.name.removePrefix("cpu").toIntOrNull() }?.maxOrNull()
        return if (found != null) (found + 1).coerceIn(1, 16) else Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
    }

    fun readCoreOnline(index: Int): Boolean {
        val f = File("/sys/devices/system/cpu/cpu$index/online")
        if (!f.exists()) return true // cpu0 typically has no online node and is always online
        return try {
            f.readText().trim() != "0"
        } catch (_: Exception) {
            readCoreOnlineRoot(index)
        }
    }

    private fun readCoreOnlineRoot(index: Int): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", "cat /sys/devices/system/cpu/cpu$index/online 2>/dev/null || echo 1")
                .redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(2, TimeUnit.SECONDS)
            out != "0"
        } catch (_: Exception) {
            true
        }
    }

    fun readAll(): List<CoreState> {
        val count = countCores()
        val states = mutableListOf<CoreState>()
        for (i in 0 until count) {
            val node = File("/sys/devices/system/cpu/cpu$i/online")
            states += CoreState(
                index = i,
                online = readCoreOnline(i),
                cluster = clusterName(i, count),
                writable = node.exists() || i > 0
            )
        }
        return states
    }

    /** Toggle one CPU core via root and return the verified post-write online state (null if rejected). */
    fun setCoreOnline(context: Context, index: Int, online: Boolean): Boolean? {
        if (index < 0) return null
        val target = if (online) "1" else "0"
        val nodePath = "/sys/devices/system/cpu/cpu$index/online"
        return try {
            val cmd = "[ -e $nodePath ] && (chmod 644 $nodePath 2>/dev/null; echo $target > $nodePath) && cat $nodePath || echo NO_NODE"
            val proc = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return null
            }
            if (out.contains("NO_NODE")) return null
            val verified = readCoreOnline(index)
            if (verified == online) {
                saveCorePreference(context, index, verified)
            }
            verified
        } catch (_: Exception) {
            null
        }
    }

    fun applyOnBoot(context: Context) {
        if (!isSetOnBoot(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val count = countCores()
        val cmds = StringBuilder()
        for (i in 1 until count) {
            if (prefs.contains(KEY_CORE_PREFIX + i)) {
                val target = if (prefs.getBoolean(KEY_CORE_PREFIX + i, true)) "1" else "0"
                val node = "/sys/devices/system/cpu/cpu$i/online"
                cmds.append("[ -e $node ] && (chmod 644 $node 2>/dev/null; echo $target > $node 2>/dev/null) || true; ")
            }
        }
        if (cmds.isEmpty()) return
        Thread {
            try {
                val proc = ProcessBuilder("su", "-c", cmds.toString()).redirectErrorStream(true).start()
                proc.waitFor(8, TimeUnit.SECONDS)
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "RogCoreControlBoot" }.start()
    }
}
