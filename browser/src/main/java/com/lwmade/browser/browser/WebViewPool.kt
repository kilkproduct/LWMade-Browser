package com.lwmade.browser.browser

import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import com.lwmade.browser.privacy.PrivacyConfig

/**
 * Owns one WebView per tab and their lifecycle.
 *
 * WebViews are expensive; the pool creates them lazily (first display),
 * keeps hidden tabs' WebViews alive (preserving page state), and destroys
 * them deterministically on tab close. Destruction detach -> removeAllViews
 * -> destroy() follows the documented WebView teardown order to avoid leaks
 * (notably the Activity-context leak: WebViews are created with the
 * application context only when the caller supplies it).
 */
class WebViewPool(
    private val appContext: Context,
    private val configProvider: () -> PrivacyConfig,
) {
    private val webViews = mutableMapOf<String, WebView>()
    private val isolatedTabs = mutableSetOf<String>()

    /** True when the tab's WebView is bound to its own private profile. */
    fun isIsolated(tabId: String): Boolean = tabId in isolatedTabs

    /** Returns the WebView for [tabId], creating and configuring it if needed. */
    fun getOrCreate(
        tabId: String,
        isPrivate: Boolean = false,
        clientFactory: (WebView) -> Pair<LwmadeWebViewClient, LwmadeWebChromeClient>,
    ): WebView {
        webViews[tabId]?.let { return it }
        val webView = WebView(appContext)
        // Bind before any client, setting or load touches the WebView.
        if (isPrivate && PrivateProfiles.bind(webView)) isolatedTabs.add(tabId)
        val (viewClient, chromeClient) = clientFactory(webView)
        webView.webViewClient = viewClient
        webView.webChromeClient = chromeClient
        WebViewConfigurator.configure(webView, configProvider())
        FingerprintShield.registerIfEnabled(webView, configProvider(), isPrivate)
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        webViews[tabId] = webView
        return webView
    }

    fun peek(tabId: String): WebView? = webViews[tabId]

    /** Detaches and destroys the tab's WebView. Safe to call when absent. */
    fun destroy(tabId: String) {
        val webView = webViews.remove(tabId) ?: return
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.removeAllViews()
        webView.destroy()
    }

    /** Re-applies privacy settings to every live WebView (e.g. JS toggle changed). */
    fun reconfigureAll() {
        webViews.values.forEach { WebViewConfigurator.configure(it, configProvider()) }
    }

    fun pauseAll() = webViews.values.forEach { it.onPause() }

    fun resumeAll() = webViews.values.forEach { it.onResume() }

    fun destroyAll() {
        webViews.keys.toList().forEach { destroy(it) }
    }
}
