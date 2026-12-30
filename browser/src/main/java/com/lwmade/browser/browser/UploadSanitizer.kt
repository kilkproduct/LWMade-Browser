package com.lwmade.browser.browser

import java.io.ByteArrayOutputStream

/**
 * Removes metadata from image files before they are uploaded to a site.
 *
 * Pure byte-level code (no Android types) so it can be unit-tested on the JVM.
 * It only ever removes whole metadata segments or chunks and copies everything else
 * byte for byte, so image data is not re-encoded and not altered.
 *
 * Coverage (exact):
 *  - JPEG: removes APP1 (Exif, XMP), APP3–APP13, APP15 and COM (comment) segments.
 *    Keeps JFIF (APP0), ICC colour profile (APP2), Adobe (APP14) and all image
 *    segments. Trailing bytes after the end-of-image marker are removed.
 *  - PNG: removes tEXt, zTXt, iTXt, eXIf and tIME chunks. Keeps all other chunks
 *    unchanged (CRCs stay valid). Bytes after IEND are removed.
 *  - WebP: removes EXIF and XMP chunks, clears the matching bits in the VP8X
 *    flags, and rewrites the RIFF size. Keeps the ICC profile and image chunks.
 *    Bytes after the declared RIFF end are removed.
 *
 * Anything else (PDF, Office files, audio, video) is NOT handled here and
 * must not be uploaded through this path. A malformed or truncated file returns
 * null so the caller can refuse it instead of uploading it unchanged.
 */
object UploadSanitizer {

    /** Output of a successful sanitization. [removed] lists what was dropped, for the UI. */
    data class Sanitized(
        val bytes: ByteArray,
        val format: Format,
        val removed: List<String>,
    )

