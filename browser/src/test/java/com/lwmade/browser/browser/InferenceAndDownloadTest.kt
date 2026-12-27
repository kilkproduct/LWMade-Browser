package com.lwmade.browser.browser

import com.lwmade.browser.privacy.ResourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InferenceAndDownloadTest {

    @Test
    fun mainFrameIsDocument() {
        assertEquals(
            ResourceType.DOCUMENT,
            ResourceTypeInference.infer("https://x.example/page.html", emptyMap(), isMainFrame = true),
        )
    }

    @Test
    fun websocketSchemeWins() {
        assertEquals(
            ResourceType.WEBSOCKET,
            ResourceTypeInference.infer("wss://x.example/socket", emptyMap(), isMainFrame = false),
        )
    }

    @Test
    fun xhrHeaderDetected() {
        assertEquals(
            ResourceType.XML_HTTP_REQUEST,
            ResourceTypeInference.infer(
                "https://x.example/api/data.json",
                mapOf("X-Requested-With" to "XMLHttpRequest"),
                isMainFrame = false,
            ),
        )
    }

    @Test
    fun acceptHeaderBeatsExtension() {
        assertEquals(
            ResourceType.STYLESHEET,
            ResourceTypeInference.infer("https://x.example/weird", mapOf("Accept" to "text/css,*/*"), false),
        )
        assertEquals(
            ResourceType.IMAGE,
            ResourceTypeInference.infer("https://x.example/pic", mapOf("Accept" to "image/avif,*/*"), false),
        )
    }

    @Test
    fun extensionFallback() {
        assertEquals(ResourceType.SCRIPT, ResourceTypeInference.infer("https://x/a.JS", emptyMap(), false))
        assertEquals(ResourceType.FONT, ResourceTypeInference.infer("https://x/f.woff2?v=3", emptyMap(), false))
        assertEquals(ResourceType.MEDIA, ResourceTypeInference.infer("https://x/v.mp4", emptyMap(), false))
        assertEquals(ResourceType.OTHER, ResourceTypeInference.infer("https://x/api", emptyMap(), false))
    }

    @Test
    fun fileNameSanitization() {
        assertEquals("report.pdf", DownloadHandler.sanitizeFileName("report.pdf"))
        assertEquals("a_b_c.txt", DownloadHandler.sanitizeFileName("a/b\\c.txt"))
        assertFalse(DownloadHandler.sanitizeFileName("../../etc/passwd").contains(".."))
        assertFalse(DownloadHandler.sanitizeFileName("...hidden").startsWith("."))
        assertEquals("download", DownloadHandler.sanitizeFileName(""))
        assertTrue(DownloadHandler.sanitizeFileName("x".repeat(500)).length <= 180)
    }
}
