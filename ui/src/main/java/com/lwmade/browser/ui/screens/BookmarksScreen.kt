package com.lwmade.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.privacy.UrlUtils
import com.lwmade.browser.storage.Bookmark
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

@Composable
fun BookmarksScreen(viewModel: BrowserViewModel, onBack: () -> Unit) {
    val bookmarks by viewModel.bookmarks.collectAsState()
    var editing by remember { mutableStateOf<Bookmark?>(null) }

    LaunchedEffect(Unit) { viewModel.refreshBookmarks() }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = "Bookmarks", onBack = onBack)

        if (bookmarks.isEmpty()) {
            EmptyState(
                icon = { Icon(Icons.Default.Star, contentDescription = null) },
                title = "No bookmarks yet",
                body = "Tap the star in the toolbar while viewing a page to save it here.",
            )
            return
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(bookmarks, key = { it.id }) { bookmark ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.openBookmark(bookmark)
                            onBack()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            bookmark.title.ifBlank { UrlUtils.displayUrl(bookmark.url) },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            UrlUtils.displayUrl(bookmark.url),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { editing = bookmark }) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit bookmark: ${bookmark.title.ifBlank { bookmark.url }}")
                    }
                    IconButton(onClick = { viewModel.deleteBookmark(bookmark) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete bookmark")
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    editing?.let { bookmark ->
        EditBookmarkDialog(
            bookmark = bookmark,
            onDismiss = { editing = null },
            onSave = { title, url ->
                viewModel.updateBookmark(bookmark, title, url)
                editing = null
            },
        )
    }
}

@Composable
private fun EditBookmarkDialog(
    bookmark: Bookmark,
    onDismiss: () -> Unit,
    onSave: (title: String, url: String) -> Unit,
) {
    var title by remember(bookmark.id) { mutableStateOf(bookmark.title) }
    var url by remember(bookmark.id) { mutableStateOf(bookmark.url) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit bookmark") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, url) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
