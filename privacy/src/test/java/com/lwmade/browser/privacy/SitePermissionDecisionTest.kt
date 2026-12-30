package com.lwmade.browser.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SitePermissionDecisionTest {

    private val origin = "https://meet.example"

    @Test
    fun grantRequiresStoredAllowAndRuntimePermission() {
        assertEquals(
            PermissionDecision.GRANT,
            PermissionPolicy.decide(SitePermission.CAMERA, origin, StoredChoice.ALLOW, runtimeGranted = true),
        )
    }

    @Test
    fun noStoredChoiceDenies() {
        assertEquals(
            PermissionDecision.DENY,
            PermissionPolicy.decide(SitePermission.CAMERA, origin, null, runtimeGranted = true),
        )
    }

    @Test
    fun storedBlockDenies() {
        assertEquals(
            PermissionDecision.DENY,
            PermissionPolicy.decide(SitePermission.CAMERA, origin, StoredChoice.BLOCK, runtimeGranted = true),
        )
    }

    @Test
    fun missingRuntimePermissionDeniesEvenWhenAllowed() {
        assertEquals(
            PermissionDecision.DENY,
            PermissionPolicy.decide(SitePermission.CAMERA, origin, StoredChoice.ALLOW, runtimeGranted = false),
        )
    }

    @Test
    fun unknownOriginDenies() {
        assertEquals(
            PermissionDecision.DENY,
            PermissionPolicy.decide(SitePermission.CAMERA, "", StoredChoice.ALLOW, runtimeGranted = true),
        )
    }

    @Test
    fun storeIsPerOriginAndPerPermission() {
        val saved = mutableMapOf<String, StoredChoice>()
        val store = SitePermissionStore(persist = { saved.clear(); saved.putAll(it) })
        store.set(SitePermission.CAMERA, origin, StoredChoice.ALLOW)
        assertEquals(StoredChoice.ALLOW, store.choiceFor(SitePermission.CAMERA, origin))
        assertNull(store.choiceFor(SitePermission.MICROPHONE, origin))
        assertNull(store.choiceFor(SitePermission.CAMERA, "https://other.example"))
        assertEquals(1, saved.size)
        store.clear(SitePermission.CAMERA, origin)
        assertNull(store.choiceFor(SitePermission.CAMERA, origin))
        assertEquals(0, saved.size)
    }
}
