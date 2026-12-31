package com.lwmade.browser.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bookmark persistence. Implementations must be safe to call from any thread. */
interface BookmarkRepository {
    suspend fun all(): List<Bookmark>
    suspend fun byUrl(url: String): Bookmark?
    /** Inserts or replaces (by URL). Returns the row id. */
    suspend fun upsert(bookmark: Bookmark): Long
    suspend fun delete(id: Long)
    /** Updates title and URL. Returns false if no row has this id. Throws on a duplicate URL. */
    suspend fun update(bookmark: Bookmark): Boolean
    suspend fun deleteByUrl(url: String)
    suspend fun isBookmarked(url: String): Boolean
}

interface HistoryRepository {
    suspend fun recent(limit: Int = 100, offset: Int = 0): List<HistoryEntry>
    suspend fun search(query: String, limit: Int = 200): List<HistoryEntry>
    suspend fun add(entry: HistoryEntry)
    suspend fun delete(id: Long)
    suspend fun clearAll()
    suspend fun count(): Long
}

interface DownloadRepository {
    suspend fun all(): List<DownloadRecord>
    suspend fun insert(record: DownloadRecord): Long
    suspend fun update(record: DownloadRecord)
    suspend fun delete(id: Long)
    suspend fun clearAll()
}

class SqliteBookmarkRepository(private val db: BrowserDatabase) : BookmarkRepository {
    override suspend fun all(): List<Bookmark> = withContext(Dispatchers.IO) { db.allBookmarks() }

    override suspend fun byUrl(url: String): Bookmark? =
        withContext(Dispatchers.IO) { db.bookmarkByUrl(url) }

    override suspend fun upsert(bookmark: Bookmark): Long =
        withContext(Dispatchers.IO) { db.insertBookmark(bookmark) }

    override suspend fun delete(id: Long) {
        withContext(Dispatchers.IO) { db.deleteBookmark(id) }
    }

    override suspend fun update(bookmark: Bookmark): Boolean =
        withContext(Dispatchers.IO) { db.updateBookmark(bookmark.id, bookmark.title, bookmark.url) > 0 }

    override suspend fun deleteByUrl(url: String) {
        withContext(Dispatchers.IO) { db.deleteBookmarkByUrl(url) }
    }

    override suspend fun isBookmarked(url: String): Boolean = byUrl(url) != null
}

class SqliteHistoryRepository(private val db: BrowserDatabase) : HistoryRepository {
    override suspend fun recent(limit: Int, offset: Int): List<HistoryEntry> =
        withContext(Dispatchers.IO) { db.recentHistory(limit, offset) }

    override suspend fun search(query: String, limit: Int): List<HistoryEntry> =
        withContext(Dispatchers.IO) { db.searchHistory(query, limit) }

    override suspend fun add(entry: HistoryEntry) {
        withContext(Dispatchers.IO) {
            db.insertHistory(entry)
            db.trimHistory(BrowserDatabase.MAX_HISTORY_ENTRIES)
        }
    }

    override suspend fun delete(id: Long) {
        withContext(Dispatchers.IO) { db.deleteHistoryEntry(id) }
    }

    override suspend fun clearAll() {
        withContext(Dispatchers.IO) { db.clearHistory() }
    }

    override suspend fun count(): Long = withContext(Dispatchers.IO) { db.historyCount() }
}

class SqliteDownloadRepository(private val db: BrowserDatabase) : DownloadRepository {
    override suspend fun all(): List<DownloadRecord> =
        withContext(Dispatchers.IO) { db.allDownloads() }

    override suspend fun insert(record: DownloadRecord): Long =
        withContext(Dispatchers.IO) { db.insertDownload(record) }

    override suspend fun update(record: DownloadRecord) {
        withContext(Dispatchers.IO) { db.updateDownload(record) }
    }

    override suspend fun delete(id: Long) {
        withContext(Dispatchers.IO) { db.deleteDownload(id) }
    }

    override suspend fun clearAll() {
        withContext(Dispatchers.IO) { db.clearDownloads() }
    }
}
