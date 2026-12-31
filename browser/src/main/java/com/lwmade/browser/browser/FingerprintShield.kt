package com.lwmade.browser.browser

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.lwmade.browser.privacy.PrivacyConfig
import java.security.SecureRandom

/**
 * Document-start fingerprinting resistance for tab WebViews.
 *
 * Android System WebView exposes no native canvas/WebGL/WebRTC privacy
 * switches, so the protections below are JavaScript-level and therefore
 * PARTIAL (see `FingerprintPolicy`): a determined site can detect that
 * prototype methods were wrapped. What this does achieve:
 *
 * - Canvas/WebGL readbacks (`getImageData`, `toDataURL`, `toBlob`,
 *   `readPixels`) get a deterministic ±1-per-channel perturbation seeded by
 *   the page origin and pixel position. The same site always sees the same
 *   altered readout (no per-load jitter that would make each visit more
 *   unique), while different sites see different results. Displayed pixels
 *   are never modified, only readbacks.
 * - WebRTC private-address ICE candidates (host candidates carrying
 *   RFC1918/link-local/ULA addresses) are dropped from `icecandidate`
 *   events, from `createOffer()`/`createAnswer()` SDP, from the
 *   `localDescription` SDP a page reads back (gathering appends fresh
 *   candidates there even when the initial SDP was filtered), and
 *   redacted from `getStats()`. Public (srflx)
 *   and relay candidates pass through, so calls still work; a site can
 *   still learn the public IP during a call, which no browser-side setting
 *   can prevent without a relay.
 *
 * Registration happens once per WebView at creation (androidx.webkit
 * 1.12.1 has no document-start removal API) and is embedded with the
 * toggle state at that moment: toggling fingerprint defenses applies to
 * newly created WebViews (new tabs / after restart).
 */
object FingerprintShield {

    /**
     * Per-process farbling keys. Generated once per app process (never
     * persisted), so readouts are stable for every tab and reload while the
     * app runs and change after a restart. Private tabs use a second key, so
     * their readouts cannot be linked to normal tabs.
     */
    private val normalSessionKey: String by lazy { randomKeyHex() }
    private val privateSessionKey: String by lazy { randomKeyHex() }

    private fun randomKeyHex(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun registerIfEnabled(webView: WebView, config: PrivacyConfig, isPrivate: Boolean = false) {
        if (!config.fingerprintProtectionEnabled) return
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                script(webView, isPrivate),
                ORIGIN_RULES,
            )
        } catch (t: Throwable) {
            // Best-effort defense in depth: never break page loading for it.
        }
    }

    /**
     * Runs the shield in the page's main world. Document-start scripts
     * execute in a world whose window expandos and RTCPeerConnection are
     * not the page's (canvas prototype patches are visible to the page,
     * but window.__lwmadeFp* markers and RTCPeerConnection are not — see
     * instrumented run 52382756881: installed=false, stage empty, while
     * canvas farbling worked). The WebRTC defenses therefore must also be
     * installed from the main world at page start.
     */
    fun injectNow(webView: WebView, config: PrivacyConfig, isPrivate: Boolean = false) {
        if (!config.fingerprintProtectionEnabled) return
        try {
            webView.evaluateJavascript(script(webView, isPrivate), null)
        } catch (t: Throwable) {
            // Best-effort defense in depth: never break page loading for it.
        }
    }

    private val ORIGIN_RULES = setOf("http://*/*", "https://*/*")

    /**
     * Shield source, shipped as an asset (`assets/fingerprint/fingerprint_shield.js`)
     * so it is reviewable and executable outside Android (see
     * `browser/src/test/js`). Loaded once per process.
     */
    @Volatile private var cachedScript: String? = null

    private fun script(webView: WebView, isPrivate: Boolean): String {
        val body = cachedScript ?: webView.context.applicationContext.assets
            .open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
            .also { cachedScript = it }
        val key = if (isPrivate) privateSessionKey else normalSessionKey
        // The key is hex, so it needs no escaping.
        return "window.__lwmadeFpSession=\"$key\";\n" + body
    }

    private const val SCRIPT_ASSET = "fingerprint/fingerprint_shield.js"
}
