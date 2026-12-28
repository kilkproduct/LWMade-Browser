package com.lwmade.browser.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Metadata for one user-added filter list. [sourceUrl] is empty for lists
 * imported from a local file. The raw list text is stored next to this
 * metadata so the engine can re-parse it at startup without network access.
 */
data class StoredFilterList(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val enabled: Boolean = true,
    val updatedAtEpochMs: Long = 0,
    /** Human-readable summary produced after the last successful parse, e.g. "12,345 rules". */
    val lastParseSummary: String = "",
)

data class EnabledListText(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val text: String,
)

/**
 * File-backed store for filter lists (`files/filter-lists/`).
 *
 * Privacy rule (spec §6): lists are never downloaded without an explicit
 * user action. This class only persists what the UI already fetched after
 * the user tapped "Add"; the network fetch itself lives in the UI layer
 * and shows the source URL before confirming.
 */
class FilterListStore(context: Context) {
    private val dir: File = File(context.applicationContext.filesDir, "filter-lists").apply { mkdirs() }
    private val metadataFile = File(dir, "lists.json")

    suspend fun lists(): List<StoredFilterList> = withContext(Dispatchers.IO) { readMetadata() }

    suspend fun listText(id: String): String? = withContext(Dispatchers.IO) {
        val safeId = sanitizeId(id)
        File(dir, "$safeId.txt").takeIf { it.exists() }?.readText()
    }

    /** Persists text for a new or existing list and returns its metadata. */
    suspend fun saveList(
        title: String,
        sourceUrl: String,
        text: String,
        existingId: String? = null,
        parseSummary: String = "",
    ): StoredFilterList = withContext(Dispatchers.IO) {
        val id = existingId?.let { sanitizeId(it) } ?: sanitizeId(UUID.randomUUID().toString())
        File(dir, "$id.txt").writeText(text)
        val entry = StoredFilterList(
            id = id,
            title = title,
            sourceUrl = sourceUrl,
            enabled = true,
            updatedAtEpochMs = System.currentTimeMillis(),
            lastParseSummary = parseSummary,
        )
        val all = readMetadata().filter { it.id != id } + entry
        writeMetadata(all)
        entry
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.IO) {
            writeMetadata(readMetadata().map { if (it.id == id) it.copy(enabled = enabled) else it })
        }
    }

    suspend fun remove(id: String) {
        withContext(Dispatchers.IO) {
            File(dir, "${sanitizeId(id)}.txt").delete()
            writeMetadata(readMetadata().filter { it.id != id })
        }
    }

    /**
     * Enabled lists with their metadata, ready for the Rust engine. The
     * metadata (title/URL) lets the caller classify each list (ads vs
     * trackers vs other) before loading; see `ListClassifier`.
     */
    suspend fun enabledListsWithText(): List<EnabledListText> = withContext(Dispatchers.IO) {
        readMetadata().filter { it.enabled }.mapNotNull { meta ->
            val text = File(dir, "${sanitizeId(meta.id)}.txt").takeIf { it.exists() }?.readText()
            text?.let {
                EnabledListText(id = meta.id, title = meta.title, sourceUrl = meta.sourceUrl, text = it)
            }
        }
    }

    /** Ordered texts of all enabled lists, ready for the Rust engine. */
    suspend fun enabledListTexts(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        readMetadata().filter { it.enabled }.mapNotNull { meta ->
            val text = File(dir, "${sanitizeId(meta.id)}.txt").takeIf { it.exists() }?.readText()
            text?.let { meta.id to it }
        }
    }

    private fun readMetadata(): List<StoredFilterList> {
        if (!metadataFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(metadataFile.readText())
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                StoredFilterList(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    sourceUrl = o.optString("sourceUrl"),
                    enabled = o.optBoolean("enabled", true),
                    updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0),
                    lastParseSummary = o.optString("lastParseSummary"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeMetadata(lists: List<StoredFilterList>) {
        val array = JSONArray()
        lists.forEach { list ->
            array.put(
                JSONObject()
                    .put("id", list.id)
                    .put("title", list.title)
                    .put("sourceUrl", list.sourceUrl)
                    .put("enabled", list.enabled)
                    .put("updatedAtEpochMs", list.updatedAtEpochMs)
                    .put("lastParseSummary", list.lastParseSummary),
            )
        }
        metadataFile.writeText(array.toString())
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { UUID.randomUUID().toString() }

    companion object {
        /** Well-known community lists offered as one-tap suggestions (never auto-added). */
        val SUGGESTED_LISTS: List<Pair<String, String>> = listOf(
            "EasyList" to "https://easylist.to/easylist/easylist.txt",
            "EasyPrivacy" to "https://easylist.to/easylist/easyprivacy.txt",
            "Fanboy's Annoyances" to "https://easylist.to/easylist/fanboy-annoyances.txt",
            "Peter Lowe's Ad server list" to "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext",
        )
    }
}
