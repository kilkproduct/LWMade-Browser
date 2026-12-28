# LWMade Browser

LWMade Browser is an Android browser written in Kotlin. The interface is Jetpack Compose and pages render in Android System WebView, the engine that ships with Android and updates through the Play Store or the device maker. The app contains no browser engine of its own.

A Rust library in `rust-core/` handles ad and tracker blocking. It parses EasyList-style filter lists that you add yourself, and Kotlin calls it over JNI when a page requests resources. Bookmarks, history and download records live in SQLite on the device, settings live in DataStore, and downloads go through Android's DownloadManager.

The app contains no analytics or advertising SDKs, no accounts and no cloud sync. The only Android permission it requests is INTERNET. Backup is disabled in the manifest, and the backup rules exclude everything else as well. [docs/PRIVACY.md](docs/PRIVACY.md) lists the network connections the app can make and shows which ones happen only after you act.

Status: version 0.1.0, the first milestone. Tabs, bookmarks, history, downloads, settings, the privacy dashboard and network blocking are in place. Extensions and anti-fingerprinting are foundations with plainly stated limits, covered under Known limitations below.

## Features

- Tabs for normal and private browsing, a tab switcher, and restore of normal tabs after a restart.
- An address bar that accepts URLs and search terms. DuckDuckGo is the default search engine. Bing, Google, Brave Search, Startpage and Mojeek are available too.
- Bookmarks and searchable history. Visits in private tabs are never written to either.
- Downloads through Android DownloadManager, with an optional confirmation step before a download starts.
- Ad and tracker blocking from filter lists you add by URL or file import. The privacy dashboard shows the source address of every list, lets you enable or disable lists, and reports how many requests were checked and blocked.
- Settings for theme, Safe Browsing, JavaScript, third-party cookies, desktop mode by default, tab restore and download confirmation.
- An extension manager for Manifest V2 extensions. You choose a folder, the app validates the manifest, and the extension is installed only if that check passes. Each extension gets its own isolated storage.

This project has no screenshots committed yet. They have to come from a real build, and the layout is simple enough to describe: toolbar and address bar on top, WebView below, with the other screens behind the overflow menu and the tab switcher.

## Known limitations

Some limits come from Android System WebView itself. [docs/WEBVIEW_LIMITATIONS.md](docs/WEBVIEW_LIMITATIONS.md) describes them in full. The short version:

- Blocking runs inside WebView's request callback. Requests from service workers, cached resources and code outside WebView pass by it, and WebSocket blocking depends on the WebView build.
- Cosmetic rules (the `##` hide rules) are counted during parsing and then ignored. WebView offers no supported way to inject stylesheets, and this app does not use JavaScript injection as a workaround.
- WebView does not report what kind of resource a request is for, so the app infers the type from headers and the URL. Rules limited to one type, such as `$script`, therefore match approximately.
- Fingerprint defenses cover cookies, site permissions and geolocation. Canvas, WebGL, screen size and hardware signals stay visible to websites, and the privacy dashboard marks those areas as unsupported.
- Extensions get a subset of Manifest V2. Background pages, `chrome.webRequest` and isolated content-script worlds have no equivalent on WebView, and Manifest V3 files are refused at install time.
- Private tabs share one WebView profile. They stay out of history, bookmarks and tab restore, while cookies and cache are cleared on request rather than isolated per tab.

## Building

Android 8.0 (API 26) is the minimum version. The app compiles against API 35 and needs a current Android System WebView provider, which most devices ship. The About screen shows the WebView version in use.

You need JDK 17 and the Android SDK with platform 35 installed. Building the filter engine into the APK also needs Rust, cargo-ndk and the Android NDK.

```bash
./gradlew :app:buildRustCore   # optional: builds the Rust filter engine into the app
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Without the Rust library the app still runs and allows every request. The privacy dashboard reports the engine as unavailable in that case, so a build without blocking cannot be mistaken for one with it. [docs/BUILDING.md](docs/BUILDING.md) covers the full setup, release builds and troubleshooting.

## Documentation

The design notes are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), covering the modules, data flow, the JNI contract and the decision records. [docs/PRIVACY.md](docs/PRIVACY.md) covers what leaves the device, what stays on it, and which privacy claims have been verified. [docs/SECURITY.md](docs/SECURITY.md) has the threat model, the WebView hardening choices and instructions for reporting a vulnerability. [docs/EXTENSIONS.md](docs/EXTENSIONS.md) has the Manifest V2 capability matrix. [docs/TESTING.md](docs/TESTING.md) describes the test suites and where each one has run. [docs/CONTRIBUTING.md](docs/CONTRIBUTING.md) covers the workflow and testing expectations, and [CHANGELOG.md](CHANGELOG.md) has the release notes.

## License and credits

LWMade Browser is free software under the GNU General Public License version 3.0. See [LICENSE](LICENSE) for the full text. Third-party components, their licenses and credits are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The Rust engine's interface follows the shape of Brave's adblock-rust API. That library is licensed under the Mozilla Public License 2.0 and is not included in this release. The reasoning is recorded in [docs/adr/0002-adblock-rust-evaluation.md](docs/adr/0002-adblock-rust-evaluation.md).
