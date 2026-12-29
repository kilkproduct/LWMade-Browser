package com.lwmade.browser.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.lwmade.browser.ui.components.BrowserScreen
import com.lwmade.browser.ui.screens.AboutScreen
import com.lwmade.browser.ui.screens.BookmarksScreen
import com.lwmade.browser.ui.screens.DownloadsScreen
import com.lwmade.browser.ui.screens.ExtensionsScreen
import com.lwmade.browser.ui.screens.HistoryScreen
import com.lwmade.browser.ui.screens.PrivacyDashboardScreen
import com.lwmade.browser.ui.screens.SettingsScreen
import com.lwmade.browser.ui.screens.TabsScreen
import com.lwmade.browser.ui.theme.LwmadeTheme
import com.lwmade.browser.ui.viewmodel.BrowserViewModel
import java.text.NumberFormat

/** Top-level destinations. Every entry renders a real, functional screen. */
enum class Destination {
    BROWSER, TABS, BOOKMARKS, HISTORY, DOWNLOADS, SETTINGS, PRIVACY, EXTENSIONS, ABOUT,
}

/**
 * Root composable: theme from settings, manual destination routing
 * (a full navigation library is unnecessary weight for eight screens),
 * global snackbar for ViewModel messages, and download confirmation.
 */
@Composable
fun BrowserApp(viewModel: BrowserViewModel) {
    val settings by viewModel.settings.collectAsState()
    val message by viewModel.message.collectAsState()
    val pendingDownload by viewModel.pendingDownload.collectAsState()
    var destination by remember { mutableStateOf(Destination.BROWSER) }

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    // Respect the system animator-duration scale: with animations off in
    // system settings, destination changes stay instant (reduced motion).
    val reducedMotion = remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    LaunchedEffect(message) {
        message?.let { text ->
            snackbarHostState.showSnackbar(text)
            viewModel.clearMessage()
        }
    }
    LaunchedEffect(Unit) {
        viewModel.resumeWebViews()
        viewModel.clearStagedUploads()
    }

    // File picker for `<input type=file>`. Only image types that can be sanitized are offered.
    val fileChooser by viewModel.fileChooser.collectAsState()
    val pickFiles = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.onUploadPicked(uris) }
    LaunchedEffect(fileChooser) {
        fileChooser?.let { request ->
            // If no document picker is available, cancel the page's request instead of crashing.
            runCatching { pickFiles.launch(request.mimeTypes.toTypedArray()) }
                .onFailure { viewModel.onUploadPicked(emptyList()) }
        }
    }

    fun openBrowser() {
        destination = Destination.BROWSER
    }

    LwmadeTheme(themeMode = settings.themeMode) {
        BackHandler(enabled = destination != Destination.BROWSER) { openBrowser() }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            modifier = Modifier.fillMaxSize(),
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                AnimatedContent(
                    targetState = destination,
                    transitionSpec = {
                        // 200ms crossfade between secondary screens. Switching
                        // to/from the browser is instant: the WebView is
                        // reparented during composition, and fading that
                        // handoff would blank the outgoing page mid-fade.
                        val duration = if (reducedMotion ||
                            initialState == Destination.BROWSER ||
                            targetState == Destination.BROWSER
                        ) {
                            0
                        } else {
                            200
                        }
                        (fadeIn(tween(duration)) togetherWith fadeOut(tween(duration)))
                            .using(SizeTransform(clip = false))
                    },
                    label = "destination",
                ) { dest ->
                when (dest) {
                    Destination.BROWSER -> BrowserScreen(
                        viewModel = viewModel,
                        onOpenDestination = { destination = it },
                    )
                    Destination.TABS -> TabsScreen(
                        viewModel = viewModel,
                        onDone = { openBrowser() },
                        onOpenDestination = { destination = it },
                    )
                    Destination.BOOKMARKS -> BookmarksScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                    )
                    Destination.HISTORY -> HistoryScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                    )
                    Destination.DOWNLOADS -> DownloadsScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                    )
                    Destination.SETTINGS -> SettingsScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                        onOpenDestination = { destination = it },
                    )
                    Destination.PRIVACY -> PrivacyDashboardScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                        onOpenSettings = { destination = Destination.SETTINGS },
                    )
                    Destination.EXTENSIONS -> ExtensionsScreen(
                        viewModel = viewModel,
                        onBack = { openBrowser() },
                        onOpenPrivacy = { destination = Destination.PRIVACY },
                    )
                    Destination.ABOUT -> AboutScreen(onBack = { openBrowser() })
                }
                }
            }
        }

        pendingDownload?.let { pending ->
            val host = com.lwmade.browser.privacy.UrlUtils.hostOf(pending.url) ?: pending.url
            val fileName = com.lwmade.browser.browser.DownloadHandler.sanitizeFileName(
                android.webkit.URLUtil.guessFileName(pending.url, pending.contentDisposition, pending.mimeType),
            )
            val risky = com.lwmade.browser.browser.DownloadRisk.classify(fileName) ==
                com.lwmade.browser.browser.DownloadRisk.Level.CONFIRM
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { viewModel.cancelPendingDownload() },
                title = {
                    androidx.compose.material3.Text(if (risky) "Download a file that can run code?" else "Start download?")
                },
                text = {
                    androidx.compose.material3.Text(
                        "Download ${fileName}\nfrom $host\n${pending.mimeType ?: "Unknown type"}" +
                            if (pending.contentLength > 0) {
                                " · ${NumberFormat.getIntegerInstance().format(pending.contentLength)} bytes"
                            } else {
                                ""
                            },
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { viewModel.confirmPendingDownload() }) {
                        androidx.compose.material3.Text("Start download")
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { viewModel.cancelPendingDownload() }) {
                        androidx.compose.material3.Text("Cancel")
                    }
                },
            )
        }
    }
}
