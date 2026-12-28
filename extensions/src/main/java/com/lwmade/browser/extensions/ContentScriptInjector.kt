package com.lwmade.browser.extensions

import android.webkit.WebView
import java.io.File

/**
 * Declarative content-script injection (PARTIAL capability, see docs/EXTENSIONS.md).
 *
 * When a page finishes (or starts) loading, the browser layer asks this
 * injector to run matching scripts of enabled extensions. Restrictions:
 * - Only extensions the user installed and enabled, and only when the page
 *   URL matches a declared pattern *and* the extension holds a matching
 *   host permission (or `<all_urls>`).
 * - Script bodies are read from the validated install directory only;
 *   paths containing `..` are rejected.
 * - Scripts run in the page's main JavaScript world. WebView has no
 *   isolated content-script world, so page scripts can observe DOM side
 *   effects — a documented reduction vs Chrome (docs/PRIVACY.md / docs/EXTENSIONS.md).
 *   Extensions are user-trusted code; this browser never injects its own
 *   JavaScript into pages.
 *
 * `run_at` mapping: `document_start` scripts run on page-started;
 * `document_end`/`document_idle` run on page-finished (WebView offers no
 * true idle callback hook).
 */
class ContentScriptInjector(private val manager: ExtensionManager) {

    enum class Phase { START, END }

    /** Injects all matching scripts for [url] into [webView]. Returns count injected. */
    fun injectMatching(webView: WebView, url: String, phase: Phase): Int {
        var injected = 0
        for (extension in manager.enabledExtensions()) {
            // The bundled extension's content scripts are owned by
            // ExtensionRuntime (document-start registration); injecting them
            // here too would double-run uBO's content bootstrap.
            if (extension.id == BundledExtension.ID) continue
            val manifest = extension.manifest
            for (spec in manifest.contentScripts) {
                val phaseMatches = when (spec.runAt) {
                    "document_start" -> phase == Phase.START
                    else -> phase == Phase.END
                }
                if (!phaseMatches) continue
                val urlMatches = spec.matches.any { MatchPattern.create(it)?.matches(url) == true }
                if (!urlMatches) continue
                if (!manifest.hasHostAccess(url)) continue

                val extDir = manager.extensionDir(extension.id)
                for (jsPath in spec.js) {
                    val file = safeResolve(extDir, jsPath) ?: continue
                    val code = runCatching { file.readText() }.getOrNull() ?: continue
                    webView.evaluateJavascript(wrap(code, extension.id), null)
                    injected++
                }
                for (cssPath in spec.css) {
                    val file = safeResolve(extDir, cssPath) ?: continue
                    val css = runCatching { file.readText() }.getOrNull() ?: continue
                    webView.evaluateJavascript(injectCss(css, extension.id), null)
                    injected++
                }
            }
        }
        return injected
    }

    private fun safeResolve(extDir: File, relative: String): File? {
        if (relative.contains("..") || relative.startsWith("/") || relative.contains('\\')) return null
        val target = File(extDir, relative).canonicalFile
        val root = extDir.canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    private fun wrap(code: String, extensionId: String): String =
        "(function(){try{\n$code\n}catch(e){console.error('[lwmade-extension:$extensionId]',e);}})();"

    private fun injectCss(css: String, extensionId: String): String {
        val escaped = css
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
        return "(function(){try{var s=document.createElement('style');" +
            "s.setAttribute('data-lwmade-extension','$extensionId');" +
            "s.textContent='$escaped';" +
            "(document.head||document.documentElement).appendChild(s);}catch(e){}})();"
    }
}
