package com.lwmade.browser.privacy

/**
 * Classifies a stored filter list as ads / trackers / other from its
 * well-known identity (source URL first, then exact title).
 *
 * Only unambiguous community lists are classified. Anything else is
 * [ListCategory.OTHER], so the dashboard never presents a guessed
 * ads/trackers label for a user's own or mixed list: blocked requests
 * from unclassified lists still count, just under "other".
 */
object ListClassifier {

    fun categorize(title: String, sourceUrl: String): ListCategory {
        val url = sourceUrl.lowercase()
        // Privacy (tracking) lists first: EasyPrivacy's URL contains
        // "easylist" as a path segment but is not the ads list.
        if (url.contains("easyprivacy")) return ListCategory.TRACKERS
        // uBlock Origin's companion "privacy" list (uAssets filters/privacy.txt).
        if (url.contains("/privacy.txt")) return ListCategory.TRACKERS
        // The ads list itself. Note fanboy-annoyances lives under the same
        // easylist.to/easylist/ path but its filename does not match, so
        // it correctly stays OTHER.
        if (url.contains("easylist.txt")) return ListCategory.ADS

        return when (title.trim()) {
            "EasyPrivacy" -> ListCategory.TRACKERS
            "EasyList" -> ListCategory.ADS
            else -> ListCategory.OTHER
        }
    }
}
