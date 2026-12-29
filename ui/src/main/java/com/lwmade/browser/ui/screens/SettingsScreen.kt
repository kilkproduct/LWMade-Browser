package com.lwmade.browser.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lwmade.browser.privacy.PermissionDecision
import com.lwmade.browser.privacy.PermissionPolicy
import com.lwmade.browser.privacy.SitePermission
import com.lwmade.browser.storage.AppSettings
import com.lwmade.browser.storage.SearchEngine
import com.lwmade.browser.storage.ThemeMode
import com.lwmade.browser.ui.Destination
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

/** Settings categories, in the order shown on the top-level list. */
private enum class SettingsCategory(val title: String) {
    GENERAL("General"),
    SEARCH("Search"),
    APPEARANCE("Appearance"),
    PRIVACY("Privacy"),
    PERMISSIONS("Site permissions"),
    EXTENSIONS("Extensions"),
    DOWNLOADS("Downloads"),
    ABOUT("About"),
}

/**
 * Settings as a category list. Sub-pages hold the switches and choices; the
 * Extensions and About entries open their own screens. Every value here is
 * read from and written to the same settings repository as before.
 */
@Composable
fun SettingsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
    onOpenDestination: (Destination) -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    var category by remember { mutableStateOf<SettingsCategory?>(null) }

    // System back returns from a sub-page to the category list first.
    BackHandler(enabled = category != null) { category = null }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = category?.title ?: "Settings",
            onBack = { if (category != null) category = null else onBack() },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            when (category) {
                null -> CategoryList(
                    settings = settings,
                    onSelect = { category = it },
                    onOpenDestination = onOpenDestination,
                )
                SettingsCategory.GENERAL -> GeneralSettings(settings, viewModel)
                SettingsCategory.SEARCH -> SearchSettings(settings, viewModel)
                SettingsCategory.APPEARANCE -> AppearanceSettings(settings, viewModel)
                SettingsCategory.PRIVACY -> PrivacySettings(settings, viewModel)
                SettingsCategory.PERMISSIONS -> PermissionSettings()
                SettingsCategory.DOWNLOADS -> DownloadSettings(settings, viewModel, onOpenDestination)
                SettingsCategory.EXTENSIONS, SettingsCategory.ABOUT -> Unit
            }
        }
    }
}

@Composable
private fun CategoryList(
    settings: AppSettings,
    onSelect: (SettingsCategory) -> Unit,
    onOpenDestination: (Destination) -> Unit,
) {
    CategoryRow("General", if (settings.restoreTabsOnStartup) "Restores tabs on startup" else "Starts with a new tab") {
        onSelect(SettingsCategory.GENERAL)
    }
    CategoryRow("Search", settings.searchEngine.displayName) { onSelect(SettingsCategory.SEARCH) }
    CategoryRow("Appearance", themeLabel(settings.themeMode)) { onSelect(SettingsCategory.APPEARANCE) }
    CategoryRow(
        "Privacy",
        if (settings.blockingEnabled) "Ad and tracker blocking on" else "Ad and tracker blocking off",
    ) { onSelect(SettingsCategory.PRIVACY) }
    CategoryRow("Site permissions", "All requests denied") { onSelect(SettingsCategory.PERMISSIONS) }
    CategoryRow("Extensions", "Manage installed extensions") { onOpenDestination(Destination.EXTENSIONS) }
    CategoryRow(
        "Downloads",
        if (settings.confirmDownloads) "Asks before each download" else "Starts downloads directly",
    ) { onSelect(SettingsCategory.DOWNLOADS) }
    CategoryRow("About", "Version and licences") { onOpenDestination(Destination.ABOUT) }
}

@Composable
private fun CategoryRow(title: String, summary: String, onClick: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Default.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun GeneralSettings(settings: AppSettings, viewModel: BrowserViewModel) {
    SwitchRow(
        title = "Restore tabs on startup",
        subtitle = "Reopens normal (non-private) tabs. Private tabs are never restored.",
        checked = settings.restoreTabsOnStartup,
        onCheckedChange = { viewModel.setRestoreTabsOnStartup(it) },
    )
    SwitchRow(
        title = "Desktop site by default",
        subtitle = "New tabs request the desktop layout.",
        checked = settings.desktopModeByDefault,
        onCheckedChange = { viewModel.setDesktopModeByDefault(it) },
    )
}

@Composable
private fun SearchSettings(settings: AppSettings, viewModel: BrowserViewModel) {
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
}

@Composable
private fun AppearanceSettings(settings: AppSettings, viewModel: BrowserViewModel) {
    SectionHeader("Theme")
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
}

@Composable
private fun PrivacySettings(settings: AppSettings, viewModel: BrowserViewModel) {
    SwitchRow(
        title = "Block ads & trackers",
        subtitle = "Uses your filter lists and extensions to block ads and trackers.",
        checked = settings.blockingEnabled,
        onCheckedChange = { viewModel.setBlockingEnabled(it) },
    )
    SwitchRow(
        title = "Safe Browsing",
        subtitle = "Warns you before visiting dangerous sites. Uses Google Safe Browsing.",
        checked = settings.safeBrowsingEnabled,
        onCheckedChange = { viewModel.setSafeBrowsingEnabled(it) },
    )
    SwitchRow(
        title = "Fingerprinting defenses",
        subtitle = "Limits how sites can recognize your device. Some methods can't be blocked on Android.",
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
        subtitle = "Off breaks most modern sites, so leave this on unless you have a reason.",
        checked = settings.javaScriptEnabled,
        onCheckedChange = { viewModel.setJavaScriptEnabled(it) },
    )
}

/**
 * Site permissions. Every request is denied today and there is no per-site
 * choice yet, so this page states that instead of offering controls that do
 * nothing.
 */
@Composable
private fun PermissionSettings() {
    SectionHeader("Requests from websites")
    Text(
        "Websites can't use these features. Requests are denied automatically. " +
            "Per-site choices are not available yet.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    SitePermission.entries.forEach { permission ->
        val denied = PermissionPolicy.decide(permission, "") == PermissionDecision.DENY
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(permissionLabel(permission), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                if (denied) "Blocked" else "Allowed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun DownloadSettings(
    settings: AppSettings,
    viewModel: BrowserViewModel,
    onOpenDestination: (Destination) -> Unit,
) {
    SwitchRow(
        title = "Ask before downloading",
        subtitle = "Shows the file origin before each download starts.",
        checked = settings.confirmDownloads,
        onCheckedChange = { viewModel.setConfirmDownloads(it) },
    )
    CategoryRow("Download list", "Active, completed, and failed downloads") {
        onOpenDestination(Destination.DOWNLOADS)
    }
}

private fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "Follows system"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
}

private fun permissionLabel(permission: SitePermission): String = when (permission) {
    SitePermission.GEOLOCATION -> "Location"
    SitePermission.CAMERA -> "Camera"
    SitePermission.MICROPHONE -> "Microphone"
    SitePermission.NOTIFICATIONS -> "Notifications"
    SitePermission.MIDI -> "MIDI devices"
    SitePermission.PROTECTED_MEDIA -> "Protected content"
}
