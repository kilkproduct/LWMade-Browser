package com.lwmade.browser.browser

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/**
 * Turns files the user picked into sanitized temporary copies for the page.
 *
 * The original file is only read, never modified or deleted. Each sanitized copy is
 * written to the app cache (`uploads/`) and served through a FileProvider URI. Copies are
 * removed by [clearStaged], which runs before each new picker and at startup. They are
 * not removed right after upload, because the WebView may still be reading them.
 */
class UploadStager(private val context: Context) {

    sealed interface Outcome {
        data class Ok(val uri: Uri, val removed: List<String>) : Outcome
        data class Refused(val reason: String) : Outcome
    }

    private val dir: File get() = File(context.cacheDir, "uploads")

    /** Blocking file IO. Call from a background dispatcher. */
    fun stage(source: Uri): Outcome {
        val bytes = runCatching {
            context.contentResolver.openInputStream(source)?.use { readCapped(it) }
        }.getOrNull() ?: return Outcome.Refused("The file could not be read.")
        if (bytes.size > MAX_BYTES) {
            return Outcome.Refused("The file is larger than ${MAX_BYTES / (1024 * 1024)} MB.")
        }
        val result = UploadSanitizer.sanitize(bytes)
            ?: return Outcome.Refused("This file is not a valid JPEG, PNG or WebP image.")
        return runCatching {
            dir.mkdirs()
            val file = File(dir, UUID.randomUUID().toString() + "." + result.format.extension)
            file.writeBytes(result.bytes)
            Outcome.Ok(
                FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file),
                result.removed,
            )
        }.getOrElse { Outcome.Refused("The sanitized copy could not be written.") }
    }

    /** Deletes all sanitized copies. Safe to call when none exist. */
    fun clearStaged() {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    /** Reads at most MAX_BYTES + 1 bytes, so an oversized file is detected without loading it all. */
    private fun readCapped(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > MAX_BYTES) return ByteArray(MAX_BYTES + 1)
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_BYTES = 25 * 1024 * 1024
        /** Must match the `<provider>` authority in the app manifest. */
        const val AUTHORITY_SUFFIX = ".uploads"
    }
}
