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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import com.lwmade.browser.extensions.ExtensionManager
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
                var importDir: File? = null
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val dir = File(context.cacheDir, "extension-import-${System.currentTimeMillis()}")
                        importDir = dir
                        dir.mkdirs()
                        copyDocumentTree(context, uri, dir)
                        dir
                    }
                }
                result.onSuccess { dir ->
                    viewModel.installExtensionFromDirectory(dir)
                }.onFailure {
                    // Remove the partial copy; a failed import leaves nothing behind.
                    importDir?.deleteRecursively()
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
                "Extensions add features like extra ad blocking. uBlock Origin is included " +
                    "and already on. You can also install one from a folder.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            Button(
                onClick = { installLauncher.launch(null) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Install from folder…")
            }
            Text(
                "Choose the extension's folder. It's checked first, then appears below. " +
                    "Its permissions are listed on its card.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (extensions.isEmpty()) {
                EmptyState(
                    icon = { Icon(Icons.Default.AddCircle, contentDescription = null) },
                    title = "No extensions installed",
                    body = "Extensions you add appear here. Turn one off or remove it whenever you like; " +
                        "its settings stay on this device.",
                )
            } else {
                extensions.forEach { extension ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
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
                            val friendly = friendlyPermissions(extension.manifest.permissions)
                            if (friendly.isNotEmpty()) {
                                Text(
                                    "Needs permission to: ${friendly.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
            }

            TextButton(onClick = onOpenPrivacy, modifier = Modifier.padding(16.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Privacy dashboard")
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

/** Translates raw manifest permission names into plain-language capabilities. */
internal fun friendlyPermissions(permissions: List<String>): List<String> = permissions.mapNotNull { permission ->
    when (permission) {
        "webRequest", "webRequestBlocking" -> "block ads and trackers on the pages you visit"
        "<all_urls>", "*://*/*" -> "work on all websites"
        "storage" -> "save its settings on this device"
        "tabs" -> "see which tab you're on"
        "alarms" -> "run scheduled updates"
        "contextMenus" -> "add items to the page menu"
        "privacy" -> "respect your privacy settings"
        "windows" -> "open its own windows"
        "webNavigation" -> "notice when pages open"
        "notifications" -> "show notifications"
        "identity" -> "sign in to its own service"
        else -> null // Unknown permissions are not advertised to the user.
    }
}.distinct()

/**
 * Recursively copies a SAF tree into [destDir] (plain files; symlinks cannot
 * exist in SAF). Aborts as soon as the running total passes the installer's
 * package ceiling, so a huge picked folder cannot fill the cache before
 * validation ever runs.
 */
private fun copyDocumentTree(context: Context, treeUri: Uri, destDir: File): Int {
    val root = DocumentFile.fromTreeUri(context, treeUri) ?: error("unreadable folder")
    var count = 0
    var totalBytes = 0L
    fun walk(node: DocumentFile, dir: File) {
        dir.mkdirs()
        node.listFiles().forEach { child ->
            val name = child.name ?: return@forEach
            val safeName = name.replace("/", "_").replace("\\", "_")
            if (child.isDirectory) {
                walk(child, File(dir, safeName))
            } else if (child.isFile) {
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    File(dir, safeName).outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalBytes += read
                            require(totalBytes <= ExtensionManager.MAX_PACKAGE_BYTES) {
                                "extension package exceeds the 25 MB limit"
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                    count++
                }
            }
        }
    }
    walk(root, destDir)
    return count
}
