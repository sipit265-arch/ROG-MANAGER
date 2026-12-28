package com.kynos88.rog

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Installs the standalone root runtime only when the AIO KernelSU module is
 * positively confirmed absent. Every other outcome (module present, probe
 * failed, timeout, unknown output) blocks the install without copying files
 * or creating boot hooks.
 */
class RootEngineInstaller(private val context: Context) {
    data class Result(val success: Boolean, val output: String)

    fun installIfNeeded(): Result {
        when (val ownership = probeOwnership()) {
            AioOwnership.OWNED -> return Result(false, "SKIPPED|aio_module_owns_runtime; no files copied")
            AioOwnership.UNKNOWN -> return Result(false, "BLOCKED|aio_ownership_unverified; no files copied")
            AioOwnership.ABSENT -> Unit
        }
        val apkStamp = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val expectedMarker = "$ASSET_BUNDLE_VERSION:$apkStamp"
        val base = File(context.filesDir, "standalone-payload")
        val marker = File(base, ".payload-version")
        if (!File(base, "install-root.sh").isFile || marker.takeIf { it.isFile }?.readText()?.trim() != expectedMarker) {
            base.deleteRecursively()
            copyAssetTree("payload", base)
            marker.writeText(expectedMarker)
        }

        val installer = File(base, "install-root.sh")
        val command = "sh ${quote(installer.absolutePath)} ${quote(base.absolutePath)}"
        val outputFile = File(context.cacheDir, "root-install-result.txt")
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return Result(false, "ERR|root_install_timeout")
            }
            val output = outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty()
            Result(process.exitValue() == 0 && output.contains("INSTALLED|version=$RUNTIME_VERSION"), output)
        } catch (t: Throwable) {
            Result(false, "ERR|${t.javaClass.simpleName}:${t.message.orEmpty()}")
        }
    }

    private fun probeOwnership(): AioOwnership = try {
        val process = ProcessBuilder("su", "-c", RootOwnership.PROBE_COMMAND)
            .redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        val finished = process.waitFor(10, TimeUnit.SECONDS)
        RootOwnership.decide(if (finished) process.exitValue() else null, text)
    } catch (t: Throwable) {
        AioOwnership.UNKNOWN
    }

    private fun copyAssetTree(assetPath: String, destination: File) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            destination.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            return
        }
        destination.mkdirs()
        children.forEach { child -> copyAssetTree("$assetPath/$child", File(destination, child)) }
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    companion object {
        /** Bump when packaged payload assets change; runtime payload version remains owned by install-root.sh. */
        const val ASSET_BUNDLE_VERSION = "018"
        const val RUNTIME_VERSION = "018"
    }
}
