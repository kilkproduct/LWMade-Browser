package com.lwmade.browser.ui.screens

import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
    }
    val webViewVersion = remember {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()
            ?: "unavailable on this device"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = "About", onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Text("LWMade Browser", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
            Text("Version $appVersion", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Rendering engine: Android System WebView ($webViewVersion). " +
                    "This app does not bundle or compile its own browser engine.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 16.dp),
            )

            AboutSection(
                "Privacy",
                "No analytics, no advertising SDKs, no accounts, no cloud sync. " +
                    "Browsing data stays on this device. Optional connections (Safe Browsing, " +
                    "your search engine, filter-list updates you start) only happen when you use those features.",
            )
            AboutSection(
                "Ad & tracker blocking",
                "Ads and trackers are blocked using filter lists you add, matched by a built-in " +
                    "engine. Android's WebView can't hide the empty spaces left by blocked ads, " +
                    "so a page may occasionally show a blank gap where an ad was.",
            )
            AboutSection(
                "Extensions",
                "Extensions add features like extra blocking. Anything this browser can't run " +
                    "fails with a clear error instead of pretending to work.",
            )
            AboutSection(
                "License",
                "LWMade Browser is free software under the GNU General Public License v3.0. " +
                    "Includes uBlock Origin by Raymond Hill and contributors, used under the GPL v3.",
            )
            AboutSection(
                "Known limitations",
                "Android's WebView gives this browser less control than a full browser engine: " +
                    "some anti-fingerprinting tricks aren't possible, and hiding the gaps left " +
                    "by blocked ads is limited. The app tells you about these limits instead of hiding them.",
            )
        }
    }
}

@Composable
private fun AboutSection(title: String, body: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 24.dp, bottom = 6.dp),
    )
    Text(body, style = MaterialTheme.typography.bodyMedium)
}
