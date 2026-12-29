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
        // Use the app's singleton runtime: booting a second uBO instance in
        // the same process doubles renderer memory and makes boot flaky.
        val app = ApplicationProvider.getApplicationContext<LwmadeApplication>()
        return app.graph.extensionRuntime
    }

    @Test
    fun bundledUboInstallsBootsAndBlocksKnownAds() {
        val runtime = newRuntime()
        try {
            runtime.startAsync()

            // Poll until uBO's request listener is answering. The first
            // lists compile from bundled assets inside the background page;
            // on a cold emulator that takes minutes, not seconds.
            val deadline = System.currentTimeMillis() + 360_000
            var ready = false
            while (!ready && System.currentTimeMillis() < deadline) {
                Thread.sleep(500)
                ready = runtime.isReady
            }
            assertTrue(
                "uBlock background page never became ready (${runtime.debugStatus})",
                ready,
            )

            // Verdicts need a real tab: tabId -1 takes uBO's
            // behind-the-scene path, which upstream deliberately never
            // blocks by default. Syncing a tab dispatches
            // tabs.onCreated/onCommitted to the background page exactly
            // as real browsing does.
            val tabKey = "ubo-test-tab"
            val testTab = ExtensionRuntime.TabSnap(
                key = tabKey,
                url = "https://example.com/",
                title = "Example",
                loading = false,
            )
            runtime.syncTabs(listOf(testTab))
            runtime.onTabPageStarted(tabKey, "https://example.com/")

            // Tab events are dispatched asynchronously, and allow
            // verdicts are cached — so poll with sacrificial probe URLs
            // (distinct initiator = distinct cache key) until the
            // per-tab verdict path answers, then assert canonically.
            var tabPathLive = false
            var probeAttempt = 0
            val verdictDeadline = System.currentTimeMillis() + 60_000
            while (!tabPathLive && System.currentTimeMillis() < verdictDeadline) {
                // Re-sync in case another component's tab sync removed ours.
                runtime.syncTabs(listOf(testTab))
                val blocked = runtime.shouldBlock(
                    url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                    initiatorUrl = "https://example.com/?ubo-probe=${probeAttempt++}",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = tabKey,
                )
                // Require BOTH directions live: a blocked probe alone could
                // also come from suspend semantics cancelling everything.
                val allowed = runtime.shouldBlock(
                    url = "https://example.com/static/probe${probeAttempt}.js",
                    initiatorUrl = "https://example.com/?ubo-probe=${probeAttempt++}",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = tabKey,
                ) == false
                tabPathLive = blocked && allowed
                if (!tabPathLive) Thread.sleep(500)
            }
            // Bisect diagnostic (not an assert): a main-frame verdict
            // takes uBO's root-frame path; if even that allows, the
            // engine never matches at all.
            val mainFrameProbe = runtime.shouldBlock(
                url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                initiatorUrl = "https://example.com/",
                type = ResourceType.DOCUMENT,
                isMainFrame = true,
                method = "GET",
                tabKey = tabKey,
            )
            // Cache-poison discriminators (diagnostics only): a
            // cache-busting query and a different document host both
            // miss uBO's per-tab result cache for the canonical key.
            val cacheBustProbe = runtime.shouldBlock(
                url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?cb=1",
                initiatorUrl = "https://example.com/?cb=1",
                type = ResourceType.SCRIPT,
                isMainFrame = false,
                method = "GET",
                tabKey = tabKey,
            )
            val altDocProbe = runtime.shouldBlock(
                url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                initiatorUrl = "https://example.org/",
                type = ResourceType.SCRIPT,
                isMainFrame = false,
                method = "GET",
                tabKey = tabKey,
            )
            assertTrue(
                "uBO per-tab verdict path never answered (${runtime.debugStatus} mainFrameProbe=$mainFrameProbe cacheBust=$cacheBustProbe altDoc=$altDocProbe)",
                tabPathLive,
            )

            // Canonical blocked asserts. A single verdict evaluation can
            // lose the host's 500ms decision race against a busy bg page
            // (fail-open by design), so prime with cache-busting
            // initiators (same document host = same uBO cache key, host
            // cache bypassed) until the block lands, then assert the
            // exact canonical form.
            fun awaitBlocked(url: String): Boolean {
                val deadline = System.currentTimeMillis() + 30_000
                var attempt = 0
                while (System.currentTimeMillis() < deadline) {
                    val blocked = runtime.shouldBlock(
                        url = url,
                        initiatorUrl = "https://example.com/?ubo-canon=${attempt++}",
                        type = ResourceType.SCRIPT,
                        isMainFrame = false,
                        method = "GET",
                        tabKey = tabKey,
                    )
                    if (blocked) return true
                    Thread.sleep(500)
                }
                return false
            }

            // Canonical-key check: the same initiator the assertions report.
            // A timed-out evaluation fails open and is never cached, so retry
            // until uBO actually returns a block on this exact key. A single
            // attempt races the busy background page after readiness (seen
            // as a 500 ms timeout right after "background ready").
            fun awaitBlockedCanonical(url: String): Boolean {
                val deadline = System.currentTimeMillis() + 30_000
                while (System.currentTimeMillis() < deadline) {
                    val blocked = runtime.shouldBlock(
                        url = url,
                        initiatorUrl = "https://example.com/",
                        type = ResourceType.SCRIPT,
                        isMainFrame = false,
                        method = "GET",
                        tabKey = tabKey,
                    )
                    if (blocked) return true
                    Thread.sleep(500)
                }
                return false
            }

            // EasyList (bundled) blocks Google's ad script...
            assertTrue(
                "expected uBO to block pagead2.googlesyndication.com (${runtime.debugStatus})",
                awaitBlocked("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js") &&
                    awaitBlockedCanonical("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"),
            )
            // ...and EasyPrivacy blocks Google Analytics.
            assertTrue(
                "expected uBO to block google-analytics.com (${runtime.debugStatus})",
                awaitBlocked("https://www.google-analytics.com/analytics.js") &&
                    awaitBlockedCanonical("https://www.google-analytics.com/analytics.js"),
            )
            // First-party script is allowed.
            assertFalse(
                "expected first-party script to be allowed (${runtime.debugStatus})",
                runtime.shouldBlock(
                    url = "https://example.com/static/lib.js",
                    initiatorUrl = "https://example.com/",
                    type = ResourceType.SCRIPT,
                    isMainFrame = false,
                    method = "GET",
                    tabKey = tabKey,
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
