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

    /**
     * Grants only when all three hold: the user stored ALLOW for this origin,
     * the origin is known, and the Android runtime permission behind the
     * capability is granted. Without any one of them the answer is DENY, so an
     * undeclared Android permission can never be granted.
     */
    fun decide(
        permission: SitePermission,
        origin: String,
        stored: StoredChoice? = null,
        runtimeGranted: Boolean = false,
    ): PermissionDecision =
        if (stored == StoredChoice.ALLOW && runtimeGranted && origin.isNotBlank()) {
            PermissionDecision.GRANT
        } else {
            PermissionDecision.DENY
        }
}

/** The user's saved answer for one origin and permission. */
enum class StoredChoice { ALLOW, BLOCK }

/**
 * Per-origin permission memory, stored on device only. Keys are
 * "origin|PERMISSION". [persist] receives the full map after each change.
 */
class SitePermissionStore(
    initial: Map<String, StoredChoice> = emptyMap(),
    private val persist: (Map<String, StoredChoice>) -> Unit = {},
) {
    private val choices = initial.toMutableMap()

    @Synchronized
    fun choiceFor(permission: SitePermission, origin: String): StoredChoice? =
        choices[key(permission, origin)]

    @Synchronized
    fun set(permission: SitePermission, origin: String, choice: StoredChoice) {
        choices[key(permission, origin)] = choice
        persist(choices.toMap())
    }

    @Synchronized
    fun clear(permission: SitePermission, origin: String) {
        if (choices.remove(key(permission, origin)) != null) persist(choices.toMap())
    }

    @Synchronized
    fun all(): Map<String, StoredChoice> = choices.toMap()

    private fun key(permission: SitePermission, origin: String) = "$origin|${permission.name}"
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
 * Anti-fingerprinting policy.
 *
 * Principles (spec §7): protections must be real and honestly labelled.
 * System WebView has no native canvas/WebGL/WebRTC privacy switches, so
 * where only JavaScript-level mitigation exists (document-start readback
 * farbling, ICE candidate filtering in `FingerprintShield`) the surface is
 * reported PARTIAL, never SUPPORTED: a determined site can detect wrapped
 * prototypes, and surfaces with no usable hook (screen size, timezone,
 * font enumeration) stay UNSUPPORTED. Noise is seeded per app session +
 * site + pixel position, so repeat visits to the same site are consistent
 * within a session; a restart changes the seed. Per-load randomisation would
 * make each visit *more* unique. See
 * docs/PRIVACY.md for the full table.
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
                { "Third-party cookies are blocked, so sites can't track you across the web. " +
                    "Sites also can't ask for your camera, microphone, or location." },
                "These protections are off. Turn on fingerprinting defenses in Settings to enable them.",
            ).copy(area = "Cookies & site permissions"),
            FingerprintDefense(
                area = "Location",
                status = if (on) DefenseStatus.SUPPORTED else DefenseStatus.PARTIAL,
                detail = if (on) {
                    "Sites can't see where you are. Location requests are always denied."
                } else {
                    "Location requests are still denied; the extra protections are off."
                },
            ),
            FingerprintDefense(
                area = "Canvas & graphics fingerprinting",
                status = if (on) DefenseStatus.PARTIAL else DefenseStatus.UNSUPPORTED,
                detail = if (on) {
                    "Graphics readouts sites collect are slightly altered per site (the same " +
                        "way on every visit to that site during one app session), so your device " +
                        "looks less distinctive. " +
                        "This only partly helps: determined sites can still detect the alteration. " +
                        "Audio processing readouts get the same per-site treatment."
                } else {
                    "Sites get exact graphics readouts while fingerprint defenses are off. " +
                        "Turn them on in Settings to enable the partial protection."
                },
            ),
            FingerprintDefense(
                area = "Installed fonts",
                status = if (on) DefenseStatus.PARTIAL else DefenseStatus.UNSUPPORTED,
                detail = if (on) {
                    "Text width measurements get a tiny per-site offset, which breaks exact " +
                        "matching of installed fonts. Sites can still estimate fonts from other " +
                        "measurements, and Android offers no font allowlist for WebView."
                } else {
                    "Sites can enumerate installed fonts while fingerprint defenses are off."
                },
            ),
            FingerprintDefense(
                area = "Hardware details",
                status = if (on) DefenseStatus.PARTIAL else DefenseStatus.UNSUPPORTED,
                detail = if (on) {
                    "CPU core count, memory size, colour depth, and GPU vendor and renderer " +
                        "names are reported as coarse or generic values. Screen size and pixel " +
                        "density are not changed: sites need them for layout."
                } else {
                    "Your CPU core count, memory size, GPU name, and colour depth are visible " +
                        "to sites while fingerprint defenses are off."
                },
            ),
            FingerprintDefense(
                area = "Screen size & device details",
                status = DefenseStatus.UNSUPPORTED,
                detail = "Your screen size and pixel density are visible to sites. " +
                    "Changing them would break page layout, so this browser does not hide them.",
            ),
            FingerprintDefense(
                area = "User agent",
                status = DefenseStatus.PARTIAL,
                detail = "Sites can see your device model and browser version. Changing this " +
                    "breaks many websites, so it is left as-is.",
            ),
            FingerprintDefense(
                area = "Timezone & language",
                status = DefenseStatus.UNSUPPORTED,
                detail = "Sites can see your timezone and language. They come from your phone's settings.",
            ),
            FingerprintDefense(
                area = "Voice & video chat (WebRTC)",
                status = DefenseStatus.PARTIAL,
                detail = if (on) {
                    "Local network addresses in voice/video chat connections are filtered out. " +
                        "The site can still learn your public IP address during a call — no " +
                        "browser setting can hide that without a relay service."
                } else {
                    "During voice or video chat, a site may learn your local network address. " +
                        "Turn on fingerprint defenses to filter those out."
                },
            ),
        )
    }

    /** Whether geolocation should be disabled in WebSettings for this config. */
    fun shouldDisableGeolocation(config: PrivacyConfig): Boolean = config.fingerprintProtectionEnabled
}
