package com.lwmade.browser.browser

import com.lwmade.browser.privacy.ResourceType
import com.lwmade.browser.privacy.UrlUtils

/**
 * Best-effort request-type inference for WebView interception.
 *
 * WebView's `shouldInterceptRequest` does not report the request's
 * initiator type (unlike Chromium's network stack), so we combine:
 * 1. scheme (`ws/wss` → WEBSOCKET),
 * 2. main-frame flag (→ DOCUMENT),
 * 3. `X-Requested-With` header (→ XML_HTTP_REQUEST),
 * 4. `Accept` header (`text/css` gives STYLESHEET, an image Accept gives IMAGE, …),
 * 5. URL path extension as a last resort.
 *
 * Rules restricted to a specific `$type` therefore match approximately.
 * This limitation is documented in docs/WEBVIEW_LIMITATIONS.md — profiles
 * that need exact types need adblock-rust in a Chromium fork, which this
 * project deliberately does not ship.
 */
object ResourceTypeInference {

    fun infer(url: String, headers: Map<String, String>, isMainFrame: Boolean): ResourceType {
        val scheme = UrlUtils.schemeOf(url)
        if (scheme == "ws" || scheme == "wss") return ResourceType.WEBSOCKET
        if (isMainFrame) return ResourceType.DOCUMENT

        val headerByLowerName = headers.entries.associate { it.key.lowercase() to it.value }
        if (headerByLowerName.containsKey("x-requested-with")) {
            return ResourceType.XML_HTTP_REQUEST
        }

        val accept = headerByLowerName["accept"]?.lowercase().orEmpty()
        when {
            accept.contains("text/css") -> return ResourceType.STYLESHEET
            accept.startsWith("image/") || accept.contains("image/*") -> return ResourceType.IMAGE
            accept.startsWith("font/") || accept.contains("font/") -> return ResourceType.FONT
            accept.startsWith("audio/") || accept.startsWith("video/") -> return ResourceType.MEDIA
            accept.contains("text/html") -> return ResourceType.SUBDOCUMENT
        }

        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when (path.substringAfterLast('.', "")) {
            "css" -> ResourceType.STYLESHEET
            "js", "mjs" -> ResourceType.SCRIPT
            "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "ico", "bmp" -> ResourceType.IMAGE
            "mp4", "webm", "mov", "mp3", "wav", "ogg", "m4a", "flac" -> ResourceType.MEDIA
            "woff", "woff2", "ttf", "otf", "eot" -> ResourceType.FONT
            "html", "htm" -> ResourceType.SUBDOCUMENT
            else -> ResourceType.OTHER
        }
    }
}
