package com.lwmade.browser.browser

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lwmade.browser.privacy.Decision
import com.lwmade.browser.privacy.FilterEngine
import com.lwmade.browser.privacy.PrivacyConfig
import com.lwmade.browser.privacy.UrlUtils
import java.io.ByteArrayInputStream

/** Events from the WebView client, consumed by the browser layer (ViewModel). */
interface WebViewClientCallbacks {
    fun onPageStarted(url: String)
    fun onPageFinished(url: String, title: String)
    fun onVisitedHistory(url: String, isReload: Boolean)
    fun onBlockedRequest(url: String)
    /** The bundled extension (uBlock Origin) blocked this request. */
    fun onExtensionBlockedRequest(url: String) {}
    fun onExceptionRequest(url: String) {}
    fun onReceivedError(url: String, description: String, isMainFrame: Boolean)
    fun onReceivedHttpError(url: String, statusCode: Int, isMainFrame: Boolean) {}
    /** @return true if the scheme was handed off (tel:, mailto:, …). */
    fun onExternalScheme(uri: Uri): Boolean
    /** The WebView renderer process died; the tab's WebView must be recreated. */
    fun onRenderProcessGone() {}
}

/**
 * Request interception and navigation policy — the heart of ad/tracker blocking.
 *
 * Blocking path: [shouldInterceptRequest] consults the Rust filter engine for
 * http/https/ws/wss requests and substitutes an empty response for blocked
 * ones. Known coverage limits (service workers, cached responses, native
 * requests, WebSockets on some WebView builds — see
 * docs/WEBVIEW_LIMITATIONS.md) apply; nothing here claims otherwise.
 */
