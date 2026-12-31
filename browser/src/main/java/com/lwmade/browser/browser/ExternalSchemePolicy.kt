package com.lwmade.browser.browser

/**
 * Decides what a tab does with a navigation by URL scheme.
 *
 * - http/https load inside the tab.
 * - A small set of phone, mail, SMS, map and store schemes are handed to
 *   Android. These currently launch without a confirmation prompt (documented
 *   in docs/REQUIREMENTS.md, REQ-SEC-07).
 * - Everything else is blocked. This includes `intent:` URLs, which are never
 *   parsed or launched, and `file:`, `content:`, `javascript:` and `data:`.
 */
object ExternalSchemePolicy {

    enum class Decision { LOAD_IN_TAB, HAND_TO_SYSTEM, BLOCK }

    private val handOffSchemes = setOf("tel", "mailto", "sms", "geo", "market")

    fun decide(scheme: String?): Decision {
        val s = scheme?.lowercase() ?: return Decision.BLOCK
        return when {
            s == "http" || s == "https" -> Decision.LOAD_IN_TAB
            s in handOffSchemes -> Decision.HAND_TO_SYSTEM
            else -> Decision.BLOCK
        }
    }
}
