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
    private val iconCache = LruCache<String, Drawable>(180)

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
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
        @Suppress("DEPRECATION")
        val fresh = try {
            pm.getInstalledApplications(0)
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

    fun getIcon(context: Context, pkg: String): Drawable? {
        iconCache.get(pkg)?.let { return it }
        return try {
            val icon = context.applicationContext.packageManager.getApplicationIcon(pkg)
            iconCache.put(pkg, icon)
            icon
        } catch (_: Exception) {
            null
        }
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
