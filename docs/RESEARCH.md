# Research: Android browsers and System WebView (2026-12-29)

Status: research deliverable A of the "Advanced Browser Research, Requirements Expansion & Engineering Specification" assignment. No product features were implemented for this assignment.

Companion documents: `REQUIREMENTS.md` (B), `WEBVIEW_CAPABILITY_MATRIX.md` (C), `ROADMAP.md` (D), `ASSESSMENT.md` (E).

## 1. Method and limits

- Primary sources first: Android developer reference and guides, AndroidX WebKit release notes, Chromium source docs, OWASP MASVS/MASTG, and official browser help centres.
- Every source below has a title, URL, publisher, and a date. Where the page shows no date, the entry says so.
- Some sources could not be fetched directly and were read through search-result excerpts. These are marked **(excerpt)**.
- Third-party articles are marked **(secondary)** and are used only to flag questions, never as proof of behaviour.
- Browser UI claims about other vendors come from their current help pages and the screenshots supplied for this assignment. They were not run on a device.
- Nothing in this document was executed against a device. Behaviour claims about WebView features are restricted to what the cited documentation states. Anything not confirmed is listed in section 8.

## 2. Sources

| # | Title | URL | Publisher | Date (as shown) | Used for |
|---|---|---|---|---|---|
| S1 | Webkit release notes (AndroidX) | https://developer.android.com/jetpack/androidx/releases/webkit | Google / Android Developers | Page shows latest update Dec 16 2026; entries 1.7.0 to 1.19.0-alpha04 read | Version history, feature introductions, minSdk changes |
| S2 | WebViewFeature (API reference) | https://developer.android.com/reference/androidx/webkit/WebViewFeature | Google | Undated reference; class "Added in 1.1.0" | Feature flags such as `MULTI_PROFILE`, `DELETE_BROWSING_DATA` |
| S3 | Profile (API reference) | https://developer.android.com/reference/androidx/webkit/Profile | Google | "Added in 1.9.0" | Per-profile cookies, storage, service workers, geolocation |
| S4 | ProfileStore (API reference) | https://developer.android.com/reference/androidx/webkit/ProfileStore | Google | "Added in 1.9.0" | Create, get, delete profiles; throw conditions |
| S5 | Manage WebView objects | https://developer.android.com/develop/ui/views/layout/webapps/managing-webview | Google | Undated; references WebKit 1.13.0 deprecation | Safe Browsing, renderer termination, renderer priority, state saving |
| S6 | Build web apps in WebView | https://developer.android.com/develop/ui/views/layout/webapps/webview | Google | Undated; names WebKit 1.18.0 | Baseline WebView usage, INTERNET permission |
| S7 | Debug using Chrome DevTools | https://developer.android.com/develop/ui/views/layout/webapps/debug-chrome-devtools | Google | Last updated 2026-10-23 | Debugging is off by default; recommended gating |
| S8 | WebView.setWebContentsDebuggingEnabled | https://learn.microsoft.com/en-us/dotnet/api/android.webkit.webview.setwebcontentsdebuggingenabled?view=net-android-34.0 | Microsoft (mirror of AOSP/Android docs) **(excerpt)** | Undated mirror | WebView 113+ auto-enables when `android:debuggable="true"`; otherwise default false |
| S9 | Authenticate users with WebView | https://developer.android.com/identity/sign-in/credential-manager-webview | Google | Last updated 2026-12-23 | WebAuthn in WebView via `setWebAuthenticationSupport`, needs WebKit 1.12.0+ |
| S10 | Choose the right passkey implementation | https://developer.android.com/identity/passkeys/architecture | Google | Shown Nov 18 2026 | WebView lacks Conditional UI and shares no cookies with Chrome |
| S11 | Process Model and Site Isolation | https://chromium.googlesource.com/chromium/src/+/main/docs/process_model_and_site_isolation.md | Chromium project | Undated (main branch) | WebView does not yet support multiple renderers or out-of-process iframes; no Site Isolation on Android WebView |
| S12 | Compromised renderers (security docs) | https://github.com/chromium/chromium/blob/main/docs/security/compromised-renderers.md | Chromium project **(excerpt)** | Undated | "No form of Site Isolation is active in Android WebView" |
| S13 | android_webview/renderer README | https://chromium.googlesource.com/chromium/src/+/refs/heads/main/android_webview/renderer/ | Chromium project **(excerpt)** | Undated | One out-of-process renderer; each Profile gets its own renderer; renderer crash may crash browser process unless `onRenderProcessGone` is overridden |
| S14 | Navigator.globalPrivacyControl | https://developer.mozilla.org/en-US/docs/Web/API/Navigator/globalPrivacyControl | MDN (Mozilla) | Last modified Nov 13 2026 | Compatibility table: WebView Android — no support |
| S15 | MASVS-PLATFORM-2 and MASWE-0035 | https://mas.owasp.org/MASVS/controls/MASVS-PLATFORM-2/ and https://mas.owasp.org/MASWE/MASVS-PLATFORM/MASWE-0035/ | OWASP | Undated | WebView bridge, navigation allowlist, debug mechanisms |
| S16 | Safe Browsing in Brave | https://support.brave.app/hc/en-us/articles/15222663599629-Safe-Browsing-in-Brave | Brave | Published May 3 2024 | Android Safe Browsing uses the platform service; reduced phishing list |
| S17 | Brave for Android: block page elements | https://brave.com/privacy-updates/34-block-page-elements-android/ | Brave | Published May 5 2025 | Per-site cosmetic element blocking in Shields |
| S18 | Block Trackers and Ads in Vivaldi on Android | https://help.vivaldi.com/android/android-privacy/android-tracker-and-ad-blocker/ | Vivaldi | Shown Nov 5 2026 | Four blocking levels, per-site levels |
| S19 | Vivaldi 8.3 for Mobile | https://vivaldi.com/blog/vivaldi-on-mobile-8-3/ | Vivaldi | Nov 5 2026 | Custom block lists by URL on Android; sanitized link copy |
| S20 | DuckDuckGo Android Global Privacy Control and Fire Button | https://thedroidguy.com/how-to-set-up-duckduckgo-on-your-mobile-device-1265984 ; https://www.makeuseof.com/best-features-duckduckgo-android/ | Third-party articles **(secondary)** | Apr 21 2026; Dec 11 2022 | DDG GPC on by default (claimed); Fire Button clears tabs and data. Not confirmed against DuckDuckGo's own help pages |
| S21 | Toolbar / tabs / gestures in Firefox for Android | https://support.mozilla.org/en-US/kb/toolbar-firefox-android ; https://support.mozilla.org/en-US/kb/manage-multiple-tabs-firefox-android ; https://support.mozilla.org/en-US/kb/use-gestures-in-firefox-android | Mozilla | Pages shown Jul 28 2026, Jul 27 2026, Jul 27 2026 | Top or bottom toolbar, simple/expanded layouts, private tabs, tab grid/list, tab-tray swipe |
| S22 | Chrome for Android and the forever UI | https://9to5google.com/2024/07/22/chrome-for-android-forever-ui/ | 9to5Google | Jul 22 2024 | Reference UI article (user-specified 2024/07/22). Found by search; the exact URL supplied in the request could not be retrieved |
| S23 | Samsung Internet privacy dashboard and Secret Mode | https://news.samsung.com/sg/safeguarding-your-online-privacy-with-galaxy-security | Samsung Newsroom Singapore | Aug 29 2024 | Privacy dashboard, Secret Mode cleanup, Smart Anti-tracking on by default, Ad Blocker via third-party extensions |
| S24 | Use the browsing privacy dashboard in Samsung Browser | https://www.samsung.com/us/support/answer/ANS10012963/ | Samsung Support | Undated | Privacy dashboard, warn about malicious sites, block automatic downloads |
| S25 | Stingrai: Android app penetration testing 2026 | https://www.stingrai.io/blog/android-app-penetration-testing-2026 | Stingrai **(secondary)** | Dec 14 2026 | Quotes Google's `addJavascriptInterface` caveats; not used as a primary source |

