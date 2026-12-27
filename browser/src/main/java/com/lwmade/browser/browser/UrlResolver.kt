package com.lwmade.browser.browser

import com.lwmade.browser.storage.SearchEngine
import java.net.URLEncoder

/**
 * Omnibox input resolution: turns what the user typed into either a URL to
 * load or a search query. Pure logic, unit-tested.
 *
 * Security rules:
 * - Dangerous schemes typed into the omnibox (`javascript:`, `file:`,
 *   `content:`, `data:`, `intent:`) are rejected (`null`) rather than loaded.
 * - Bare hosts get `https://` (never downgraded to cleartext implicitly).
 */
object UrlResolver {

    private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "data", "intent", "vbscript")

    /**
     * @return absolute URL to load, or null if the input must not be loaded.
     */
    fun resolve(input: String, searchEngine: SearchEngine): String? {
        val text = input.trim()
        if (text.isEmpty()) return null

        val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$").find(text)
        val scheme = schemeMatch?.groupValues?.get(1)?.lowercase()
        if (scheme != null && scheme in BLOCKED_SCHEMES) return null

        if (scheme == "http" || scheme == "https") {
            return if (text.contains(' ')) search(text, searchEngine) else text
        }
        if (scheme != null && scheme != "about") {
            // e.g. "localhost:8080/path" also matches this regex ('localhost' as
            // "scheme"); treat host:port as a URL below unless it has "//".
            if (!text.contains("://") && looksLikeHost(text.substringBefore('/'))) {
                return "https://$text"
            }
            return null
        }
        if (scheme == "about") {
            // Only the harmless internal pages a WebView understands.
            return if (text.equals("about:blank", ignoreCase = true)) text else null
        }

        if (looksLikeUrl(text)) {
            return "https://$text"
        }
        return search(text, searchEngine)
    }

    fun search(query: String, searchEngine: SearchEngine): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return searchEngine.queryTemplate.replace("%s", encoded)
    }

    /** Heuristic: no whitespace and the authority looks like a host. */
    fun looksLikeUrl(text: String): Boolean {
        if (text.any { it.isWhitespace() }) return false
        val authority = text.substringBefore('/').substringBefore('?').substringBefore('#')
        return looksLikeHost(authority)
    }

    fun looksLikeHost(authority: String): Boolean {
        if (authority.isEmpty()) return false
        val host = authority.substringAfterLast('@').substringBefore(':')
        if (host.equals("localhost", ignoreCase = true)) return true
        if (isIpv4(host)) return true
        if (!host.contains('.')) return false
        // Labels must be plausible DNS labels.
        return host.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.all { it.isLetterOrDigit() || it == '-' } &&
                !label.startsWith('-') && !label.endsWith('-')
        }
    }

    private fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.all(Char::isDigit) && (it.toIntOrNull() ?: 256) <= 255
        }
    }
}
