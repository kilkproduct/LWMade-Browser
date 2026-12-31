package com.lwmade.browser.browser

/**
 * Decides which file types the picker may offer for a page's file input.
 *
 * Only types [UploadSanitizer] can clean are offered. A page that asks only for other
 * types (PDF, video, documents, ...) gets no picker at all, so an unsanitized file can
 * never be uploaded through this path.
 */
object UploadPolicy {

    const val JPEG = "image/jpeg"
    const val PNG = "image/png"
    const val WEBP = "image/webp"

    /** Every type this path can sanitize. */
    val SUPPORTED: List<String> = listOf(JPEG, PNG, WEBP)

    /**
     * Returns the MIME types to offer for [accept] (the page's `accept` attribute, already
     * split into entries). An empty list means the page did not restrict types. Returns
     * null when the page asked only for types that cannot be sanitized.
     */
    fun offeredTypes(accept: Collection<String>): List<String>? {
        val entries = accept.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return SUPPORTED
        val out = LinkedHashSet<String>()
        for (entry in entries) {
            when (entry) {
                "*/*", "image/*" -> out.addAll(SUPPORTED)
                JPEG, "image/jpg", ".jpg", ".jpeg" -> out.add(JPEG)
                PNG, ".png" -> out.add(PNG)
                WEBP, ".webp" -> out.add(WEBP)
                else -> Unit // not sanitizable: ignored
            }
        }
        return if (out.isEmpty()) null else out.toList()
    }
}
