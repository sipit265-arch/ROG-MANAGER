package com.kynos88.rog

/** Short card strings. The full original strings stay in the detail pages and the debug report. */
internal object DisplayText {
    private val buildNo = Regex("""#\d+""")
    private val release = Regex("""Linux version\s+(\S+)""")

    /** "Linux version 4.14.356-g1a2b (user@host) (clang … https://github.com/…) #12 SMP PREEMPT …" -> "4.14.356-g1a2b · #12". */
    fun kernelSummary(procVersion: String?, kernelRelease: String? = null): String? {
        val text = procVersion?.trim().orEmpty()
        val rel = kernelRelease?.trim()?.takeIf { it.isNotEmpty() } ?: release.find(text)?.groupValues?.get(1)
        val build = buildNo.find(text)?.value
        if (rel == null) return text.takeIf { it.isNotEmpty() }?.let { if (it.length > 48) it.take(45) + "…" else it }
        return if (build != null) "$rel · $build" else rel
    }

    /** "Qualcomm, Adreno (TM) 618, OpenGL ES 3.2 V@0502.0 (GIT@abc, Iabc, 16…) (Date:01/02/21)" -> "Adreno (TM) 618 · OpenGL ES 3.2 · V@0502.0". */
    fun gpuDriverSummary(gles: String?): String? {
        val text = gles?.trim().orEmpty()
        if (text.isEmpty()) return null
        val parts = text.split(", ", limit = 3)
        if (parts.size < 3) return if (text.length > 48) text.take(45) + "…" else text
        val renderer = parts[1].trim()
        val ver = parts[2]
        val api = Regex("""OpenGL ES \d+(\.\d+)?""").find(ver)?.value
        val drv = Regex("""V@[\w.]+""").find(ver)?.value
        return listOfNotNull(renderer, api, drv).joinToString(" · ")
    }
}
