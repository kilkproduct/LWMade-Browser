package com.lwmade.browser.ui.screens

import android.content.Context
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.documentfile.provider.DocumentFile
import com.lwmade.browser.extensions.ApiSupport
import com.lwmade.browser.extensions.ExtensionCapabilities
import com.lwmade.browser.extensions.InstalledExtension
import com.lwmade.browser.ui.viewmodel.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Extension manager: install/remove/enable user-chosen MV2 extensions and
 * inspect the capability matrix. Nothing is installed silently; the install
 * flow copies a user-picked folder, after which the manager validates the
 * manifest (MV3 and background scripts are rejected with clear reasons).
 */
@Composable
fun ExtensionsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
    onOpenPrivacy: () -> Unit,
) {
    val extensions by viewModel.extensions.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingRemove by remember { mutableStateOf<InstalledExtension?>(null) }

    val installLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val importDir = File(context.cacheDir, "extension-import-${System.currentTimeMillis()}")
                        importDir.mkdirs()
                        copyDocumentTree(context, uri, importDir)
                        importDir
                    }
                }
                result.onSuccess { dir ->
                    viewModel.installExtensionFromDirectory(dir)
                }.onFailure {
                    viewModel.showMessage("Couldn't read that folder: ${it.message}")
                }
            }
        }
    }

    LaunchedEffect(Unit) { viewModel.refreshExtensions() }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = "Extensions", onBack = onBack)

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        ) {
            Text(
                "Manifest V2 compatibility layer (capability-based). Only the APIs listed " +
                    "below as Supported/Partial actually work; everything else fails with a " +
                    "clear error. Full details in docs/EXTENSIONS.md.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            Button(
                onClick = { installLauncher.launch(null) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Install from folder…")
            }
            Text(
                "Pick the folder containing the extension's manifest.json. It is validated " +
                    "and copied into app storage; permissions are shown before use.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (extensions.isEmpty()) {
                EmptyState(
                    icon = { Icon(Icons.Default.AddCircle, contentDescription = null) },
                    title = "No extensions installed",
                    body = "Extensions you install appear here. You can disable or remove them at any time; " +
                        "their data stays in isolated per-extension storage.",
                )
            } else {
                extensions.forEach { extension ->
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        extension.manifest.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "Version ${extension.manifest.version}" +
                                            extension.manifest.description?.let { " · $it" }.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Switch(
                                    checked = extension.enabled,
                                    onCheckedChange = { viewModel.setExtensionEnabled(extension, it) },
                                )
                                IconButton(onClick = { pendingRemove = extension }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove extension")
                                }
                            }
                            if (extension.manifest.permissions.isNotEmpty()) {
                                Text(
                                    "Permissions: ${extension.manifest.permissions.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            if (extension.manifest.contentScripts.isNotEmpty()) {
                                Text(
                                    "Content scripts: ${extension.manifest.contentScripts.size} rule set(s), " +
                                        "patterns: ${extension.manifest.contentScripts.flatMap { it.matches }.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            extension.manifest.defaultPopup?.let { popup ->
                                Text(
                                    "Popup: $popup (PARTIAL — rendered when the UI host is present)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            Text(
                "Capability matrix",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
            )
            ExtensionCapabilities.matrix.forEach { capability ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(capability.api, style = MaterialTheme.typography.titleSmall)
                        Text(
                            capability.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                when (capability.support) {
                                    ApiSupport.SUPPORTED -> "Supported"
                                    ApiSupport.PARTIAL -> "Partial"
                                    ApiSupport.UNSUPPORTED -> "Unsupported"
                                },
                            )
                        },
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            TextButton(onClick = onOpenPrivacy, modifier = Modifier.padding(16.dp)) {
                Text("Extension data and privacy notes are covered in the developer docs (docs/EXTENSIONS.md).")
            }
        }
    }

    pendingRemove?.let { extension ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove ${extension.manifest.name}?") },
            text = { Text("The extension files and its isolated storage will be deleted. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeExtension(extension)
                    pendingRemove = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel") }
            },
        )
    }
}

/** Recursively copies a SAF tree into [destDir] (plain files; symlinks cannot exist in SAF). */
private fun copyDocumentTree(context: Context, treeUri: Uri, destDir: File): Int {
    val root = DocumentFile.fromTreeUri(context, treeUri) ?: error("unreadable folder")
    var count = 0
    fun walk(node: DocumentFile, dir: File) {
        dir.mkdirs()
        node.listFiles().forEach { child ->
            val name = child.name ?: return@forEach
            val safeName = name.replace("/", "_").replace("\\", "_")
            if (child.isDirectory) {
                walk(child, File(dir, safeName))
            } else if (child.isFile) {
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    File(dir, safeName).outputStream().use { output -> input.copyTo(output) }
                    count++
                }
            }
        }
    }
    walk(root, destDir)
    return count
}
