package com.lwmade.browser.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyPoliciesTest {

    @Test
    fun sitePermissionsAreAlwaysDeniedInMilestone1() {
        // Spec §11: never automatically grant website permissions.
        SitePermission.entries.forEach { permission ->
            assertEquals(
                PermissionDecision.DENY,
                PermissionPolicy.decide(permission, "https://example.com"),
            )
        }
    }

    @Test
    fun fingerprintPolicyNeverClaimsUnsupportedDefenses() {
        val defenses = FingerprintPolicy.defenses(PrivacyConfig())
        // Canvas/WebGL farbling is JS-level only on WebView, so it must be
        // reported PARTIAL (never SUPPORTED) — faking full protection would
        // violate spec §17.3 (no fake privacy guarantees). Screen size has
        // no hook at all and stays UNSUPPORTED.
        val canvas = defenses.first { it.area.contains("Canvas") }
        assertEquals(DefenseStatus.PARTIAL, canvas.status)
        val fonts = defenses.first { it.area.contains("fonts") }
        assertEquals(DefenseStatus.PARTIAL, fonts.status)
        val screen = defenses.first { it.area.contains("Screen size") }
        assertEquals(DefenseStatus.UNSUPPORTED, screen.status)
        // Every defense must carry an explanation.
        assertTrue(defenses.all { it.detail.isNotBlank() && it.status != null })

        val off = FingerprintPolicy.defenses(PrivacyConfig(fingerprintProtectionEnabled = false))
        assertEquals(DefenseStatus.UNSUPPORTED, off.first { it.area.contains("Canvas") }.status)
        assertEquals(DefenseStatus.UNSUPPORTED, off.first { it.area.contains("fonts") }.status)
    }

    @Test
    fun fingerprintDefensesReflectToggle() {
        val on = FingerprintPolicy.defenses(PrivacyConfig(fingerprintProtectionEnabled = true))
        val off = FingerprintPolicy.defenses(PrivacyConfig(fingerprintProtectionEnabled = false))
        val onCookies = on.first { it.area.contains("Cookies") }
        val offCookies = off.first { it.area.contains("Cookies") }
        assertEquals(DefenseStatus.SUPPORTED, onCookies.status)
        assertEquals(DefenseStatus.UNSUPPORTED, offCookies.status)
    }

    @Test
    fun resourceTypeCodesMatchRustContract() {
        // rust-core/src/rule.rs ResourceType::from_code — keep in sync.
        assertEquals(5, ResourceType.SCRIPT.code)
        assertEquals(9, ResourceType.WEBSOCKET.code)
        assertEquals(11, ResourceType.OTHER.code)
        assertEquals(ResourceType.OTHER, ResourceType.fromCode(12345))
        assertEquals(ResourceType.DOCUMENT, ResourceType.fromCode(0))
    }

    @Test
    fun decisionCodesMatchRustContract() {
        assertEquals(0, Decision.ALLOW.code)
        assertEquals(1, Decision.BLOCK.code)
        assertEquals(2, Decision.EXCEPTION.code)
        assertEquals(Decision.ALLOW, Decision.fromCode(999))
    }
}
