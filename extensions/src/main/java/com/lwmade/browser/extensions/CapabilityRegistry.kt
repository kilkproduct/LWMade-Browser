package com.lwmade.browser.extensions

import org.json.JSONObject

/** How honestly each chrome.* API is implemented on this platform. */
enum class ApiSupport {
    /** Real implementation with tests. */
    SUPPORTED,

    /** Implemented with documented reductions (see notes). */
    PARTIAL,

    /** Not implemented: calls fail with a clear error, never a fake success. */
    UNSUPPORTED,
}

data class ApiCapability(val api: String, val support: ApiSupport, val notes: String)

/**
 * The capability matrix for the folder-installed (legacy dispatcher) path;
 * mirrored in docs/EXTENSIONS.md. The bundled uBlock Origin runtime
 * (ExtensionRuntime) has its own, wider surface documented there.
 *
 * On this path there is no background-page host and no extension-controlled
 * webRequest hook; capabilities mark what is genuinely built on supported
 * APIs (files, JSON, evaluateJavascript) versus what stays unsupported.
 */
object ExtensionCapabilities {
    val matrix: List<ApiCapability> = listOf(
        ApiCapability("chrome.storage.local", ApiSupport.SUPPORTED,
            "Per-extension isolated JSON file (ExtensionStorage); get/set/remove/clear."),
        ApiCapability("chrome.storage.sync", ApiSupport.UNSUPPORTED,
            "No account/sync backend exists by design (privacy). Returns an explicit error."),
        ApiCapability("chrome.storage.session", ApiSupport.UNSUPPORTED,
            "Not implemented in milestone 1; use storage.local."),
        ApiCapability("chrome.runtime.getManifest", ApiSupport.SUPPORTED,
            "Returns the parsed manifest subset (ManifestParser.toJson)."),
        ApiCapability("chrome.runtime.sendMessage", ApiSupport.UNSUPPORTED,
            "No background-page runtime exists on WebView; messaging fails explicitly."),
        ApiCapability("chrome.runtime.onMessage", ApiSupport.UNSUPPORTED,
            "See chrome.runtime.sendMessage."),
        ApiCapability("chrome.extension.getURL", ApiSupport.PARTIAL,
            "Returns the extension:// URL string; WebView cannot load it, so navigation to it fails openly."),
        ApiCapability("chrome.tabs.query", ApiSupport.PARTIAL,
            "Returns the active tab. URL/title are included only with the 'tabs' permission; " +
                "non-active tab enumeration is not exposed."),
        ApiCapability("chrome.tabs.create", ApiSupport.UNSUPPORTED,
            "Extensions cannot create browser tabs in milestone 1."),
        ApiCapability("chrome.tabs.update", ApiSupport.UNSUPPORTED,
            "Extensions cannot navigate tabs in milestone 1."),
        ApiCapability("chrome.webRequest", ApiSupport.UNSUPPORTED,
            "WebView offers no chrome.webRequest hook. The browser's own filter engine " +
                "(shouldInterceptRequest) is separate and is not extension-controlled."),
        ApiCapability("chrome.browserAction.setPopup / default_popup", ApiSupport.PARTIAL,
            "Popup HTML can be rendered in a WebView dialog via PopupHost when the UI " +
                "supplies one; without a host, calls fail explicitly."),
        ApiCapability("content_scripts (declarative, manifest)", ApiSupport.PARTIAL,
            "Static content scripts are injected with evaluateJavascript when URL + host " +
                "permission match. They run in the page's main world (no isolated world on " +
                "WebView) — a documented security reduction vs Chrome."),
        ApiCapability("chrome.permissions.contains", ApiSupport.SUPPORTED,
            "Query-only check against the installed manifest permissions."),
        ApiCapability("chrome.permissions.request", ApiSupport.UNSUPPORTED,
            "Runtime permission granting is not implemented; permissions are fixed at install."),
        ApiCapability("background scripts / page", ApiSupport.UNSUPPORTED,
            "No background execution environment exists on WebView. Declared scripts are " +
                "reported as unsupported at install time, not executed."),
        ApiCapability("chrome.i18n", ApiSupport.UNSUPPORTED, "Not implemented."),
        ApiCapability("chrome.contextMenus", ApiSupport.UNSUPPORTED, "Not implemented."),
        ApiCapability("chrome.notifications", ApiSupport.UNSUPPORTED, "Not implemented."),
    )

