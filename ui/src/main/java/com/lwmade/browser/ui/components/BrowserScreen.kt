package com.lwmade.browser.ui.components

import android.content.Intent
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lwmade.browser.browser.TabState
import com.lwmade.browser.ui.Destination
import com.lwmade.browser.ui.screens.EmptyState
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

/**
 * The main browser surface, laid out like a standard mobile browser:
 *
 *  - top: one compact address row (address field, page security/blocking
 *    indicator, reload or stop) and a thin load-progress line;
 *  - middle: the new-tab page when the tab has no address, otherwise the
 *    active tab's WebView;
 *  - bottom: back, forward, new tab, tab switcher, and the overflow menu.
 *
 * Hidden tabs keep their WebViews in the pool (state kept); switching
 * re-parents the WebView into the single AndroidView container.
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
            TopBar(viewModel = viewModel, tab = activeTab, onOpenDestination = onOpenDestination)
            if (activeTab.loading) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                activeTab == null -> EmptyTabsState(viewModel = viewModel)
                activeTab.url.isBlank() -> HomeScreen(
                    viewModel = viewModel,
                    isPrivate = activeTab.isPrivate,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> WebViewHost(viewModel = viewModel, tab = activeTab)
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
                            .background(MaterialTheme.colorScheme.errorContainer, CircleShape),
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
                        shape = MaterialTheme.shapes.extraSmall,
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

        if (activeTab != null) {
            BottomBar(
                viewModel = viewModel,
                tab = activeTab,
                tabCount = tabs.size,
                isBookmarked = isBookmarked,
                onOpenDestination = onOpenDestination,
            )
        }
    }
}

@Composable
private fun WebViewHost(viewModel: BrowserViewModel, tab: TabState) {
    val containerRef = remember { mutableStateOf<FrameLayout?>(null) }
    // Match the WebView's own background to the theme surface so a still-loading
    // page does not flash a stark white slab in dark mode.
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
                    shape = MaterialTheme.shapes.extraSmall,
                ) { Text("New tab") }
                OutlinedButton(
                    onClick = { viewModel.newTab(isPrivate = true) },
                    shape = MaterialTheme.shapes.extraSmall,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                    Text("New private tab")
                }
            }
        },
    )
}

/** Top row: address field, blocking indicator, reload or stop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(
    viewModel: BrowserViewModel,
    tab: TabState,
    onOpenDestination: (Destination) -> Unit,
) {
    var privacySheetOpen by remember { mutableStateOf(false) }
    val engineStats by viewModel.engineStats.collectAsState()
    val appSettings by viewModel.settings.collectAsState()

    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AddressBar(
            tabId = tab.id,
            url = tab.url,
            isPrivate = tab.isPrivate,
            onNavigate = { viewModel.navigateTo(it) },
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { privacySheetOpen = true }) {
            BadgedBox(badge = {
                if (tab.blockedCount > 0) Badge { Text(tab.blockedCount.coerceAtMost(999).toString()) }
            }) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = if (tab.blockedCount > 0) {
                        "Privacy protection, ${tab.blockedCount} blocked in this tab"
                    } else {
                        "Privacy protection"
                    },
                    tint = if (tab.blockedCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        IconButton(onClick = { viewModel.reloadOrStop() }) {
            if (tab.loading) {
                Icon(Icons.Default.Close, contentDescription = "Stop loading")
            } else {
                Icon(Icons.Default.Refresh, contentDescription = "Reload")
            }
        }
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
                        shape = MaterialTheme.shapes.extraSmall,
                    ) { Text("Privacy dashboard") }
                }
            }
        }
    }
}

/** Bottom bar: back, forward, new tab, tab switcher, overflow menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomBar(
    viewModel: BrowserViewModel,
    tab: TabState,
    tabCount: Int,
    isBookmarked: Boolean,
    onOpenDestination: (Destination) -> Unit,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { viewModel.goBack() }, enabled = tab.canGoBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
            }
            IconButton(onClick = { viewModel.goForward() }, enabled = tab.canGoForward) {
                Icon(Icons.Default.ArrowForward, contentDescription = "Forward")
            }
            IconButton(onClick = { viewModel.newTab(isPrivate = tab.isPrivate) }) {
                Icon(Icons.Default.Add, contentDescription = if (tab.isPrivate) "New private tab" else "New tab")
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
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(if (isBookmarked) "Remove bookmark" else "Bookmark this page") },
                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                        enabled = tab.url.isNotBlank(),
                        onClick = { close(); viewModel.toggleBookmark() },
                    )
                    DropdownMenuItem(
                        text = { Text("Share page") },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        enabled = tab.url.isNotBlank(),
                        onClick = {
                            close()
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, tab.title)
                                putExtra(Intent.EXTRA_TEXT, tab.url)
                            }
                            // No handler installed (or chooser blocked): say so
                            // instead of failing silently.
                            try {
                                context.startActivity(Intent.createChooser(send, "Share page"))
                            } catch (e: Exception) {
                                viewModel.showMessage("No app can share this page")
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Desktop site") },
                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        trailingIcon = {
                            if (tab.desktopMode) Icon(Icons.Default.Check, contentDescription = "On")
                        },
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
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Extensions") },
                        leadingIcon = { Icon(Icons.Default.AddCircle, contentDescription = null) },
                        onClick = { close(); onOpenDestination(Destination.EXTENSIONS) },
                    )
                    DropdownMenuItem(
                        text = { Text("Privacy") },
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
}
