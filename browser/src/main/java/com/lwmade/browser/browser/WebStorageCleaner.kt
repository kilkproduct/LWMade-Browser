package com.lwmade.browser.browser

import android.webkit.WebStorage
import androidx.webkit.WebViewFeature
import androidx.webkit.WebStorageCompat

/**
 * Deletes everything websites stored in the WebView's web storage.
 *
 * Uses WebStorageCompat.deleteBrowsingData (AndroidX WebKit 1.13.0) when the
 * installed WebView supports it. Otherwise it falls back to
 * WebStorage.deleteAllData, which does not cover every storage type, so the
 * caller is told which path ran.
 */
object WebStorageCleaner {

    enum class Path { COMPLETE_DELETE, LEGACY_DELETE }

    fun deleteAll(onDone: (Path) -> Unit) {
        val storage = WebStorage.getInstance()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingData(storage) { onDone(Path.COMPLETE_DELETE) }
        } else {
            storage.deleteAllData()
            onDone(Path.LEGACY_DELETE)
        }
    }
}
