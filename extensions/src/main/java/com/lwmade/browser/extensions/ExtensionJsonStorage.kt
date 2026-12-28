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
 */
class ExtensionJsonStorage(private val extensionDir: File) {

    private val storageDir: File = File(extensionDir, "storage").apply { mkdirs() }
    private val dataFile: File = File(storageDir, "chrome-storage.json")

    /** A snapshot copy of every stored key/value. */
    @Synchronized
    fun snapshot(): JSONObject = JSONObject(readAll().toString())

    @Synchronized
    fun setAll(items: JSONObject) {
        val obj = readAll()
        items.keys().forEach { key -> obj.put(key, items.opt(key)) }
        writeAll(obj)
    }

    @Synchronized
    fun removeKeys(keys: List<String>) {
        val obj = readAll()
        var changed = false
        keys.forEach { key ->
            if (obj.has(key)) {
                obj.remove(key)
                changed = true
            }
        }
        if (changed) writeAll(obj)
    }

    @Synchronized
    fun clearAll() {
        writeAll(JSONObject())
    }

    private fun readAll(): JSONObject {
        if (!dataFile.exists()) return JSONObject()
        return runCatching { JSONObject(dataFile.readText()) }.getOrElse { JSONObject() }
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
    }
}
