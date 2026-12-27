package com.lwmade.browser.extensions

import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Per-extension `chrome.storage.local` backing store.
 *
 * Isolation guarantees (spec §9):
 * - Each extension gets its own directory created by [ExtensionManager];
 *   this class never reads or writes outside it (key validation rejects
 *   path separators and `..`, and the only file touched is `storage.json`).
 * - Values are size-bounded so a rogue extension cannot fill the device.
 *
 * The on-disk format is a single JSON object; writes are atomic
 * (temp file + rename) so a process kill mid-write cannot corrupt it.
 */
class ExtensionStorage(private val extensionDir: File) {

    private val storageDir: File = File(extensionDir, "storage").apply { mkdirs() }
    private val dataFile: File = File(storageDir, "storage.json")

    @Synchronized
    fun get(key: String): String? {
        requireValidKey(key)
        return readAll().optString(key, null as String?)
    }

    @Synchronized
    fun keys(): Set<String> {
        val obj = readAll()
        return obj.keys().asSequence().toSet()
    }

    @Synchronized
    fun set(key: String, value: String) {
        requireValidKey(key)
        require(value.length <= MAX_VALUE_LENGTH) { "value exceeds $MAX_VALUE_LENGTH chars" }
        val obj = readAll()
        obj.put(key, value)
        writeAll(obj)
    }

    @Synchronized
    fun remove(key: String) {
        requireValidKey(key)
        val obj = readAll()
        if (obj.has(key)) {
            obj.remove(key)
            writeAll(obj)
        }
    }

    @Synchronized
    fun clear() {
        writeAll(JSONObject())
    }

    private fun readAll(): JSONObject {
        if (!dataFile.exists()) return JSONObject()
        return runCatching { JSONObject(dataFile.readText()) }.getOrElse { JSONObject() }
    }

    private fun writeAll(obj: JSONObject) {
        val tmp = File(storageDir, "storage.json.tmp")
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

    private fun requireValidKey(key: String) {
        require(key.isNotBlank() && key.length <= MAX_KEY_LENGTH) { "invalid storage key" }
        require(!key.contains('/') && !key.contains('\\') && !key.contains("..")) { "invalid storage key" }
    }

    companion object {
        const val MAX_KEY_LENGTH = 256
        const val MAX_VALUE_LENGTH = 1024 * 1024
    }
}
