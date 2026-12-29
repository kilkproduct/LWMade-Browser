package com.lwmade.browser.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static audit of the extension host's JavaScript bridge exposure.
 *
 * The `__lwmadeHost` bridge gives JS a route into the host. A tab WebView is
 * reachable by every page the user visits, so the bridge must never be attached
 * to one. A nonce does not help: the page can read it. These checks fail the
 * build if that exposure comes back.
 *
 * Working directory for unit tests is the module directory (extensions/).
 */
class BridgeExposureAuditTest {

    private val runtimeSource: String by lazy {
        val file = File("src/main/java/com/lwmade/browser/extensions/ExtensionRuntime.kt")
        assertTrue("ExtensionRuntime.kt not found at ${file.absolutePath}", file.exists())
        file.readText()
    }

    @Test
    fun exactlyOneJavascriptInterfaceIsAttached() {
        val calls = Regex("""addJavascriptInterface\(""").findAll(runtimeSource).count()
        assertEquals("the host bridge must be attached in exactly one place", 1, calls)
    }

    @Test
    fun theOnlyBridgeIsAttachedToTheBackgroundWebView() {
        val line = runtimeSource.lineSequence().single { it.contains("addJavascriptInterface(") }
        assertTrue(
            "the bridge must be attached to the extension background WebView, not a tab: $line",
            line.contains("Bridge(webView)"),
        )
    }

    @Test
    fun tabWebViewsReceiveNoBridgeOrContentScript() {
        // prepareTabWebView must not attach a bridge or evaluate page scripts.
        val start = runtimeSource.indexOf("fun prepareTabWebView(")
        assertTrue("prepareTabWebView not found", start >= 0)
        val end = runtimeSource.indexOf("\n    }\n", start)
        val body = runtimeSource.substring(start, end)
        assertFalse("tab WebView must not get a bridge", body.contains("addJavascriptInterface"))
        assertFalse("tab WebView must not get a content script", body.contains("evaluateJavascript"))
        assertFalse("tab WebView must not get a document-start script", body.contains("addDocumentStartJavaScript"))
    }

    @Test
    fun noPageSideContentScriptShimRemains() {
        val shim = File("src/main/assets/ubo-shim/content.js")
        assertFalse("the page-side content shim must not ship: it was the only bridge client in pages", shim.exists())
    }

    @Test
    fun noRemainingReferencesToContentBridgeContext() {
        assertFalse(runtimeSource.contains("BridgeContext"))
        assertFalse(runtimeSource.contains("contentKindAllowlist"))
    }
}
