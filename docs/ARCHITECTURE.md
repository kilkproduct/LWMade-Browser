# Architecture

## Overview

LWMade Browser is a single-activity Android app. Compose renders the chrome;
one WebView per tab (owned by a pool) renders pages. A Rust engine classifies
network requests for blocking. Storage is local: SQLite for structured data,
DataStore for preferences, files for filter lists and extension packages.

```
┌──────────────────────────────────────────────────────────────────┐
│ :app  MainActivity · LwmadeApplication · AppGraph (manual DI)    │
├──────────────────────────────────────────────────────────────────┤
│ :ui   BrowserApp routing · screens · BrowserViewModel            │
│       BrowserScreen (AndroidView host) · AddressBar · dialogs    │
├──────────┬───────────────┬──────────────────┬────────────────────┤
│ :browser │ :privacy      │ :extensions      │ :storage           │
│ WebView- │ FilterEngine  │ MV2 capability   │ SQLite repos       │
│ clients, │ contract + JNI│ layer, manifest  │ DataStore settings │
│ tabs,    │ UrlUtils      │ parser, manager  │ FilterListStore    │
│ downloads│ policies      │ content scripts  │                    │
├──────────┴───────────────┴──────────────────┴────────────────────┤
│ Android System WebView        rust-core (cdylib via JNI)         │
│ (system provider, unmodified) liblwmade_core.so                  │
└──────────────────────────────────────────────────────────────────┘
```

## Modules

Dependency direction is acyclic: `:app → :ui → {:browser, :extensions} → :privacy`; `:browser → :storage` (via API), `:storage` and `:privacy` are leaves. `:extensions → :privacy` (URL utils only).

| Module | Responsibility | Key types |
|---|---|---|
| `:app` | Entry point, manual DI graph, manifest/resources | `MainActivity`, `LwmadeApplication`, `AppGraph` |
| `:ui` | All Compose UI, routing, ViewModel | `BrowserApp`, `BrowserViewModel`, screens |
| `:browser` | WebView lifecycle/config/clients, tabs, navigation resolution, downloads | `WebViewPool`, `WebViewConfigurator`, `LwmadeWebViewClient`, `LwmadeWebChromeClient`, `TabManager`, `UrlResolver`, `DownloadHandler`, `ResourceTypeInference` |
| `:privacy` | Filter-engine contract, JNI impl, URL utils, fingerprint/permission policy | `FilterEngine`, `RustFilterEngine`, `UrlUtils`, `FingerprintPolicy`, `PermissionPolicy`, `PrivacyConfig` |
| `:extensions` | MV2 capability layer | `ManifestParser`, `MatchPattern`, `ExtensionManager`, `ExtensionStorage`, `ExtensionApiDispatcher`, `ContentScriptInjector` |
| `:storage` | SQLite/DataStore/files | `BrowserDatabase`, repositories, `SettingsRepository`, `FilterListStore` |
| `rust-core/` | Filter parsing/matching/classification + persistence format | `FilterEngine`, `parser`, `rule` (matcher), `url_utils`, `jni_bridge` |

ADRs in [adr/](adr/) record the reasoning: 0001 module layout, 0002 adblock-rust evaluation, 0003 JNI boundary, 0004 storage choices, 0005 manual DI/no navigation library.

## Kotlin/Rust integration

The boundary is intentionally tiny (ADR-0003). Kotlin (`RustFilterEngine`) declares ten `external` functions; Rust (`rust-core/src/jni_bridge.rs`) exports the matching `Java_com_lwmade_browser_privacy_RustFilterEngine_native*` symbols on a boxed `FilterEngine` handle (`jlong`). All calls are serialised on one lock; every Rust entry point is panic-guarded so nothing unwinds across FFI.

Contract:

| Kotlin | Rust | Meaning |
|---|---|---|
| `nativeCreate(): Long` | `nativeCreate` | → opaque handle (0 = failed) |
| `nativeDestroy(handle)` | `nativeDestroy` | frees the engine |
| `nativeLoadRules(handle, text): String` | `nativeLoadRules` | returns `loaded=..;exceptions=..;cosmetic=..;unsupported=..;invalid=..` |
| `nativeCheck(handle, url, source, typeCode): Int` | `nativeCheck` | 0 allow · 1 block · 2 exception |
| `nativeRuleCount(handle): Int` | … | total rules |
| `nativeCheckedCount/BlockedCount/ExceptionCount(handle): Long` | … | session statistics |
| `nativeResetStats(handle)` | … | zero counters (rules kept) |
| `nativeClear(handle)` | … | drop all rules (counters kept) |

Resource-type integer codes are shared between `ResourceType.kt` and `rule.rs::from_code` (documented in both, tested on both sides). If `System.loadLibrary("lwmade_core")` fails (dev build without the Rust step), `isAvailable` is false, every check allows, and the UI says so — there is no silent fallback engine.

The engine interface mirrors Brave `adblock-rust` (`FilterSet`/`Engine::check_network_request`/`RequestType`/`BlockerResult`) so swapping implementations later only replaces `RustFilterEngine` internals. See ADR-0002 for the evaluation and migration notes.

