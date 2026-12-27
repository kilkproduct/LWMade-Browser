package com.lwmade.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabManagerTest {

    @Test
    fun createActivatesNewTab() {
        val tm = TabManager()
        val a = tm.createTab()
        val b = tm.createTab(isPrivate = true, url = "https://x.example/")
        assertEquals(b.id, tm.activeTabId.value)
        assertEquals(2, tm.tabs.value.size)
        assertTrue(b.isPrivate)
        assertEquals(a.id, tm.tabs.value.first().id)
    }

    @Test
    fun closeSelectsRightThenLeftNeighbour() {
        val tm = TabManager()
        val a = tm.createTab()
        val b = tm.createTab()
        val c = tm.createTab()
        tm.selectTab(b.id)
        val after = tm.closeTab(b.id) // should land on c (right neighbour)
        assertEquals(c.id, after?.id)
        assertEquals(c.id, tm.activeTabId.value)

        tm.selectTab(c.id)
        val afterC = tm.closeTab(c.id) // rightmost: fall back to a
        assertEquals(a.id, afterC?.id)

        val last = tm.closeTab(a.id)
        assertNull(last)
        assertNull(tm.activeTabId.value)
        assertTrue(tm.tabs.value.isEmpty())
    }

    @Test
    fun closingUnknownTabIsNoOp() {
        val tm = TabManager()
        val a = tm.createTab()
        tm.closeTab("does-not-exist")
        assertEquals(1, tm.tabs.value.size)
        assertEquals(a.id, tm.activeTabId.value)
    }

    @Test
    fun restorableUrlsExcludePrivateAndBlank() {
        val tm = TabManager()
        tm.restoreTab("https://a.example/")
        tm.createTab(isPrivate = true, url = "https://secret.example/")
        tm.createTab(isPrivate = false) // blank URL
        val d = tm.createTab()
        tm.updateTab(d.id) { it.copy(url = "https://b.example/") }
        assertEquals(listOf("https://a.example/", "https://b.example/"), tm.restorableUrls())
    }

    @Test
    fun blockedCountsArePerTab() {
        val tm = TabManager()
        val a = tm.createTab()
        val b = tm.createTab()
        tm.recordBlocked(a.id)
        tm.recordBlocked(a.id)
        tm.recordBlocked(b.id)
        assertEquals(2, tm.tabs.value.first { it.id == a.id }.blockedCount)
        assertEquals(1, tm.tabs.value.first { it.id == b.id }.blockedCount)
        assertFalse(tm.hasTab("nope"))
    }
}
