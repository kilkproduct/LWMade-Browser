package com.lwmade.browser.browser

import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebChromeClient.FileChooserParams
import com.lwmade.browser.privacy.SitePermission

/** Events from the WebChromeClient, consumed by the browser layer. */
interface WebChromeClientCallbacks {
    fun onProgressChanged(progress: Int)
    fun onReceivedTitle(title: String)
    fun onReceivedFavicon(icon: Bitmap?) {}
    /** Fullscreen (custom view) entered — host should show [view]. */
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideCustomView() {}
    /** A page opened a file picker. The host must pick a file (or cancel) and then resolve [request]. */
    fun onFileChooserRequested(request: FileChooserRequest)
    /** A page asked for a file type that cannot be uploaded safely. */
    fun onUploadRefused(message: String)
}

/** A pending `<input type=file>` request. [callback] must be resolved exactly once. */
class FileChooserRequest(
    val callback: ValueCallback<Array<Uri>>,
    val mimeTypes: List<String>,
)

/**
 * Chrome-client behaviour: progress/title/favicon plumbing, fullscreen video,
 * and the permission funnel.
 *
 * Every permission request (geolocation, camera, microphone, notifications,
 * protected media, MIDI) is decided by [PermissionPolicy] through the injected decider, which denies in
 * milestone 1. No promotional or "ask later" prompts exist yet, so sites
 * simply receive a denial — safe by construction (see docs/SECURITY.md).
 */
class LwmadeWebChromeClient(
    private val callbacks: WebChromeClientCallbacks,
    /**
     * Answers whether a capability is allowed for an origin. The default denies
     * everything, so no permission is granted unless the app wires a decider.
     */
    private val permissionDecider: (SitePermission, String) -> com.lwmade.browser.privacy.PermissionDecision =
        { _, _ -> com.lwmade.browser.privacy.PermissionDecision.DENY },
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

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        val types = UploadPolicy.offeredTypes(fileChooserParams.acceptTypes?.toList().orEmpty())
        if (types == null) {
            filePathCallback.onReceiveValue(null)
            callbacks.onUploadRefused("This site asks for a file type that can't be uploaded here.")
            return true
        }
        callbacks.onFileChooserRequested(FileChooserRequest(filePathCallback, types))
        return true
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback,
    ) {
        val decision = permissionDecider(SitePermission.GEOLOCATION, origin.orEmpty())
        val granted = decision == com.lwmade.browser.privacy.PermissionDecision.GRANT
        callback.invoke(origin, granted, false)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        // Grant only if every requested resource is supported and allowed for
        // this origin. Anything else (including an unsupported mix) is denied.
        val origin = request.origin?.toString().orEmpty()
        val resources = request.resources.orEmpty()
        val allowed = resources.isNotEmpty() && resources.all { resource ->
            val capability = WebPermissions.toSitePermission(resource) ?: return@all false
            permissionDecider(capability, origin) == com.lwmade.browser.privacy.PermissionDecision.GRANT
        }
        if (allowed) request.grant(resources) else request.deny()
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
