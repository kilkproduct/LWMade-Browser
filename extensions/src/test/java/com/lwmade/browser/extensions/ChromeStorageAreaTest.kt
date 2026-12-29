package com.lwmade.browser.extensions

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeStorageAreaTest {

    private fun store(): JSONObject = JSONObject(
        """{"str":"v","num":42,"obj":{"a":1},"arr":[1,2]}""",
    )

    @Test
    fun getNullReturnsEverything() {
        val result = ChromeStorageArea.get(store(), null)
        assertEquals(4, result.length())
        assertEquals("v", result.getString("str"))
    }

    @Test
    fun getSingleKeyReturnsItIfPresent() {
        val store = store()
        assertEquals("v", ChromeStorageArea.get(store, "str").getString("str"))
        assertFalse(ChromeStorageArea.get(store, "missing").has("missing"))
    }

    @Test
    fun getArrayReturnsPresentSubset() {
        val result = ChromeStorageArea.get(store(), JSONArray("[\"num\",\"missing\",\"arr\"]"))
        assertTrue(result.has("num"))
        assertTrue(result.has("arr"))
        assertFalse(result.has("missing"))
        assertFalse(result.has("str"))
    }

    @Test
    fun getDefaultsAreOverriddenByStoredValues() {
        val defaults = JSONObject("""{"str":"fallback","only":"default"}""")
        val result = ChromeStorageArea.get(store(), defaults)
        assertEquals("v", result.getString("str"))
        assertEquals("default", result.getString("only"))
        assertEquals(42, result.getInt("num"))
    }

    @Test
    fun removeKeysAcceptsStringOrArray() {
        assertEquals(listOf("a"), ChromeStorageArea.removeKeys("a"))
        assertEquals(listOf("a", "b"), ChromeStorageArea.removeKeys(JSONArray("[\"a\",\"b\"]")))
        assertEquals(emptyList<String>(), ChromeStorageArea.removeKeys(null))
    }

    @Test
    fun getBytesInUseCountsKeysAndSerializedValues() {
        val store = store()
        val all = ChromeStorageArea.getBytesInUse(store, null)
        assertTrue(all > 0)
        val one = ChromeStorageArea.getBytesInUse(store, listOf("str"))
        assertEquals(3L + 1L + 2L, one) // key "str" + value "\"v\""
        assertEquals(0L, ChromeStorageArea.getBytesInUse(store, listOf("missing")))
    }

    @Test
    fun jsonStorageRoundTripsAndSurvivesNewInstance() {
        val dir = createTempDir("ext-storage")
        try {
            val storage = ExtensionJsonStorage(dir)
            storage.setAll(JSONObject("""{"settings":{"x":1},"name":"ubo"}"""))
            storage.setAll(JSONObject("""{"settings":{"x":2}}"""))

            val reopened = ExtensionJsonStorage(dir)
            val snapshot = reopened.snapshot()
            assertEquals(2, snapshot.getJSONObject("settings").getInt("x"))
            assertEquals("ubo", snapshot.getString("name"))

            reopened.removeKeys(listOf("name"))
            assertFalse(reopened.snapshot().has("name"))

            reopened.clearAll()
            assertEquals(0, reopened.snapshot().length())
        } finally {
            dir.deleteRecursively()
        }
    }
}
