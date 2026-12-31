package com.lwmade.browser.extensions

import com.lwmade.browser.extensions.UboReadinessPolicy.RuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the uBO initialization deadlock.
 *
 * The original bug: readiness was latched only inside the request-decision
 * path, and that path only evaluated uBO once ready. Readiness therefore
 * could never become true. These tests pin the contract that readiness is
 * a function of the background engine's own state, reported by the probe
 * loop, and never requires a request to have been seen.
 */
class UboReadinessPolicyTest {

    @Test
    fun readinessReportedWithoutAnyRequestBeingSeenBecomesReady() {
        // The probe loop observes ready=true at 3s with zero shouldBlock calls.
        val state = UboReadinessPolicy.stateFor(
            running = true, enabled = true, ready = true, elapsedSinceStartMs = 3_000,
        )
        assertEquals(RuntimeState.READY, state)
    }

    @Test
    fun startingBeforeReadinessIsNotReportedAsReady() {
        val state = UboReadinessPolicy.stateFor(
            running = true, enabled = true, ready = false, elapsedSinceStartMs = 1_000,
        )
        assertEquals(RuntimeState.STARTING, state)
    }

    @Test
    fun exceededReadinessTimeoutIsDegradedNeverReady() {
        val state = UboReadinessPolicy.stateFor(
            running = true,
            enabled = true,
            ready = false,
            elapsedSinceStartMs = UboReadinessPolicy.READY_TIMEOUT_MS + 1,
        )
        assertEquals(RuntimeState.DEGRADED, state)
    }

    @Test
    fun disabledAndStoppedAreNotReady() {
        assertEquals(
            RuntimeState.DISABLED,
            UboReadinessPolicy.stateFor(running = false, enabled = false, ready = false, elapsedSinceStartMs = 0),
        )
        assertEquals(
            RuntimeState.STOPPED,
            UboReadinessPolicy.stateFor(running = false, enabled = true, ready = false, elapsedSinceStartMs = 0),
        )
    }

    @Test
    fun whileNotReadyMainFrameIsAlwaysLetThrough() {
        assertFalse(UboReadinessPolicy.verdictWhileNotReady(isMainFrame = true, elapsedSinceStartMs = 0))
        assertFalse(
            UboReadinessPolicy.verdictWhileNotReady(
                isMainFrame = true,
                elapsedSinceStartMs = UboReadinessPolicy.SUSPEND_WINDOW_MS * 10,
            ),
        )
    }

    @Test
    fun whileNotReadySubresourcesAreHeldOnlyWithinSuspendWindow() {
        // Mirrors uBO's own suspend: subresources wait during startup...
        assertTrue(UboReadinessPolicy.verdictWhileNotReady(isMainFrame = false, elapsedSinceStartMs = 0))
        // ...then fail open once the window passes, so a dead page cannot brick browsing.
        assertFalse(
            UboReadinessPolicy.verdictWhileNotReady(
                isMainFrame = false,
                elapsedSinceStartMs = UboReadinessPolicy.SUSPEND_WINDOW_MS,
            ),
        )
    }
}
