package com.lwmade.browser.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPagePolicyTest {

    @Test
    fun extensionOriginIsAllowed() {
        assertTrue(BackgroundPagePolicy.allows("https", "lwmade.ubo"))
    }

    @Test
    fun foreignHostsAreDenied() {
        assertFalse(BackgroundPagePolicy.allows("https", "example.com"))
        assertFalse(BackgroundPagePolicy.allows("https", "lwmade.ubo.example.com"))
        assertFalse(BackgroundPagePolicy.allows("https", "evil.lwmade.ubo"))
    }

    @Test
    fun otherSchemesAreDeniedEvenOnTheExtensionHost() {
        assertFalse(BackgroundPagePolicy.allows("http", "lwmade.ubo"))
        assertFalse(BackgroundPagePolicy.allows("data", "lwmade.ubo"))
        assertFalse(BackgroundPagePolicy.allows("file", "lwmade.ubo"))
    }

    @Test
    fun missingUrlPartsAreDenied() {
        assertFalse(BackgroundPagePolicy.allows(null, "lwmade.ubo"))
        assertFalse(BackgroundPagePolicy.allows("https", null))
        assertFalse(BackgroundPagePolicy.allows(null, null))
    }
}
