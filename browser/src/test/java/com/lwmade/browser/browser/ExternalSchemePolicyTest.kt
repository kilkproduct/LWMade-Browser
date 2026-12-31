package com.lwmade.browser.browser

import com.lwmade.browser.browser.ExternalSchemePolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalSchemePolicyTest {

    @Test
    fun webSchemesLoadInTab() {
        assertEquals(Decision.LOAD_IN_TAB, ExternalSchemePolicy.decide("http"))
        assertEquals(Decision.LOAD_IN_TAB, ExternalSchemePolicy.decide("HTTPS"))
    }

    @Test
    fun intentSchemeIsBlockedNotLaunched() {
        assertEquals(Decision.BLOCK, ExternalSchemePolicy.decide("intent"))
    }

    @Test
    fun localAndScriptSchemesAreBlocked() {
        listOf("file", "content", "javascript", "data", "blob", "about", "chrome").forEach {
            assertEquals(it, Decision.BLOCK, ExternalSchemePolicy.decide(it))
        }
    }

    @Test
    fun handOffSchemesGoToSystem() {
        listOf("tel", "mailto", "sms", "geo", "market").forEach {
            assertEquals(it, Decision.HAND_TO_SYSTEM, ExternalSchemePolicy.decide(it))
        }
    }

    @Test
    fun missingSchemeIsBlocked() {
        assertEquals(Decision.BLOCK, ExternalSchemePolicy.decide(null))
    }
}
