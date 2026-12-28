package com.lwmade.browser.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lwmade.browser.storage.SearchEngine
import com.lwmade.browser.storage.ThemeMode
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

@Composable
fun SettingsScreen(viewModel: BrowserViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = "Settings", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            SectionHeader("Appearance")
            Column(modifier = Modifier.selectableGroup()) {
                RadioRow("System default", settings.themeMode == ThemeMode.SYSTEM) {
                    viewModel.setThemeMode(ThemeMode.SYSTEM)
                }
                RadioRow("Light", settings.themeMode == ThemeMode.LIGHT) {
                    viewModel.setThemeMode(ThemeMode.LIGHT)
                }
                RadioRow("Dark", settings.themeMode == ThemeMode.DARK) {
                    viewModel.setThemeMode(ThemeMode.DARK)
                }
            }

            SectionHeader("Search engine")
            Text(
                "Queries go to the engine you choose. DuckDuckGo is the default because it does not track searches.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Column(modifier = Modifier.selectableGroup()) {
                SearchEngine.entries.forEach { engine ->
                    RadioRow(engine.displayName, settings.searchEngine == engine) {
                        viewModel.setSearchEngine(engine)
                    }
                }
            }

            SectionHeader("Privacy")
            SwitchRow(
                title = "Block ads & trackers",
                subtitle = "Applies your filter lists to network requests. Requires the native filter engine.",
                checked = settings.blockingEnabled,
                onCheckedChange = { viewModel.setBlockingEnabled(it) },
            )
            SwitchRow(
                title = "Safe Browsing",
                subtitle = "WebView checks URLs against Google Safe Browsing lists. See docs/PRIVACY.md for what is sent.",
                checked = settings.safeBrowsingEnabled,
                onCheckedChange = { viewModel.setSafeBrowsingEnabled(it) },
            )
            SwitchRow(
                title = "Fingerprinting defenses",
                subtitle = "Supported WebView-level defenses only. Canvas/WebGL exposure cannot be blocked; see the privacy dashboard.",
                checked = settings.fingerprintProtectionEnabled,
                onCheckedChange = { viewModel.setFingerprintEnabled(it) },
            )
            SwitchRow(
                title = "Block third-party cookies",
                subtitle = "First-party cookies still work.",
                checked = settings.thirdPartyCookiesBlocked,
                onCheckedChange = { viewModel.setThirdPartyCookiesBlocked(it) },
            )
            SwitchRow(
                title = "JavaScript",
                subtitle = "Off breaks most modern sites. This browser never adds its own JavaScript bridges either way.",
                checked = settings.javaScriptEnabled,
                onCheckedChange = { viewModel.setJavaScriptEnabled(it) },
            )

            SectionHeader("Browsing")
            SwitchRow(
                title = "Desktop site by default",
                subtitle = "New tabs request the desktop layout.",
                checked = settings.desktopModeByDefault,
                onCheckedChange = { viewModel.setDesktopModeByDefault(it) },
            )
            SwitchRow(
                title = "Restore tabs on startup",
                subtitle = "Reopens normal (non-private) tabs. Private tabs are never restored.",
                checked = settings.restoreTabsOnStartup,
                onCheckedChange = { viewModel.setRestoreTabsOnStartup(it) },
            )
            SwitchRow(
                title = "Ask before downloading",
                subtitle = "Shows the file origin before each download starts.",
                checked = settings.confirmDownloads,
                onCheckedChange = { viewModel.setConfirmDownloads(it) },
            )
        }
    }
}
