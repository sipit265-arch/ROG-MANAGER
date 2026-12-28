package com.kynos88.rog

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object SettingsBackupManager {
    private const val SCHEMA_VERSION = 1
    private const val APP_TAG = "ROG MANAGER"

    private val PORTABLE_PREFS = listOf(
        "rog_ui" to "Themes & Glass",
        "rog_app_freezer_groups" to "App Freezer Groups",
        "rog_fps_overlay" to "FPS Overlay",
        "rog_perfmon" to "PerfMon Window",
        "battery_monitor_options_v1" to "Monitor Options"
    )

    private val EXCLUDED_KEYS = mapOf(
        "rog_ui" to setOf("last_backup_label", "backdrop_custom_path", "glass_liquid_dispersion"),
        "battery_monitor_options_v1" to setOf("idle_warning_sent", "threshold_latched", "last_plugged_state")
    )

    data class ParsedBackup(
        val createdAt: String,
        val groups: Map<String, JSONObject>,
        val summary: String,
        val totalKeys: Int
    )

    fun defaultFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "rog-manager-backup-$stamp.json"
    }

    fun getLastBackupLabel(context: Context): String =
        context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE)
            .getString("last_backup_label", "Not yet backed up")
            ?: "Not yet backed up"

    fun setLastBackupLabel(context: Context, label: String) {
        context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE)
            .edit()
            .putString("last_backup_label", label)
            .apply()
    }

    fun exportJson(context: Context): String {
        val root = JSONObject()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        root.put("app", APP_TAG)
        root.put("schema", SCHEMA_VERSION)
        root.put("createdAt", now)

        val prefsObj = JSONObject()
        context.getSharedPreferences("rog_ui", Context.MODE_PRIVATE)
            .takeIf { it.contains("glass_liquid_dispersion") }
            ?.edit()?.remove("glass_liquid_dispersion")?.apply()
        for ((prefName, _) in PORTABLE_PREFS) {
            val sp = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val excluded = EXCLUDED_KEYS[prefName].orEmpty()
            val bucket = JSONObject()
            for ((k, v) in sp.all) {
                if (k in excluded || v == null) continue
                val entry = when (v) {
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    is String -> JSONObject().put("t", "s").put("v", v)
                    is Set<*> -> {
                        val arr = JSONArray()
                        v.filterIsInstance<String>().sorted().forEach { arr.put(it) }
                        JSONObject().put("t", "ss").put("v", arr)
                    }
                    else -> null
                }
                if (entry != null) bucket.put(k, entry)
            }
            if (bucket.length() > 0) prefsObj.put(prefName, bucket)
        }
        root.put("prefs", prefsObj)
        return root.toString(2)
    }

    fun parseAndValidate(raw: String): ParsedBackup {
        val root = JSONObject(raw)
        val app = root.optString("app", "")
        require(app == APP_TAG) { "Invalid backup file (app mismatch)." }
        val schema = root.optInt("schema", -1)
        require(schema == SCHEMA_VERSION) { "Unsupported backup schema version: $schema" }
        val prefsObj = root.optJSONObject("prefs")
            ?: throw IllegalArgumentException("Backup file has no prefs section.")

        val allowed = PORTABLE_PREFS.toMap()
        val parsed = linkedMapOf<String, JSONObject>()
        val labels = mutableListOf<String>()
        var totalKeys = 0

        val keys = prefsObj.keys()
        while (keys.hasNext()) {
            val prefName = keys.next()
            val label = allowed[prefName] ?: continue
            val bucket = prefsObj.optJSONObject(prefName) ?: continue
            val excluded = EXCLUDED_KEYS[prefName].orEmpty()
            val validBucket = JSONObject()
            val bKeys = bucket.keys()
            while (bKeys.hasNext()) {
                val k = bKeys.next()
                if (k in excluded) continue
                val entry = bucket.optJSONObject(k) ?: continue
                val t = entry.optString("t", "")
                if (t in setOf("b", "i", "l", "f", "s", "ss") && entry.has("v")) {
                    validBucket.put(k, entry)
                    totalKeys++
                }
            }
            if (validBucket.length() > 0) {
                parsed[prefName] = validBucket
                labels.add("$label (${validBucket.length()})")
            }
        }
        require(totalKeys > 0) { "Backup file contains no restorable settings." }
        val createdAt = root.optString("createdAt", "Unknown date")
        val summary = "Created: $createdAt\n" + labels.joinToString("\n") { "• $it" }
        return ParsedBackup(createdAt, parsed, summary, totalKeys)
    }

    fun applyBackup(context: Context, backup: ParsedBackup): Boolean {
        var allOk = true
        for ((prefName, bucket) in backup.groups) {
            val sp: SharedPreferences = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val ed = sp.edit()
            val bKeys = bucket.keys()
            while (bKeys.hasNext()) {
                val k = bKeys.next()
                val entry = bucket.optJSONObject(k) ?: continue
                when (entry.optString("t", "")) {
                    "b" -> ed.putBoolean(k, entry.optBoolean("v"))
                    "i" -> ed.putInt(k, entry.optInt("v"))
                    "l" -> ed.putLong(k, entry.optLong("v"))
                    "f" -> ed.putFloat(k, entry.optDouble("v").toFloat())
                    "s" -> ed.putString(k, entry.optString("v"))
                    "ss" -> {
                        val arr = entry.optJSONArray("v") ?: JSONArray()
                        val set = linkedSetOf<String>()
                        for (idx in 0 until arr.length()) {
                            arr.optString(idx, null)?.let { set.add(it) }
                        }
                        ed.putStringSet(k, set)
                    }
                }
            }
            // If backup had custom mode without portable image file, fall back cleanly to palette mode.
            if (prefName == "rog_ui" && bucket.optJSONObject("backdrop_mode")?.optString("v") == "custom") {
                ed.putString("backdrop_mode", "palette")
            }
            if (!ed.commit()) allOk = false
        }
        return allOk
    }
}