    enum class Format(val mimeType: String, val extension: String) {
        JPEG("image/jpeg", "jpg"),
        PNG("image/png", "png"),
        WEBP("image/webp", "webp"),
    }

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Detects the format from the file's leading bytes. Never trusts a file name or MIME type. */
    fun detect(input: ByteArray): Format? = when {
        input.size >= 3 && input[0] == 0xFF.toByte() && input[1] == 0xD8.toByte() && input[2] == 0xFF.toByte() -> Format.JPEG
        input.size >= 8 && input.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE) -> Format.PNG
        input.size >= 12 && isAscii(input, 0, "RIFF") && isAscii(input, 8, "WEBP") -> Format.WEBP
        else -> null
    }

    fun sanitize(input: ByteArray): Sanitized? = when (detect(input)) {
        Format.JPEG -> sanitizeJpeg(input)
        Format.PNG -> sanitizePng(input)
        Format.WEBP -> sanitizeWebp(input)
        null -> null
    }

    // ---- JPEG --------------------------------------------------------------

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF

    /** Marker name for the removal report, or null if the segment is kept. */
    private fun jpegDropName(marker: Int): String? = when (marker) {
        0xE1 -> "Exif/XMP (APP1)"
        in 0xE3..0xED, 0xEF -> "application metadata (APP${marker - 0xE0})"
        0xFE -> "comment (COM)"
        else -> null
    }

    private fun sanitizeJpeg(input: ByteArray): Sanitized? {
        val n = input.size
        if (n < 4 || u8(input, 0) != 0xFF || u8(input, 1) != 0xD8) return null
        val out = ByteArrayOutputStream(n)
        val removed = LinkedHashSet<String>()
        out.write(0xFF)
        out.write(0xD8)
        var i = 2
        while (true) {
            if (i >= n || u8(input, i) != 0xFF) return null
            var m = i + 1
            while (m < n && u8(input, m) == 0xFF) m++ // fill bytes before a marker
            if (m >= n) return null
            val marker = u8(input, m)
            i = m + 1
            if (marker == 0xD9) { // EOI: end of image. Anything after it is dropped.
                out.write(0xFF)
                out.write(0xD9)
                return Sanitized(out.toByteArray(), Format.JPEG, removed.toList())
            }
            if (marker == 0x01 || marker in 0xD0..0xD7) { // standalone markers, no length field
                out.write(0xFF)
                out.write(marker)
                continue
            }
            if (i + 2 > n) return null
            val len = (u8(input, i) shl 8) or u8(input, i + 1)
            if (len < 2 || i + len > n) return null
            val drop = jpegDropName(marker)
            if (drop == null) {
                out.write(0xFF)
                out.write(marker)
                out.write(input, i, len)
            } else {
                removed.add(drop)
            }
            i += len
            if (marker == 0xDA) { // SOS: entropy-coded data follows, up to the next real marker
                var p = i
                while (true) {
                    if (p >= n) return null
                    if (u8(input, p) != 0xFF) { p++; continue }
                    if (p + 1 >= n) return null
                    val next = u8(input, p + 1)
                    when {
                        next == 0x00 || next in 0xD0..0xD7 -> p += 2 // stuffed byte or restart marker
                        next == 0xFF -> p += 1                       // fill byte
                        else -> break                                // next real marker
                    }
                }
                out.write(input, i, p - i)
                i = p
            }
        }
    }

    private fun isAscii(b: ByteArray, at: Int, text: String): Boolean =
        text.indices.all { b[at + it] == text[it].code.toByte() }

    // ---- WebP --------------------------------------------------------------

    private const val VP8X_EXIF_FLAG = 0x08
    private const val VP8X_XMP_FLAG = 0x04

    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong() or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24))

    private fun le32(v: Long): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte(),
    )

    private fun sanitizeWebp(input: ByteArray): Sanitized? {
        val n = input.size
        if (n < 12 || !isAscii(input, 0, "RIFF") || !isAscii(input, 8, "WEBP")) return null
        val riffEnd = u32le(input, 4) + 8
        if (riffEnd > n || riffEnd < 12) return null // declared size runs past the file
        val end = riffEnd.toInt()

        // Pass 1: walk the chunks and validate their sizes.
        data class Chunk(val type: String, val start: Int, val end: Int)
        val chunks = mutableListOf<Chunk>()
        var p = 12
        while (p < end) {
            if (p + 8 > end) return null
            val type = String(input, p, 4, Charsets.US_ASCII)
            // WebP FourCCs contain digits (VP8 , VP8X, VP8L) and spaces (XMP , VP8 ).
            if (type.any { !(it.isLetterOrDigit() || it == ' ') }) return null
            val size = u32le(input, p + 4)
            val dataEnd = p.toLong() + 8 + size
            if (dataEnd > end) return null
            // RIFF pads odd-sized chunks to an even length; the pad may be absent at the very end.
            val chunkEnd = minOf(end.toLong(), dataEnd + (size and 1L)).toInt()
            chunks.add(Chunk(type, p, chunkEnd))
            p = chunkEnd
        }
        if (p != end) return null

        // Pass 2: write every kept chunk byte for byte, except the VP8X flags are updated.
        val hasExif = chunks.any { it.type == "EXIF" }
        val hasXmp = chunks.any { it.type == "XMP " }
        val removed = LinkedHashSet<String>()
        if (hasExif) removed.add("Exif metadata (EXIF)")
        if (hasXmp) removed.add("XMP metadata (XMP)")
        val body = ByteArrayOutputStream(n)
        for (c in chunks) {
            when (c.type) {
                "EXIF", "XMP " -> Unit
                "VP8X" -> {
                    var flags = 0
                    if (hasExif) flags = flags or VP8X_EXIF_FLAG
                    if (hasXmp) flags = flags or VP8X_XMP_FLAG
                    val copy = input.copyOfRange(c.start, c.end)
                    if (copy.size >= 9) copy[8] = (u8(copy, 8) and flags.inv()).toByte()
                    body.write(copy)
                }
                else -> body.write(input, c.start, c.end - c.start)
            }
        }
        val payload = body.toByteArray()
        val out = ByteArrayOutputStream(12 + payload.size)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(le32(4L + payload.size))
        out.write("WEBP".toByteArray(Charsets.US_ASCII))
        out.write(payload)
        return Sanitized(out.toByteArray(), Format.WEBP, removed.toList())
    }

    // ---- PNG ---------------------------------------------------------------

    private val PNG_DROP_TYPES = setOf("tEXt", "zTXt", "iTXt", "eXIf", "tIME")

    private fun u32(b: ByteArray, i: Int): Long =
        ((u8(b, i).toLong() shl 24) or (u8(b, i + 1).toLong() shl 16) or
            (u8(b, i + 2).toLong() shl 8) or u8(b, i + 3).toLong())

    private fun sanitizePng(input: ByteArray): Sanitized? {
        val n = input.size
        if (n < 8 || !input.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) return null
        val out = ByteArrayOutputStream(n)
        val removed = LinkedHashSet<String>()
        out.write(input, 0, 8)
        var p = 8
        while (true) {
            if (p + 12 > n) return null // chunk header + CRC do not fit: truncated
            val len = u32(input, p)
            if (len > Int.MAX_VALUE - 12) return null
            val total = 12 + len.toInt()
            if (p.toLong() + total > n) return null
            val type = String(input, p + 4, 4, Charsets.US_ASCII)
            if (type.any { !it.isLetter() }) return null // chunk types are ASCII letters
            if (type in PNG_DROP_TYPES) {
                removed.add(
                    when (type) {
                        "eXIf" -> "Exif (eXIf)"
                        "tIME" -> "modification time (tIME)"
                        else -> "text chunk ($type)"
                    },
                )
            } else {
                out.write(input, p, total)
            }
            p += total
            if (type == "IEND") {
                return Sanitized(out.toByteArray(), Format.PNG, removed.toList())
            }
        }
    }
}
