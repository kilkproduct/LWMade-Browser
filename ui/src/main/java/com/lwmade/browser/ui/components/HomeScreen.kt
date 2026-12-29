package com.lwmade.browser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.item
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.storage.Bookmark
import com.lwmade.browser.storage.HistoryEntry
import com.lwmade.browser.ui.viewmodel.BrowserViewModel
import java.text.DateFormat
import java.util.Date

/**
 * New-tab page. Search box, bookmark shortcuts, recent history, and a single
 * line of blocking totals. No feeds, ads, or decorative cards.
 *
 * Private tabs never show history here: recent items would reveal what the
 * private session is hiding from the device.
 */
@Composable
fun HomeScreen(
    viewModel: BrowserViewModel,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val bookmarks by viewModel.bookmarks.collectAsState()
    val history by viewModel.historyEntries.collectAsState()
    val blocking by viewModel.blockingUi.collectAsState()
    val settings by viewModel.settings.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.refreshBookmarks()
        if (!isPrivate) viewModel.refreshHistory()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = 16.dp,
            vertical = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            // The address field at the top of the screen is the search box.
            // A second editable field here would duplicate it.
            Text(
                "Searching with ${settings.searchEngine.displayName}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }

        if (bookmarks.isNotEmpty()) {
            item { SectionLabel("Bookmarks") }
            items(bookmarks.take(8), key = { "bm-${it.id}" }) { bookmark ->
                BookmarkRow(bookmark) { viewModel.navigateTo(bookmark.url) }
            }
        }

        if (!isPrivate && history.isNotEmpty()) {
            item { SectionLabel("Recent") }
            items(history.take(5), key = { "h-${it.id}" }) { entry ->
                HistoryRow(entry) { viewModel.navigateTo(entry.url) }
            }
        }

        if (settings.blockingEnabled) {
            item {
                Text(
                    "Blocked this session: ${blocking.sessionAds + blocking.sessionTrackers}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp, start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp, start = 4.dp),
    )
}

@Composable
private fun BookmarkRow(bookmark: Bookmark, onOpen: () -> Unit) {
    ListRow(
        icon = { Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        title = bookmark.title.ifBlank { bookmark.url },
        subtitle = bookmark.url,
        onClick = onOpen,
    )
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onOpen: () -> Unit) {
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.visitedAtEpochMs))
    ListRow(
        icon = { Icon(Icons.Default.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        title = entry.title.ifBlank { entry.url },
        subtitle = "$date · ${entry.url}",
        onClick = onOpen,
    )
}

@Composable
private fun ListRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
            Column(modifier = Modifier.padding(start = 16.dp).weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
