package com.lwmade.browser.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.browser.TabState
import com.lwmade.browser.privacy.UrlUtils
import com.lwmade.browser.ui.Destination
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

/**
 * Tab switcher. Normal and private tabs are kept apart by a segment control,
 * so private tabs never appear mixed into the normal list. Each card shows a
 * preview captured when that tab was last on screen, or an identity mark if
 * there is no preview yet.
 */
@Composable
fun TabsScreen(
    viewModel: BrowserViewModel,
    onDone: () -> Unit,
    onOpenDestination: (Destination) -> Unit,
) {
    val tabs by viewModel.tabs.collectAsState()
    val activeTabId by viewModel.activeTabId.collectAsState()
    val thumbnails by viewModel.thumbnails.collectAsState()
    var privateSegment by remember { mutableStateOf(false) }

    // Refresh previews of live tabs when the switcher opens. Tabs without a laid-out
    // WebView are skipped and keep their monogram.
    LaunchedEffect(Unit) {
        viewModel.captureAllThumbnails()
    }

    val normalCount = tabs.count { !it.isPrivate }
    val privateCount = tabs.count { it.isPrivate }
    val visibleTabs = tabs.filter { it.isPrivate == privateSegment }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDone) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to browser")
            }
            Text(
                "Tabs",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                viewModel.newTab(isPrivate = privateSegment)
                onDone()
            }) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (privateSegment) "New private tab" else "New tab",
                )
            }
        }

        TabRow(selectedTabIndex = if (privateSegment) 1 else 0) {
            Tab(
                selected = !privateSegment,
                onClick = { privateSegment = false },
                text = { Text("Tabs ($normalCount)") },
            )
            Tab(
                selected = privateSegment,
                onClick = { privateSegment = true },
                text = { Text("Private ($privateCount)") },
            )
        }

        if (visibleTabs.isEmpty()) {
            EmptyState(
                icon = { Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(34.dp)) },
                title = if (privateSegment) "No private tabs" else "No open tabs",
                body = if (privateSegment) {
                    "Private tabs don't record history and aren't restored when you restart the app."
                } else {
                    "Open a tab to start browsing."
                },
                action = {
                    Button(
                        onClick = {
                            viewModel.newTab(isPrivate = privateSegment)
                            onDone()
                        },
                        shape = MaterialTheme.shapes.extraSmall,
                    ) { Text(if (privateSegment) "New private tab" else "New tab") }
                },
            )
            return
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(visibleTabs, key = { it.id }) { tab ->
                TabCard(
                    modifier = Modifier.animateItem(),
                    tab = tab,
                    preview = thumbnails[tab.id],
                    isActive = tab.id == activeTabId,
                    onClick = {
                        viewModel.selectTab(tab.id)
                        onDone()
                    },
                    onClose = { viewModel.closeTab(tab.id) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    modifier: Modifier = Modifier,
    tab: TabState,
    preview: android.graphics.Bitmap?,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier
            .fillMaxWidth()
            .semantics { selected = isActive }
            .combinedClickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerLow,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                TabMonogram(tab, isActive)
            }
        }
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tab.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = UrlUtils.displayUrl(tab.url).ifBlank { "New tab" },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close tab: ${tab.displayTitle}")
                }
            }
            if (isActive || tab.blockedCount > 0) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (isActive) {
                        Text("Current", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                    }
                    if (tab.blockedCount > 0) {
                        Text(
                            "${tab.blockedCount} blocked",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Identity mark used when a tab has no preview yet: a lock for private tabs,
 * otherwise the title's initial. The active tab uses the primary fill, and the
 * card also carries a "Current" label, so the state never relies on colour.
 */
@Composable
private fun TabMonogram(tab: TabState, isActive: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val background = when {
        tab.isPrivate -> scheme.tertiaryContainer
        isActive -> scheme.primary
        else -> scheme.surfaceContainerHigh
    }
    Box(
        modifier = Modifier.size(40.dp).background(background, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (tab.isPrivate) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = scheme.onTertiaryContainer,
                modifier = Modifier.size(20.dp),
            )
        } else {
            val initial = tab.displayTitle.firstOrNull { it.isLetterOrDigit() }
                ?.uppercaseChar()?.toString() ?: "?"
            Text(
                initial,
                style = MaterialTheme.typography.labelLarge,
                color = if (isActive) scheme.onPrimary else scheme.onSurfaceVariant,
            )
        }
    }
}
