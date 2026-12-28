package com.lwmade.browser.extensions

import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JSON-valued backing store for an extension's `chrome.storage.local`.
 *
 * uBO persists arbitrary JSON (settings objects, compiled filter state), so
 * unlike [ExtensionStorage] (string values for the legacy dispatcher) this
 * store keeps whole JSON values. Same guarantees: isolated inside the
 * extension's own `storage/` directory, atomic temp-file+rename writes so a
 * kill mid-write cannot corrupt it, all access synchronized.
 *
 * The parsed store is cached in memory (reloaded only when the backing file
 * changes underneath us). uBO writes multi-megabyte compiled-list values at
 * boot; re-reading/re-parsing/cloning the whole file per operation made
 * startup pathologically slow. Mutations return a `chrome.storage` style
 * change set (only the affected keys) so the host does not need whole-store
 * before/after snapshots to fire `storage.onChanged`.
 */
class ExtensionJsonStorage(private val extensionDir: File) {

    private val storageDir: File = File(extensionDir, "storage").apply { mkdirs() }
    private val dataFile: File = File(storageDir, "chrome-storage.json")

    private var cache: JSONObject? = null
    private var loadedModifiedMs: Long = -1L
    private var loadedLength: Long = -1L

    /** A snapshot copy of every stored key/value. */
    @Synchronized
    fun snapshot(): JSONObject = JSONObject(loadLocked().toString())

    /** `chrome.storage.local.get` for [keyArg]; returned values are copies. */
    @Synchronized
    fun get(keyArg: Any?): JSONObject {
        if (keyArg == null) return JSONObject(loadLocked().toString())
        return JSONObject(ChromeStorageArea.get(loadLocked(), keyArg).toString())
    }

    @Synchronized
    fun getBytesInUse(keys: List<String>?): Long =
        ChromeStorageArea.getBytesInUse(loadLocked(), keys)

    /**
     * Merges [items] into the store.
     * @return change set (`key -> {oldValue, newValue}`) for affected keys.
     */
    @Synchronized
    fun setAll(items: JSONObject): JSONObject {
        val obj = loadLocked()
        val changes = JSONObject()
        var changed = false
        items.keys().forEach { key ->
            val newValue = items.opt(key)
            val oldValue = if (obj.has(key)) obj.opt(key) else null
            if (putChange(changes, key, oldValue, newValue)) changed = true
            obj.put(key, newValue)
        }
        if (changed) writeAll(obj)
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
        var changed = false
        keys.forEach { key ->
            if (!obj.has(key)) return@forEach
            putChange(changes, key, obj.opt(key), null)
            obj.remove(key)
            changed = true
        }
        if (changed) writeAll(obj)
        return changes
    }

    /** Clears the store. @return change set covering every removed key. */
    @Synchronized
    fun clearAll(): JSONObject {
        val obj = loadLocked()
        val changes = JSONObject()
        obj.keys().forEach { key -> putChange(changes, key, obj.opt(key), null) }
        if (obj.length() == 0) return changes
        val fresh = JSONObject()
        cache = fresh
        writeAll(fresh)
        return changes
    }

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
        val tmp = File(storageDir, "chrome-storage.json.tmp")
        tmp.writeText(obj.toString())
        try {
            Files.move(
                tmp.toPath(), dataFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        loadedModifiedMs = dataFile.lastModified()
        loadedLength = dataFile.length()
    }
}
