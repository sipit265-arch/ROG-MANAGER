package com.kynos88.rog

/**
 * Turns raw backend output into a user-facing sentence. The raw output (state=, backend=, sysfs paths,
 * __ROG_NET_RC markers, uid|package tuples) is never shown in dialogs; callers log it to logcat (tag ROG)
 * so the original diagnostics stay traceable.
 */
internal object ActionResultFormatter {
    private val leakyPart = Regex("""(^|\s)(state|backend|nodes_ok|nodes_total|effect_state|cap_backend|hold_method)=|/sys/|/proc/|/data/adb/|__ROG_NET_RC""")

    /** Removes protocol fragments from free text; keeps the human sentence. */
    fun sanitize(text: String): String {
        val lines = text.lineSequence().map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("__ROG_NET_RC=") }
            .map { line ->
                line.removePrefix("OK|").removePrefix("ERR|")
                    .split(" · ")
                    .filter { !leakyPart.containsMatchIn(it) }
                    .joinToString(" · ").trim()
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

    /** FastCharging ON result; state/backend stay in the log. */
    fun fastChargeOn(raw: String): String? {
        if (!raw.startsWith("OK|FastCharging ON")) return null
        if (raw.contains("waiting for a charger")) return "FastCharging enabled. It will be applied when a charger is connected."
        return if (raw.contains("state=ARMED")) "FastCharging enabled. The ROM currently imposes no limit; ROG will re-apply it if one appears."
        else "FastCharging enabled successfully."
    }
}
