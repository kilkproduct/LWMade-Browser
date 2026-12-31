package com.lwmade.browser.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class WebpSanitizerTest {

    private fun le32(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte(),
    )

    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)

    /** A RIFF chunk with its odd-length pad byte. */
    private fun chunk(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ascii(type))
        out.write(le32(payload.size))
        out.write(payload)
        if (payload.size % 2 == 1) out.write(0)
        return out.toByteArray()
    }

    private fun riff(vararg chunks: ByteArray): ByteArray {
        val body = chunks.fold(ByteArray(0)) { acc, c -> acc + c }
        return ascii("RIFF") + le32(4 + body.size) + ascii("WEBP") + body
    }

    /** VP8X payload: flags byte, then 3 reserved bytes, then canvas size (3+3 bytes). */
    private fun vp8x(flags: Int) = byteArrayOf(flags.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)

    private val image = chunk("VP8L", byteArrayOf(0x2F, 1, 2, 3, 4))
    private val icc = chunk("ICCP", byteArrayOf(9, 8, 7))

    @Test
    fun detectsWebpFromBytes() {
        assertEquals(UploadSanitizer.Format.WEBP, UploadSanitizer.detect(riff(image)))
    }

    @Test
    fun removesExifAndXmpAndClearsTheirFlags() {
        val exifFlag = 0x08
        val xmpFlag = 0x04
        val iccFlag = 0x20
        val input = riff(
            chunk("VP8X", vp8x(iccFlag or exifFlag or xmpFlag)),
            icc,
            image,
            chunk("EXIF", byteArrayOf(1, 2, 3, 4, 5)),
            chunk("XMP ", byteArrayOf(6, 7, 8, 9)),
        )
        val result = UploadSanitizer.sanitize(input)!!
        assertArrayEquals(riff(chunk("VP8X", vp8x(iccFlag)), icc, image), result.bytes)
        assertEquals(UploadSanitizer.Format.WEBP, result.format)
        assertEquals(2, result.removed.size)
    }

    @Test
    fun fileWithoutMetadataIsUnchanged() {
        val input = riff(chunk("VP8X", vp8x(0x20)), icc, image)
        val result = UploadSanitizer.sanitize(input)!!
        assertArrayEquals(input, result.bytes)
        assertEquals(0, result.removed.size)
    }

    @Test
    fun bytesAfterTheDeclaredEndAreRemoved() {
        val clean = riff(image)
        val result = UploadSanitizer.sanitize(clean + ascii("GPS-TAIL"))!!
        assertArrayEquals(clean, result.bytes)
    }

    @Test
    fun declaredSizePastTheFileIsRefused() {
        val clean = riff(image)
        val truncated = clean.copyOf(clean.size - 2)
        assertNull(UploadSanitizer.sanitize(truncated))
    }

    @Test
    fun chunkRunningPastTheRiffEndIsRefused() {
        // Chunk claims 100 bytes but only 4 follow.
        val bad = ascii("RIFF") + le32(4 + 8 + 4) + ascii("WEBP") + ascii("EXIF") + le32(100) + byteArrayOf(1, 2, 3, 4)
        assertNull(UploadSanitizer.sanitize(bad))
    }

    @Test
    fun lossyVp8ChunkWithDigitsIsKept() {
        // "VP8 " (lossy bitstream) contains a digit and a space; it must not be refused.
        val lossy = riff(chunk("VP8 ", byteArrayOf(1, 2, 3, 4, 5, 6)))
        assertArrayEquals(lossy, UploadSanitizer.sanitize(lossy)!!.bytes)
    }

    @Test
    fun invalidChunkTypeIsRefused() {
        val bad = riff(chunk("EX-F", byteArrayOf(1, 2)))
        assertNull(UploadSanitizer.sanitize(bad))
    }
}
