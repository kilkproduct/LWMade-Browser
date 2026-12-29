package com.lwmade.browser.ui.components

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.semantics
import com.lwmade.browser.ui.screens.EmptyState
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lwmade.browser.browser.TabState
import com.lwmade.browser.ui.Destination
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

/**
 * The main browser surface: toolbar + omnibox on top, the active tab's
 * WebView below. Hidden tabs keep their WebViews in the pool (state kept);
 * switching re-parents the WebView into the single AndroidView container.
 */
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    onOpenDestination: (Destination) -> Unit,
) {
    val tabs by viewModel.tabs.collectAsState()
    val activeTabId by viewModel.activeTabId.collectAsState()
    val activeTab = tabs.firstOrNull { it.id == activeTabId }
    val isBookmarked by viewModel.isCurrentBookmarked.collectAsState()
    val fullscreen by viewModel.fullscreen.collectAsState()

    BackHandler(enabled = activeTab?.canGoBack == true) { viewModel.goBack() }
    BackHandler(enabled = fullscreen != null) { viewModel.hideFullscreen() }

    Column(modifier = Modifier.fillMaxSize()) {
        if (activeTab != null) {
            BrowserToolbar(
                viewModel = viewModel,
                tab = activeTab,
                tabCount = tabs.size,
                isBookmarked = isBookmarked,
                onOpenDestination = onOpenDestination,
            )
            if (activeTab.loading) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (activeTab == null) {
                EmptyTabsState(viewModel = viewModel)
            } else {
                WebViewHost(viewModel = viewModel, tab = activeTab)
            }

            // Main-frame load failure: cover WebView's blank error page with a
            // readable explanation and a retry action.
            val loadError = activeTab?.loadError
            if (loadError != null && activeTab?.loading == false) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(MaterialTheme.colorScheme.errorContainer, androidx.compose.foundation.shape.CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    Text(
                        "Couldn't load this page",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        loadError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    Button(
                        onClick = { viewModel.reloadOrStop() },
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text("Retry")
                    }
                }
            }

            fullscreen?.let { state ->
                AndroidView(
                    factory = { context -> (state.view.parent as? ViewGroup)?.removeView(state.view); state.view },
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim),
                )
            }
        }
    }
}

