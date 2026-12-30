package com.lwmade.browser.browser

import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import com.lwmade.browser.privacy.FingerprintPolicy
import com.lwmade.browser.privacy.PrivacyConfig

/**
 * Applies the secure WebView baseline (spec §8, §11; see docs/SECURITY.md).
 *
 * Deliberate choices and their rationale:
 * - Website tab WebViews get no JavaScript interfaces. The only bridge in the app
 *   is attached to the extension background WebView in ExtensionRuntime, which
 *   is confined to its own origin (see docs/SECURITY.md). Tab WebViews never get one.
 * - `mixedContentMode = NEVER_ALLOW`: no cleartext subresources on HTTPS pages.
 * - File/content access fully disabled; file-URL origins cannot read files.
 * - JavaScript is enabled by default (the modern web does not work without
 *   it) but new-window opening is disabled, and the user can turn JS off.
 * - DOM storage stays enabled (required by most sites); it is per-site data
 *   the user can clear. IndexedDB is not separately exposed by WebView.
 * - Safe Browsing is left on by default (essential security feature) unless
 *   the user turns it off in Settings; see docs/PRIVACY.md for what it sends.
 * - The default User-Agent is kept. Strings in it (device model, WebView
 *   version) are a documented fingerprinting exposure; see docs/PRIVACY.md.
 * - Desktop mode is a per-tab UA switch handled by the caller, off by default.
 */
object WebViewConfigurator {

    fun configure(webView: WebView, config: PrivacyConfig) {
        webView.settings.apply {
            javaScriptEnabled = config.javaScriptEnabled
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(!FingerprintPolicy.shouldDisableGeolocation(config))
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }

        // Safe Browsing toggle (WebSettings API; minSdk is 26).
        webView.settings.safeBrowsingEnabled = config.safeBrowsingEnabled

        CookieManager.getInstance().apply {
            setAcceptCookie(true) // first-party cookies: required by most sites
            setAcceptThirdPartyCookies(webView, !config.thirdPartyCookiesBlocked)
        }
    }

    /** Desktop UA string used in per-tab desktop mode (based on the default UA). */
    fun desktopUserAgent(webView: WebView): String {
        val fallback = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val current = webView.settings.userAgentString ?: return fallback
        // Keep the WebView token (sites often gate features on it) but present
        // a desktop platform. This is best-effort compatibility, not privacy theatre.
        return if (current.contains("Linux; Android")) {
            current.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
        } else {
            current
        }
    }

    fun applyDesktopMode(webView: WebView, desktop: Boolean, defaultUserAgent: String?) {
        webView.settings.userAgentString = if (desktop) desktopUserAgent(webView) else defaultUserAgent
    }
}
