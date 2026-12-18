import com.kynos88.rog.FpsTimeStatsParser

fun main() {
    val dump = """
        displayRefreshRate = 120
        layerName = SurfaceView[com.example.game/com.example.game.MainActivity](BLAST)#1
        packageName = com.example.game
        uid = 12345
        totalFrames = 100
        droppedFrames = 3
        jankyFrames = 7
        averageFPS = 59.8
        present2present histogram is as below: 16ms=990, 33ms=10, 50ms=2
        displayRefreshRate = 120
        layerName = BLAST[com.example.game/com.example.game.Render](BLAST)#2
        packageName = com.example.game
        uid = 12345
        totalFrames = 120
        droppedFrames = 2
        jankyFrames = 4
        averageFPS = 75.0
        present2present histogram is as below: 13ms=990, 20ms=10, 40ms=2
        displayRefreshRate = 120
        layerName = SurfaceView[com.other.game/com.other.game.MainActivity](BLAST)#3
        packageName = com.other.game
        totalFrames = 240
        droppedFrames = 0
        jankyFrames = 0
        averageFPS = 120
        present2present histogram is as below: 8ms=100
    """.trimIndent()

    val parsed = FpsTimeStatsParser.parse(dump)
    check(parsed.size == 3) { "Expected 3 parsed layers, got ${parsed.size}" }
    val best = FpsTimeStatsParser.bestLayer(parsed, "com.example.game") ?: error("Target layer missing")
    check(best.layerName.contains("Render")) { "Expected frame-rich game layer, got ${best.layerName}" }
    check(best.totalFrames == 120L)
    check(best.droppedFrames == 2L && best.jankyFrames == 4L)
    check(best.lowPercentile(5.0) != null)
    check(best.onePercentLow() != null && best.pointOnePercentLow() != null)
    check(FpsTimeStatsParser.bestLayer(parsed, "com.unknown") == null)

    val missingCounters = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main]
        packageName = com.example.game
        totalFrames = 10
        averageFPS = 60
    """.trimIndent()).single()
    check(missingCounters.droppedFrames == -1L && missingCounters.jankyFrames == -1L) {
        "Missing counters must stay unknown, not become zero"
    }

    // ---- REV4 P5: histogram continuation, multiple layers, package field and fallback, exact match ----
    // Histogram data on the lines after the marker is read (not only inline), and duplicate ms are summed.
    val multi = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
        packageName = com.example.game
        totalFrames = 30
        averageFPS = 60
        present2present histogram is as below:
        16ms=10, 33ms=2
        16ms=15, 50ms=3
    """.trimIndent()).single()
    check(multi.presentHistogram == mapOf(16 to 25L, 33 to 2L, 50 to 3L)) {
        "Continuation lines and duplicate ms must be summed, got ${multi.presentHistogram}"
    }
    check(multi.presentHistogram.values.sum() == 30L) { "Histogram total must match the frame count of this layer" }

    // Inline data on the marker line plus continuation lines.
    val inline = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
        packageName = com.example.game
        present2present histogram is as below: 16ms=4
        16ms=6, 20ms=1
    """.trimIndent()).single()
    check(inline.presentHistogram == mapOf(16 to 10L, 20 to 1L)) { "Inline plus continuation: got ${inline.presentHistogram}" }

    // Reading stops at the first non-histogram line; later ms= text belongs to nothing.
    val stopped = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
        packageName = com.example.game
        present2present histogram is as below: 16ms=5
        totalFrames = 5
        99ms=99
    """.trimIndent()).single()
    check(stopped.presentHistogram == mapOf(16 to 5L)) { "Histogram must stop at the first non-histogram line, got ${stopped.presentHistogram}" }

    // A histogram belongs to its own layer: a layer without a histogram marker must not inherit the previous one.
    val twoLayers = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
        packageName = com.example.game
        totalFrames = 10
        present2present histogram is as below: 16ms=10
        layerName = SurfaceView[com.example.game/com.example.game.Second](BLAST)#2
        packageName = com.example.game
        totalFrames = 7
        droppedFrames = 1
    """.trimIndent())
    check(twoLayers.size == 2) { "Two layers in one dump must be two blocks, got ${twoLayers.size}" }
    check(twoLayers[0].presentHistogram == mapOf(16 to 10L) && twoLayers[1].presentHistogram.isEmpty()) {
        "Histogram leaked across layer blocks: second=${twoLayers[1].presentHistogram}"
    }
    check(twoLayers[1].totalFrames == 7L && twoLayers[1].droppedFrames == 1L && twoLayers[1].jankyFrames == -1L) {
        "Second layer counters must come from its own block only"
    }

    // packageName field is authoritative when present, even if the layer name says otherwise.
    val fieldWins = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
        packageName = com.example.other
        totalFrames = 1
    """.trimIndent()).single()
    check(fieldWins.packageName == "com.example.other") { "packageName field must win, got ${fieldWins.packageName}" }

    // No packageName field: fall back to the package in the layer name, bracket or plain prefix form.
    val fallbackBracket = FpsTimeStatsParser.parse("layerName = BLAST[com.example.game/com.example.game.Render](BLAST)#2\ntotalFrames = 3\n").single()
    check(fallbackBracket.packageName == "com.example.game") { "Layer-name fallback (bracket form), got ${fallbackBracket.packageName}" }
    val fallbackPlain = FpsTimeStatsParser.parse("layerName = com.example.game/com.example.game.Main#3\ntotalFrames = 3\n").single()
    check(fallbackPlain.packageName == "com.example.game") { "Layer-name fallback (plain form), got ${fallbackPlain.packageName}" }
    val blankField = FpsTimeStatsParser.parse("layerName = SurfaceView[com.example.game/com.example.game.Main]#1\npackageName =   \ntotalFrames = 3\n").single()
    check(blankField.packageName == "com.example.game") { "Blank packageName field must fall back to the layer name" }
    check(FpsTimeStatsParser.parse("layerName = SurfaceView[Main]#1\ntotalFrames = 3\n").isEmpty()) {
        "A layer with no package in its name and no packageName field must not be parsed as a package"
    }

    // Exact package matching: com.game never selects com.game.lite, and com.game.lit never selects either.
    val pkgs = FpsTimeStatsParser.parse("""
        layerName = SurfaceView[com.game.lite/com.game.lite.Main](BLAST)#1
        packageName = com.game.lite
        totalFrames = 300
        averageFPS = 30
        layerName = SurfaceView[com.game/com.game.Main](BLAST)#2
        packageName = com.game
        totalFrames = 60
        averageFPS = 59.9
    """.trimIndent())
    check(FpsTimeStatsParser.bestLayer(pkgs, "com.game")?.packageName == "com.game") { "com.game must select only com.game" }
    check(FpsTimeStatsParser.bestLayer(pkgs, "com.game.lite")?.packageName == "com.game.lite") { "com.game.lite must select only itself" }
    check(FpsTimeStatsParser.bestLayer(pkgs, "com.game.lit") == null) { "com.game.lit must match nothing" }
    check(FpsTimeStatsParser.bestLayer(pkgs, "com") == null) { "A prefix segment must match nothing" }

    // CRLF line endings (some dumps on Windows-made fixtures) parse like LF.
    val crlf = FpsTimeStatsParser.parse("layerName = SurfaceView[com.game/com.game.Main]#1\r\npackageName = com.game\r\ntotalFrames = 12\r\npresent2present histogram is as below:\r\n16ms=12\r\n").single()
    check(crlf.totalFrames == 12L && crlf.presentHistogram == mapOf(16 to 12L) && crlf.packageName == "com.game") {
        "CRLF dump parsed incorrectly: $crlf"
    }

    check(FpsTimeStatsParser.parse("").isEmpty()) { "Empty dump gives no layers" }

    println("FPS_PARSER_AUDIT_PASS layers=${parsed.size} selectedFrames=${best.totalFrames} dropped=${best.droppedFrames} jank=${best.jankyFrames}")
}
