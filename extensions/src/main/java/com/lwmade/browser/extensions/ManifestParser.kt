package com.lwmade.browser.extensions

import org.json.JSONObject

/** One `content_scripts` entry from a MV2 manifest. */
data class ContentScriptSpec(
    val matches: List<String>,
    val js: List<String> = emptyList(),
    val css: List<String> = emptyList(),
    /** `document_start` | `document_end` | `document_idle` (default). */
    val runAt: String = "document_idle",
    val allFrames: Boolean = false,
)

/** The subset of a Manifest V2 `manifest.json` this browser understands. */
data class ExtensionManifest(
    val name: String,
    val version: String,
    val manifestVersion: Int = 2,
    val description: String? = null,
    val permissions: List<String> = emptyList(),
    val optionalPermissions: List<String> = emptyList(),
    val contentScripts: List<ContentScriptSpec> = emptyList(),
    val defaultPopup: String? = null,
    val backgroundScripts: List<String> = emptyList(),
    val backgroundPage: String? = null,
    val icons: Map<String, String> = emptyMap(),
) {
    /** Host permissions are match patterns such as `<all_urls>` or a wildcard-host pattern. */
    val hostPermissions: List<String>
        get() = permissions.filter { it.contains("://") || it == "<all_urls>" }

    /** Permissions that exist in the capability matrix (see ExtensionCapabilities). */
    val apiPermissions: List<String>
        get() = permissions.filterNot { it.contains("://") || it == "<all_urls>" }

    fun hasPermission(permission: String): Boolean = permissions.contains(permission)

    fun hasHostAccess(url: String): Boolean =
        hostPermissions.any { MatchPattern.create(it)?.matches(url) == true }
}

/** Explicit failure modes. Unsupported ≠ silently ignored (spec §9). */
sealed interface ManifestError {
    data object InvalidJson : ManifestError
    data object MissingName : ManifestError
    data object MissingVersion : ManifestError
    data class UnsupportedManifestVersion(val found: Int) : ManifestError
    data class InvalidField(val field: String, val reason: String) : ManifestError
}

sealed interface ManifestResult {
    data class Success(val manifest: ExtensionManifest) : ManifestResult
    data class Failure(val error: ManifestError) : ManifestResult
}

/**
 * Parses and validates MV2 `manifest.json` text. Pure JVM logic (org.json),
 * unit-tested. MV3 manifests are rejected with [ManifestError.UnsupportedManifestVersion]
 * — this browser implements a capability-based MV2 subset and never pretends
 * otherwise (spec §9/§17.12).
 */
object ManifestParser {

    fun parse(jsonText: String): ManifestResult {
        val root = runCatching { JSONObject(jsonText) }
            .getOrElse { return ManifestResult.Failure(ManifestError.InvalidJson) }

        val manifestVersion = root.optInt("manifest_version", -1)
        if (manifestVersion != 2) {
            return ManifestResult.Failure(
                ManifestError.UnsupportedManifestVersion(if (manifestVersion < 0) 0 else manifestVersion),
            )
        }

        val name = root.optString("name").trim()
        if (name.isEmpty()) return ManifestResult.Failure(ManifestError.MissingName)

        val version = root.optString("version").trim()
        if (version.isEmpty()) return ManifestResult.Failure(ManifestError.MissingVersion)
        if (!version.all { it.isLetterOrDigit() || it in "._" }) {
            return ManifestResult.Failure(ManifestError.InvalidField("version", "invalid characters"))
        }

        val contentScripts = mutableListOf<ContentScriptSpec>()
        val scriptsArray = root.optJSONArray("content_scripts")
        if (scriptsArray != null) {
            for (i in 0 until scriptsArray.length()) {
                val entry = scriptsArray.optJSONObject(i)
                    ?: return ManifestResult.Failure(ManifestError.InvalidField("content_scripts", "entry $i is not an object"))
                val matches = entry.optJSONArray("matches")?.stringList().orEmpty()
                if (matches.isEmpty()) {
                    return ManifestResult.Failure(ManifestError.InvalidField("content_scripts", "entry $i has no matches"))
                }
                if (matches.any { MatchPattern.create(it) == null }) {
                    return ManifestResult.Failure(ManifestError.InvalidField("content_scripts", "entry $i has an invalid match pattern"))
                }
                val runAt = entry.optString("run_at", "document_idle")
                if (runAt !in setOf("document_start", "document_end", "document_idle")) {
                    return ManifestResult.Failure(ManifestError.InvalidField("content_scripts", "entry $i run_at=$runAt unsupported"))
                }
                contentScripts += ContentScriptSpec(
                    matches = matches,
                    js = entry.optJSONArray("js")?.stringList().orEmpty(),
                    css = entry.optJSONArray("css")?.stringList().orEmpty(),
                    runAt = runAt,
                    allFrames = entry.optBoolean("all_frames", false),
                )
            }
        }

        val background = root.optJSONObject("background")
        val icons = mutableMapOf<String, String>()
        root.optJSONObject("icons")?.let { obj ->
            obj.keys().forEach { key -> icons[key] = obj.optString(key) }
        }

        return ManifestResult.Success(
            ExtensionManifest(
                name = name,
                version = version,
                description = root.optString("description").ifBlank { null },
                permissions = root.optJSONArray("permissions")?.stringList().orEmpty(),
                optionalPermissions = root.optJSONArray("optional_permissions")?.stringList().orEmpty(),
                contentScripts = contentScripts,
                defaultPopup = root.optJSONObject("browser_action")?.optString("default_popup")?.ifBlank { null },
                backgroundScripts = background?.optJSONArray("scripts")?.stringList().orEmpty(),
                backgroundPage = background?.optString("page")?.ifBlank { null },
                icons = icons,
            ),
        )
    }

    /** Serialises the parsed subset back to JSON (for `chrome.runtime.getManifest()`). */
    fun toJson(manifest: ExtensionManifest): String {
        val root = JSONObject()
            .put("manifest_version", manifest.manifestVersion)
            .put("name", manifest.name)
            .put("version", manifest.version)
        manifest.description?.let { root.put("description", it) }
        root.put("permissions", org.json.JSONArray(manifest.permissions))
        root.put("optional_permissions", org.json.JSONArray(manifest.optionalPermissions))
        val scripts = org.json.JSONArray()
        manifest.contentScripts.forEach { spec ->
            scripts.put(
                JSONObject()
                    .put("matches", org.json.JSONArray(spec.matches))
                    .put("js", org.json.JSONArray(spec.js))
                    .put("css", org.json.JSONArray(spec.css))
                    .put("run_at", spec.runAt)
                    .put("all_frames", spec.allFrames),
            )
        }
        root.put("content_scripts", scripts)
        manifest.defaultPopup?.let { root.put("browser_action", JSONObject().put("default_popup", it)) }
        return root.toString()
    }

    private fun org.json.JSONArray.stringList(): List<String> =
        (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
}