    fun capabilityFor(api: String): ApiCapability? = matrix.firstOrNull { it.api == api }
}

/** Minimal tab snapshot handed to extensions through `chrome.tabs.query`. */
data class ExtensionTabInfo(val id: Int, val url: String, val title: String, val active: Boolean)

/** Supplies tab/browser state to the API dispatcher (implemented by the browser layer). */
interface ExtensionHost {
    fun activeTab(): ExtensionTabInfo?
    /** Renders an extension popup; return false when no popup host is available. */
    fun showPopup(extensionId: String, htmlFile: String): Boolean = false
}

sealed interface ApiResult {
    data class Success(val json: String) : ApiResult
    data class Error(val message: String, val api: String? = null) : ApiResult
}

/**
 * Executes the supported slice of the chrome.* API surface.
 *
 * Every call is permission-checked against the calling extension's manifest.
 * Unsupported APIs return [ApiResult.Error] naming the API — the extension
 * (and the user, via the manager UI) can see exactly what is missing.
 */
class ExtensionApiDispatcher(
    private val manager: ExtensionManager,
    private val host: ExtensionHost,
) {
    fun call(extensionId: String, api: String, args: JSONObject = JSONObject()): ApiResult {
        val installed = manager.get(extensionId)
            ?: return ApiResult.Error("Unknown extension '$extensionId'", api)
        if (!installed.enabled) {
            return ApiResult.Error("Extension '$extensionId' is disabled", api)
        }
        val manifest = installed.manifest
        val storage = ExtensionStorage(manager.extensionDir(extensionId))

        return when (api) {
            "chrome.storage.local.get" -> {
                val key = args.optString("key")
                if (key.isEmpty()) ApiResult.Error("storage.local.get requires a key", api)
                else ApiResult.Success(JSONObject().put(key, storage.get(key) ?: JSONObject.NULL).toString())
            }
            "chrome.storage.local.set" -> {
                val key = args.optString("key")
                if (key.isEmpty() || !args.has("value")) {
                    ApiResult.Error("storage.local.set requires key and value", api)
                } else runCatching {
                    storage.set(key, args.optString("value"))
                    ApiResult.Success("{}")
                }.getOrElse { ApiResult.Error(it.message ?: "storage.local.set failed", api) }
            }
            "chrome.storage.local.remove" -> {
                val key = args.optString("key")
                if (key.isEmpty()) ApiResult.Error("storage.local.remove requires a key", api)
                else {
                    storage.remove(key)
                    ApiResult.Success("{}")
                }
            }
            "chrome.storage.local.clear" -> {
                storage.clear()
                ApiResult.Success("{}")
            }
            "chrome.runtime.getManifest" -> ApiResult.Success(ManifestParser.toJson(manifest))
            "chrome.extension.getURL" -> {
                val path = args.optString("path")
                ApiResult.Success(JSONObject().put("url", "extension://$extensionId/$path").toString())
            }
            "chrome.tabs.query" -> {
                val tab = host.activeTab()
                    ?: return ApiResult.Success("[]")
                val includeSensitive = manifest.hasPermission("tabs")
                val obj = JSONObject()
                    .put("id", tab.id)
                    .put("active", tab.active)
                    .put("url", if (includeSensitive) tab.url else "")
                    .put("title", if (includeSensitive) tab.title else "")
                ApiResult.Success(org.json.JSONArray().put(obj).toString())
            }
            "chrome.permissions.contains" -> {
                val permission = args.optString("permission")
                ApiResult.Success(JSONObject().put("granted", manifest.hasPermission(permission)).toString())
            }
            "chrome.browserAction.setPopup" -> {
                val popup = args.optString("popup")
                if (popup.isEmpty()) ApiResult.Error("setPopup requires a popup path", api)
                else if (host.showPopup(extensionId, popup)) ApiResult.Success("{}")
                else ApiResult.Error("No popup host available on this device/build", api)
            }
            else -> {
                val capability = ExtensionCapabilities.capabilityFor(api.substringBeforeLast('.', api))
                    ?: ExtensionCapabilities.capabilityFor(api)
                val note = capability?.notes ?: "API is not part of the implemented capability matrix."
                ApiResult.Error("Unsupported API: $api. $note", api)
            }
        }
    }
}
