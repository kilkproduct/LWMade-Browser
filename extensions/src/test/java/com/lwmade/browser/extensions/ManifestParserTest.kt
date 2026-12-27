package com.lwmade.browser.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestParserTest {

    private fun success(json: String): ExtensionManifest =
        (ManifestParser.parse(json) as ManifestResult.Success).manifest

    @Test
    fun parsesFullMv2Manifest() {
        val manifest = success(
            """
            {
              "manifest_version": 2,
              "name": "Dark Mode Helper",
              "version": "1.4.2",
              "description": "Darkens pages",
              "permissions": ["storage", "tabs", "*://*.example.com/*"],
              "optional_permissions": ["notifications"],
              "content_scripts": [
                {
                  "matches": ["*://*.example.com/*"],
                  "js": ["content.js"],
                  "css": ["dark.css"],
                  "run_at": "document_end"
                }
              ],
              "browser_action": { "default_popup": "popup.html" },
              "icons": { "48": "icon48.png" }
            }
            """.trimIndent(),
        )
        assertEquals("Dark Mode Helper", manifest.name)
        assertEquals("1.4.2", manifest.version)
        assertEquals(listOf("*://*.example.com/*"), manifest.hostPermissions)
        assertEquals(listOf("storage", "tabs"), manifest.apiPermissions)
        assertEquals("popup.html", manifest.defaultPopup)
        assertEquals(1, manifest.contentScripts.size)
        assertEquals(listOf("content.js"), manifest.contentScripts[0].js)
        assertEquals("document_end", manifest.contentScripts[0].runAt)
        assertTrue(manifest.hasHostAccess("https://shop.example.com/page"))
    }

    @Test
    fun rejectsMv3Explicitly() {
        val result = ManifestParser.parse("""{"manifest_version": 3, "name": "X", "version": "1.0"}""")
        val failure = result as ManifestResult.Failure
        assertEquals(ManifestError.UnsupportedManifestVersion(3), failure.error)
    }

    @Test
    fun rejectsMissingVersionField() {
        assertEquals(
            ManifestError.UnsupportedManifestVersion(0),
            (ManifestParser.parse("""{"name": "X", "version": "1.0"}""") as ManifestResult.Failure).error,
        )
    }

    @Test
    fun rejectsMissingNameAndVersion() {
        assertEquals(
            ManifestError.MissingName,
            (ManifestParser.parse("""{"manifest_version": 2, "version": "1.0"}""") as ManifestResult.Failure).error,
        )
        assertEquals(
            ManifestError.MissingVersion,
            (ManifestParser.parse("""{"manifest_version": 2, "name": "X"}""") as ManifestResult.Failure).error,
        )
    }

    @Test
    fun rejectsInvalidJson() {
        assertEquals(
            ManifestError.InvalidJson,
            (ManifestParser.parse("{not json") as ManifestResult.Failure).error,
        )
    }

    @Test
    fun rejectsInvalidContentScriptPattern() {
        val result = ManifestParser.parse(
            """{"manifest_version":2,"name":"X","version":"1","content_scripts":[{"matches":["not-a-pattern"],"js":["a.js"]}]}""",
        )
        assertTrue((result as ManifestResult.Failure).error is ManifestError.InvalidField)
    }

    @Test
    fun roundTripsThroughJson() {
        val original = success("""{"manifest_version":2,"name":"RT","version":"2.0","permissions":["storage"]}""")
        val reparsed = success(ManifestParser.toJson(original))
        assertEquals(original.name, reparsed.name)
        assertEquals(original.permissions, reparsed.permissions)
        assertNull(reparsed.defaultPopup)
    }
}
