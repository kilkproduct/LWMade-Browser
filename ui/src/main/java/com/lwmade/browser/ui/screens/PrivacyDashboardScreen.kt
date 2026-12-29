package com.lwmade.browser.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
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
import java.io.InputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PrivacyDashboardScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsState()
    val stats by viewModel.engineStats.collectAsState()
    val ruleCount by viewModel.ruleCount.collectAsState()
    val filterLists by viewModel.filterLists.collectAsState()
    val blocking by viewModel.blockingUi.collectAsState()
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
                        val bytes = context.contentResolver.openInputStream(uri)?.use {
                            readBounded(it, MAX_IMPORT_BYTES)
                        } ?: error("empty file")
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
            // Tonal panel (no shadow-hoisting card): status icon + label, then
            // one definition row per counter. Counts stay scannable without a
            // hero-metric template.
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val blockingActive = viewModel.engineAvailable && settings.blockingEnabled
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (blockingActive) Icons.Default.CheckCircle else Icons.Default.Info,
                            contentDescription = null,
                            tint = if (blockingActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        Text(
                            "Tracker & ad blocking",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    if (!viewModel.engineAvailable) {
                        Text(
                            "Ad blocking isn't available in this build, so ads and trackers " +
                                "may load. Browsing continues normally, and statistics are " +
                                "unavailable rather than shown as zero.",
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
                        TextButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.padding(top = 4.dp),
                        ) { Text("Open Settings") }
                    } else {
                        val blockingUi = blocking
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            HeroStat(
                                value = blockingUi.sessionAds,
                                label = "Ads blocked",
                                modifier = Modifier.weight(1f),
                            )
                            HeroStat(
                                value = blockingUi.sessionTrackers,
                                label = "Trackers blocked",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            "$ruleCount rules from your lists are active.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        StatRow("Requests checked", blockingUi.sessionChecked)
                        StatRow("Other blocked", blockingUi.sessionOther)
                        StatRow("Allowed by exception rule", blockingUi.sessionExceptions)
                        // Shown separately: these come from the bundled extension, not the native engine.
                        StatRow("Extension blocks (uBlock Origin)", blockingUi.sessionExtensionBlocked)
                        if (blockingUi.lifetimeAds > 0 || blockingUi.lifetimeTrackers > 0) {
                            val fmt = NumberFormat.getIntegerInstance()
                            Text(
                                "All time: ${fmt.format(blockingUi.lifetimeAds)} ads · " +
                                    "${fmt.format(blockingUi.lifetimeTrackers)} trackers blocked",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }

            // --- Filter lists ---------------------------------------------------
            SectionHeader("Filter lists")
            Text(
                "Block ads and trackers with lists you choose. Nothing downloads until you tap Add.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (filterLists.isEmpty()) {
                Text(
                    "No filter lists yet. Blocking rules come from lists you add.",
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
                Button(
                    onClick = { showAddDialog = true },
                    shape = MaterialTheme.shapes.medium,
                ) { Text("Add from URL…") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("text/plain", "text/*")) },
                    shape = MaterialTheme.shapes.medium,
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
            SectionHeader("Device fingerprinting")
            FingerprintPolicy.defenses(viewModel.privacyConfig()).forEach { defense ->
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(defense.area, style = MaterialTheme.typography.titleSmall)
                    Text(
                        defense.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // --- Clear data ---------------------------------------------------------
            SectionHeader("Your data")
            OutlinedButton(
                onClick = { showClearDialog = true },
                shape = MaterialTheme.shapes.medium,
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
                CheckRow("Cookies, site storage & cache", cookiesAndCache) { cookiesAndCache = it }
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
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChecked(!checked) }
            .padding(vertical = 4.dp),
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

/**
 * Smoothly counts toward [target]. Jumps instantly when the user has asked
 * Android to minimize animation, or when the change is huge (e.g. first
 * load of lifetime totals) so numbers never sweep through nonsense values.
 */
@Composable
private fun animatedCount(target: Long): Long {
    val reduced = rememberReducedMotion()
    var current by remember { mutableLongStateOf(target) }
    LaunchedEffect(target) {
        if (reduced) {
            current = target
            return@LaunchedEffect
        }
        val from = current
        if (from == target) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) {
            val elapsed = withFrameMillis { it } - start
            val fraction = (elapsed / 450f).coerceIn(0f, 1f)
            val eased = 1f - (1f - fraction) * (1f - fraction)
            current = from + ((target - from) * eased).toLong()
            if (fraction >= 1f) break
        }
        current = target
    }
    return current
}

@Composable
private fun HeroStat(value: Long, label: String, modifier: Modifier = Modifier) {
    val displayed = animatedCount(value)
    Column(modifier = modifier) {
        Text(
            NumberFormat.getIntegerInstance().format(displayed),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatRow(label: String, value: Long) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            NumberFormat.getIntegerInstance().format(animatedCount(value)),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * Reads at most [maxBytes] from [input] and fails beyond that, instead of
 * loading an arbitrarily large user-picked file into memory first and
 * checking its size afterwards.
 */
private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        require(total <= maxBytes) { "file too large (12 MB cap)" }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private const val MAX_IMPORT_BYTES = 12 * 1024 * 1024

private val DATE_FORMAT = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

