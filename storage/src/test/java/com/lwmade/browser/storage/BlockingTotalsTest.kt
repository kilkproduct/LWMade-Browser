package com.lwmade.browser.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockingTotalsTest {

    @Test
    fun deltaSinceComputesPerCounterDifferences() {
        val since = BlockingTotals(checked = 100, ads = 10, trackers = 5, other = 2, exceptions = 1, extensionBlocked = 3)
        val current = BlockingTotals(checked = 160, ads = 25, trackers = 9, other = 2, exceptions = 4, extensionBlocked = 3)
        assertEquals(
            BlockingTotals(checked = 60, ads = 15, trackers = 4, other = 0, exceptions = 3, extensionBlocked = 0),
            current.deltaSince(since),
        )
    }

    @Test
    fun deltaSinceSaturatesAtZeroAfterCounterReset() {
        // Engine counters reset (e.g. new process) must not produce negative
        // lifetime contributions.
        val since = BlockingTotals(checked = 500, ads = 50)
        val current = BlockingTotals(checked = 10, ads = 1)
        assertEquals(BlockingTotals.ZERO, current.deltaSince(since))
    }

    @Test
    fun plusAddsEveryCounter() {
        val a = BlockingTotals(checked = 1, ads = 2, trackers = 3, other = 4, exceptions = 5, extensionBlocked = 6)
        val b = BlockingTotals(checked = 10, ads = 20, trackers = 30, other = 40, exceptions = 50, extensionBlocked = 60)
        assertEquals(
            BlockingTotals(checked = 11, ads = 22, trackers = 33, other = 44, exceptions = 55, extensionBlocked = 66),
            a + b,
        )
    }
}
