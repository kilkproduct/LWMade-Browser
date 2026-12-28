package com.lwmade.browser.extensions

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExtensionStorageAndApiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storageIsIsolatedPerExtensionDirectory() {
        val root = tempFolder.newFolder("ext-root")
        val a = ExtensionStorage(File(root, "ext-a"))
        val b = ExtensionStorage(File(root, "ext-b"))
        a.set("token", "AAAA")
        b.set("token", "BBBB")
        assertEquals("AAAA", a.get("token"))
        assertEquals("BBBB", b.get("token"))
        a.remove("token")
        assertNull(a.get("token"))
        assertEquals("BBBB", b.get("token")) // b untouched
        assertEquals(setOf("token"), b.keys())
    }

    @Test
    fun storageRejectsTraversalKeys() {
        val storage = ExtensionStorage(tempFolder.newFolder())
        assertTrue(runCatching { storage.set("../escape", "x") }.isFailure)
        assertTrue(runCatching { storage.set("a/b", "x") }.isFailure)
        assertTrue(runCatching { storage.set("", "x") }.isFailure)
    }

    @Test
    fun dispatcherImplementsStorageLocalAndRejectsUnsupported() {
        val manager = ExtensionManager(tempFolder.newFolder("managed"))
        val source = tempFolder.newFolder("source")
        File(source, "manifest.json").writeText(
            """{"manifest_version":2,"name":"Test Ext","version":"1.0","permissions":["storage","tabs"],"content_scripts":[{"matches":["https://*.example.com/*"],"js":["c.js"]}]}""",
        )
        File(source, "c.js").writeText("console.log(1)")
        val installed = (manager.install(source) as InstallResult.Success).extension

        val host = object : ExtensionHost {
            override fun activeTab() = ExtensionTabInfo(id = 7, url = "https://secret.example/page", title = "T", active = true)
        }
        val dispatcher = ExtensionApiDispatcher(manager, host)

        // storage.local round-trip through the dispatcher
        val setResult = dispatcher.call(installed.id, "chrome.storage.local.set", JSONObject().put("key", "k").put("value", "v"))
        assertTrue(setResult is ApiResult.Success)
        val getResult = dispatcher.call(installed.id, "chrome.storage.local.get", JSONObject().put("key", "k"))
        assertEquals("v", JSONObject((getResult as ApiResult.Success).json).optString("k"))

        // runtime.getManifest works
        val manifest = dispatcher.call(installed.id, "chrome.runtime.getManifest")
        assertEquals("Test Ext", JSONObject((manifest as ApiResult.Success).json).getString("name"))

        // tabs.query honours the 'tabs' permission (present here)
        val tabs = dispatcher.call(installed.id, "chrome.tabs.query")
        val tabsArray = org.json.JSONArray((tabs as ApiResult.Success).json)
        assertEquals("https://secret.example/page", tabsArray.getJSONObject(0).getString("url"))

        // Unsupported APIs must fail loudly, by name — never fake success.
        val webRequest = dispatcher.call(installed.id, "chrome.webRequest.onBeforeRequest")
        assertTrue(webRequest is ApiResult.Error)
        assertTrue((webRequest as ApiResult.Error).message.contains("chrome.webRequest"))
        val sync = dispatcher.call(installed.id, "chrome.storage.sync.get", JSONObject().put("key", "k"))
        assertTrue(sync is ApiResult.Error)

        // Unknown extension
        assertTrue(dispatcher.call("nope", "chrome.storage.local.get", JSONObject().put("key", "k")) is ApiResult.Error)
    }

    @Test
    fun managerRejectsMv3AndBackgroundExtensions() {
        val manager = ExtensionManager(tempFolder.newFolder("managed2"))
        val mv3 = tempFolder.newFolder("mv3")
        File(mv3, "manifest.json").writeText("""{"manifest_version":3,"name":"E","version":"1"}""")
        val r1 = manager.install(mv3)
        assertTrue(r1 is InstallResult.Failure)
        assertNotNull((r1 as InstallResult.Failure).error)

        val bg = tempFolder.newFolder("bg")
        File(bg, "manifest.json").writeText(
            """{"manifest_version":2,"name":"E","version":"1","background":{"scripts":["bg.js"]}}""",
        )
        File(bg, "bg.js").writeText("// bg")
        val r2 = manager.install(bg)
        assertTrue(r2 is InstallResult.Failure)
        assertEquals(InstallError.BackgroundUnsupported, (r2 as InstallResult.Failure).error)
    }

    @Test
    fun managerLifecycleEnableDisableRemove() {
        val manager = ExtensionManager(tempFolder.newFolder("managed3"))
        val source = tempFolder.newFolder("src3")
        File(source, "manifest.json").writeText("""{"manifest_version":2,"name":"Life","version":"1"}""")
        val installed = (manager.install(source) as InstallResult.Success).extension
        assertEquals(1, manager.list().size)
        manager.setEnabled(installed.id, false)
        assertEquals(false, manager.get(installed.id)?.enabled)
        assertEquals(0, manager.enabledExtensions().size)
        manager.remove(installed.id)
        assertEquals(0, manager.list().size)
        assertTrue(!manager.extensionDir(installed.id).exists())
    }
}
