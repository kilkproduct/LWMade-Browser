package com.lwmade.browser.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchPatternTest {

    private fun matches(pattern: String, url: String): Boolean =
        MatchPattern.create(pattern)?.matches(url) == true

    @Test
    fun wildcardSchemeAndHost() {
        assertTrue(matches("*://*.example.com/*", "https://shop.example.com/a/b?x=1"))
        assertTrue(matches("*://*.example.com/*", "http://example.com/"))
        assertFalse(matches("*://*.example.com/*", "https://example.com.evil.com/"))
        assertFalse(matches("*://*.example.com/*", "ftp://shop.example.com/a"))
    }

    @Test
    fun exactPattern() {
        assertTrue(matches("https://example.com/foo*", "https://example.com/foobar"))
        assertFalse(matches("https://example.com/foo*", "http://example.com/foobar"))
        assertFalse(matches("https://example.com/foo*", "https://example.com/bar"))
        assertFalse(matches("https://example.com/foo*", "https://sub.example.com/foobar"))
    }

    @Test
    fun allUrls() {
        assertTrue(matches("<all_urls>", "https://anything.example/x"))
        assertTrue(matches("<all_urls>", "http://a.b/c"))
        assertFalse(matches("<all_urls>", "file:///etc/passwd"))
    }

    @Test
    fun hostWildcardAny() {
        assertTrue(matches("https://*/*", "https://deep.sub.example.org/path"))
    }

    @Test
    fun invalidPatternsReturnNull() {
        assertNull(MatchPattern.create("example.com/*"))
        assertNull(MatchPattern.create("https://"))
        assertNull(MatchPattern.create("gopher://example.com/*"))
        assertNull(MatchPattern.create("https://*.*.example.com/*"))
        assertNull(MatchPattern.create(""))
    }

    @Test
    fun pathEscaping() {
        // Dots in the path are literal, not regex any-char.
        assertTrue(matches("https://x.example/a.b", "https://x.example/a.b"))
        assertFalse(matches("https://x.example/a.b", "https://x.example/aXb"))
    }
}
