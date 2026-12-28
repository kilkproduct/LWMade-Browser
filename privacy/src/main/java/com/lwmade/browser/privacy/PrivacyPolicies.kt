package com.lwmade.browser.privacy

/**
 * Effective privacy configuration, derived from user settings in the app
 * layer. Kept free of storage/Android types so it is trivially testable.
 */
data class PrivacyConfig(
    val blockingEnabled: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val fingerprintProtectionEnabled: Boolean = true,
    val thirdPartyCookiesBlocked: Boolean = true,
    val javaScriptEnabled: Boolean = true,
)

/** Website capability requests that WebView/WebChrome can surface. */
enum class SitePermission {
    GEOLOCATION,
    CAMERA,
    MICROPHONE,
    NOTIFICATIONS,
    MIDI,
    PROTECTED_MEDIA,
}

enum class PermissionDecision { GRANT, DENY }

/**
 * Permission policy (spec §11: "Never automatically grant website permissions").
 *
 * Milestone 1 denies every site permission request. No permission prompt UI
 * ships yet, and denying is the safe failure mode; a prompt with per-origin
 * memory is a documented future step (see docs/SECURITY.md). This policy is the
 * single decision point the WebChromeClient consults, so adding prompts
 * later does not touch the WebView plumbing.
 */
object PermissionPolicy {
    fun decide(permission: SitePermission, origin: String): PermissionDecision = PermissionDecision.DENY
}

/** Support level of a fingerprinting defense on Android System WebView. */
enum class DefenseStatus {
    /** Implemented through a supported API and on by default. */
    SUPPORTED,
    /** Partially reducible; residual exposure documented. */
    PARTIAL,
    /** No supported WebView API exists; honestly reported as un-defended. */
    UNSUPPORTED,
}

data class FingerprintDefense(
    val area: String,
    val status: DefenseStatus,
    val detail: String,
)

/**
 * Anti-fingerprinting policy for milestone 1.
 *
 * Principles (spec §7): only supported APIs are used; no generic JavaScript
 * injection into pages; no per-load randomisation (which would make each
 * visit *more* unique). Brave's Chromium-level protections (canvas/WebGL
 * farbling, renderer patches) cannot be transplanted into System WebView —
 * WebView exposes no hooks for them — so they are reported as UNSUPPORTED
 * rather than faked. See docs/PRIVACY.md for the full table.
 */
object FingerprintPolicy {

    fun defenses(config: PrivacyConfig): List<FingerprintDefense> {
        val on = config.fingerprintProtectionEnabled
        fun state(supported: () -> String, unsupportedDetail: String): FingerprintDefense {
            return if (on) FingerprintDefense("", DefenseStatus.SUPPORTED, supported())
            else FingerprintDefense("", DefenseStatus.UNSUPPORTED, unsupportedDetail)
        }

        return listOf(
            state(
                { "Third-party cookies blocked (CookieManager) and site permissions denied by default." },
                "Third-party cookie and permission settings follow the master toggles only.",
            ).copy(area = "Cookies & site permissions"),
            FingerprintDefense(
                area = "Geolocation",
                status = if (on) DefenseStatus.SUPPORTED else DefenseStatus.PARTIAL,
                detail = if (on) {
                    "WebSettings geolocation disabled; permission prompts denied."
                } else {
                    "Geolocation setting follows the master toggle; prompts still denied (PermissionPolicy)."
                },
            ),
            FingerprintDefense(
                area = "Canvas / WebGL / AudioContext fingerprinting",
                status = DefenseStatus.UNSUPPORTED,
                detail = "System WebView exposes no API to perturb or block these surfaces. " +
                    "No JavaScript is injected to fake protection (spec §7).",
            ),
            FingerprintDefense(
                area = "Screen size, devicePixelRatio, hardwareConcurrency, deviceMemory",
                status = DefenseStatus.UNSUPPORTED,
                detail = "Values come from the real device via the renderer; WebView has no override API. " +
                    "Report your exposure at e.g. amiunique.org / cover your tracks (EFF).",
            ),
            FingerprintDefense(
                area = "User-Agent string",
                status = DefenseStatus.PARTIAL,
                detail = "Default WebView UA is kept (it contains device model + WebView version). " +
                    "Overriding it would break sites and is not done by default; see docs/PRIVACY.md.",
            ),
            FingerprintDefense(
                area = "Timezone / locale",
                status = DefenseStatus.UNSUPPORTED,
                detail = "Taken from the OS. WebView offers no supported override.",
            ),
            FingerprintDefense(
                area = "WebRTC local IP exposure",
                status = DefenseStatus.PARTIAL,
                detail = "WebView does not expose a mDNS/obfuscation toggle; exposure depends on the WebView build. " +
                    "Treat as unsupported unless your WebView version documents otherwise.",
            ),
        )
    }

    /** Whether geolocation should be disabled in WebSettings for this config. */
    fun shouldDisableGeolocation(config: PrivacyConfig): Boolean = config.fingerprintProtectionEnabled
}