## WebView integration

- One WebView per tab in `WebViewPool` (lazy creation, destroy-on-close with detach → stopLoading → destroy ordering). Hidden tabs keep their WebViews; the single `AndroidView` container re-parents the active tab's WebView.
- `WebViewConfigurator` applies the secure baseline to every WebView (details in SECURITY.md). Tab WebViews get no `addJavascriptInterface`. The single bridge is attached only to the extension background WebView (`ExtensionRuntime`), confined to its own origin, and guarded by `BridgeExposureAuditTest` (see SECURITY.md).
- `LwmadeWebViewClient.shouldInterceptRequest` is the blocking path: http/https/ws/wss requests are classified by the Rust engine; blocks return an empty 200 response. Coverage limits are enumerated in [WEBVIEW_LIMITATIONS.md](WEBVIEW_LIMITATIONS.md).
- `LwmadeWebChromeClient` funnels all permission requests to `PermissionPolicy` (deny-all in milestone 1), reports progress/title, and forwards fullscreen custom views to the UI.
- Content scripts (extensions) are injected by `ContentScriptInjector` on page-start (document_start) and page-finish (document_end/idle) via `evaluateJavascript`.

## Data flow

Navigation: omnibox text → `UrlResolver` (URL vs search, dangerous schemes rejected) → `BrowserViewModel.loadUrlInTab` → WebView. Page events flow back through client callbacks into `TabManager` state and the ViewModel (history writes happen on page-finish, non-private tabs only).

Blocking: WebView request → `LwmadeWebViewClient` (scheme gate, type inference) → JNI `nativeCheck` → decision → empty response or pass-through; counters returned via `engineStats` StateFlow for the dashboard.

Downloads: WebView `DownloadListener` → (optional confirmation) → `DownloadHandler` → system DownloadManager + SQLite record; the Downloads screen refreshes statuses from DownloadManager.

Extensions: SAF folder pick → copy to cache → `ExtensionManager.install` (validate + copy to app storage) → lifecycle ops → `ContentScriptInjector` at page events. `chrome.*` calls go through `ExtensionApiDispatcher` with permission checks.

## Browser lifecycle

- Activity pause/resume → `WebViewPool.pauseAll/resumeAll` (timers pause with the app; no background work exists).
- Tab close → pool destroys that WebView; `TabManager` picks the right neighbour, then left.
- Process death → only non-private tab URLs are persisted (DataStore, JSON) and restored as fresh WebViews (back stacks are not preserved — WebView state saving across process death is not implemented in milestone 1).
- Private-tab close destroys the WebView; its history was never written. Cookies/cache are profile-global in WebView, so "clear cookies & cache" is the isolation tool (documented).

## Extension architecture

Capability-based (full matrix in EXTENSIONS.md): a parser turns `manifest.json` into a typed model; a `CapabilityRegistry` states what each `chrome.*` API does here (Supported/Partial/Unsupported); a dispatcher executes the supported slice with permission checks; unsupported calls return named errors. Installation copies a validated, size-capped package into `files/extensions/<id>/`; `chrome.storage.local` is a JSON file in `<id>/storage/` that no other extension can read.

## Privacy subsystem

`PrivacyConfig` (from settings) drives: engine enablement, type inference + interception in the WebView client, Safe Browsing toggle and cookie policy in the configurator, geolocation setting, and the dashboard's fingerprint-defense report (`FingerprintPolicy`). `PermissionPolicy` is the single deny-by-default decision point for site capabilities. Statistics (checked/blocked/exceptions) live in the Rust engine atomics and surface read-only to the UI.

## Dependency policy

Rule: a dependency needs a written justification here, and the default answer is no. Current list (versions centralised in `gradle/libs.versions.toml`):

**AndroidX (platform-adjacent, expected):** core-ktx, activity-compose, lifecycle-viewmodel-ktx, datastore-preferences (settings), compose BOM (ui, material3, icons-core), documentfile (SAF tree copy for extension install — the framework has no tree-copy helper). **Coroutines** (async IO/UI plumbing). **JUnit/Espresso/compose-test** (tests only).

**Deliberately not used:** Room (hand-written SQLite keeps SQL auditable and avoids KSP/codegen — ADR-0004), Hilt/Dagger (graph is eight objects — ADR-0005), navigation-compose (eight destinations, manual state — ADR-0005), any analytics/crash/ads SDK (none, ever, by policy).

**Rust:** `jni` (the boundary), `regex` (EasyList regex rules; look-around rejected and counted). Everything else is std-only. `adblock-rust` is the documented upgrade path (ADR-0002), not a current dependency, because its transitive weight (serde/flatbuffers/addr/…) and Android cross-build were judged disproportionate for the first milestone — the interface is shaped for a drop-in swap.

## Build-time note

`./gradlew assembleDebug` works without Rust (engine reported unavailable). `./gradlew buildRustCore` (see BUILDING.md) cross-builds `liblwmade_core.so` for arm64-v8a/armeabi-v7a/x86_64 into `app/src/main/jniLibs/`; the resulting APK then blocks for real. CI exercises both paths.
