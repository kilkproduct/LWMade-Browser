package com.lwmade.browser.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.browser.TabState
import com.lwmade.browser.privacy.UrlUtils
import com.lwmade.browser.ui.Destination
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

@Composable
fun TabsScreen(
    viewModel: BrowserViewModel,
    onDone: () -> Unit,
    onOpenDestination: (Destination) -> Unit,
) {
    val tabs by viewModel.tabs.collectAsState()
    val activeTabId by viewModel.activeTabId.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDone) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to browser")
            }
            Text(
                "Tabs (${tabs.size})",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { viewModel.newTab(isPrivate = false); onDone() }) {
                Icon(Icons.Default.Add, contentDescription = "New tab")
            }
            IconButton(onClick = { viewModel.newTab(isPrivate = true); onDone() }) {
                Icon(Icons.Default.Lock, contentDescription = "New private tab")
            }
        }

        if (tabs.isEmpty()) {
            EmptyState(
                icon = { Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(34.dp)) },
                title = "No open tabs",
                body = "Open a tab to start browsing.",
                action = {
                    Button(
                        onClick = { viewModel.newTab(isPrivate = false); onDone() },
                        shape = MaterialTheme.shapes.medium,
                    ) { Text("New tab") }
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
            items(tabs, key = { it.id }) { tab ->
                TabCard(
                    modifier = Modifier.animateItem(),
                    tab = tab,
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
            containerColor = if (isActive) scheme.primaryContainer else scheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TabMonogram(tab, isActive)
                Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(
                        text = tab.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = UrlUtils.displayUrl(tab.url).ifBlank { "New Tab" },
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
            if (tab.isPrivate || tab.blockedCount > 0 || isActive) {
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (tab.isPrivate) {
                        Text(
                            "Private",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.tertiary,
                        )
                    }
                    if (tab.blockedCount > 0) {
                        Text(
                            "${tab.blockedCount} blocked",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                        )
                    }
                    if (isActive) {
                        Text(
                            "Current",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 40dp identity medallion for a tab (no favicons are persisted): a lock for
 * private tabs, otherwise the title's initial. The active tab's medallion
 * uses the primary fill, and the card also carries a "Current" text label,
 * so the active state never relies on color alone.
 */
@Composable
private fun TabMonogram(tab: TabState, isActive: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val background = when {
        tab.isPrivate -> scheme.tertiaryContainer
        isActive -> scheme.primary
        else -> scheme.surfaceContainerHighest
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
