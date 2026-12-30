package com.lwmade.browser.browser

import com.lwmade.browser.privacy.SitePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebPermissionsTest {

    @Test
    fun knownWebViewResourcesMapToCapabilities() {
        assertEquals(SitePermission.CAMERA, WebPermissions.toSitePermission("android.webkit.resource.VIDEO_CAPTURE"))
        assertEquals(SitePermission.MICROPHONE, WebPermissions.toSitePermission("android.webkit.resource.AUDIO_CAPTURE"))
        assertEquals(SitePermission.MIDI, WebPermissions.toSitePermission("android.webkit.resource.MIDI_SYSEX"))
        assertEquals(SitePermission.PROTECTED_MEDIA, WebPermissions.toSitePermission("android.webkit.resource.PROTECTED_MEDIA_ID"))
    }

    @Test
    fun unknownResourcesAreUnmapped() {
        assertNull(WebPermissions.toSitePermission("android.webkit.resource.SOMETHING_NEW"))
    }

    @Test
    fun midiAndProtectedMediaHaveNoAndroidPermission() {
        assertNull(WebPermissions.androidPermissionFor(SitePermission.MIDI))
        assertNull(WebPermissions.androidPermissionFor(SitePermission.PROTECTED_MEDIA))
    }
}
