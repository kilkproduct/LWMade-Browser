package com.lwmade.browser.extensions

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * JSON-valued backing store for an extension's `chrome.storage.local`.
 *
 * uBO persists arbitrary JSON (settings objects, compiled filter state), so
 * unlike [ExtensionStorage] (string values for the legacy dispatcher) this
 * store keeps whole JSON values. Same guarantees: isolated inside the
 * extension's own `storage/` directory, atomic temp-file+rename writes so a
 * kill mid-write cannot corrupt it, all access synchronized.
 *
 * Large values are spilled to their own files. uBO caches compiled filter
 * lists that run to a few megabytes. Keeping them in the main file meant the
 * whole store was rewritten on every `set`, so those caches were dropped and
 * uBO recompiled its lists on every cold start while its background page was
 * busy. A value whose JSON text exceeds [SPILL_CHARS] is written to
 * `storage/blobs/<sha256(key)>.json`, and the main file keeps a
 * `{"__lwmadeBlob": "<hash>"}` marker in its place. Reads, snapshots, byte
 * counts and change sets always return the real value, never the marker.
 *
 * The parsed main store is cached in memory (reloaded only when the file changes
 * underneath us). Mutations return a `chrome.storage` style change set (only the
 * affected keys), so the host does not need whole-store snapshots to fire
 * `storage.onChanged`.
 */
class ExtensionJsonStorage(private val extensionDir: File) {

    private val storageDir: File = File(extensionDir, "storage").apply { mkdirs() }
    private val dataFile: File = File(storageDir, "chrome-storage.json")
    private val blobDir: File = File(storageDir, "blobs").apply { mkdirs() }

    private var cache: JSONObject? = null
    private var loadedModifiedMs: Long = -1L
    private var loadedLength: Long = -1L

    /** A snapshot copy of every stored key/value, with spilled values resolved. */
    @Synchronized
    fun snapshot(): JSONObject = resolved(loadLocked(), null)

    /** `chrome.storage.local.get` for [keyArg]; returned values are copies. */
    @Synchronized
    fun get(keyArg: Any?): JSONObject =
        ChromeStorageArea.get(resolved(loadLocked(), keysFor(keyArg)), keyArg)

    @Synchronized
    fun getBytesInUse(keys: List<String>?): Long =
        ChromeStorageArea.getBytesInUse(resolved(loadLocked(), keys), keys)

    /**
     * Merges [items] into the store.
     * @return change set (`key -> {oldValue, newValue}`) for affected keys.
     */
    @Synchronized
    fun setAll(items: JSONObject): JSONObject {
        val obj = loadLocked()
        val changes = JSONObject()
        var changed = false
        val spilledReplaced = mutableListOf<String>()
        items.keys().forEach { key ->
            val newValue = items.opt(key)
            val oldValue = if (obj.has(key)) readValue(obj.opt(key)) else null
            if (putChange(changes, key, oldValue, newValue)) {
                changed = true
                val before = obj.opt(key)
                obj.put(key, toStored(key, newValue))
                if (isBlobRef(before) && !isBlobRef(obj.opt(key))) spilledReplaced.add(key)
            }
        }
        if (changed) writeAll(obj)
        // Delete the old spilled file only after the main file no longer refers to it.
        spilledReplaced.forEach { deleteBlobFor(it) }
        return changes
    }

    /**
     * Removes [keys] from the store.
     * @return change set for the keys that actually existed.
     */
    @Synchronized
    fun removeKeys(keys: List<String>): JSONObject {
        val obj = loadLocked()
        val changes = JSONObject()
        val spilledRemoved = mutableListOf<String>()
        var changed = false
        keys.forEach { key ->
            if (!obj.has(key)) return@forEach
            putChange(changes, key, readValue(obj.opt(key)), null)
            if (isBlobRef(obj.opt(key))) spilledRemoved.add(key)
            obj.remove(key)
            changed = true
        }
        if (changed) writeAll(obj)
        // Delete spilled files only after the main file no longer refers to them.
        spilledRemoved.forEach { deleteBlobFor(it) }
        return changes
    }

