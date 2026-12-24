package com.kynos88.rog

/** Pure helpers for the live HUD. No Android or root APIs are used here. */
internal object FpsHudMetrics {
    private val tickHeader = Regex("""^# tick=(\d+)$""")

    /** Mean present-to-present frame interval for the exact daemon tick/package window. */
    fun frameTimeMs(packageName: String, tickSeq: Long?, statsDump: String?): Double? {
        if (packageName.isBlank() || tickSeq == null || statsDump.isNullOrBlank()) return null
        val header = statsDump.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        if (tickHeader.find(header)?.groupValues?.getOrNull(1)?.toLongOrNull() != tickSeq) return null
        val layer = FpsTimeStatsParser.bestLayer(FpsTimeStatsParser.parse(statsDump), packageName) ?: return null
        val histogram = layer.presentHistogram.filter { it.key in 1..1000 && it.value > 0L }
        val samples = histogram.values.sum()
        if (samples <= 0L) return null
        val weighted = histogram.entries.sumOf { it.key.toDouble() * it.value.toDouble() }
        return (weighted / samples.toDouble()).takeIf { it.isFinite() && it in 0.1..1000.0 }
    }

    /** Daemon CPU core list is colon-separated kHz; return the highest valid core clock in MHz. */
    fun maxCpuMhz(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val khz = raw.split(':').mapNotNull { it.trim().toLongOrNull()?.takeIf { v -> v in 100_000L..10_000_000L } }
            .maxOrNull() ?: return null
        return (khz / 1000L).toInt().takeIf { it > 0 }
    }

    fun formatTemp(value: Int?): String = value?.takeIf { it in 0..150 }?.let { "${it}°C" } ?: "--"
}
