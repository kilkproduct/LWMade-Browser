package com.lwmade.browser.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-model guarantees; DataStore/SQLite round-trips run on-device (see docs/TESTING.md). */
class SettingsDefaultsTest {

    @Test
    fun privacyProtectiveDefaults() {
        val defaults = AppSettings()
        assertTrue(defaults.blockingEnabled)
        assertTrue(defaults.safeBrowsingEnabled)
        assertTrue(defaults.fingerprintProtectionEnabled)
        assertTrue(defaults.thirdPartyCookiesBlocked)
        assertEquals(SearchEngine.DUCKDUCKGO, defaults.searchEngine)
        assertEquals(ThemeMode.SYSTEM, defaults.themeMode)
        assertFalse(defaults.desktopModeByDefault)
    }

    @Test
    fun everySearchEngineHasSubstitutableTemplate() {
        SearchEngine.entries.forEach { engine ->
            assertTrue("${engine.name} template must contain %s", engine.queryTemplate.contains("%s"))
            assertTrue(engine.queryTemplate.startsWith("https://"))
        }
    }
}