Uploaded screenshots (current, filenames dated 2026-12-29): `Screenshot_20261229_195553`, `195612`, `195630`, `195642`, `195651`, `195701` in `/tmp/arena-coding-uploads/`. All six were opened.

## 3. Platform facts that constrain the design

### 3.1 WebView version and feature detection
- Features depend on the installed WebView package, not the Android version (S5). Call `WebViewFeature.isFeatureSupported` before any feature API.
- The repository pins `androidx.webkit:webkit:1.12.1` (released Oct 2 2024, confirmed in S1). The latest stable release in S1 is 1.18.0 (Oct 21 2026). The repo is several minor versions behind.
- `minSdk` stays at 26. AndroidX WebKit 1.16.0 raised its own minSdk to 24, so 26 is compatible with every version listed.

### 3.2 Profiles (multi-profile)
- `MULTI_PROFILE` was introduced in AndroidX WebKit 1.9.0 (S1, S3, S4). Each `Profile` has its own cookie manager, web storage, geolocation permissions, and service workers (S3).
- `ProfileStore.deleteProfile` throws `IllegalStateException` if live WebViews use the profile, or if the profile was loaded in memory via `getOrCreateProfile`/`getProfile`. Deletion can also be asynchronous (S4).
- The `WebViewFeatureInternal` source (excerpt) states that `MULTI_PROFILE` requires `MULTI_PROCESS`. That makes profile isolation a capability, not a guarantee, on some WebView builds.
- Chromium docs (S13) state that each Profile gets its own renderer process.
- **Implication:** the repository's private tabs currently share one profile with normal tabs (`docs/PRIVACY.md` already says so). Real private isolation therefore needs a separate profile, and that profile cannot be deleted while it is loaded in the process. The app must fall back honestly where the feature is missing.

