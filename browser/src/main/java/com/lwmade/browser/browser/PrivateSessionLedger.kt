package com.lwmade.browser.browser

import java.util.UUID

/**
 * Tracks the WebView profile used by private tabs.
 *
 * One profile is shared by all private tabs of a "private session". A new
 * session starts with the first private tab after the last one closed, so
 * cookies and storage do not carry over between sessions. Every profile name
 * is recorded as pending until it is deleted. Profiles cannot be deleted
 * while loaded in this process, so pending names are retried at the next
 * app start, before any profile is loaded.
 *
 * Pure JVM logic. [persist] is called with the full pending set after each change.
 */
class PrivateSessionLedger(
    initialPending: Set<String>,
    private val persist: (Set<String>) -> Unit,
    private val newName: () -> String = { "private-" + UUID.randomUUID() },
) {
    private val pending = initialPending.toMutableSet()
    private var current: String? = null

    /** Profile name for the next private tab, starting a session when none is active. */
    @Synchronized
    fun activeSession(): String {
        current?.let { return it }
        val name = newName()
        current = name
        pending.add(name)
        persist(pending.toSet())
        return name
    }

    /** Ends the active session after its last private tab closed. */
    @Synchronized
    fun endSession() {
        current = null
    }

    /** Names whose profiles still need deletion. */
    @Synchronized
    fun pendingDeletions(): Set<String> = pending.toSet()

    @Synchronized
    fun markDeleted(name: String) {
        if (pending.remove(name)) persist(pending.toSet())
    }
}
