package com.lwmade.browser.extensions

/**
 * A Chromium match pattern: `scheme://host/path`.
 *
 * - scheme: `http`, `https`, `ws`, `wss`, `file`, or `*` (matches http/https/ws/wss)
 * - host: `*` (any), `*.example.com` (subdomains incl. the bare domain), or exact
 * - path: begins with `/`; `*` is a wildcard. Missing host/path defaults apply
 *   (`*://*/*` style tolerance): no path means `/*`.
 *
 * `<all_urls>` matches any http/https/ws/wss URL.
 * Invalid patterns return null from [create] instead of matching loosely.
 */
class MatchPattern private constructor(
    private val scheme: String,
    private val host: String,
    private val pathRegex: Regex,
) {
    fun matches(url: String): Boolean {
        val parsed = parseUrl(url) ?: return false
        val (urlScheme, urlHost, urlPath) = parsed

        val schemeOk = when (scheme) {
            "*" -> urlScheme in setOf("http", "https", "ws", "wss")
            else -> urlScheme == scheme
        }
        if (!schemeOk) return false

        val hostOk = when {
            host == "*" -> urlHost.isNotEmpty()
            host.startsWith("*.") -> {
                val suffix = host.substring(2)
                urlHost == suffix || urlHost.endsWith(".$suffix")
            }
            else -> urlHost == host
        }
        if (!hostOk) return false

        return pathRegex.matches(urlPath)
    }

    companion object {
        fun create(pattern: String): MatchPattern? {
            val trimmed = pattern.trim()
            if (trimmed == "<all_urls>") {
                return MatchPattern("*", "*", Regex(".*"))
            }
            val sep = trimmed.indexOf("://")
            if (sep <= 0) return null
            val scheme = trimmed.substring(0, sep).lowercase()
            if (scheme !in setOf("http", "https", "ws", "wss", "file", "*")) return null

            val rest = trimmed.substring(sep + 3)
            if (rest.isEmpty()) return null
            val slash = rest.indexOf('/')
            val host = (if (slash < 0) rest else rest.substring(0, slash)).lowercase()
            val path = if (slash < 0) "/*" else rest.substring(slash)
            if (host.isEmpty()) return null
            if (host.contains('*') && host != "*" && !host.startsWith("*.")) return null
            if (host.startsWith("*.") && host.substring(2).contains('*')) return null

            // Convert path glob to an anchored regex ('*' -> '.*', rest escaped).
            val regex = path.split('*').joinToString(".*") { Regex.escape(it) }
            return MatchPattern(scheme, host, Regex("^$regex$"))
        }

        /** Minimal URL splitter (scheme://host/path) — no Android types, JVM-testable. */
        internal fun parseUrl(url: String): Triple<String, String, String>? {
            val sep = url.indexOf("://")
            if (sep <= 0) return null
            val scheme = url.substring(0, sep).lowercase()
            val rest = url.substring(sep + 3)
            val slash = rest.indexOf('/')
            val authority = if (slash < 0) rest else rest.substring(0, slash)
            val path = if (slash < 0) "/" else rest.substring(slash).substringBefore('?').substringBefore('#')
            val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
            if (host.isEmpty()) return null
            return Triple(scheme, host, path.ifEmpty { "/" })
        }
    }
}
