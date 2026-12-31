package com.lwmade.browser.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * SQLite database for bookmarks, history and download metadata.
 *
 * Hand-written `SQLiteOpenHelper` (no Room/codegen) keeps the dependency
 * surface minimal and the SQL auditable; see ADR-0004. All access goes
 * through the repositories in this module, which dispatch to `Dispatchers.IO`.
 *
 * Privacy notes:
 * - The database lives in the app-private directory and the app sets
 *   `allowBackup="false"`, so browsing data is not uploaded to cloud backup.
 * - Private-tab visits are never inserted (enforced in the browser layer).
 */
class BrowserDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_visited_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                visited_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_history_visited_at ON history(visited_at DESC)")
        db.execSQL("CREATE INDEX idx_history_url ON history(url)")
        db.execSQL(
            """
            CREATE TABLE downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                file_name TEXT NOT NULL,
                mime_type TEXT,
                total_bytes INTEGER NOT NULL DEFAULT -1,
                downloaded_bytes INTEGER NOT NULL DEFAULT -1,
                status TEXT NOT NULL,
                local_uri TEXT,
                started_at INTEGER NOT NULL,
                manager_id INTEGER NOT NULL DEFAULT -1
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the first shipped schema. Future migrations must be additive
        // and non-destructive; never DROP user data here. When v2 lands, its
        // CREATE TABLE IF NOT EXISTS / ALTER statements go in this branch.
        if (oldVersion < 2) {
            // No v2 schema exists yet.
        }
    }

    // ---- Bookmarks -------------------------------------------------------

    fun insertBookmark(bookmark: Bookmark): Long {
        val values = ContentValues().apply {
            put("url", bookmark.url)
            put("title", bookmark.title)
            put("created_at", bookmark.createdAtEpochMs)
            put("last_visited_at", bookmark.lastVisitedAtEpochMs)
        }
        return writableDatabase.insertWithOnConflict(
            "bookmarks", null, values, SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun deleteBookmark(id: Long): Int =
        writableDatabase.delete("bookmarks", "id = ?", arrayOf(id.toString()))

    /**
     * Renames a bookmark. Throws [android.database.sqlite.SQLiteConstraintException]
     * if [url] is already bookmarked under another row (the URL column is UNIQUE).
     */
    fun updateBookmark(id: Long, title: String, url: String): Int {
        val values = ContentValues().apply {
            put("title", title)
            put("url", url)
        }
        return writableDatabase.update("bookmarks", values, "id = ?", arrayOf(id.toString()))
    }

    fun deleteBookmarkByUrl(url: String): Int =
        writableDatabase.delete("bookmarks", "url = ?", arrayOf(url))

    fun bookmarkByUrl(url: String): Bookmark? {
        readableDatabase.query(
            "bookmarks", null, "url = ?", arrayOf(url), null, null, "created_at DESC", "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return Bookmark(
                id = cursor.getLong(0),
                url = cursor.getString(1),
                title = cursor.getString(2),
                createdAtEpochMs = cursor.getLong(3),
                lastVisitedAtEpochMs = if (cursor.isNull(4)) null else cursor.getLong(4),
            )
        }
    }

    fun allBookmarks(): List<Bookmark> {
        val result = mutableListOf<Bookmark>()
        readableDatabase.query("bookmarks", null, null, null, null, null, "created_at DESC")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    result += Bookmark(
                        id = cursor.getLong(0),
                        url = cursor.getString(1),
                        title = cursor.getString(2),
                        createdAtEpochMs = cursor.getLong(3),
                        lastVisitedAtEpochMs = if (cursor.isNull(4)) null else cursor.getLong(4),
                    )
                }
            }
        return result
    }

    // ---- History ---------------------------------------------------------

    fun insertHistory(entry: HistoryEntry): Long {
        val values = ContentValues().apply {
            put("url", entry.url)
            put("title", entry.title)
            put("visited_at", entry.visitedAtEpochMs)
        }
        return writableDatabase.insert("history", null, values)
    }

    fun recentHistory(limit: Int, offset: Int = 0): List<HistoryEntry> {
        val result = mutableListOf<HistoryEntry>()
        readableDatabase.query(
            "history", null, null, null, null, null, "visited_at DESC", "$limit OFFSET $offset",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += HistoryEntry(
                    id = cursor.getLong(0),
                    url = cursor.getString(1),
                    title = cursor.getString(2),
                    visitedAtEpochMs = cursor.getLong(3),
                )
            }
        }
        return result
    }

    fun searchHistory(query: String, limit: Int = 200): List<HistoryEntry> {
        val pattern = "%${query.replace("%", "\\%").replace("_", "\\_")}%"
        val result = mutableListOf<HistoryEntry>()
        readableDatabase.query(
            "history", null, "(title LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\')",
            arrayOf(pattern, pattern), null, null, "visited_at DESC", limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += HistoryEntry(
                    id = cursor.getLong(0),
                    url = cursor.getString(1),
                    title = cursor.getString(2),
                    visitedAtEpochMs = cursor.getLong(3),
                )
            }
        }
        return result
    }

    fun deleteHistoryEntry(id: Long): Int =
        writableDatabase.delete("history", "id = ?", arrayOf(id.toString()))

    fun clearHistory(): Int = writableDatabase.delete("history", null, null)

    fun historyCount(): Long =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM history", null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }

    /** Keeps storage bounded on low-end devices: drops the oldest rows beyond [maxEntries]. */
    fun trimHistory(maxEntries: Int) {
        writableDatabase.execSQL(
            "DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY visited_at DESC LIMIT ?)",
            arrayOf(maxEntries.toString()),
        )
    }

    // ---- Downloads -------------------------------------------------------

    fun insertDownload(record: DownloadRecord): Long {
        val values = downloadValues(record)
        return writableDatabase.insert("downloads", null, values)
    }

    fun updateDownload(record: DownloadRecord) {
        writableDatabase.update(
            "downloads", downloadValues(record), "id = ?", arrayOf(record.id.toString()),
        )
    }

    fun deleteDownload(id: Long): Int =
        writableDatabase.delete("downloads", "id = ?", arrayOf(id.toString()))

    fun clearDownloads(): Int = writableDatabase.delete("downloads", null, null)

    fun allDownloads(): List<DownloadRecord> {
        val result = mutableListOf<DownloadRecord>()
        readableDatabase.query("downloads", null, null, null, null, null, "started_at DESC")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    result += cursorToDownload(cursor)
                }
            }
        return result
    }

    private fun downloadValues(record: DownloadRecord) = ContentValues().apply {
        put("url", record.url)
        put("file_name", record.fileName)
        put("mime_type", record.mimeType)
        put("total_bytes", record.totalBytes)
        put("downloaded_bytes", record.downloadedBytes)
        put("status", record.status.name)
        put("local_uri", record.localUri)
        put("started_at", record.startedAtEpochMs)
        put("manager_id", record.managerId)
    }

    private fun cursorToDownload(c: android.database.Cursor) = DownloadRecord(
        id = c.getLong(0),
        url = c.getString(1),
        fileName = c.getString(2),
        mimeType = if (c.isNull(3)) null else c.getString(3),
        totalBytes = c.getLong(4),
        downloadedBytes = c.getLong(5),
        status = runCatching { DownloadStatus.valueOf(c.getString(6)) }.getOrElse { DownloadStatus.UNKNOWN },
        localUri = if (c.isNull(7)) null else c.getString(7),
        startedAtEpochMs = c.getLong(8),
        managerId = c.getLong(9),
    )

    companion object {
        const val DATABASE_NAME = "lwmade_browser.db"
        const val DATABASE_VERSION = 1
        /** Upper bound for retained history rows (oldest are trimmed first). */
        const val MAX_HISTORY_ENTRIES = 10_000
    }
}