### 3.3 Storage deletion
- `WebStorageCompat` (AndroidX WebKit 1.13.0, S1) is documented as the preferred deletion API. It promises to clear local storage, network cache, cookies, and service workers. `android.webkit.WebStorage` does not make that promise.
- The repository's clear-data path (`BrowserViewModel`) calls `CookieManager.removeAllCookies`, `WebStorage.getInstance().deleteAllData()`, and `clearCache(true)`. It does not use `WebStorageCompat`.

### 3.4 Renderer process model
- Android WebView runs a single out-of-process renderer per profile (S13). It does not support multiple renderer processes or out-of-process iframes in most cases (S11).
- No Site Isolation is active in Android WebView (S12). Cross-site data protection therefore depends on Chromium's single-renderer model plus the browser's own policies, not on per-site processes.
- If `onRenderProcessGone` is not overridden, WebView can crash the app (S13). The repository overrides it (`LwmadeWebViewClient`, `BackgroundClient`).
- `setRendererPriorityPolicy` (API 26+, S5) can lower renderer priority for hidden tabs. The repository does not call it.

### 3.5 Debugging
- Remote debugging is off by default. In WebView 113+ it turns on automatically when the app is `android:debuggable="true"` (S8, S7).
- Enabling it in release builds lets an authorised adb host inspect any WebView in the app (S8). OWASP MASVS-PLATFORM-2 names "debug mechanisms not disabled" as a WebView control (S15).
- The repository never calls `setWebContentsDebuggingEnabled` (grep, this session). The current build is therefore compliant. The requirement is to keep it that way.

### 3.6 Safe Browsing
- Safe Browsing is on by default on supported devices (S5). `setSafeBrowsingEnabled` takes precedence over the manifest (S5).
- The default interstitial is shown unless the app overrides `onSafeBrowsingHit` (S5). The repository uses the default, which is correct but not tested on device in this session.
- Brave's Android build uses the platform Safe Browsing service with a reduced phishing list (S16). This matches the platform behaviour the repository inherits.

### 3.7 JavaScript bridges
- Google's guidance (quoted in S25, secondary) says `addJavascriptInterface` exposes the object to all frames and the app cannot verify the caller's origin. OWASP MASWE-0035 (S15) requires restricting navigation and not exposing bridges to untrusted content.
- The repository has exactly one bridge, on the uBO background WebView (see section 5).

