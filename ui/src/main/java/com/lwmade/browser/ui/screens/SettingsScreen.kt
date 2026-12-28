package com.lwmade.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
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
            SectionTitle("Appearance")
            RadioRow("System default", settings.themeMode == ThemeMode.SYSTEM) {
                viewModel.setThemeMode(ThemeMode.SYSTEM)
            }
            RadioRow("Light", settings.themeMode == ThemeMode.LIGHT) {
                viewModel.setThemeMode(ThemeMode.LIGHT)
            }
            RadioRow("Dark", settings.themeMode == ThemeMode.DARK) {
                viewModel.setThemeMode(ThemeMode.DARK)
            }

            SectionTitle("Search engine")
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

            SectionTitle("Privacy")
            ToggleRow(
                title = "Block ads & trackers",
                subtitle = "Applies your filter lists to network requests. Requires the native filter engine.",
                checked = settings.blockingEnabled,
                onCheckedChange = { viewModel.setBlockingEnabled(it) },
            )
            ToggleRow(
                title = "Safe Browsing",
                subtitle = "WebView checks URLs against Google Safe Browsing lists. See docs/PRIVACY.md for what is sent.",
                checked = settings.safeBrowsingEnabled,
                onCheckedChange = { viewModel.setSafeBrowsingEnabled(it) },
            )
            ToggleRow(
                title = "Fingerprinting defenses",
                subtitle = "Supported WebView-level defenses only. Canvas/WebGL exposure cannot be blocked; see the privacy dashboard.",
                checked = settings.fingerprintProtectionEnabled,
                onCheckedChange = { viewModel.setFingerprintEnabled(it) },
            )
            ToggleRow(
                title = "Block third-party cookies",
                subtitle = "First-party cookies still work.",
                checked = settings.thirdPartyCookiesBlocked,
                onCheckedChange = { viewModel.setThirdPartyCookiesBlocked(it) },
            )
            ToggleRow(
                title = "JavaScript",
                subtitle = "Off breaks most modern sites. This browser never adds its own JavaScript bridges either way.",
                checked = settings.javaScriptEnabled,
                onCheckedChange = { viewModel.setJavaScriptEnabled(it) },
            )

            SectionTitle("Browsing")
            ToggleRow(
                title = "Desktop site by default",
                subtitle = "New tabs request the desktop layout.",
                checked = settings.desktopModeByDefault,
                onCheckedChange = { viewModel.setDesktopModeByDefault(it) },
            )
            ToggleRow(
                title = "Restore tabs on startup",
                subtitle = "Reopens normal (non-private) tabs. Private tabs are never restored.",
                checked = settings.restoreTabsOnStartup,
                onCheckedChange = { viewModel.setRestoreTabsOnStartup(it) },
            )
            ToggleRow(
                title = "Ask before downloading",
                subtitle = "Shows the file origin before each download starts.",
                checked = settings.confirmDownloads,
                onCheckedChange = { viewModel.setConfirmDownloads(it) },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
}
