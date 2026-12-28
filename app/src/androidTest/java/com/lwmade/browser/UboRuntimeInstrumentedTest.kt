package com.lwmade.browser

import androidx.test.core.app.ApplicationProvider
import com.lwmade.browser.extensions.ExtensionRuntime
import com.lwmade.browser.privacy.ResourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bundled uBlock Origin runtime: installs from the APK asset, boots its
 * background page in a hidden WebView, and answers real blocking verdicts
 * for well-known ad/tracker endpoints from its bundled filter lists.
 */
class UboRuntimeInstrumentedTest {

    private fun newRuntime(): ExtensionRuntime {
        val app = ApplicationProvider.getApplicationContext<LwmadeApplication>()
        return ExtensionRuntime(app.applicationContext, app.graph.extensionManager)
    }

    @Test
    fun bundledUboInstallsBootsAndBlocksKnownAds() {
        val runtime = newRuntime()
        try {
            runtime.startAsync()

            // Poll until uBO's request listener is answering. The first
            // lists compile from bundled assets inside the background page.
            val deadline = System.currentTimeMillis() + 90_000
            var ready = false
            while (!ready && System.currentTimeMillis() < deadline) {
                runtime.shouldBlock(
                    url = "https://example.com/static/lib.js",
                    initiatorUrl = "https://example.com/",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = null,
                )
                ready = runtime.isReady
                if (!ready) Thread.sleep(500)
            }
            assertTrue("uBlock background page never became ready", ready)

            // EasyList (bundled) blocks Google's ad script...
            assertTrue(
                "expected uBO to block pagead2.googlesyndication.com",
                runtime.shouldBlock(
                    url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                    initiatorUrl = "https://example.com/",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = null,
                ),
            )
            // ...and EasyPrivacy blocks Google Analytics.
            assertTrue(
                "expected uBO to block google-analytics.com",
                runtime.shouldBlock(
                    url = "https://www.google-analytics.com/analytics.js",
                    initiatorUrl = "https://example.com/",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = null,
                ),
            )
            // First-party script is allowed.
            assertFalse(
                "expected first-party script to be allowed",
                runtime.shouldBlock(
                    url = "https://example.com/static/lib.js",
                    initiatorUrl = "https://example.com/",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = null,
                ),
            )

            // Disabling stops the runtime from answering (fails open).
            runtime.setEnabled(false)
            Thread.sleep(300)
            assertFalse(runtime.isRunning)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun extensionIdIsChromeStyle() {
        assertEquals(32, ExtensionRuntime.EXTENSION_ID.length)
        assertTrue(ExtensionRuntime.EXTENSION_ID.all { it in 'a'..'p' })
    }
}
