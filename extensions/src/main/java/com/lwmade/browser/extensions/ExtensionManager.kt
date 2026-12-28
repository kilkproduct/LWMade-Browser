package com.lwmade.browser.extensions

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** An installed extension as persisted by [ExtensionManager]. */
data class InstalledExtension(
    val id: String,
    val manifest: ExtensionManifest,
    val enabled: Boolean,
    val installedAtEpochMs: Long,
)

sealed interface InstallResult {
    data class Success(val extension: InstalledExtension) : InstallResult
    data class Failure(val error: InstallError) : InstallResult
}

sealed interface InstallError {
    data object SourceMissing : InstallError
    data object ManifestMissing : InstallError
    data class BadManifest(val error: ManifestError) : InstallError
    data object PackageTooLarge : InstallError
    data class UnsafePath(val path: String) : InstallError
    data object BackgroundUnsupported : InstallError
}

/**
 * Extension lifecycle: validated install from a local directory, enable /
 * disable, removal, and persistence.
 *
 * Install-time validation (spec §9, §11):
 * - `manifest.json` must exist and parse as MV2 (MV3 is rejected explicitly).
 * - User-installed extensions declaring a background page/scripts are
 *   rejected with [InstallError.BackgroundUnsupported]: the background
 *   runtime hosts only the bundled extension (see docs/EXTENSIONS.md).
 * - Package size is capped; every copied file must resolve inside the
 *   destination directory (canonical-path check defeats `../` tricks and
 *   symlink escapes within the source tree as far as plain file copying can).
 * - Installation is always an explicit user action (UI confirm), and the
 *   requested permissions are displayable before confirming ([InstalledExtension]
 *   is only reachable after [install] returns Success).
 */
class ExtensionManager(private val rootDir: File) {

    private val metadataFile = File(rootDir, "extensions.json")

    init {
        rootDir.mkdirs()
    }

    fun extensionDir(id: String): File = File(rootDir, sanitizeId(id))

    fun list(): List<InstalledExtension> {
        if (!metadataFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(metadataFile.readText())
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id")
                val manifest = (ManifestParser.parse(obj.optString("manifestJson")) as? ManifestResult.Success)
                    ?.manifest ?: return@mapNotNull null
                InstalledExtension(
                    id = id,
                    manifest = manifest,
                    enabled = obj.optBoolean("enabled", true),
                    installedAtEpochMs = obj.optLong("installedAtEpochMs", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun get(id: String): InstalledExtension? = list().firstOrNull { it.id == id }

    fun enabledExtensions(): List<InstalledExtension> = list().filter { it.enabled }

    /** Validates and copies [sourceDir] into managed storage. */
    fun install(sourceDir: File): InstallResult {
        if (!sourceDir.isDirectory) return InstallResult.Failure(InstallError.SourceMissing)
        val manifestFile = File(sourceDir, "manifest.json")
        if (!manifestFile.isFile) return InstallResult.Failure(InstallError.ManifestMissing)
        if (manifestFile.length() > MAX_MANIFEST_BYTES) {
            return InstallResult.Failure(InstallError.PackageTooLarge)
        }

        val manifest = when (val parsed = ManifestParser.parse(manifestFile.readText())) {
            is ManifestResult.Success -> parsed.manifest
            is ManifestResult.Failure -> return InstallResult.Failure(InstallError.BadManifest(parsed.error))
        }
        if (manifest.backgroundPage != null || manifest.backgroundScripts.isNotEmpty()) {
            return InstallResult.Failure(InstallError.BackgroundUnsupported)
        }

        // Size + path-safety preflight over the whole source tree.
        val sourceRoot = sourceDir.canonicalFile
        var totalBytes = 0L
        val files = sourceDir.walkTopDown().filter { it.isFile }.toList()
        for (file in files) {
            val canonical = file.canonicalFile
            if (!canonical.path.startsWith(sourceRoot.path + File.separator) && canonical != sourceRoot) {
                return InstallResult.Failure(InstallError.UnsafePath(file.path))
            }
            totalBytes += file.length()
            if (totalBytes > MAX_PACKAGE_BYTES) return InstallResult.Failure(InstallError.PackageTooLarge)
        }

        val id = UUID.randomUUID().toString()
        val destDir = extensionDir(id)
        destDir.mkdirs()
        val destRoot = destDir.canonicalFile
        for (file in files) {
            val relative = file.canonicalFile.relativeTo(sourceRoot)
            val target = File(destDir, relative.path).canonicalFile
            if (!target.path.startsWith(destRoot.path + File.separator)) {
                destDir.deleteRecursively()
                return InstallResult.Failure(InstallError.UnsafePath(file.path))
            }
            target.parentFile?.mkdirs()
            file.copyTo(target, overwrite = true)
        }

        val installed = InstalledExtension(
            id = id,
            manifest = manifest,
            enabled = true,
            installedAtEpochMs = System.currentTimeMillis(),
        )
        persist(list() + installed)
        return InstallResult.Success(installed)
    }

    /**
     * Registers the already-extracted bundled extension (files must already
     * be in [extensionDir]). Unlike [install], a background page is allowed:
     * bundled code is ours to wire to the runtime host. Re-registering keeps
     * the user's enabled flag and install timestamp.
     */
    fun registerBundled(id: String, manifestRawJson: String): InstalledExtension? {
        val manifest = (ManifestParser.parse(manifestRawJson) as? ManifestResult.Success)?.manifest
            ?: return null
        val existing = get(id)
        val installed = InstalledExtension(
            id = id,
            manifest = manifest,
            enabled = existing?.enabled ?: true,
            installedAtEpochMs = existing?.installedAtEpochMs ?: System.currentTimeMillis(),
        )
        persist(list().filter { it.id != id } + installed)
        return installed
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(list().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** Deletes the extension files, its isolated storage, and its metadata. */
    fun remove(id: String) {
        extensionDir(id).deleteRecursively()
        if (id == BundledExtension.ID) BundledExtension.markUserRemoved(this)
        persist(list().filter { it.id != id })
    }

    private fun persist(extensions: List<InstalledExtension>) {
        val array = JSONArray()
        extensions.forEach { ext ->
            array.put(
                JSONObject()
                    .put("id", ext.id)
                    .put("manifestJson", ManifestParser.toJson(ext.manifest))
                    .put("enabled", ext.enabled)
                    .put("installedAtEpochMs", ext.installedAtEpochMs),
            )
        }
        val tmp = File(rootDir, "extensions.json.tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(metadataFile)) {
            metadataFile.writeText(array.toString())
            tmp.delete()
        }
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object {
        const val MAX_MANIFEST_BYTES = 512 * 1024L
        const val MAX_PACKAGE_BYTES = 25 * 1024 * 1024L
    }
}
