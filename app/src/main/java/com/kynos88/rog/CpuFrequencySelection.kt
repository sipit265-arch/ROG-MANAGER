package com.kynos88.rog

/**
 * Selects a live CPU clock. scaling_cur_freq is the primary cpufreq snapshot,
 * matching the kernel interface used by ROG. Hardware current/average nodes are
 * fallbacks for drivers that do not expose a readable scaling_cur_freq.
 * scaling_max_freq is metadata only and is never substituted for a current value.
 */
internal object CpuFrequencySelection {
    @Suppress("UNUSED_PARAMETER")
    fun actualKhz(hardwareCurrent: Long?, scalingCurrent: Long?, scalingMax: Long? = null): Long? {
        scalingCurrent?.takeIf { it > 0L }?.let { return it }
        return hardwareCurrent?.takeIf { it > 0L }
    }
}
