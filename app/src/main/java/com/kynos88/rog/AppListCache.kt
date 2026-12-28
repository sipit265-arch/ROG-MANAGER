package com.kynos88.rog

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.io.File
import java.util.Locale

internal object AppListCache {
    data class Entry(
        val uid: Int,
        val pkg: String,
        val label: String,
        val isSystem: Boolean,
        val hasLauncher: Boolean,
    )

    private const val CACHE_FILE = "rog_app_list_cache.tsv"
    private val lock = Any()
    @Volatile private var memory: List<Entry>? = null
    private val iconCache = LruCache<String, Drawable>(240)

    fun peek(context: Context): List<Entry> {
        memory?.let { if (it.isNotEmpty()) return it }
        synchronized(lock) {
            memory?.let { if (it.isNotEmpty()) return it }
            val loaded = readFromDisk(context.applicationContext)
            if (loaded.isNotEmpty()) {
                memory = loaded
                return loaded
            }
            return emptyList()
        }
    }

    fun get(context: Context, forceRefresh: Boolean = false): List<Entry> {
        if (!forceRefresh) {
            val cached = peek(context)
            if (cached.isNotEmpty()) return cached
        }
        return refresh(context)
    }

    fun refresh(context: Context): List<Entry> {
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val selfPkg = appCtx.packageName
        val launcherSet = try {
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
        val pmFlags = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES
        @Suppress("DEPRECATION")
        val fresh = try {
            pm.getInstalledApplications(pmFlags)
                .asSequence()
                .filter { it.packageName != selfPkg }
                .map { info ->
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                    val rawLabel = try {
                        pm.getApplicationLabel(info).toString()
                    } catch (_: Exception) {
                        info.packageName
                    }
                    val safeLabel = rawLabel.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
                    Entry(
                        uid = info.uid,
                        pkg = info.packageName,
                        label = safeLabel.ifBlank { info.packageName },
                        isSystem = isSys,
                        hasLauncher = info.packageName in launcherSet,
                    )
                }
                .toMutableList()
                .also { list ->
                    val known = list.map { it.pkg }.toHashSet()
                    try {
                        val proc = ProcessBuilder("su", "-c", "pm list packages -3 -U 2>/dev/null")
                            .redirectErrorStream(true).start()
                        if (proc.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
                            proc.inputStream.bufferedReader().useLines { lines ->
                                lines.forEach { line ->
                                    val t = line.trim()
                                    if (!t.startsWith("package:")) return@forEach
                                    val pkg = t.removePrefix("package:").substringBefore(" uid:").trim()
                                    if (pkg.isBlank() || pkg == selfPkg || pkg in known) return@forEach
                                    val uid = t.substringAfter(" uid:", "-1").trim().toIntOrNull() ?: -1
                                    known += pkg
                                    val lbl = try {
                                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, pmFlags)).toString()
                                    } catch (_: Exception) {
                                        resolveViaRootApk(pm, pkg)?.first ?: pkg
                                    }
                                    list += Entry(
                                        uid = uid,
                                        pkg = pkg,
                                        label = lbl.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').ifBlank { pkg },
                                        isSystem = false,
                                        hasLauncher = true,
                                    )
                                }
                            }
                        } else {
                            proc.destroyForcibly()
                        }
                    } catch (_: Exception) { }
                }
                .sortedWith(compareBy<Entry> { it.isSystem }.thenBy { it.label.lowercase(Locale.ROOT) }.thenBy { it.pkg.lowercase(Locale.ROOT) })
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
        if (fresh.isNotEmpty()) {
            synchronized(lock) {
                memory = fresh
                writeToDisk(appCtx, fresh)
            }
        }
        return if (fresh.isNotEmpty()) fresh else (memory ?: emptyList())
    }

    fun launcherPairs(context: Context, forceRefresh: Boolean = false): List<Pair<String, String>> =
        get(context, forceRefresh)
            .asSequence()
            .filter { it.hasLauncher }
            .map { it.pkg to it.label }
            .sortedBy { it.second.lowercase(Locale.ROOT) }
            .toList()

    private const val APK_PATH_PREFS = "rog_apk_path_cache"
    private val rootApkPathCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var apkPathPrefsLoaded = false

    private fun ensureApkPathCacheLoaded(context: Context?) {
        if (apkPathPrefsLoaded || context == null) return
        synchronized(lock) {
            if (apkPathPrefsLoaded) return
            val prefs = context.applicationContext.getSharedPreferences(APK_PATH_PREFS, Context.MODE_PRIVATE)
            prefs.all.forEach { (k, v) ->
                if (v is String) rootApkPathCache[k] = v
            }
            apkPathPrefsLoaded = true
        }
    }

