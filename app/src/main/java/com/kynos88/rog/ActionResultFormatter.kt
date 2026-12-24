package com.kynos88.rog

/**
 * Turns raw backend output into a user-facing sentence. The raw output (state=, backend=, sysfs paths,
 * __ROG_NET_RC markers, uid|package tuples, or OK|CODE|... protocol lines) is never shown in dialogs
 * or toasts; callers log it to logcat (tag ROG) so the original diagnostics stay traceable.
 */
internal object ActionResultFormatter {
    private val leakyPart = Regex("""(^|\s)(state|backend|nodes_ok|nodes_total|effect_state|cap_backend|hold_method)=|/sys/|/proc/|/data/adb/|__ROG_NET_RC""")
    private val rawPipeCode = Regex("""^([A-Z0-9_]{3,})\|(.*)$""")

    /** Removes protocol fragments from free text; keeps the human sentence. */
    fun sanitize(text: String): String {
        val lines = text.lineSequence().map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("__ROG_NET_RC=") }
            .map { line ->
                val stripped = line.removePrefix("OK|").removePrefix("ERR|").trim()
                val m = rawPipeCode.matchEntire(stripped)
                if (m != null) {
                    val code = m.groupValues[1].lowercase().replace('_', ' ')
                    val rest = m.groupValues[2].split('|')
                        .map { it.trim() }
                        .filter { it.isNotBlank() && it != "0" && it != "1" }
                    val label = code.replaceFirstChar { it.uppercase() }
                    if (rest.isEmpty()) label else "$label (${rest.joinToString(", ")})"
                } else {
                    stripped
                        .split(" · ")
                        .filter { !leakyPart.containsMatchIn(it) }
                        .joinToString(" · ").trim()
                }
            }
            .filter { it.isNotBlank() }
            .toList()
        return lines.joinToString("\n")
    }

    /** Net Switcher: "OK|blocked|<uid>|<pkg>" style lines, optionally followed by an __ROG_NET_RC marker. */
    fun netAction(action: String, raw: String, labelOf: (String) -> String): String? {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OK|blocked|") || it.startsWith("OK|unblocked|") }
        if (line != null) {
            val f = line.split('|')
            val pkg = f.getOrNull(3).orEmpty().substringBefore("__ROG_NET_RC").trim()
            val name = if (pkg.isBlank()) "App" else labelOf(pkg)
            return if (f[1] == "blocked") "$name network access blocked." else "$name network access restored."
        }
        if (action == "net_restore" && raw.lineSequence().any { it.trim().startsWith("OK|") }) return "Saved firewall rules were restored."
        return null
    }

    /** Per-app CPU/GPU Spoof helper outputs from cpu_gpu_spoof.sh. */
    fun cpuGpuSpoof(raw: String, labelOf: (String) -> String): String? {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OK|") } ?: return null
        val f = line.removePrefix("OK|").split('|')
        val code = f.getOrNull(0).orEmpty()
        val pkg = f.getOrNull(1).orEmpty().trim()
        val name = if (pkg.isBlank()) "app" else labelOf(pkg)
        return when (code) {
            "SAVED" -> "Saved CPU/GPU rule for $name."
            "ENABLED" -> "Enabled CPU/GPU rule for $name."
            "DISABLED" -> "Disabled CPU/GPU rule for $name."
            "DELETED" -> "Removed CPU/GPU rule for $name."
            "CPU_STOCK" -> "CPU set to stock for $name."
            "QUEUED_FOR_NEXT_LAUNCH" -> "CPU override queued for $name's next launch."
            "CPU_MOUNTED" -> "CPU override applied to $name."
            "TEMPLATE_READY_RELAUNCH" -> "CPU override ready. Relaunch $name to apply."
            "CPU_UNMOUNTED" -> "CPU override removed for $name."
            "GLOBAL_MOUNTS_APPLIED" -> "CPU/SoC overrides applied."
            "UNMOUNTED_ALL" -> "All CPU/SoC overrides removed."
            else -> null
        }
    }

    /** Other structured OK|CODE|... outputs from app_freezer.sh, restore_defaults.sh, and tuning.sh. */
    fun structuredOk(raw: String, labelOf: (String) -> String): String? {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OK|") } ?: return null
        val f = line.removePrefix("OK|").split('|')
        val code = f.getOrNull(0).orEmpty()
        val arg1 = f.getOrNull(1).orEmpty().trim()
        return when (code) {
            "FROZEN" -> {
                val name = if (arg1.isBlank()) "App" else labelOf(arg1)
                if (f.getOrNull(2) == "already_owned") "$name is already frozen." else "Froze $name."
            }
            "RESTORED" -> {
                val name = if (arg1.isBlank()) "App" else labelOf(arg1)
                "Restored $name."
            }
            "RESTORE_ALL" -> {
                val count = arg1.ifBlank { "0" }
                val ext = f.firstOrNull { it.startsWith("external_changes_preserved=") }
                    ?.substringAfter("=")?.toIntOrNull() ?: 0
                if (ext > 0) "Restored $count item(s) to default ($ext external change(s) preserved)."
                else "Restored $count item(s) to default."
            }
            "GPU" -> "GPU tuning applied."
            "saved_only" -> "Tuning saved for the selected mode."
            "empty_profile" -> "No custom tuning saved for this mode."
            else -> null
        }
    }

    /** FastCharging ON result; state/backend stay in the log. */
    fun fastChargeOn(raw: String): String? {
        if (!raw.startsWith("OK|FastCharging ON")) return null
        if (raw.contains("waiting for a charger")) return "FastCharging enabled. It will be applied when a charger is connected."
        return if (raw.contains("state=ARMED")) "FastCharging enabled. The ROM currently imposes no limit; ROG will re-apply it if one appears."
        else "FastCharging enabled successfully."
    }
}