### 3.8 Passkeys and credentials
- WebAuthn in WebView requires AndroidX WebKit 1.12.0+, `WebViewFeature.WEB_AUTHENTICATION`, and `setWebAuthenticationSupport` (S9). It works only for first-party sites that host `assetlinks.json` (S9).
- WebView does not support Conditional UI or share cookies with Chrome (S10).
- Credential Manager's autofill integration (`PendingGetCredentialRequest`) requires Android 15 for view-based autofill (S9, S24 in the Credential Manager autofill page, not separately listed).

### 3.9 Global Privacy Control
- MDN (S14) lists WebView Android as **no support** for `navigator.globalPrivacyControl`. The Sec-GPC header is therefore not set by default.
- DuckDuckGo states it sends GPC by default (S20, secondary). That claim has not been confirmed on DuckDuckGo's own pages.

## 4. Browser comparison

Columns: what the browser does, what this repository already has, and what is out of scope. "Verified" means a primary page or a supplied screenshot shows it. "Unverified" means it is from secondary material only.

| Area | Chrome (S22, secondary to user URL) | Firefox (S21) | Brave (S16, S17, screenshots) | Vivaldi (S18, S19) | DuckDuckGo (S20 secondary) | Samsung Internet (S23, S24, screenshot) | LWMade today |
|---|---|---|---|---|---|---|---|
| Toolbar | Pill address bar with 2–4 buttons; toolbar shortcut right of bar (S22) | Top or bottom toolbar; simple or expanded layout; configurable shortcut (S21) | Bottom bar with home, bookmarks, search, tabs, menu (screenshot) | Desktop-style tab bar (S19 site) | Fire button next to bar (S20, unverified on vendor page) | Bottom bar with back, forward, home, bookmarks, tabs, menu (screenshot) | Compact omnibox; DDG default (per repo docs) |
| Overflow menu | Long menu full height (S22) | Settings-driven | Long list of actions and features (screenshot) | n/a | n/a | Customisable grid (screenshot) | Overflow menu present; contents to verify |
| Tab switcher | Grid of tabs (S22 mentions 2019 grid) | List or grid, auto-close options, inactive tabs (S21) | Tab button with count (screenshot) | Tab bar and stacks (S19) | n/a | Tab manager icon (S23) | Tab switcher present |
| Private browsing | Not in scope | Private tab, not saved after close (S21) | New private tab (screenshot) | Private tabs do not store history, cookies, temp files (S19 site) | Built in (S20) | Secret Mode; cookies and history removed when closed (S23) | Private tabs excluded from history and restore; **shared profile** (`PRIVACY.md`) |
| Privacy dashboard | Not verified | Not verified | Privacy Stats card showing zeros on a fresh session (screenshot) | Privacy report, weekly notifications (S18) | Not verified | Privacy dashboard with weekly record and Smart Anti-tracking (S23, S24) | LWMade mockup shows **illustrative 1,284** (not real) |
| Content blocking | Not verified | Not verified | Shields panel with per-site toggles and counts (screenshot, S17) | Four levels, per-site, custom URL block lists on Android (S18, S19) | Tracker blocking (S20 secondary) | Smart Anti-tracking on by default; ad blockers via third-party apps (S23) | Native Rust filter engine; uBO bundled; per-site controls to verify |
| Fingerprinting | Not verified | Not verified | "Block fingerprinting" toggle (screenshot) | Not verified | Not verified | Not verified | Farbling with honest coverage labels (`PRIVACY.md`) |
| GPC | Not verified | Toggle in ETP settings (S14 compat table) | Not verified | Not verified | On by default (S20, secondary) | Not verified | Not implemented |
| Safe Browsing | Not verified | Not verified | Enabled by default; Android uses platform service (S16) | Not verified | Not verified | Warn about malicious sites (S24) | Platform Safe Browsing on by default; toggle in settings |
| Downloads | Not verified | Not verified | Download button in bottom bar (screenshot) | Not verified | Not verified | Block automatic downloads (S24) | DownloadManager; risk checks in `DownloadRisk` |
| Desktop site, dark theme | Not verified | Light / dark / device theme (S21) | Not verified | Not verified | Not verified | Dark theme sites, Desktop site, Text size, Zoom (screenshot) | Desktop UA toggle exists; theme to verify |
| Accounts, sync, AI, wallet, VPN, rewards | Sync present (S22 mentions Tab Groups sync) | Mozilla account tabs, page summaries (S21) | Wallet, VPN, Rewards, Leo AI (screenshots) | Sync with end-to-end encryption (S19 site, 2020 page) | Email protection, app tracking protection (S20) | Not verified | Rejected by product constraints: no account, no cloud, no AI, no telemetry |

