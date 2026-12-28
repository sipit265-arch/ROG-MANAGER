package com.kynos88.rog

// Pure storage rules for the FPS session history. No Android or org.json imports, so tests run on a plain JVM
// (tests/fps/FpsCoreAudit.kt) with an in-memory TextStore. FpsHistory (FpsSession.kt) plugs SharedPreferences in.

/** Minimal key/value text storage. Android: SharedPreferences. Tests: in-memory fake. */
interface TextStore {
    /** Returns the stored text, or null when the key is absent. May throw if storage is unavailable. */
    fun get(key: String): String?

    /** true only when the value is durably committed. */
    fun put(key: String, value: String): Boolean
}

/**
 * Newest-first history with at most [max] records.
 *
 * Corruption rules:
 * - The primary value that cannot be parsed is copied to a free backup slot BEFORE anything is written over it.
 * - A backup slot is never overwritten. An identical corrupt text already in a slot is not copied again.
 * - If no backup slot is free, the operation is refused and the primary value stays untouched.
 * - delete() on corrupt data never writes the primary value and returns false; the user is told nothing was removed.
 * - A failed commit returns false, so callers never report success for data that was not stored.
 */
class FpsHistoryStore<T>(
    private val store: TextStore,
    private val parse: (String) -> List<T>?,
    private val serialize: (List<T>) -> String,
    private val idOf: (T) -> Long,
    private val max: Int = 7,
    private val key: String = "fps_history_records_v1",
    private val backupPrefix: String = "fps_history_corrupt_backup_v1_",
    private val backupSlots: Int = 20
) {
    companion object {
        // One lock for ALL instances: FpsHistory creates a new store per call, so a per-instance lock would protect nothing.
        // Every read-modify-write (load, backup, write) happens inside this lock, so concurrent callers cannot lose updates.
        private val LOCK = Any()
    }

    /** Null when the stored value is corrupt; empty when nothing is stored. */
    fun load(): List<T>? = synchronized(LOCK) {
        val raw = store.get(key) ?: return@synchronized emptyList()
        parse(raw)
    }

    /** Copies a corrupt primary value into a backup slot. True when the raw text is safely kept (or nothing to keep). */
    fun preserveCorrupt(): Boolean = synchronized(LOCK) {
        val raw = store.get(key) ?: return@synchronized true
        for (i in 1..backupSlots) {
            if (store.get(backupKey(i)) == raw) return@synchronized true
        }
        for (i in 1..backupSlots) {
            if (store.get(backupKey(i)) == null) return@synchronized store.put(backupKey(i), raw)
        }
        false
    }

    /** Inserts at the front and keeps at most [max] records. Refuses to overwrite corrupt data it cannot back up. */
    fun insertFirst(record: T): Boolean = synchronized(LOCK) {
        val old = load()
        if (old == null && !preserveCorrupt()) return@synchronized false
        val kept = (old ?: emptyList()).take(max - 1)
        store.put(key, serialize(listOf(record) + kept))
    }

    /** Removes records whose id matches. On corrupt data it only preserves the raw text and returns false. */
    fun delete(id: Long): Boolean = synchronized(LOCK) {
        val old = load()
        if (old == null) {
            preserveCorrupt()
            return@synchronized false
        }
        store.put(key, serialize(old.filter { idOf(it) != id }))
    }

    private fun backupKey(i: Int) = "$backupPrefix$i"
}
