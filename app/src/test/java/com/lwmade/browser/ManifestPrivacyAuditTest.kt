package com.lwmade.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static privacy audit runnable on any JVM (part of the privacy test suite):
 * the shipped manifest must request no permissions beyond INTERNET, must not
 * allow backup, and must not enable cleartext traffic.
 *
 * Working directory for unit tests is the module directory (app/).
 */
class ManifestPrivacyAuditTest {

    private val manifest: String by lazy {
        val file = File("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml not found at ${file.absolutePath}", file.exists())
        file.readText()
    }

    @Test
    fun onlyInternetPermissionIsRequested() {
        val permissionLines = manifest.lineSequence()
            .filter { it.contains("uses-permission") }
            .toList()
        assertEqualsPermissionCount(1, permissionLines.size)
        assertTrue(permissionLines.single().contains("android.permission.INTERNET"))
    }

    @Test
    fun noAdvertisingOrTrackingPermissions() {
        val forbidden = listOf(
            "AD_ID",
            "ACCESS_FINE_LOCATION",
            "ACCESS_COARSE_LOCATION",
            "CAMERA",
            "RECORD_AUDIO",
            "READ_CONTACTS",
            "READ_EXTERNAL_STORAGE",
            "WRITE_EXTERNAL_STORAGE",
            "GET_ACCOUNTS",
        )
        forbidden.forEach { token ->
            assertFalse("manifest must not request $token", manifest.contains(token))
        }
    }

    @Test
    fun backupDisabledAndCleartextOff() {
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:usesCleartextTraffic=\"false\""))
    }

    @Test
    fun webViewMetricsAreOptedOut() {
        assertTrue(
            "manifest must set WebView.MetricsOptOut=true",
            manifest.contains("android:name=\"android.webkit.WebView.MetricsOptOut\"") &&
                manifest.contains("android:value=\"true\""),
        )
    }

    private fun assertEqualsPermissionCount(expected: Int, actual: Int) {
        assertTrue("expected $expected permission(s), found $actual", expected == actual)
    }
}
