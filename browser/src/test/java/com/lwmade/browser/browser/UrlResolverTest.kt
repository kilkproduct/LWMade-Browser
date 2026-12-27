package com.lwmade.browser.browser

import com.lwmade.browser.storage.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlResolverTest {

    private val engine = SearchEngine.DUCKDUCKGO

    @Test
    fun bareHostsGetHttps() {
        assertEquals("https://example.com", UrlResolver.resolve("example.com", engine))
        assertEquals("https://www.example.com/path?q=1", UrlResolver.resolve("www.example.com/path?q=1", engine))
        assertEquals("https://localhost:8080/admin", UrlResolver.resolve("localhost:8080/admin", engine))
        assertEquals("https://192.168.1.1/router", UrlResolver.resolve("192.168.1.1/router", engine))
    }

    @Test
    fun explicitSchemesKept() {
        assertEquals("http://example.com", UrlResolver.resolve("http://example.com", engine))
        assertEquals("https://example.com/x", UrlResolver.resolve("https://example.com/x", engine))
        assertEquals("about:blank", UrlResolver.resolve("about:blank", engine))
    }

    @Test
    fun dangerousSchemesRejected() {
        assertNull(UrlResolver.resolve("javascript:alert(1)", engine))
        assertNull(UrlResolver.resolve("file:///etc/passwd", engine))
        assertNull(UrlResolver.resolve("content://com.android.contacts/", engine))
        assertNull(UrlResolver.resolve("data:text/html,<script>", engine))
        assertNull(UrlResolver.resolve("intent://x/#Intent;scheme=https;end", engine))
        assertNull(UrlResolver.resolve("", engine))
        assertNull(UrlResolver.resolve("   ", engine))
    }

    @Test
    fun searchesOtherwise() {
        val result = UrlResolver.resolve("best privacy browser", engine)
        assertTrue(result!!.startsWith("https://duckduckgo.com/?q="))
        assertTrue(result.contains("best+privacy+browser"))
        // Single word without a dot is a search, not a host.
        assertTrue(UrlResolver.resolve("wikipedia", engine)!!.contains("q=wikipedia"))
        // Spaces force a search even with a dot present.
        assertTrue(UrlResolver.resolve("example .com", engine)!!.contains("duckduckgo"))
    }

    @Test
    fun searchEngineTemplatesAreSubstitutable() {
        SearchEngine.entries.forEach { engine ->
            assertTrue(engine.queryTemplate.contains("%s"))
            assertTrue(UrlResolver.search("a b", engine).contains("a+b"))
        }
    }
}
