package com.lwmade.browser.extensions

/**
 * Pure rule for which URLs the extension background WebView may load. That WebView
 * holds the host bridge, so it must stay on the extension's own origin. Kept free of
 * Android types so it can be unit-tested on the JVM.
 */
object BackgroundPagePolicy {

    const val SCHEME = "https"
    const val HOST = "lwmade.ubo"

    /** True only for `https://lwmade.ubo/...`. Everything else is denied. */
    fun allows(scheme: String?, host: String?): Boolean =
        scheme == SCHEME && host == HOST
}
