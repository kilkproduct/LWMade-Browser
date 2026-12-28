package com.lwmade.browser

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

/**
 * Startup smoke test: the browser chrome (omnibox placeholder) must render.
 * Requires an emulator/device with a WebView provider:
 *   ./gradlew :app:connectedAndroidTest
 */
class MainActivityTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun browserChromeRenders() {
        composeRule.onNodeWithText("Search or enter address").assertIsDisplayed()
    }
}
