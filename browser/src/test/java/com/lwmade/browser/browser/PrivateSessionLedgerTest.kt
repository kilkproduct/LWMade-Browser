package com.lwmade.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateSessionLedgerTest {

    private val persisted = mutableListOf<Set<String>>()
    private var counter = 0
    private val ledger = PrivateSessionLedger(
        initialPending = setOf("old-1"),
        persist = { persisted.add(it) },
        newName = { "p-${++counter}" },
    )

    @Test
    fun sameSessionReusesProfileUntilEnded() {
        val a = ledger.activeSession()
        val b = ledger.activeSession()
        assertEquals(a, b)
    }

    @Test
    fun newSessionAfterEndGetsFreshProfile() {
        val a = ledger.activeSession()
        ledger.endSession()
        val b = ledger.activeSession()
        assertNotEquals(a, b)
    }

    @Test
    fun everySessionIsRecordedAsPendingUntilDeleted() {
        val a = ledger.activeSession()
        ledger.endSession()
        val b = ledger.activeSession()
        assertTrue(ledger.pendingDeletions().containsAll(setOf("old-1", a, b)))
        ledger.markDeleted(a)
        assertEquals(setOf("old-1", b), ledger.pendingDeletions())
    }

    @Test
    fun changesArePersistedAndDeletionIsIdempotent() {
        val a = ledger.activeSession()
        assertEquals(setOf("old-1", a), persisted.last())
        ledger.markDeleted(a)
        val count = persisted.size
        ledger.markDeleted(a)
        assertEquals(count, persisted.size)
    }
}
