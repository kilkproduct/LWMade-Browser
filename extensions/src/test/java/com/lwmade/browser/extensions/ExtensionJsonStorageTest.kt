package com.lwmade.browser.extensions

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ExtensionJsonStorageTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = createTempDir("ubo-storage")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun blobFiles(): List<File> =
        File(root, "storage/blobs").listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()

    /** A JSON object whose serialized form is well above the spill threshold. */
    private fun bigValue(fill: Char): JSONObject =
        JSONObject().put("data", fill.toString().repeat(ExtensionJsonStorage.SPILL_CHARS * 2))
            .put("list", JSONArray().put(1).put("two"))

    @Test
    fun smallValuesStayInTheMainFile() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("a", JSONObject().put("x", 1)))
        assertTrue(blobFiles().isEmpty())
        assertEquals(1, store.get("a").getJSONObject("a").getInt("x"))
    }

    @Test
    fun largeValueSpillsAndSurvivesARestart() {
        val store = ExtensionJsonStorage(root)
        val value = bigValue('x')
        store.setAll(JSONObject().put("compiled", value))
        assertEquals(1, blobFiles().size)
        // The main file holds only a marker, not the megabytes of data.
        assertTrue(File(root, "storage/chrome-storage.json").length() < 4096)

        val reopened = ExtensionJsonStorage(root)
        val back = reopened.get("compiled").getJSONObject("compiled")
        assertEquals(value.getString("data"), back.getString("data"))
        assertEquals(2, back.getJSONArray("list").length())
    }

    @Test
    fun snapshotAndGetAllReturnRealValuesNotMarkers() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("big", bigValue('y')).put("small", "s"))
        val snapshot = store.snapshot()
        assertEquals(ExtensionJsonStorage.SPILL_CHARS * 2, snapshot.getJSONObject("big").getString("data").length)
        assertEquals("s", snapshot.getString("small"))
        val all = store.get(null)
        assertEquals(ExtensionJsonStorage.SPILL_CHARS * 2, all.getJSONObject("big").getString("data").length)
    }

    @Test
    fun byteCountsUseTheRealValueSize() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("big", bigValue('z')))
        assertTrue(store.getBytesInUse(listOf("big")) >= ExtensionJsonStorage.SPILL_CHARS * 2L)
    }

    @Test
    fun changeSetCarriesTheMaterializedOldValue() {
        val store = ExtensionJsonStorage(root)
        val first = bigValue('a')
        store.setAll(JSONObject().put("k", first))
        val changes = store.setAll(JSONObject().put("k", bigValue('b')))
        val oldValue = changes.getJSONObject("k").getJSONObject("oldValue")
        assertEquals(first.getString("data"), oldValue.getString("data"))
        assertFalse(changes.getJSONObject("k").getJSONObject("newValue").has("__lwmadeBlob"))
    }

    @Test
    fun removingALargeKeyDeletesItsFile() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("big", bigValue('r')))
        val changes = store.removeKeys(listOf("big"))
        assertTrue(changes.has("big"))
        assertTrue(blobFiles().isEmpty())
        assertFalse(store.get("big").has("big"))
    }

    @Test
    fun overwritingLargeWithSmallRemovesTheFile() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("k", bigValue('o')))
        store.setAll(JSONObject().put("k", JSONObject().put("tiny", true)))
        assertTrue(blobFiles().isEmpty())
        assertTrue(store.get("k").getJSONObject("k").getBoolean("tiny"))
    }

    @Test
    fun missingBlobReadsAsAbsentInsteadOfThrowing() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("k", bigValue('m')))
        blobFiles().forEach { it.delete() }
        assertFalse(store.get("k").has("k"))
        assertNull(store.snapshot().opt("k"))
    }

    @Test
    fun clearAllDeletesEverySpilledFile() {
        val store = ExtensionJsonStorage(root)
        store.setAll(JSONObject().put("a", bigValue('c')).put("b", bigValue('d')))
        assertEquals(2, blobFiles().size)
        store.clearAll()
        assertTrue(blobFiles().isEmpty())
        assertEquals(0, store.snapshot().length())
    }
}
