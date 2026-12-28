package com.kynos88.rog

/**
 * Pure ownership decision for the AIO KernelSU module. Kept free of Android
 * imports so it can be unit-tested on the JVM.
 *
 * Fail-closed contract: only an explicit NO_MODULE answer (exit 0) allows the
 * standalone installer to run. Timeouts, non-zero exits, empty or unknown output
 * all map to UNKNOWN, and UNKNOWN blocks every copy and install. A failed probe
 * is never treated as proof that the AIO module is absent.
 */
enum class AioOwnership { OWNED, ABSENT, UNKNOWN }

object RootOwnership {
    const val OWNED_TOKEN = "MODULE_OWNED"
    const val ABSENT_TOKEN = "NO_MODULE"

    /** Read-only probe. Writes nothing; prints exactly one token line. */
    const val PROBE_COMMAND =
        "if [ -f /data/adb/modules/rog_manager/module.prop ] || [ -f /data/adb/rog_manager/.aio-module-version ]; then " +
        "echo $OWNED_TOKEN; " +
        "elif [ -d /data/adb/modules ]; then echo $ABSENT_TOKEN; " +
        "else echo UNKNOWN_NO_MODULES_DIR; fi"

    /**
     * @param exitCode process exit code, or null when the process timed out,
     *                 could not start, or threw.
     * @param output   combined stdout/stderr of the probe.
     */
    fun decide(exitCode: Int?, output: String): AioOwnership {
        if (exitCode != 0) return AioOwnership.UNKNOWN
        // Exactly one non-empty line must be the token. Any extra line (for example an su
        // warning) is treated as unknown output, which blocks the install.
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size != 1) return AioOwnership.UNKNOWN
        return when (lines[0]) {
            OWNED_TOKEN -> AioOwnership.OWNED
            ABSENT_TOKEN -> AioOwnership.ABSENT
            else -> AioOwnership.UNKNOWN
        }
    }
}