@Composable
private fun WebViewHost(viewModel: BrowserViewModel, tab: TabState) {
    val context = LocalContext.current
    val containerRef = remember { mutableStateOf<FrameLayout?>(null) }
    // Match the WebView's own background to the theme surface so a new tab /
    // still-loading page does not flash a stark white slab in dark mode.
    val surfaceColor = MaterialTheme.colorScheme.surface.toArgb()

    LaunchedEffect(tab.id, tab.webViewGeneration) {
        // Attach download listener + run any navigation queued before the
        // WebView existed (e.g. restore / open-bookmark on a fresh tab).
        val webView = viewModel.webViewFor(tab.id)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            viewModel.onDownloadRequested(url, userAgent, contentDisposition, mimeType, contentLength)
        }
        viewModel.consumePendingNavigation(tab.id)?.let { webView.loadUrl(it) }
        containerRef.value?.let { frame ->
            if (webView.parent !== frame) {
                (webView.parent as? ViewGroup)?.removeView(webView)
                frame.removeAllViews()
                frame.addView(webView)
            }
        }
        // Honor "desktop mode by default" for first display of new tabs.
    }

    AndroidView(
        factory = { ctx ->
            FrameLayout(ctx).also { frame ->
                containerRef.value = frame
                val webView = viewModel.webViewFor(tab.id)
                webView.setBackgroundColor(surfaceColor)
                (webView.parent as? ViewGroup)?.removeView(webView)
                frame.addView(webView)
            }
        },
        update = { frame ->
            val webView = viewModel.webViewFor(tab.id)
            webView.setBackgroundColor(surfaceColor)
            if (webView.parent !== frame) {
                (webView.parent as? ViewGroup)?.removeView(webView)
                frame.removeAllViews()
                frame.addView(webView)
            }
            webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                viewModel.onDownloadRequested(url, userAgent, contentDisposition, mimeType, contentLength)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun EmptyTabsState(viewModel: BrowserViewModel) {
    EmptyState(
        icon = { Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(34.dp)) },
        title = "No open tabs",
        body = "Open a tab to start browsing. Nothing is recorded for private tabs.",
        action = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = { viewModel.newTab(isPrivate = false) },
                    shape = MaterialTheme.shapes.medium,
                ) { Text("New tab") }
                OutlinedButton(
                    onClick = { viewModel.newTab(isPrivate = true) },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                    Text("New private tab")
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserToolbar(
    viewModel: BrowserViewModel,
    tab: TabState,
    tabCount: Int,
    isBookmarked: Boolean,
    onOpenDestination: (Destination) -> Unit,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    var privacySheetOpen by remember { mutableStateOf(false) }
    val engineStats by viewModel.engineStats.collectAsState()
    val appSettings by viewModel.settings.collectAsState()

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { viewModel.goBack() }, enabled = tab.canGoBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
            }
            IconButton(onClick = { viewModel.goForward() }, enabled = tab.canGoForward) {
                Icon(Icons.Default.ArrowForward, contentDescription = "Forward")
            }
            AddressBar(
                tabId = tab.id,
                url = tab.url,
                isPrivate = tab.isPrivate,
                onNavigate = { viewModel.navigateTo(it) },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { viewModel.reloadOrStop() }) {
                if (tab.loading) {
                    Icon(Icons.Default.Close, contentDescription = "Stop loading")
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { privacySheetOpen = true }) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Privacy protection",
                        tint = if (tab.blockedCount > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (tab.blockedCount > 0) {
                    Text(
                        "${tab.blockedCount} blocked",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tab.isPrivate) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .semantics(mergeDescendants = true) {},
                    ) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "Private",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.toggleBookmark() }) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark this page",
                        tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { viewModel.newTab(isPrivate = false) }) {
                    Icon(Icons.Default.Add, contentDescription = "New tab")
                }
                IconButton(onClick = { onOpenDestination(Destination.TABS) }) {
                    BadgedBox(badge = {
                        if (tabCount > 1) Badge { Text(tabCount.toString()) }
                    }) {
                        Icon(Icons.Default.List, contentDescription = "Tabs ($tabCount open)")
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        fun close() { menuExpanded = false }
                        DropdownMenuItem(
                            text = { Text("New tab") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            onClick = { close(); viewModel.newTab(isPrivate = false) },
                        )
                        DropdownMenuItem(
                            text = { Text("New private tab") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            onClick = { close(); viewModel.newTab(isPrivate = true) },
                        )
                        DropdownMenuItem(
                            text = { Text("Share page…") },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                            onClick = {
                                close()
                                if (tab.url.isNotBlank()) {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, tab.title)
                                        putExtra(Intent.EXTRA_TEXT, tab.url)
                                    }
                                    // No handler installed (or chooser blocked): say so
                                    // instead of crashing into the void.
                                    try {
                                        context.startActivity(Intent.createChooser(send, "Share page"))
                                    } catch (e: Exception) {
                                        viewModel.showMessage("No app can share this page")
                                    }
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (tab.desktopMode) "Request mobile site" else "Request desktop site") },
                            onClick = { close(); viewModel.toggleDesktopMode(tab.id) },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Bookmarks") },
                            leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.BOOKMARKS) },
                        )
                        DropdownMenuItem(
                            text = { Text("History") },
                            leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.HISTORY) },
                        )
                        DropdownMenuItem(
                            text = { Text("Downloads") },
                            leadingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.DOWNLOADS) },
                        )
                        DropdownMenuItem(
                            text = { Text("Extensions") },
                            leadingIcon = { Icon(Icons.Default.AddCircle, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.EXTENSIONS) },
                        )
                        DropdownMenuItem(
                            text = { Text("Privacy dashboard") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.PRIVACY) },
                        )
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.SETTINGS) },
                        )
                        DropdownMenuItem(
                            text = { Text("About") },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = { close(); onOpenDestination(Destination.ABOUT) },
                        )
                    }
                }
            }
        }
        HorizontalDivider()
    }

    if (tab.desktopMode) {
        Text(
            "Desktop mode",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }

    if (privacySheetOpen) {
        ModalBottomSheet(onDismissRequest = { privacySheetOpen = false }) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("Tracking protection", style = MaterialTheme.typography.titleLarge)
                Text(
                    when {
                        !appSettings.blockingEnabled ->
                            "Ad and tracker blocking is off. Turn it on in Settings."
                        !viewModel.engineAvailable ->
                            "Protection isn't available in this build, so nothing is being blocked. " +
                                "See the privacy dashboard for details."
                        tab.blockedCount > 0 ->
                            "${tab.blockedCount} ads and trackers blocked in this tab."
                        else ->
                            "Nothing blocked in this tab yet."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Text(
                    "${engineStats.checked} requests checked this session · " +
                        "${engineStats.exceptions} allowed by exception",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.padding(top = 16.dp)) {
                    Button(
                        onClick = {
                            privacySheetOpen = false
                            onOpenDestination(Destination.PRIVACY)
                        },
                        shape = MaterialTheme.shapes.medium,
                    ) { Text("Privacy dashboard") }
                }
            }
        }
    }
}
