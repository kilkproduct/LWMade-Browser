package com.lwmade.browser.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import com.lwmade.browser.privacy.UrlUtils
import com.lwmade.browser.storage.DownloadRecord
import com.lwmade.browser.storage.DownloadRepository
import com.lwmade.browser.storage.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * DownloadListener implementation backed by Android's system [DownloadManager].
 *
 * Security/robustness notes:
 * - Only http/https URLs are accepted; anything else is rejected with
 *   [DownloadError.InvalidUrl] and nothing is enqueued.
 * - File names are sanitised (path separators and `..` stripped) before
 *   being handed to DownloadManager, so a hostile Content-Disposition
 *   cannot escape the public Downloads directory.
 * - User-Agent and cookies for the origin are forwarded (some servers
 *   require them); no other headers are injected.
 * - Files are written by DownloadManager into the public Downloads folder,
 *   which needs no storage permission on Android 10+.
 */
class DownloadHandler(
    context: Context,
    private val repository: DownloadRepository,
) {
    private val appContext = context.applicationContext

    // Nullable on purpose: getSystemService returns null on the rare devices /
    // profiles without a DownloadManager. Callers must handle absence instead
    // of crashing (enqueue reports ENQUEUE_FAILED; refresh reports UNKNOWN).
    private val manager: DownloadManager? = appContext.getSystemService(DownloadManager::class.java)

    sealed interface Result {
        data class Started(val downloadId: Long, val recordId: Long) : Result
        data class Rejected(val error: DownloadError) : Result
    }

    enum class DownloadError { INVALID_URL, ENQUEUE_FAILED }

    suspend fun handleDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ): Result {
        if (!UrlUtils.isHttpOrHttps(url)) return Result.Rejected(DownloadError.INVALID_URL)
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return Result.Rejected(DownloadError.INVALID_URL)

        val fileName = sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
        val request = DownloadManager.Request(uri).apply {
            setMimeType(mimeType)
            if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            setTitle(fileName)
            setDescription(UrlUtils.hostOf(url) ?: "")
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
        }

        val downloadManager = manager ?: return Result.Rejected(DownloadError.ENQUEUE_FAILED)
        val downloadId = runCatching { downloadManager.enqueue(request) }
            .getOrElse { return Result.Rejected(DownloadError.ENQUEUE_FAILED) }

        val recordId = repository.insert(
            DownloadRecord(
                managerId = downloadId,
                url = url,
                fileName = fileName,
                mimeType = mimeType,
                totalBytes = contentLength,
                status = DownloadStatus.PENDING,
                startedAtEpochMs = System.currentTimeMillis(),
            ),
        )
        return Result.Started(downloadId, recordId)
    }

    /**
     * Refreshes every tracked record's status/progress from DownloadManager.
     * Records whose system download has vanished are marked FAILED rather
     * than silently retained as "running" forever.
     */
    suspend fun refreshStatuses(records: List<DownloadRecord>): List<DownloadRecord> =
        withContext(Dispatchers.IO) {
            val downloadManager = manager
                ?: return@withContext records.map { it.copy(status = DownloadStatus.UNKNOWN) }
            records.map { record ->
                if (record.managerId < 0) {
                    return@map record.copy(status = DownloadStatus.UNKNOWN)
                }
                val cursor = downloadManager.query(
                    DownloadManager.Query().setFilterById(record.managerId),
                )
                cursor?.use { c ->
                    if (c.moveToFirst()) {
                        record.copy(
                            status = mapStatus(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))),
                            downloadedBytes = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                            totalBytes = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                                .takeIf { it > 0 } ?: record.totalBytes,
                            localUri = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)),
                        )
                    } else {
                        record.copy(status = DownloadStatus.FAILED)
                    }
                } ?: record.copy(status = DownloadStatus.FAILED)
            }.also { updated ->
                updated.forEach { repository.update(it) }
            }
        }

    private fun mapStatus(status: Int): DownloadStatus = when (status) {
        DownloadManager.STATUS_PENDING -> DownloadStatus.PENDING
        DownloadManager.STATUS_RUNNING -> DownloadStatus.RUNNING
        DownloadManager.STATUS_PAUSED -> DownloadStatus.PAUSED
        DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.SUCCESSFUL
        DownloadManager.STATUS_FAILED -> DownloadStatus.FAILED
        else -> DownloadStatus.UNKNOWN
    }

    companion object {
        /**
         * Removes path separators, traversal sequences and control characters,
         * then bounds the length. Pure function — unit-tested.
         */
        fun sanitizeFileName(raw: String): String {
            val stripped = raw
                .replace(Regex("[/\\\\]"), "_")
                .replace("..", "_")
                .map { if (it.isISOControl()) '_' else it }
                .joinToString("")
                .trim()
                .trimStart('.')
            val fallback = "download"
            val safe = stripped.ifEmpty { fallback }
            return safe.take(180).ifEmpty { fallback }
        }
    }
}
