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
                    "search engine, filter-list updates you trigger) are documented in docs/PRIVACY.md.",
            )
            AboutSection(
                "Ad & tracker blocking",
                "Network rules are matched by a Rust engine (rust-core) from filter lists you add. " +
                    "Cosmetic hiding is not applied on WebView in this milestone; see docs/WEBVIEW_LIMITATIONS.md " +
                    "for exactly what can and cannot be blocked.",
            )
            AboutSection(
                "Extensions",
                "A Manifest V2 compatibility layer with an explicit capability matrix. " +
                    "Unsupported APIs return clear errors instead of pretending to work. See docs/EXTENSIONS.md.",
            )
            AboutSection(
                "License",
                "LWMade Browser is free software under the GNU General Public License v3.0 (see LICENSE). " +
                    "The filter engine interface is designed to also accommodate Brave's adblock-rust " +
                    "(MPL-2.0) — see docs/adr/0002-adblock-rust-evaluation.md.",
            )
            AboutSection(
                "Known limitations",
                "WebView exposes less control than a full Chromium build: no per-type request " +
                    "identity, limited anti-fingerprinting hooks, and no extension runtime. " +
                    "This release documents those limits instead of hiding them.",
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
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
    Text(body, style = MaterialTheme.typography.bodyMedium)
}
