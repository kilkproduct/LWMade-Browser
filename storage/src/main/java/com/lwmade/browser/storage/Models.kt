package com.lwmade.browser.storage

/** A user-saved bookmark. Stored in SQLite (`bookmarks` table). */
data class Bookmark(
    val id: Long = 0,
    val url: String,
    val title: String,
    val createdAtEpochMs: Long,
    val lastVisitedAtEpochMs: Long? = null,
)

/** One visited page. Private-tab visits are never written (enforced by callers). */
data class HistoryEntry(
    val id: Long = 0,
    val url: String,
    val title: String,
    val visitedAtEpochMs: Long,
)

/** Lifecycle of a download tracked through Android's DownloadManager. */
enum class DownloadStatus {
    PENDING, RUNNING, PAUSED, SUCCESSFUL, FAILED, UNKNOWN,
}

/** Metadata for a download. Bytes live in public Downloads via DownloadManager. */
data class DownloadRecord(
    val id: Long = 0,
    /** System DownloadManager id (-1 until enqueued / for legacy rows). */
    val managerId: Long = -1,
    val url: String,
    val fileName: String,
    val mimeType: String? = null,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = -1,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val localUri: String? = null,
    val startedAtEpochMs: Long = 0,
)
