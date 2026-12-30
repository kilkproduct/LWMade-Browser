package com.lwmade.browser.browser

/**
 * Tracks how long a tab's renderer has been reported unresponsive.
 *
 * WebView calls onRenderProcessUnresponsive at most every five seconds while a
 * page is blocked, and it takes no action by itself. The app terminates the
 * renderer only after [terminateAfterMs] of continuous unresponsiveness; the
 * normal renderer-gone path then recreates the tab. A responsive callback
 * resets the timer, so a page that recovers is left alone.
 */
class RendererWatchdog(
    private val terminateAfterMs: Long = DEFAULT_TERMINATE_AFTER_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var unresponsiveSince: Long? = null

    /** Records an unresponsive report. Returns true when the renderer should be terminated. */
    @Synchronized
    fun onUnresponsive(): Boolean {
        val now = clock()
        val since = unresponsiveSince ?: now.also { unresponsiveSince = it }
        return now - since >= terminateAfterMs
    }

    @Synchronized
    fun onResponsive() {
        unresponsiveSince = null
    }

    companion object {
        const val DEFAULT_TERMINATE_AFTER_MS = 15_000L
    }
}
