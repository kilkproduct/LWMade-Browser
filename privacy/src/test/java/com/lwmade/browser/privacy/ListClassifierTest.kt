package com.lwmade.browser.privacy

import org.junit.Assert.assertEquals
import org.junit.Test

class ListClassifierTest {

    @Test
    fun easylistUrlIsAds() {
        assertEquals(
            ListCategory.ADS,
            ListClassifier.categorize("EasyList", "https://easylist.to/easylist/easylist.txt"),
        )
    }

    @Test
    fun easyPrivacyUrlIsTrackersNotAds() {
        // The URL contains "easylist" as a path segment; the privacy list
        // must win over the ads pattern.
        assertEquals(
            ListCategory.TRACKERS,
            ListClassifier.categorize("EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt"),
        )
    }

    @Test
    fun fanboyAnnoyancesStaysOther() {
        assertEquals(
            ListCategory.OTHER,
            ListClassifier.categorize(
                "Fanboy's Annoyances",
                "https://easylist.to/easylist/fanboy-annoyances.txt",
            ),
        )
    }

    @Test
    fun uassetsPrivacyListIsTrackers() {
        assertEquals(
            ListCategory.TRACKERS,
            ListClassifier.categorize(
                "uBlock filters – privacy",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
            ),
        )
    }

    @Test
    fun unknownListsAreOtherNeverGuessed() {
        assertEquals(
            ListCategory.OTHER,
            ListClassifier.categorize("My own list", "https://example.com/my-rules.txt"),
        )
        assertEquals(
            ListCategory.OTHER,
            ListClassifier.categorize("Imported from file", ""),
        )
        assertEquals(
            ListCategory.OTHER,
            ListClassifier.categorize(
                "Peter Lowe's Ad server list",
                "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml",
            ),
        )
    }

    @Test
    fun exactTitlesClassifyWhenUrlIsUnknown() {
        assertEquals(ListCategory.ADS, ListClassifier.categorize("EasyList", ""))
        assertEquals(ListCategory.TRACKERS, ListClassifier.categorize(" EasyPrivacy ", ""))
        // Near-miss titles must not classify.
        assertEquals(ListCategory.OTHER, ListClassifier.categorize("EasyList+", ""))
        assertEquals(ListCategory.OTHER, ListClassifier.categorize("My EasyList copy", ""))
    }
}
