package com.lwmade.browser.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.privacy.FingerprintPolicy
import com.lwmade.browser.storage.FilterListStore
import com.lwmade.browser.ui.viewmodel.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PrivacyDashboardScreen(viewModel: BrowserViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsState()
    val stats by viewModel.engineStats.collectAsState()
    val ruleCount by viewModel.ruleCount.collectAsState()
    val filterLists by viewModel.filterLists.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showAddDialog by remember { mutableStateOf(false) }
    var suggestedUrl by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = queryDisplayName(context, uri) ?: "Imported list"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("empty file")
                        require(bytes.size <= 12 * 1024 * 1024) { "file too large (12 MB cap)" }
                        name to bytes.toString(Charsets.UTF_8)
                    }
                }
                imported.onSuccess { (name, text) -> viewModel.importFilterListText(name, text) }
                    .onFailure { viewModel.showMessage("Import failed: ${it.message}") }
            }
        }
    }

    LaunchedEffect(Unit) { viewModel.refreshFilterLists() }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = "Privacy dashboard", onBack = onBack)

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        ) {
            // --- Engine status -------------------------------------------------
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Tracker & ad blocking", style = MaterialTheme.typography.titleMedium)
                    if (!viewModel.engineAvailable) {
                        Text(
                            "Filter engine unavailable: this build has no native library " +
                                "(liblwmade_core.so), so no requests are being blocked. " +
                                "See BUILDING.md for the Rust Android build steps.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else if (!settings.blockingEnabled) {
                        Text(
                            "Blocking is turned off in Settings.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        Text(
                            "$ruleCount rules loaded · ${stats.checked} requests checked this session · " +
                                "${stats.blocked} blocked · ${stats.exceptions} allowed by exception rule.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            // --- Filter lists ---------------------------------------------------
            Text(
                "Filter lists",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
            )
            Text(
                "Lists are downloaded only when you add them here. You can inspect every source URL below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (filterLists.isEmpty()) {
                Text(
                    "No filter lists yet — blocking rules come from lists you add.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                filterLists.forEach { list ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                list.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                list.sourceUrl.ifBlank { "Imported from file" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (list.updatedAtEpochMs > 0) {
                                Text(
                                    "Updated ${DATE_FORMAT.format(Date(list.updatedAtEpochMs))}" +
                                        (if (list.lastParseSummary.isNotBlank()) " · ${list.lastParseSummary}" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (list.sourceUrl.isNotBlank()) {
                            IconButton(onClick = { viewModel.updateFilterList(list) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Update ${list.title}")
                            }
                        }
                        Switch(
                            checked = list.enabled,
                            onCheckedChange = { viewModel.setFilterListEnabled(list, it) },
                        )
                        IconButton(onClick = { viewModel.removeFilterList(list) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove ${list.title}")
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Button(onClick = { showAddDialog = true }) { Text("Add from URL…") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("text/plain", "text/*")) },
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("Import file…") }
            }

            Text(
                "Suggested lists (added only if you tap one):",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(modifier = Modifier.padding(horizontal = 16.dp)) {
                FilterListStore.SUGGESTED_LISTS.take(2).forEach { (name, url) ->
                    AssistChip(
                        onClick = { suggestedUrl = url; showAddDialog = true },
                        label = { Text(name) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                FilterListStore.SUGGESTED_LISTS.drop(2).forEach { (name, url) ->
                    AssistChip(
                        onClick = { suggestedUrl = url; showAddDialog = true },
                        label = { Text(name) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }

            // --- Fingerprinting ---------------------------------------------------
            Text(
                "Fingerprinting defenses",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
            )
            Text(
                "Only defenses Android System WebView actually supports are claimed. " +
                    "Unsupported surfaces are listed as unsupported — see PRIVACY.md.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            FingerprintPolicy.defenses(viewModel.privacyConfig()).forEach { defense ->
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            defense.area,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        AssistChip(
                            onClick = {},
                            label = { Text(defense.status.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        )
                    }
                    Text(
                        defense.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // --- Clear data ---------------------------------------------------------
            Text(
                "Your data",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
            )
            OutlinedButton(
                onClick = { showClearDialog = true },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) { Text("Clear browsing data…") }
            Text(
                "Bookmarks and settings are kept unless you choose otherwise. " +
                    "Private-tab visits were never stored.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    if (showAddDialog) {
        AddFilterListDialog(
            initialUrl = suggestedUrl.orEmpty(),
            onDismiss = {
                showAddDialog = false
                suggestedUrl = null
            },
            onConfirm = { title, url ->
                showAddDialog = false
                suggestedUrl = null
                viewModel.addFilterListFromUrl(title, url)
            },
        )
    }

    if (showClearDialog) {
        ClearDataDialog(
            onDismiss = { showClearDialog = false },
            onConfirm = { history, cookiesAndCache, downloads ->
                showClearDialog = false
                viewModel.clearBrowsingData(history, cookiesAndCache, downloads)
            },
        )
    }
}

@Composable
private fun AddFilterListDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    val urlValid = url.startsWith("https://") && url.length > 8

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add filter list") },
        text = {
            Column {
                Text(
                    if (urlValid) {
                        "This will download a filter list from:\n$url"
                    } else {
                        "Enter an https:// URL of an EasyList-format text file. Nothing is downloaded until you tap Add."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("List URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    isError = url.isNotEmpty() && !urlValid,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim(), url.trim()) },
                enabled = urlValid,
            ) { Text("Add list") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ClearDataDialog(
    onDismiss: () -> Unit,
    onConfirm: (history: Boolean, cookiesAndCache: Boolean, downloads: Boolean) -> Unit,
) {
    var history by remember { mutableStateOf(true) }
    var cookiesAndCache by remember { mutableStateOf(true) }
    var downloads by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear browsing data") },
        text = {
            Column {
                CheckRow("Browsing history", history) { history = it }
                CheckRow("Cookies & cache", cookiesAndCache) { cookiesAndCache = it }
                CheckRow("Download records & files (via Download Manager)", downloads) { downloads = it }
                Text(
                    "Bookmarks, settings and filter lists are kept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(history, cookiesAndCache, downloads) },
                enabled = history || cookiesAndCache || downloads,
            ) { Text("Clear selected") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChecked)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0) return cursor.getString(index)
        }
    }
    return null
}

private val DATE_FORMAT = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

// DefenseStatus is referenced via the model; keep the import meaningful for readers.
@Suppress("unused")
private val defenseStatusType: DefenseStatus? = null
