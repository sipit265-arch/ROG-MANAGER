package com.kynos88.rog



data class FpsLayerStats(
    val packageName: String,
    val layerName: String,
    val uid: Int,
    val refreshRate: Double,
    val renderRate: Double,
    val totalFrames: Long,
    val droppedFrames: Long,
    val lateAcquireFrames: Long,
    val badDesiredPresentFrames: Long,
    val totalTimelineFrames: Long,
    val jankyFrames: Long,
    val appBufferStuffingJankyFrames: Long,
    val sfSchedulingJankyFrames: Long,
    val averageFps: Double,
    val presentHistogram: Map<Int, Long>
) {
    val histogramSamples: Long
        get() = presentHistogram.values.sum()

    // Single source of truth: FrameHistogram (also used for session-wide lows in FpsSession).
    fun lowPercentile(percent: Double): Double? = FrameHistogram.lowPercentile(presentHistogram, percent)

    fun onePercentLow(): Double? = lowPercentile(1.0)

    fun pointOnePercentLow(): Double? = lowPercentile(0.1)
}

object FpsTimeStatsParser {

    private val histogramEntry =
        Regex("""(\d+)ms=(\d+)""")

    private val packagePattern =
        Regex("""([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)/""")

    private val decimalPattern =
        Regex("""-?\d+(?:\.\d+)?""")

    fun parse(dump: String): List<FpsLayerStats> {
        val blocks = mutableListOf<String>()
        val current = StringBuilder()

        for (line in dump.lineSequence()) {
            // A layer block begins at layerName. Splitting on displayRefreshRate
            // can attach the next layer's counters to the previous layer because
            // many Android dumps print layerName before displayRefreshRate.
            if (
                line.trimStart().startsWith("layerName =") &&
                current.isNotEmpty()
            ) {
                blocks.add(current.toString())
                current.clear()
            }

            current.appendLine(line)
        }

        if (current.isNotEmpty()) {
            blocks.add(current.toString())
        }

        return blocks.mapNotNull { parseBlock(it) }
    }

    fun bestLayer(
        stats: List<FpsLayerStats>,
        foregroundPackage: String
    ): FpsLayerStats? {
        return stats
            .filter {
                it.packageName == foregroundPackage &&
                (it.totalFrames > 0L || it.presentHistogram.isNotEmpty() ||
                    it.droppedFrames >= 0L || it.jankyFrames >= 0L)
            }
            // Prefer the layer carrying the most frames in this capture window.
            // A SurfaceView name alone is not proof that it is the primary game layer.
            .maxWithOrNull(
                compareBy<FpsLayerStats> { it.totalFrames }
                    .thenBy { it.averageFps.takeIf { v -> v.isFinite() && v > 0.0 } ?: 0.0 }
                    .thenBy { it.histogramSamples }
                    .thenBy {
                        when {
                            it.layerName.contains("SurfaceView", true) -> 2
                            it.layerName.contains("BLAST", true) -> 1
                            else -> 0
                        }
                    }
            )
    }

    private fun parseBlock(block: String): FpsLayerStats? {
        val layerName = field(block, "layerName")
            ?.trim()
            ?.trim('"')
            ?: return null

        val packageFromField = field(block, "packageName")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val packageFromLayer = packagePattern
            .find(layerName)
            ?.groupValues
            ?.get(1)

        val packageName = packageFromField
            ?: packageFromLayer
            ?: return null

        return FpsLayerStats(
            packageName = packageName,
            layerName = layerName,
            uid = integer(block, "uid"),
            refreshRate = decimal(block, "displayRefreshRate"),
            renderRate = decimal(block, "renderRate"),
            totalFrames = number(block, "totalFrames"),
            droppedFrames = number(block, "droppedFrames"),
            lateAcquireFrames = number(block, "lateAcquireFrames"),
            badDesiredPresentFrames =
                number(block, "badDesiredPresentFrames"),
            totalTimelineFrames = number(block, "totalTimelineFrames"),
            jankyFrames = number(block, "jankyFrames"),
            appBufferStuffingJankyFrames =
                number(block, "appBufferStuffingJankyFrames"),
            sfSchedulingJankyFrames =
                number(block, "sfSchedulingJankyFrames"),
            averageFps = decimal(block, "averageFPS"),
            presentHistogram = histogram(block, "present2present")
        )
    }

    private fun field(block: String, name: String): String? {
        // Same-line whitespace only: \s would let an empty "name =" value run into the next line.
        val regex = Regex(
            """(?m)^[ \t]*${Regex.escape(name)}[ \t]*=[ \t]*(.*?)[ \t]*$"""
        )
        return regex.find(block)?.groupValues?.get(1)
    }

    private fun number(block: String, name: String): Long {
        return field(block, name)
            ?.let {
                decimalPattern.find(it)?.value?.toDoubleOrNull()
            }
            ?.toLong()
            ?: -1L
    }

    private fun integer(block: String, name: String): Int {
        return number(block, name).toInt()
    }

    private fun decimal(block: String, name: String): Double {
        return field(block, name)
            ?.let {
                decimalPattern.find(it)?.value?.toDoubleOrNull()
            }
            ?: 0.0
    }

    /**
     * Histogram of one block. Data may be inline after the marker and/or continue on the following lines, and
     * counts for the same frame time are summed. Reading stops at the first non-empty line that is not histogram data.
     */
    private fun histogram(
        block: String,
        name: String
    ): Map<Int, Long> {
        val lines = block.lineSequence().toList()
        val marker = "$name histogram is as below:"

        val markerIndex = lines.indexOfFirst {
            it.contains(marker)
        }

        if (markerIndex < 0) return emptyMap()

        val dataLines = ArrayList<String>()
        val inlineData = lines[markerIndex].substringAfter(marker).trim()
        if (inlineData.contains("ms=")) dataLines += inlineData

        for (line in lines.drop(markerIndex + 1)) {
            val text = line.trim()
            if (text.isEmpty()) {
                if (dataLines.isEmpty()) continue
                break
            }
            if (!text.contains("ms=")) break
            dataLines += text
        }

        val result = LinkedHashMap<Int, Long>()
        for (text in dataLines) {
            histogramEntry.findAll(text).forEach { match ->
                val ms = match.groupValues[1].toIntOrNull()
                val count = match.groupValues[2].toLongOrNull()
                if (ms != null && count != null) {
                    result[ms] = (result[ms] ?: 0L) + count
                }
            }
        }
        return result
    }
}