Observations from the supplied screenshots:
- Brave's Android settings show analytics and daily-usage items that third-party reporting describes as enabled by default (S16 and an Android Police review dated Oct 26 2026, secondary). LWMade must not copy any default that sends data.
- Samsung's Customize menu exposes many items, including "Dark theme sites" and "Ad blockers". LWMade must not add forced page darkening (Dark Reader is out of scope) or a store-driven ad blocker list.
- Firefox's "Take a position" setting (bottom toolbar) matches the 9to5Google reachability argument (S22). A bottom-toolbar option is a P2 candidate.
- The LWMade mockup's "Privacy overview" card shows "Trackers blocked 1,284" with the caption "Illustrative value only". This is a placeholder and must not ship as a real number.

## 5. Contradictions found in the repository's own documentation

Each item was checked against the code. Resolution applies to the documentation; no behaviour was changed in this assignment.

| # | Claim in docs | What the code does | Resolution |
|---|---|---|---|
| C1 | `docs/ARCHITECTURE.md` line 68 and `WebViewConfigurator.kt` header: no `addJavascriptInterface` anywhere | `ExtensionRuntime.kt:401` attaches one `Bridge` to the uBO background WebView. `BridgeExposureAuditTest` asserts exactly one. `SECURITY.md` already describes it correctly. | Docs corrected to match code (see section 7). Bridge confinement verified: `BackgroundPagePolicy` cancels navigation off `https://lwmade.ubo`, and `shouldInterceptRequest` returns 404 for other requests. |
| C2 | `docs/WEBVIEW_LIMITATIONS.md` line 46: "No extension runtime exists" | `ExtensionRuntime.kt` exists and runs a background WebView, bridge, and cosmetic path. `EXTENSIONS.md` describes it. | Doc corrected. The uBO background page is real. The limitation list (no `chrome.webRequest`, no isolated worlds) remains accurate and is kept. |
| C3 | `docs/PRIVACY.md`: private tabs share one profile | Code matches: normal and private tabs use one WebView profile. | Consistent. Not a contradiction, but it is the largest privacy gap. See REQ-PRIV-02. |
| C4 | Permission handling: "real permission management" (earlier scope) | `PrivacyPolicies.kt:37` `PermissionPolicy.decide` returns `DENY` unconditionally. `LwmadeWebChromeClient.onPermissionRequest` calls `request.deny()`. | Not a doc error; a missing feature. Logged as REQ-PERM-01 (P1). |
| C5 | Clear-data uses complete deletion | `BrowserViewModel` uses `WebStorage.deleteAllData()` and `clearCache(true)`. `WebStorageCompat` is not used. | Logged as REQ-PRIV-04 (P1). |
| C6 | Manifest: privacy-by-default | `AndroidManifest.xml` has no `android.webkit.WebView.MetricsOptOut` meta-data. Google documents this opt-out (S5). | Logged as REQ-PRIV-05 (P0, cheap). |
| C7 | Mockup privacy card shows statistics | Mockup shows "1,284" labelled illustrative. | Logged as REQ-UI-05 (P0). Real counters only; honest zero state. |

## 6. Verified facts about the current repository (this session)

