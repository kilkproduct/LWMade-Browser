package com.lwmade.browser

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test

/**
 * Regression reproduction for the reported crash on navigating to a URL or
 * submitting a search from the omnibox. The app process dying during page
 * load fails the instrumentation run (and CI dumps logcat), instead of the
 * previous behaviour where only the static hint text was asserted and
 * navigation was never exercised on a device/emulator.
 */
class NavigationSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun urlNavigation_doesNotCrashAndShowsAddress() {
        submitOmniboxText("https://example.com/")
        composeRule.waitUntil(timeoutMillis = 30_000) {
            textDisplayed("example.com")
        }
    }

    @Test
    fun searchNavigation_doesNotCrashAndShowsResultsAddress() {
        submitOmniboxText("lwmade browser test")
        composeRule.waitUntil(timeoutMillis = 30_000) {
            textDisplayed("duckduckgo.com")
        }
    }

    private fun submitOmniboxText(text: String) {
        composeRule.onNodeWithText("Search or enter address").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput(text)
        composeRule.onNode(hasSetTextAction()).performImeAction()
    }

    private fun textDisplayed(substring: String): Boolean = try {
        composeRule.onNodeWithText(substring, substring = true).assertIsDisplayed()
        true
    } catch (e: AssertionError) {
        false
    }
}
