package com.kynos88.rog

/**
 * Interprets the preset result written by mode.sh/preset.sh (last_apply.log + last_apply_detail.log).
 * Exit code 0 or a committed current_mode is NOT proof that every component was applied; only an
 * explicit "OK|applied|" result is a full success.
 */
internal enum class ModeApplyKind { APPLYING, APPLIED, PARTIAL, FAILED, NONE, UNCONFIRMED }

internal data class ModeApplyResult(val kind: ModeApplyKind, val headline: String, val details: List<String>) {
    fun text(): String = if (details.isEmpty()) headline else headline + "\n" + details.joinToString("\n") { "  • $it" }
}

internal object ModeApplyDetail {
    private val limitedCpu = Regex("""LIMITED\|CPU\|([^\s|]+)\|([^\s]+)""")
    private val cpuCount = Regex("""cpu=(\d+)/(\d+)""")
    private val gpuState = Regex("""gpu=([a-z_]+)""")
    private val rollback = Regex("""ROLLBACK\|([a-z-]+)""")

    fun parse(lastApply: String, detail: String, applying: Boolean = false): ModeApplyResult {
        if (applying) return ModeApplyResult(ModeApplyKind.APPLYING, "Applying…", emptyList())
        val last = lastApply.trim()
        val all = "$detail $last"
        val counts = cpuCount.find(all)
        val cpuText = counts?.let { "CPU ${it.groupValues[1]}/${it.groupValues[2]} policies verified" }
        val gpu = gpuState.find(all)?.groupValues?.get(1)
        val failedPolicies = limitedCpu.findAll(detail).map { it.groupValues[1] }.distinct().toList()
        val rollbacks = rollback.findAll(detail).map { it.groupValues[1] }.toList()
        val lines = mutableListOf<String>()
        cpuText?.let { lines += it }
        if (failedPolicies.isNotEmpty()) lines += "CPU policy not applied: ${failedPolicies.joinToString(", ")} (restored to previous values)"
        when (gpu) {
            "verified" -> lines += "GPU verified"
            "skipped" -> lines += "GPU not applied" + when {
                "gpu-only" in rollbacks -> " (GPU changes rolled back)"
                "gpu-only-failed" in rollbacks -> " (GPU rollback FAILED — values may differ from the previous state)"
                else -> ""
            }
        }
        return when {
            last.startsWith("OK|applied|") || last.startsWith("OK|applied_recovered|") ->
                ModeApplyResult(ModeApplyKind.APPLIED, "Applied · all components verified", emptyList())
            last.startsWith("OK|applied_partial|") && "kernel-override" in all ->
                ModeApplyResult(ModeApplyKind.PARTIAL, "Limited — kernel overrides CPU max", lines)
            last.startsWith("OK|applied_partial|") ->
                ModeApplyResult(ModeApplyKind.PARTIAL, "Partial apply — not every component was applied", lines)
            last.startsWith("ERR|") || last.startsWith("ROLLBACK|") -> {
                val rb = when {
                    "failed" in rollbacks -> "Rollback FAILED — previous values may not be restored"
                    "complete" in rollbacks -> "Rollback complete — previous values restored"
                    else -> null
                }
                ModeApplyResult(ModeApplyKind.FAILED, "Failed — mode was not applied", lines + listOfNotNull(rb))
            }
            last.isBlank() -> ModeApplyResult(ModeApplyKind.NONE, "No apply result", emptyList())
            else -> ModeApplyResult(ModeApplyKind.UNCONFIRMED, "Not confirmed", emptyList())
        }
    }
}
