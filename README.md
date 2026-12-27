# LWMade Browser

A lightweight, privacy-first Android browser built from scratch:

- **Kotlin + Jetpack Compose (Material 3)** custom UI — no wrapped third-party browser app.
- **Android System WebView** renders pages. This project does not compile Chromium and does not bundle another engine.
- **Rust core** (`rust-core/`) parses EasyList-style filter lists and classifies network requests for ad/tracker blocking, reached from Kotlin over a small JNI boundary.
- **No telemetry, no analytics SDKs, no ad SDKs, no accounts, no cloud sync.** Browsing data stays on the device.
- **Manifest V2 compatibility layer** with an explicit capability matrix: unsupported APIs return clear errors instead of pretending to work.

> Status: foundation milestone (0.1.0). The browser, tabs, bookmarks, history, downloads, settings, privacy dashboard and network ad/tracker blocking are implemented. Anti-fingerprinting and extensions are capability-based foundations with documented limits — see [Known limitations](#known-limitations). Read [PRIVACY.md](PRIVACY.md) before trusting any of this.

## Features

- Multiple tabs (normal + private), tab switcher, tab restore for normal tabs
- Omnibox: URL or search (DuckDuckGo default; Bing/Google/Brave/Startpage/Mojeek optional)
- Bookmarks, history (with search), downloads via Android DownloadManager
- Ad/tracker blocking from user-added filter lists (EasyList, EasyPrivacy, …) plus file import
- Privacy dashboard: live blocked/checked counters, filter-list management with visible sources, fingerprinting-defense status, clear-data controls
- Settings: theme (system/light/dark), Safe Browsing toggle, JavaScript toggle, cookie policy, desktop-mode default, restore tabs, download confirmation
- Extension manager: install MV2 extensions from a folder (validated, size-capped), enable/disable/remove, per-extension isolated storage, declarative content scripts
- Private tabs: visits are never written to history/bookmarks and are never restored

## Screenshots

Screenshots are not committed yet (they must be captured from a real build). The UI is a single-activity Compose app: toolbar + omnibox on top, WebView below; secondary screens are reached from the overflow menu and tab switcher.

## Supported Android versions

- **minSdk 26** (Android 8.0) — needed for modern WebView APIs used here (Safe Browsing toggle, `WebResourceRequest` interception).
- **targetSdk / compileSdk 35** (Android 15).
- Requires an updatable Android System WebView provider (as most modern devices have). WebView version is shown on the About screen.

## Installation

No store build is published yet. Build an APK yourself (see [BUILDING.md](BUILDING.md)):

```bash
./gradlew :app:assembleDebug
# optional but recommended: build the Rust filter engine first
gradle buildRustCore   # requires cargo-ndk + Android NDK, see BUILDING.md
adb install app/build/outputs/apk/debug/app-debug.apk
```

Without the Rust library the app still runs, but the privacy dashboard will report the filter engine as unavailable and nothing will be blocked. That state is shown explicitly — blocking is never faked.

## Build instructions

See **[BUILDING.md](BUILDING.md)** for the full environment (JDK 17, Android SDK 35, Rust + `cargo-ndk` + NDK for the native engine, debug/release builds, troubleshooting).

## Technology stack

| Layer | Choice |
|---|---|
| UI | Kotlin, Jetpack Compose, Material 3 |
| Rendering | Android System WebView (system provider) |
| Filter engine | Rust (`rust-core/`), `jni` crate, `regex` crate |
| Storage | SQLite (framework `SQLiteOpenHelper`), Jetpack DataStore, app-private files |
| Downloads | Android `DownloadManager` |
| Extensions | Custom MV2 capability layer (no WebView extension support exists) |

Dependencies are few and justified individually in [ARCHITECTURE.md](ARCHITECTURE.md#dependency-policy).

## Privacy philosophy

Privacy by default, verified where possible and labelled "intended" where not:

- No analytics/advertising SDKs; the only permission requested is `INTERNET`.
- No accounts, no sync, no cloud backup (`allowBackup=false`, data-extraction rules exclude everything).
- Filter lists are downloaded **only** when you add them in the privacy dashboard; every source URL is shown.
- Search queries go only to the search engine you pick (DuckDuckGo by default).
- Unavoidable connections (Safe Browsing checks by WebView, your chosen search engine, websites themselves) are inventoried in [PRIVACY.md](PRIVACY.md) and [docs/NETWORK_AUDIT.md](docs/NETWORK_AUDIT.md).

## Known limitations

Honest list; details in [docs/WEBVIEW_LIMITATIONS.md](docs/WEBVIEW_LIMITATIONS.md):

- Blocking happens in `WebViewClient.shouldInterceptRequest`. It does **not** cover service-worker traffic, already-cached resources, native (non-WebView) requests, or — depending on the WebView build — WebSocket handshakes. There is no claim of complete coverage.
- Cosmetic filtering (`##` hide rules) is parsed and counted but **not applied**: WebView has no supported stylesheet-injection API, and this browser does not inject JavaScript to fake it.
- Request types (script/image/…) are inferred from headers/URL because WebView does not report them, so `$script`-style rules are approximate.
- Anti-fingerprinting is limited to what WebView exposes (cookies, permissions, geolocation). Canvas/WebGL/screen/hardware signals cannot be defended on System WebView and are reported as **unsupported**.
- Extensions: capability-based MV2 subset. No background pages, no `chrome.webRequest`, no isolated content-script world. MV3 manifests are rejected explicitly.
- Private tabs share the WebView profile (cookies/cache are cleared on demand, not isolated per tab at the engine level).

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — modules, data flow, JNI contract, ADRs
- [PRIVACY.md](PRIVACY.md) — telemetry/network/data policy, verified vs intended
- [SECURITY.md](SECURITY.md) — threat model, WebView hardening, reporting vulnerabilities
- [EXTENSIONS.md](EXTENSIONS.md) — MV2 capability matrix and lifecycle
- [BUILDING.md](BUILDING.md) — toolchain setup and builds
- [CONTRIBUTING.md](CONTRIBUTING.md) — workflow and testing expectations
- [docs/TESTING.md](docs/TESTING.md) — test suites, and what has actually been executed where
- [CHANGELOG.md](CHANGELOG.md)

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE). The Rust engine's Kotlin-facing interface mirrors Brave's `adblock-rust` (MPL-2.0) API shape; `adblock-rust` itself is **not** bundled in this milestone (evaluation: [docs/adr/0002-adblock-rust-evaluation.md](docs/adr/0002-adblock-rust-evaluation.md)).