    /** Clears the store. @return change set covering every removed key. */
    @Synchronized
    fun clearAll(): JSONObject {
        val obj = loadLocked()
        val changes = JSONObject()
        obj.keys().forEach { key -> putChange(changes, key, readValue(obj.opt(key)), null) }
        if (obj.length() == 0) return changes
        val fresh = JSONObject()
        cache = fresh
        writeAll(fresh)
        blobDir.listFiles()?.forEach { it.delete() }
        return changes
    }

    // -- Spilling -------------------------------------------------------------

    /** Returns the stored form of [value]: the value itself, or a blob marker when it is large. */
    private fun toStored(key: String, value: Any?): Any? {
        if (value !is JSONObject && value !is JSONArray) return value
        val text = value.toString()
        if (text.length <= SPILL_CHARS) return value
        writeAtomically(blobFileFor(key), text)
        return JSONObject().put(BLOB_KEY, sha256Hex(key))
    }

    /** Resolves a stored entry to its real value. A missing or unreadable blob reads as absent. */
    private fun readValue(stored: Any?): Any? {
        if (!isBlobRef(stored)) return stored
        val name = (stored as JSONObject).optString(BLOB_KEY)
        if (!HASH_NAME.matches(name)) return null
        val file = File(blobDir, "$name.json")
        if (!file.isFile) return null
        return runCatching { JSONTokener(file.readText()).nextValue() }.getOrNull()
    }

    private fun isBlobRef(value: Any?): Boolean =
        value is JSONObject && value.length() == 1 && value.has(BLOB_KEY)

    private fun blobFileFor(key: String): File = File(blobDir, sha256Hex(key) + ".json")

    private fun deleteBlobFor(key: String) {
        blobFileFor(key).delete()
    }

    /** A copy of [stored] for [keys] (or all keys) with every spilled value resolved. */
    private fun resolved(stored: JSONObject, keys: Collection<String>?): JSONObject {
        val out = JSONObject()
        val wanted = keys ?: stored.keys().asSequence().toList()
        for (key in wanted) {
            if (!stored.has(key)) continue
            val value = readValue(stored.opt(key)) ?: continue
            out.put(key, value)
        }
        return out
    }

    /** The keys a `get` argument names, or null for "everything". */
    private fun keysFor(keyArg: Any?): Collection<String>? = when (keyArg) {
        is String -> listOf(keyArg)
        is JSONArray -> (0 until keyArg.length()).map { keyArg.optString(it) }
        is JSONObject -> keyArg.keys().asSequence().toList()
        else -> null
    }

    // -- Change sets and IO ----------------------------------------------------

    private fun putChange(changes: JSONObject, key: String, oldValue: Any?, newValue: Any?): Boolean {
        if (oldValue === newValue) return false
        if (oldValue?.toString() == newValue?.toString()) return false
        val change = JSONObject()
        if (oldValue != null) change.put("oldValue", oldValue)
        if (newValue != null) change.put("newValue", newValue)
        changes.put(key, change)
        return true
    }

    private fun loadLocked(): JSONObject {
        val exists = dataFile.exists()
        val modified = if (exists) dataFile.lastModified() else 0L
        val length = if (exists) dataFile.length() else 0L
        val current = cache
        if (current != null && modified == loadedModifiedMs && length == loadedLength) {
            return current
        }
        val loaded = if (exists) {
            runCatching { JSONObject(dataFile.readText()) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }
        cache = loaded
        loadedModifiedMs = modified
        loadedLength = length
        return loaded
    }

    private fun writeAll(obj: JSONObject) {
        writeAtomically(dataFile, obj.toString())
        loadedModifiedMs = dataFile.lastModified()
        loadedLength = dataFile.length()
    }

    /** Temp-file write followed by rename, so a crash leaves either the old or the new file. */
    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        try {
            Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** Values whose JSON text is longer than this are stored in their own file. */
        const val SPILL_CHARS = 64 * 1024
        private const val BLOB_KEY = "__lwmadeBlob"
        private val HASH_NAME = Regex("[0-9a-f]{64}")

        private fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
