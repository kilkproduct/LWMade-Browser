package com.lwmade.browser.privacy

/**
 * URL helpers. These mirror `rust-core/src/url_utils.rs` exactly (including
 * the simplified multi-part suffix list) so Kotlin-side third-party decisions
 * agree with the engine's. String-based (no `android.net.Uri`) so the logic
 * is unit-testable on the JVM.
 *
 * Known limitation: the registrable-domain calculation is not a full Public
 * Suffix List implementation. See docs/PRIVACY.md §"Known limitations".
 */
object UrlUtils {

    private val MULTI_PART_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.nz",
        "com.br", "com.cn", "com.tw", "com.hk", "com.sg", "co.jp", "co.kr", "com.mx",
        "co.in", "com.ar", "com.tr", "co.za", "com.pl", "com.es",
    )

    /** Char range of the host in [url], or null when there is no authority. */
    fun hostRange(url: String): IntRange? {
        var start = url.indexOf("://").let { if (it >= 0) it + 3 else -1 }
        if (start < 0 && url.startsWith("//")) start = 2
        if (start < 0) return null // e.g. about:blank, data:… have no host

        var end = url.length
        for (i in start until url.length) {
            if (url[i] in "/?#") {
                end = i
                break
            }
        }
        if (end <= start) return null

        var hostStart = start
        val at = url.lastIndexOf('@', end - 1)
        if (at >= hostStart) hostStart = at + 1
        if (hostStart >= end) return null

        if (url[hostStart] == '[') {
            val close = url.indexOf(']', hostStart)
            if (close < 0 || close <= hostStart + 1 || close > end) return null
            return (hostStart + 1)..(close - 1)
        }

        var hostEnd = end
        val colon = url.indexOf(':', hostStart)
        if (colon in hostStart until end) hostEnd = colon
        if (hostEnd <= hostStart) return null
        return hostStart until hostEnd
    }

    fun hostOf(url: String): String? {
        val range = hostRange(url) ?: return null
        val host = url.substring(range.first, range.last + 1).lowercase().trimEnd('.')
        return host.ifEmpty { null }
    }

    fun schemeOf(url: String): String {
        if (url.startsWith("/") || url.startsWith("?") || url.startsWith("#")) return ""
        val colon = url.indexOf(':')
        if (colon <= 0) return ""
        val slash = url.indexOf('/')
        if (slash in 1..colon) return "" // ':' after a path separator is not a scheme
        return url.substring(0, colon).lowercase()
    }

    fun isHttpOrHttps(url: String): Boolean = schemeOf(url) in setOf("http", "https")

    fun isWebSocket(url: String): Boolean = schemeOf(url) in setOf("ws", "wss")

    fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) && (it.toIntOrNull() ?: 256) <= 255 }
    }

    /** Registrable domain ("eTLD+1") under the simplified suffix rules. */
    fun registrableDomain(host: String): String {
        val normalized = host.trimEnd('.').lowercase()
        if (normalized.isEmpty() || isIpv4(normalized) || normalized.contains(':')) return normalized
        val labels = normalized.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return normalized
        val lastTwo = labels.takeLast(2).joinToString(".")
        val take = if (lastTwo in MULTI_PART_SUFFIXES) 3 else 2
        return labels.takeLast(take).joinToString(".")
    }

    /** True when [url] is third-party relative to [sourceUrl]. No source = first-party. */
    fun isThirdParty(url: String, sourceUrl: String): Boolean {
        val target = hostOf(url) ?: return false
        val source = hostOf(sourceUrl) ?: return false
        if (target == source) return false
        return registrableDomain(target) != registrableDomain(source)
    }

    /** Short display form for UI ("example.com/path"), scheme stripped. */
    fun displayUrl(url: String): String {
        val idx = url.indexOf("://")
        return if (idx >= 0) url.substring(idx + 3) else url
    }
}