class LwmadeWebViewClient(
    private val filterEngine: FilterEngine,
    private val configProvider: () -> PrivacyConfig,
    private val callbacks: WebViewClientCallbacks,
    /**
     * Bundled-extension request verdict, consulted only when the Rust engine
     * allows a request. Runs on the binder thread; must be thread-safe and
     * fast (the runtime memoizes verdicts). Null disables the extension path.
     */
    private val extensionBlocker: ((url: String, initiatorUrl: String, type: com.lwmade.browser.privacy.ResourceType, isMainFrame: Boolean, method: String) -> Boolean)? = null,
    /** Private tabs get their own fingerprint farbling key (see FingerprintShield). */
    private val isPrivateTab: Boolean = false,
) : WebViewClient() {

    /**
     * URL of the page currently being shown by this tab, learned on the UI
     * thread (navigation callbacks). [shouldInterceptRequest] runs on a
     * WebView binder thread where calling any WebView method (including
     * `view.url`) throws RuntimeException ("A WebView method was called on
     * thread ... All WebView methods must be called on the same thread"),
     * which used to crash the app on the first network request of every
     * page load once the native engine was present. Reading this volatile
     * field instead is thread-safe and needs no WebView call.
     */
    @Volatile
    private var currentPageUrl: String = ""

    @Suppress("DEPRECATION") // pre-API-21 overload; our minSdk is 26, kept for completeness
    override fun shouldInterceptRequest(view: WebView, url: String?): WebResourceResponse? = null

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url?.toString() ?: return null
        val scheme = UrlUtils.schemeOf(url)
        // Only network schemes are classified; data:/blob:/about: etc. pass through.
        if (scheme !in INTERCEPTABLE_SCHEMES) return null

        // The extension origin is served only inside the hidden background
        // WebView; user tabs must never load (or be navigated to) it.
        if (request.url?.host == "lwmade.ubo") return emptyResponse()

        val config = configProvider()
        if (!config.blockingEnabled) return null

        // Never touch `view` here: this runs on a binder thread (see above).
        // Main-frame requests are first-party by definition; subresources are
        // classified against the last page URL reported on the UI thread.
        val sourceUrl = if (request.isForMainFrame) url else currentPageUrl
        val type = if (scheme == "ws" || scheme == "wss") {
            com.lwmade.browser.privacy.ResourceType.WEBSOCKET
        } else {
            ResourceTypeInference.infer(url, request.requestHeaders ?: emptyMap(), request.isForMainFrame)
        }

        if (filterEngine.isAvailable) {
            when (filterEngine.check(url, sourceUrl, type)) {
                Decision.BLOCK -> {
                    callbacks.onBlockedRequest(url)
                    return emptyResponse()
                }
                Decision.EXCEPTION -> callbacks.onExceptionRequest(url)
                Decision.ALLOW -> Unit
            }
        }

        // Bundled extension gets the final word on requests the Rust engine
        // allowed (it also applies cosmetic/scriptlet features from content
        // scripts, which the engine cannot).
        val blocker = extensionBlocker
        if (blocker != null &&
            blocker(url, sourceUrl, type, request.isForMainFrame, request.method ?: "GET")
        ) {
            callbacks.onExtensionBlockedRequest(url)
            return emptyResponse()
        }
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url ?: return true
        if (UrlUtils.isHttpOrHttps(uri.toString())) currentPageUrl = uri.toString()
        return handleNavigation(uri)
    }

    @Suppress("DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return true
        return handleNavigation(uri)
    }

    /**
     * @return true when the WebView must NOT load the URL itself.
     * http/https load normally; tel/mailto/sms/intent are handed to Android;
     * everything else (file:, content:, javascript:, data:, …) is blocked.
     */
    private fun handleNavigation(uri: Uri): Boolean {
        if (uri.host == "lwmade.ubo") return true
        return when (ExternalSchemePolicy.decide(uri.scheme)) {
            ExternalSchemePolicy.Decision.LOAD_IN_TAB -> false
            ExternalSchemePolicy.Decision.HAND_TO_SYSTEM -> callbacks.onExternalScheme(uri)
            ExternalSchemePolicy.Decision.BLOCK -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        if (url != null && UrlUtils.isHttpOrHttps(url)) {
            currentPageUrl = url
            // Main-world shield install (document-start scripts run in a
            // world that cannot see the page's RTCPeerConnection).
            runCatching { FingerprintShield.injectNow(view, configProvider(), isPrivateTab) }
            callbacks.onPageStarted(url)
        }
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: android.webkit.RenderProcessGoneDetail,
    ): Boolean {
        // Handle it (return true) so the app process is not killed with the
        // renderer; the callback recreates this tab's WebView.
        callbacks.onRenderProcessGone()
        return true
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (url != null && UrlUtils.isHttpOrHttps(url)) {
            callbacks.onPageFinished(url, view.title ?: "")
        }
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        if (url != null && UrlUtils.isHttpOrHttps(url)) {
            currentPageUrl = url
            callbacks.onVisitedHistory(url, isReload)
        }
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        // Never proceed past a certificate error, whatever the page is.
        handler.cancel()
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        val url = request.url?.toString().orEmpty()
        callbacks.onReceivedError(
            url = url,
            description = error.description?.toString().orEmpty(),
            isMainFrame = request.isForMainFrame,
        )
    }

    @Suppress("DEPRECATION")
    override fun onReceivedError(
        view: WebView,
        errorCode: Int,
        description: String?,
        failingUrl: String?,
    ) {
        // Only reached on API < 23 in practice; log-shaped callback for parity.
        callbacks.onReceivedError(failingUrl.orEmpty(), description.orEmpty(), isMainFrame = true)
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        callbacks.onReceivedHttpError(
            url = request.url?.toString().orEmpty(),
            statusCode = errorResponse.statusCode,
            isMainFrame = request.isForMainFrame,
        )
    }

    companion object {
        private val INTERCEPTABLE_SCHEMES = setOf("http", "https", "ws", "wss")

        /** Empty 200 response substituted for blocked requests. */
        fun emptyResponse(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
    }
}
