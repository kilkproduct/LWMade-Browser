package com.lwmade.browser.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadSanitizerTest {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    /** JPEG marker segment: FF marker, 2-byte length (includes itself), payload. */
    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return b(0xFF, marker, len shr 8, len and 0xFF) + payload
    }

    private fun jpeg(vararg parts: ByteArray): ByteArray =
        parts.fold(b(0xFF, 0xD8)) { acc, p -> acc + p }

    private val jfif = seg(0xE0, "JFIF\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(9))
    private val exif = seg(0xE1, "Exif\u0000\u0000GPS-SECRET".toByteArray(Charsets.ISO_8859_1))
    private val comment = seg(0xFE, "hello".toByteArray(Charsets.ISO_8859_1))
    private val dqt = seg(0xDB, ByteArray(65) { 1 })
    private val sof = seg(0xC0, b(8, 0, 1, 0, 1, 1, 0x11, 0))
    private val sosHeader = seg(0xDA, b(1, 1, 0, 0, 0x3F, 0))
    private val entropy = b(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56)
    private val eoi = b(0xFF, 0xD9)

    @Test
    fun jpegExifAndCommentAreRemovedImageDataIsByteIdentical() {
        val input = jpeg(jfif, exif, comment, dqt, sof, sosHeader, entropy, eoi)
        val expected = jpeg(jfif, dqt, sof, sosHeader, entropy, eoi)
        val result = UploadSanitizer.sanitize(input)!!
        assertEquals(UploadSanitizer.Format.JPEG, result.format)
        assertArrayEquals(expected, result.bytes)
        assertTrue(result.removed.contains("Exif/XMP (APP1)"))
        assertTrue(result.removed.contains("comment (COM)"))
    }

    @Test
    fun jpegBytesAfterEndOfImageAreDropped() {
        val trailer = "GPS-SECRET-TRAILER".toByteArray(Charsets.ISO_8859_1)
        val input = jpeg(jfif, dqt, sof, sosHeader, entropy, eoi) + trailer
        val result = UploadSanitizer.sanitize(input)!!
        assertArrayEquals(jpeg(jfif, dqt, sof, sosHeader, entropy, eoi), result.bytes)
    }

    @Test
    fun progressiveJpegSecondScanIsParsedAndItsMetadataRemoved() {
        val secondScan = seg(0xDA, b(1, 1, 0, 0, 0x3F, 0)) + b(0x77, 0xFF, 0x00) + seg(0xE1, "Exif\u0000\u0000X".toByteArray())
        val input = jpeg(jfif, sof, sosHeader, entropy, secondScan, eoi)
        val expected = jpeg(jfif, sof, sosHeader, entropy, seg(0xDA, b(1, 1, 0, 0, 0x3F, 0)), b(0x77, 0xFF, 0x00), eoi)
        assertArrayEquals(expected, UploadSanitizer.sanitize(input)!!.bytes)
    }

    @Test
    fun jpegWithoutMetadataIsUnchanged() {
        val input = jpeg(jfif, dqt, sof, sosHeader, entropy, eoi)
        val result = UploadSanitizer.sanitize(input)!!
        assertArrayEquals(input, result.bytes)
        assertTrue(result.removed.isEmpty())
    }

    @Test
    fun malformedJpegIsRefused() {
        // Truncated before end of image.
        assertNull(UploadSanitizer.sanitize(jpeg(jfif, dqt, sof, sosHeader, entropy)))
        // Segment length runs past the end of the file.
        assertNull(UploadSanitizer.sanitize(b(0xFF, 0xD8, 0xFF, 0xE1, 0xFF, 0xFF, 0x00)))
        // Segment length below the minimum of 2.
        assertNull(UploadSanitizer.sanitize(b(0xFF, 0xD8, 0xFF, 0xE1, 0x00, 0x01, 0xD9)))
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val len = data.size
        val header = b(len ushr 24, (len ushr 16) and 0xFF, (len ushr 8) and 0xFF, len and 0xFF)
        return header + type.toByteArray(Charsets.US_ASCII) + data + b(0, 0, 0, 0) // CRC is copied, not checked
    }

    private val pngSig = b(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val ihdr = chunk("IHDR", ByteArray(13) { 0 })
    private val idat = chunk("IDAT", b(1, 2, 3, 4))
    private val iend = chunk("IEND", ByteArray(0))

    @Test
    fun pngTextExifAndTimeChunksAreRemoved() {
        val input = pngSig + ihdr + chunk("tEXt", "Author\u0000Me".toByteArray()) +
            chunk("eXIf", b(1, 2, 3)) + chunk("tIME", ByteArray(7)) + idat + iend
        val result = UploadSanitizer.sanitize(input)!!
        assertEquals(UploadSanitizer.Format.PNG, result.format)
        assertArrayEquals(pngSig + ihdr + idat + iend, result.bytes)
        assertTrue(result.removed.contains("Exif (eXIf)"))
        assertTrue(result.removed.contains("text chunk (tEXt)"))
    }

    @Test
    fun pngBytesAfterIendAreDropped() {
        val input = pngSig + ihdr + idat + iend + "TRAILING-GPS".toByteArray()
        assertArrayEquals(pngSig + ihdr + idat + iend, UploadSanitizer.sanitize(input)!!.bytes)
    }

    @Test
    fun truncatedPngIsRefused() {
        assertNull(UploadSanitizer.sanitize(pngSig + ihdr + idat)) // no IEND
        assertNull(UploadSanitizer.sanitize(pngSig + b(0, 0, 0, 99) + "IDAT".toByteArray())) // length past end
    }

    @Test
    fun formatIsDetectedFromBytesNotFromClaims() {
        assertEquals(UploadSanitizer.Format.PNG, UploadSanitizer.detect(pngSig + iend))
        // A WebP header that declares more data than the file holds is refused (see WebpSanitizerTest).
        assertNull(UploadSanitizer.sanitize("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        // A PDF is not handled by this sanitizer.
        assertNull(UploadSanitizer.sanitize("%PDF-1.7\n".toByteArray(Charsets.ISO_8859_1)))
        assertNull(UploadSanitizer.sanitize(ByteArray(0)))
    }
}
