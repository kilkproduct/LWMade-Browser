package com.lwmade.browser.browser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.lwmade.browser.privacy.SitePermission

/** Maps WebView resource names to app permissions, and checks Android runtime grants. */
object WebPermissions {

    /** WebView resource string -> capability, or null when the resource is not supported. */
    fun toSitePermission(resource: String): SitePermission? = when (resource) {
        "android.webkit.resource.VIDEO_CAPTURE" -> SitePermission.CAMERA
        "android.webkit.resource.AUDIO_CAPTURE" -> SitePermission.MICROPHONE
        "android.webkit.resource.MIDI_SYSEX" -> SitePermission.MIDI
        "android.webkit.resource.PROTECTED_MEDIA_ID" -> SitePermission.PROTECTED_MEDIA
        else -> null
    }

    /** The Android permission a capability needs. An undeclared permission is never granted. */
    fun androidPermissionFor(permission: SitePermission): String? = when (permission) {
        SitePermission.CAMERA -> Manifest.permission.CAMERA
        SitePermission.MICROPHONE -> Manifest.permission.RECORD_AUDIO
        SitePermission.GEOLOCATION -> Manifest.permission.ACCESS_FINE_LOCATION
        SitePermission.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
        SitePermission.MIDI, SitePermission.PROTECTED_MEDIA -> null
    }

    fun isRuntimeGranted(context: Context, permission: SitePermission): Boolean {
        val android = androidPermissionFor(permission) ?: return false
        return context.checkSelfPermission(android) == PackageManager.PERMISSION_GRANTED
    }
}
