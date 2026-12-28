package com.lwmade.browser.browser

import android.graphics.Bitmap
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.lwmade.browser.privacy.PermissionPolicy
import com.lwmade.browser.privacy.SitePermission

/** Events from the WebChromeClient, consumed by the browser layer. */
interface WebChromeClientCallbacks {
    fun onProgressChanged(progress: Int)
    fun onReceivedTitle(title: String)
    fun onReceivedFavicon(icon: Bitmap?) {}
    /** Fullscreen (custom view) entered — host should show [view]. */
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideCustomView() {}
}

/**
 * Chrome-client behaviour: progress/title/favicon plumbing, fullscreen video,
 * and the permission funnel.
 *
 * Every permission request (geolocation, camera, microphone, notifications,
 * protected media, MIDI) is decided by [PermissionPolicy], which denies in
 * milestone 1. No promotional or "ask later" prompts exist yet, so sites
 * simply receive a denial — safe by construction (see docs/SECURITY.md).
 */
class LwmadeWebChromeClient(
    private val callbacks: WebChromeClientCallbacks,
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        callbacks.onProgressChanged(newProgress)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        if (!title.isNullOrBlank()) callbacks.onReceivedTitle(title)
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        callbacks.onReceivedFavicon(icon)
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        callbacks.onShowCustomView(view, callback)
    }

    override fun onHideCustomView() {
        callbacks.onHideCustomView()
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback,
    ) {
        val decision = PermissionPolicy.decide(SitePermission.GEOLOCATION, origin.orEmpty())
        val granted = decision == com.lwmade.browser.privacy.PermissionDecision.GRANT
        callback.invoke(origin, granted, false)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        // Deny every requested resource; partial grants are a future feature.
        request.deny()
    }

    // JS dialogs keep the platform default UI (no custom handlers needed).

    override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean = false
    override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean = false
    override fun onJsPrompt(
        view: WebView,
        url: String,
        message: String,
        defaultValue: String,
        result: JsPromptResult,
    ): Boolean = false

    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = false
}
