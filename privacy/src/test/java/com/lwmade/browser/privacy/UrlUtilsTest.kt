package com.lwmade.browser.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors mirror rust-core/src/url_utils.rs tests — keep both green. */
class UrlUtilsTest {

    @Test
    fun hostExtraction() {
        assertEquals("example.com", UrlUtils.hostOf("https://Example.COM:8443/a?b=c"))
        assertEquals("sub.example.com", UrlUtils.hostOf("https://user:pass@sub.example.com/"))
        assertEquals("2001:db8::1", UrlUtils.hostOf("https://[2001:db8::1]:443/x"))
        assertEquals("cdn.example.net", UrlUtils.hostOf("//cdn.example.net/lib.js"))
        assertNull(UrlUtils.hostOf("about:blank"))
        assertNull(UrlUtils.hostOf("data:text/plain,hi"))
        assertNull(UrlUtils.hostOf(""))
        assertEquals("example.com", UrlUtils.hostOf("https://example.com./x"))
    }

    @Test
    fun registrableDomains() {
        assertEquals("example.com", UrlUtils.registrableDomain("www.example.com"))
        assertEquals("example.co.uk", UrlUtils.registrableDomain("a.b.example.co.uk"))
        assertEquals("example.com.au", UrlUtils.registrableDomain("deep.a.b.example.com.au"))
        assertEquals("example.com", UrlUtils.registrableDomain("example.com"))
        assertEquals("localhost", UrlUtils.registrableDomain("localhost"))
        assertEquals("192.168.0.1", UrlUtils.registrableDomain("192.168.0.1"))
    }

    @Test
    fun thirdPartyDetection() {
        assertTrue(UrlUtils.isThirdParty("https://ads.tracker.com/x.js", "https://news.site/article"))
        assertFalse(UrlUtils.isThirdParty("https://cdn.news.site/lib.js", "https://www.news.site/"))
        assertFalse(UrlUtils.isThirdParty("https://news.site/lib.js", ""))
        assertFalse(UrlUtils.isThirdParty("https://news.site/lib.js", "about:blank"))
        assertFalse(UrlUtils.isThirdParty("https://a.example.co.uk/x", "https://b.example.co.uk/"))
        assertTrue(UrlUtils.isThirdParty("https://a.other.co.uk/x", "https://b.example.co.uk/"))
    }

    @Test
    fun schemes() {
        assertEquals("https", UrlUtils.schemeOf("HTTPS://example.com"))
        assertEquals("", UrlUtils.schemeOf("/relative/path"))
        assertEquals("", UrlUtils.schemeOf("/path:with:colons"))
        assertTrue(UrlUtils.isHttpOrHttps("http://x.com"))
        assertFalse(UrlUtils.isHttpOrHttps("file:///etc/passwd"))
        assertTrue(UrlUtils.isWebSocket("wss://x.com/socket"))
    }
}
