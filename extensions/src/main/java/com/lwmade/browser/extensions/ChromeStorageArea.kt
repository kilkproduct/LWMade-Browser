package com.lwmade.browser.extensions

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure `chrome.storage.local` semantics over a JSON object store — the parts
 * of the spec uBO actually relies on:
 *
 * - `get(null)` → everything; `get("k")` → `{k}` if present;
 *   `get(["a","b"])` → present subset; `get({k: default})` → defaults
 *   overridden by stored values.
 * - `getBytesInUse` → UTF-8 length of keys + serialized values.
 *
 * Kept free of Android APIs so the semantics are unit-testable.
 */
object ChromeStorageArea {

    const val QUOTA_BYTES = 10 * 1024 * 1024

    /** Computes the `get` result for [keyArg] (null, String, JSONArray, or defaults JSONObject). */
    fun get(store: JSONObject, keyArg: Any?): JSONObject {
        return when (keyArg) {
            null -> JSONObject(store.toString())
            is String -> JSONObject().also { out ->
                if (store.has(keyArg)) out.put(keyArg, store.opt(keyArg))
            }
            is JSONArray -> JSONObject().also { out ->
                for (i in 0 until keyArg.length()) {
                    val key = keyArg.optString(i)
                    if (key.isNotEmpty() && store.has(key)) out.put(key, store.opt(key))
                }
            }
            is JSONObject -> JSONObject(keyArg.toString()).also { out ->
                store.keys().forEach { key -> out.put(key, store.opt(key)) }
            }
            else -> JSONObject(store.toString())
        }
    }

    /** Parses a remove() argument (String or JSONArray) into keys. */
    fun removeKeys(keyArg: Any?): List<String> = when (keyArg) {
        is String -> listOf(keyArg)
        is JSONArray -> (0 until keyArg.length()).map { keyArg.optString(it) }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    /** Bytes in use for [keys] (null = all keys), as Chrome counts them: key + JSON value. */
    fun getBytesInUse(store: JSONObject, keys: List<String>?): Long {
        val wanted = keys ?: store.keys().asSequence().toList()
        var total = 0L
        for (key in wanted) {
            if (!store.has(key)) continue
            total += key.toByteArray(Charsets.UTF_8).size
            total += valueSize(store.opt(key))
        }
        return total
    }

    private fun valueSize(value: Any?): Long = when (value) {
        null -> 4L // "null"
        is String -> value.toByteArray(Charsets.UTF_8).size.toLong() + 2L // quotes
        is Number, is Boolean -> value.toString().length.toLong()
        is JSONObject, is JSONArray -> value.toString().toByteArray(Charsets.UTF_8).size.toLong()
        else -> value.toString().toByteArray(Charsets.UTF_8).size.toLong()
    }
}
