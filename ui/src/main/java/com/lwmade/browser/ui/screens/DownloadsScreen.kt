package com.lwmade.browser.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.storage.DownloadRecord
import com.lwmade.browser.storage.DownloadStatus
import com.lwmade.browser.ui.viewmodel.BrowserViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DownloadsScreen(viewModel: BrowserViewModel, onBack: () -> Unit) {
    val downloads by viewModel.downloads.collectAsState()

    LaunchedEffect(Unit) { viewModel.refreshDownloads() }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "Downloads",
            onBack = onBack,
            action = {
                IconButton(onClick = { viewModel.refreshDownloads() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh download statuses")
                }
            },
        )

        if (downloads.isEmpty()) {
            EmptyState(
                icon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(34.dp)) },
                title = "No downloads yet",
                body = "Files you download are handled by Android's Download Manager and appear here with their progress.",
            )
            return
        }

        val active = downloads.filter { it.status in ACTIVE_STATUSES }
        val finished = downloads.filter { it.status == DownloadStatus.SUCCESSFUL }
        val failed = downloads.filter { it.status !in ACTIVE_STATUSES && it.status != DownloadStatus.SUCCESSFUL }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            downloadSection("Active", active, viewModel)
            downloadSection("Finished", finished, viewModel)
            downloadSection("Failed or unknown", failed, viewModel)
        }
    }
}

private val ACTIVE_STATUSES = setOf(DownloadStatus.PENDING, DownloadStatus.RUNNING, DownloadStatus.PAUSED)

/** One titled group of download rows. Empty groups are not shown. */
private fun LazyListScope.downloadSection(
    title: String,
    records: List<DownloadRecord>,
    viewModel: BrowserViewModel,
) {
    if (records.isEmpty()) return
    item { SectionHeader(title) }
    items(records, key = { it.id }) { record ->
        DownloadRow(
            record = record,
            onOpen = { viewModel.openDownload(record) },
            onDelete = { viewModel.deleteDownload(record) },
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun DownloadRow(record: DownloadRecord, onOpen: () -> Unit, onDelete: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    record.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${describeStatus(record)} · ${DATE_FORMAT.format(Date(record.startedAtEpochMs))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (record.totalBytes > 0 && record.downloadedBytes >= 0) {
                    Text(
                        "${formatBytes(record.downloadedBytes)} of ${formatBytes(record.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (record.localUri != null) {
                IconButton(onClick = onOpen) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Open file")
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Remove download")
            }
        }
        if (record.status == DownloadStatus.RUNNING || record.status == DownloadStatus.PENDING) {
            val progress = if (record.totalBytes > 0 && record.downloadedBytes >= 0) {
                (record.downloadedBytes.toFloat() / record.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            } else {
                // Unknown total size: indeterminate instead of an empty bar stuck at 0%.
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
    }
}

private fun describeStatus(record: DownloadRecord): String = when (record.status) {
    DownloadStatus.PENDING -> "Pending"
    DownloadStatus.RUNNING -> "Downloading"
    DownloadStatus.PAUSED -> "Paused"
    DownloadStatus.SUCCESSFUL -> "Finished"
    DownloadStatus.FAILED -> "Failed"
    DownloadStatus.UNKNOWN -> "Unknown"
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIndex = -1
    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}

private val DATE_FORMAT = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault())