- `minSdk` 26, `targetSdk` and `compileSdk` 35, WebKit 1.12.1 (`gradle/libs.versions.toml`).
- No call to `setWebContentsDebuggingEnabled`, `ProfileStore`, `WebStorageCompat`, `setWebAuthenticationSupport`, `setRendererPriorityPolicy`, `saveState`, `ProxyController`, or `Sec-GPC` anywhere in `*.kt` or `*.rs`.
- `safeBrowsingEnabled` defaults to `true` (`SettingsRepository.kt:48, 113`) and is applied in `WebViewConfigurator.kt:49`.
- `LwmadeWebViewClient` cancels SSL errors (`handler.cancel()`), per earlier session notes.
- `onRenderProcessGone` is implemented in `LwmadeWebViewClient`, `ExtensionRuntime`, and `BrowserViewModel`.
- `PermissionPolicy.decide` returns `DENY` for every request.
- The app's only manifest permission is `INTERNET`; `allowBackup=false`; `usesCleartextTraffic=false`.

## 7. Documentation corrections made with this research

- `docs/ARCHITECTURE.md`: replaced the false "no `addJavascriptInterface` exists" statement with the single confined bridge.
- `browser/src/main/java/com/lwmade/browser/browser/WebViewConfigurator.kt` header comment: corrected the same statement. Comment only, no code change.
- `docs/WEBVIEW_LIMITATIONS.md`: corrected "No extension runtime exists" to describe the real but limited uBO background runtime.

## 8. Unverified or unsupported items (recorded explicitly)

- **Passkey browser mode.** A third-party project (NativeWebApp, PR #35, Dec 13 2026) cites a `WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER` mode. This constant was not confirmed in primary documentation, so it is not used in any requirement as a fact.
- **DuckDuckGo GPC default and Fire button behaviour.** Only secondary sources were read. Not confirmed on DuckDuckGo's own help.
- **Chrome and Samsung details.** The 9to5Google article is the Jul 22 2024 page found by search. Chrome's current UI was not fetched directly. Samsung's privacy claims come from Samsung's own pages but were not run on a device.
- **Brave default settings.** The Android Police review (Oct 26 2026, secondary) reports defaults that Brave's own help does not confirm. Not used as a fact.
- **`MULTI_PROFILE` on real devices.** Feature support depends on the installed WebView and `MULTI_PROCESS`. No device was tested in this session.
- **`WebViewFeature` constant names** beyond those quoted in S2 were not checked against a compiled library.
- **Upload formats** (WebP, PDF, DOCX, MP3, MP4) are not part of this research and remain unsupported in the product.
- **Primary sources added this session (dated as shown on the page):** WebViewAssetLoader reference (androidx.webkit, 1.1.0 API; restricts data directories and forbids external storage); `ServiceWorkerControllerCompat`/`ServiceWorkerClientCompat` reference (1.1.0; callback fires only for pages with a registered service worker, and only if `SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST` is supported); `WebViewRenderProcessClient` reference (API 29; `onRenderProcessUnresponsive` is informational, and the app must handle `onRenderProcessGone` if it terminates the renderer); `WebView.setDataDirectorySuffix` reference (API 28; must be called before WebView is used in that process, and only one process may use the default directory); `KeyGenParameterSpec` and biometric `CryptoObject` guidance (OWASP MASTG-BEST-0036); OWASP Password Storage Cheat Sheet, Argon2id minimum 19 MiB, t=2, p=1, as read through secondary mirrors on Dec 7 2026 (the primary page was not fetched directly); Storage Access Framework (`developer.android.com/training/data-storage/shared/documents-files`, Jun 18 2026); PiP (`developer.android.com/about/versions/oreo/android-8.0.html`, `supportsPictureInPicture`, API 26); Android Autofill and `importantForAutofill` (`developer.android.com/reference/android/webkit/WebView`, Aug 2 2023).
- **Not verified:** Chromium's Secure DNS for Android WebView (sources found are about Chrome, not WebView); Chrome's data-clearing behaviour in WebView; passkey mode constants.
- **No device testing.** No build, instrumented test, or runtime check was executed for this research. The local environment has no JDK or Gradle.
