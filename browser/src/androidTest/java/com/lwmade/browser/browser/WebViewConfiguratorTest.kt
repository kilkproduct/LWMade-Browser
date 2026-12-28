package com.lwmade.browser.browser

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lwmade.browser.privacy.PrivacyConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the secure WebView baseline on a real WebView build.
 * Requires a device/emulator: ./gradlew :browser:connectedAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class WebViewConfiguratorTest {

    @Test
    fun secureDefaultsAreApplied() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val webView = WebView(context)
        try {
            WebViewConfigurator.configure(webView, PrivacyConfig())

            assertFalse(webView.settings.allowFileAccess)
            assertFalse(webView.settings.allowContentAccess)
            assertFalse(webView.settings.allowFileAccessFromFileURLs)
            assertFalse(webView.settings.allowUniversalAccessFromFileURLs)
            assertFalse(webView.settings.javaScriptCanOpenWindowsAutomatically)
            assertTrue(
                webView.settings.mixedContentMode == WebSettings.MIXED_CONTENT_NEVER_ALLOW,
            )
            assertTrue(webView.settings.mediaPlaybackRequiresUserGesture)
            // Note: WebSettings exposes no public geolocation-enabled getter,
            // so that one setting is verified by code inspection (configurator
            // calls setGeolocationEnabled(false) under the default config).
        } finally {
            webView.destroy()
        }
    }
}
