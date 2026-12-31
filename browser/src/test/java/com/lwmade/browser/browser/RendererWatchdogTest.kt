package com.lwmade.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererWatchdogTest {

    private var now = 0L
    private val watchdog = RendererWatchdog(terminateAfterMs = 15_000L, clock = { now })

    @Test
    fun doesNotTerminateBeforeThreshold() {
        now = 0; assertFalse(watchdog.onUnresponsive())
        now = 5_000; assertFalse(watchdog.onUnresponsive())
        now = 14_999; assertFalse(watchdog.onUnresponsive())
    }

    @Test
    fun terminatesAfterContinuousUnresponsiveness() {
        now = 0; watchdog.onUnresponsive()
        now = 5_000; watchdog.onUnresponsive()
        now = 15_000
        assertTrue(watchdog.onUnresponsive())
    }

    @Test
    fun recoveryResetsTheTimer() {
        now = 0; watchdog.onUnresponsive()
        now = 10_000; watchdog.onResponsive()
        now = 11_000; assertFalse(watchdog.onUnresponsive())
        now = 25_999; assertFalse(watchdog.onUnresponsive())
        now = 26_000; assertTrue(watchdog.onUnresponsive())
    }

    @Test
    fun defaultThresholdIs15Seconds() {
        assertEquals(15_000L, RendererWatchdog.DEFAULT_TERMINATE_AFTER_MS)
    }
}
