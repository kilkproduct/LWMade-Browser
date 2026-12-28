package com.lwmade.browser.extensions

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Bundled uBlock Origin: shipped in the APK as a zip asset and installed on
 * first launch into managed extension storage.
 *
 * Provenance: uBlock Origin 1.57.2 (GPL-3.0) — `github.com/gorhill/uBlock`
 * release sources assembled with the project's own `tools/make-chromium.sh`
 * steps (`copy-common-files.sh` + Chromium overlay + version meta), with
 * filter-list assets taken from `github.com/uBlockOrigin/uAssets`. The zip
 * in `assets/ubo/` carries upstream's `LICENSE.txt`.
 *
 * Update/removal rules:
 * - Reinstall happens only when the bundled version marker differs — an app
 *   update that still ships 1.57.2 never touches files or settings.
 * - The extension's `storage/` directory (its settings) survives package
 *   replacement and app updates.
 * - If the user removes uBlock Origin in the extension manager, a tombstone
 *   prevents silent reinstallation on the next launch.
 */
object BundledExtension {

    const val ID = "ublock-origin"
    const val VERSION = "1.57.2"
    const val ASSET_PATH = "ubo/ublock-origin-1.57.2.zip"

    private const val MARKER_FILE = ".lwmade-bundled-version"
    private const val TOMBSTONE_FILE = "ublock-origin.user-removed"

    private const val MAX_ENTRIES = 4096
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 32L * 1024 * 1024

    /**
     * Installs (or updates) the bundled extension if needed.
     * @return the installed extension, or null when the user removed it or
     * installation failed (callers treat null as "no bundled extension").
     */
    @Synchronized
    fun ensureInstalled(context: Context, manager: ExtensionManager): InstalledExtension? {
        val rootDir = manager.extensionDir(ID).parentFile ?: return null
        if (File(rootDir, TOMBSTONE_FILE).exists()) return null

        val destDir = manager.extensionDir(ID)
        val marker = File(destDir, MARKER_FILE)
        val upToDate = marker.takeIf { it.isFile }
            ?.let { runCatching { it.readText().trim() }.getOrNull() } == VERSION &&
            File(destDir, "manifest.json").isFile &&
            // A marker alone is not enough: an interrupted/partial copy must
            // re-extract instead of serving a half-installed package.
            File(destDir, "background.html").isFile &&
            File(destDir, "js/start.js").isFile &&
            File(destDir, "assets/assets.json").isFile

        if (!upToDate) {
            val manifestRaw = runCatching {
                context.assets.open(ASSET_PATH).use { input ->
                    extractToFreshDir(input, destDir)
                }
            }.getOrNull() ?: return null
            marker.writeText(VERSION)
            return manager.registerBundled(ID, manifestRaw)
        }

        val existing = manager.get(ID)
        if (existing != null) return existing
        // Files are current but metadata vanished (e.g. corrupt extensions.json): re-register.
        val manifestRaw = runCatching { File(destDir, "manifest.json").readText() }.getOrNull() ?: return null
        return manager.registerBundled(ID, manifestRaw)
    }

    /** Records that the user explicitly removed the bundled extension. */
    fun markUserRemoved(manager: ExtensionManager) {
        val rootDir = manager.extensionDir(ID).parentFile ?: return
        runCatching { File(rootDir, TOMBSTONE_FILE).writeText("removed") }
    }

    /**
     * Extracts [input] into [destDir], replacing package files but preserving
     * the `storage/` subtree. Returns the extracted manifest.json text.
     * Zip-slip is rejected entry by entry; sizes are capped defensively.
     */
    private fun extractToFreshDir(input: java.io.InputStream, destDir: File): String {
        destDir.mkdirs()
        val staging = File(destDir.parentFile, destDir.name + ".staging")
        staging.deleteRecursively()
        staging.mkdirs()
        val stagingRoot = staging.canonicalFile

        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "too many entries in bundled zip" }
                val target = File(staging, entry.name).canonicalFile
                require(target.path.startsWith(stagingRoot.path + File.separator)) {
                    "unsafe zip entry: ${entry.name}"
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    var written = 0L
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            written += read
                            totalBytes += read
                            require(written <= MAX_ENTRY_BYTES) { "bundled entry too large: ${entry.name}" }
                            require(totalBytes <= MAX_TOTAL_BYTES) { "bundled zip too large" }
                            out.write(buffer, 0, read)
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifestRaw = File(staging, "manifest.json").readText()
        require(
            (ManifestParser.parse(manifestRaw) as? ManifestResult.Success)?.manifest != null,
        ) { "bundled manifest.json does not parse" }

        // Swap staging into destDir, sparing the settings subtree.
        destDir.listFiles()?.forEach { child ->
            if (child.name != "storage") child.deleteRecursively()
        }
        staging.listFiles()?.forEach { child ->
            // copyTo does not reliably recurse into directories; without a
            // deep copy every subdirectory (js/, assets/, ...) goes missing
            // and the background page cannot boot.
            child.copyRecursively(File(destDir, child.name), overwrite = true)
        }
        staging.deleteRecursively()
        listOf("manifest.json", "background.html", "js/start.js", "js/vapi.js", "assets/assets.json")
            .forEach { required -> require(File(destDir, required).isFile) { "bundled file missing after install: $required" } }
        return manifestRaw
    }
}
