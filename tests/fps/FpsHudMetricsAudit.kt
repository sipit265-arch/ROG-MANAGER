package com.kynos88.rog

fun main() {
    var pass = 0
    var fail = 0
    fun check(ok: Boolean, name: String) {
        if (ok) { println("PASS $name"); pass++ } else { println("FAIL $name"); fail++ }
    }
    val dump = """# tick=42
layerName = SurfaceView[com.example.game/com.example.game.Main](BLAST)#1
packageName = com.example.game
totalFrames = 4
droppedFrames = 0
jankyFrames = 0
averageFPS = 60.0
present2present histogram is as below:
16ms=3, 32ms=1
"""
    check(kotlin.math.abs((FpsHudMetrics.frameTimeMs("com.example.game", 42L, dump) ?: -1.0) - 20.0) < 0.001, "frame time uses weighted histogram average")
    check(FpsHudMetrics.frameTimeMs("com.example.game", 43L, dump) == null, "rejects stale or mismatched tick header")
    check(FpsHudMetrics.frameTimeMs("com.example.other", 42L, dump) == null, "rejects foreign package layer")
    check(FpsHudMetrics.frameTimeMs("com.example.game", 42L, "# tick=42\n") == null, "rejects empty frame histogram")
    check(FpsHudMetrics.maxCpuMhz("300000:1200000:2457600:1800000") == 2457, "CPU clock selects highest valid core")
    check(FpsHudMetrics.maxCpuMhz("-:0:invalid") == null, "CPU clock ignores invalid values")
    check(FpsHudMetrics.formatTemp(42) == "42°C" && FpsHudMetrics.formatTemp(null) == "--", "temperature formatting handles missing data")
    println("FPS HUD METRICS AUDIT: $pass passed, $fail failed")
    check(fail == 0, "all HUD metric assertions")
    if (fail > 0) error("FPS HUD metric audit failed")
}