    private fun resolveApkPathViaRoot(pkg: String, context: Context? = null): String? {
        if (!pkg.matches(Regex("^[a-zA-Z0-9._]+$"))) return null
        ensureApkPathCacheLoaded(context)
        rootApkPathCache[pkg]?.let { return it.ifEmpty { null } }
        val path = try {
            val p = ProcessBuilder("su", "-c", "pm path $pkg 2>/dev/null | head -n 1")
                .redirectErrorStream(true).start()
            if (p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                p.inputStream.bufferedReader().readText().trim().removePrefix("package:").trim()
            } else {
                p.destroyForcibly()
                ""
            }
        } catch (_: Exception) {
            ""
        }
        val valid = if (path.endsWith(".apk") && File(path).canRead()) path else ""
        rootApkPathCache[pkg] = valid
        context?.applicationContext?.getSharedPreferences(APK_PATH_PREFS, Context.MODE_PRIVATE)
            ?.edit()?.putString(pkg, valid)?.apply()
        return valid.ifEmpty { null }
    }

    @Suppress("DEPRECATION")
    private fun resolveViaRootApk(pm: android.content.pm.PackageManager, pkg: String, context: Context? = null): Pair<String, Drawable?>? {
        val apkPath = resolveApkPathViaRoot(pkg, context) ?: return null
        return try {
            val pi = pm.getPackageArchiveInfo(apkPath, 0) ?: return null
            val ai = pi.applicationInfo ?: return null
            ai.sourceDir = apkPath
            ai.publicSourceDir = apkPath
            val lbl = pm.getApplicationLabel(ai)?.toString()?.ifBlank { pkg } ?: pkg
            val ico = try { ai.loadIcon(pm) } catch (_: Exception) { null }
            lbl to ico
        } catch (_: Exception) {
            null
        }
    }

    fun peekIcon(pkg: String): Drawable? = iconCache.get(pkg)

    fun getIcon(context: Context, pkg: String, allowRootFallback: Boolean = false): Drawable? {
        iconCache.get(pkg)?.let { return it }
        val pm = context.applicationContext.packageManager
        val flags = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES
        val icon = try {
            @Suppress("DEPRECATION")
            val info = pm.getApplicationInfo(pkg, flags)
            val packageIcon = runCatching { info.loadIcon(pm) }.getOrNull()
            // A hidden package may resolve to the framework's generic robot icon.
            // Avoid spawning per-app root `pm path` during bulk list/scroll loads.
            val frameworkDefaultIcon = info.icon == android.R.drawable.sym_def_app_icon || (info.icon ushr 24) == 0x01
            if (allowRootFallback && (info.icon == 0 || frameworkDefaultIcon || packageIcon == null)) {
                resolveViaRootApk(pm, pkg, context)?.second ?: packageIcon
            } else packageIcon
        } catch (_: Exception) {
            if (allowRootFallback) resolveViaRootApk(pm, pkg, context)?.second else null
        }
        if (icon != null) iconCache.put(pkg, icon)
        return icon
    }

    fun clearMemory() {
        synchronized(lock) {
            memory = null
            iconCache.evictAll()
        }
    }

    private fun readFromDisk(context: Context): List<Entry> {
        val file = File(context.filesDir, CACHE_FILE)
        if (!file.isFile) return emptyList()
        return try {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                val parts = line.split('\t', limit = 5)
                if (parts.size < 5) return@mapNotNull null
                val uid = parts[0].toIntOrNull() ?: return@mapNotNull null
                val pkg = parts[1].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = parts[2].ifBlank { pkg }
                val isSystem = parts[3] == "1"
                val hasLauncher = parts[4] == "1"
                Entry(uid, pkg, label, isSystem, hasLauncher)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeToDisk(context: Context, entries: List<Entry>) {
        val target = File(context.filesDir, CACHE_FILE)
        val temp = File(context.filesDir, "$CACHE_FILE.tmp")
        try {
            val body = entries.joinToString("\n") { e ->
                val sys = if (e.isSystem) "1" else "0"
                val lch = if (e.hasLauncher) "1" else "0"
                "${e.uid}\t${e.pkg}\t${e.label}\t$sys\t$lch"
            }
            temp.writeText(body, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(body, Charsets.UTF_8)
                temp.delete()
            }
        } catch (_: Exception) {
            temp.delete()
        }
    }
}
