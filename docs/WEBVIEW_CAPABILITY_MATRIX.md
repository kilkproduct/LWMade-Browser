# WebView capability matrix (deliverable C)

Date: 2026-12-29. Repository pin: `androidx.webkit:webkit:1.12.1` (released Oct 2 2024). Latest stable AndroidX WebKit in the release notes: 1.18.0 (Oct 21 2026). minSdk 26.

Columns:
- **Min AndroidX WebKit**: the version that introduced the Jetpack API (from the release notes, S1 in `RESEARCH.md`).
- **Runtime gate**: the `WebViewFeature` constant to check before use. `n/a` means a framework API that needs no feature check on the minSdk.
- **Used by app**: `Yes` / `No`, from grep of `*.kt` this session.
- **Status**: `Implemented` (code exists and is reviewed), `Partially` (some use), `Not used`, `Rejected` (product or security reason).

Priority codes are defined in `REQUIREMENTS.md`.

## Security and hardening

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Disable remote debugging in release | `WebView.setWebContentsDebuggingEnabled` | Framework (WebView 113+ auto when debuggable) | n/a | No (never called) | Implemented by absence | Keep it off outside debuggable builds. A grep gate should guard regressions. | P0 |
| No SSL error bypass | `WebViewClient.onReceivedSslError` | Framework | n/a | Yes, cancels | Implemented | Cancels on every error. | P0 |
| Safe Browsing on | `WebSettingsCompat.setSafeBrowsingEnabled` | 1.x | `SAFE_BROWSING_ENABLE` | Yes, from config (default true) | Implemented | Default interstitial in use. No device test this session. | P0 |
| Custom Safe Browsing response | `WebViewClientCompat.onSafeBrowsingHit` | 1.x | `SAFE_BROWSING_HIT`, `SAFE_BROWSING_RESPONSE_BACK_TO_SAFETY` | No | Not used | Not needed while default interstitial is acceptable. | P3 |
| Renderer crash recovery | `WebViewClient.onRenderProcessGone` | Framework (API 26) | n/a | Yes | Implemented | Destroys view and rebuilds; bounded restarts in extension runtime. | P0 |
| Renderer priority for hidden tabs | `WebView.setRendererPriorityPolicy` | Framework (API 26) | n/a | No | Not used | Lowers memory pressure risk for background tabs. | P2 |
| JavaScript bridge (single) | `WebView.addJavascriptInterface` | Framework | n/a | Yes, one bridge on uBO background WebView only | Implemented, confined | Navigation and subresources confined (`BackgroundPagePolicy`). Guarded by `BridgeExposureAuditTest`. Must never move to tab WebViews. | P0 |
| Document-start JS | `WebViewCompat.addDocumentStartJavaScript` | 1.9.0 (in 1.12.1) | `DOCUMENT_START_SCRIPT` | Yes, FingerprintShield and uBO background | Implemented | Scripts run before page scripts; per-origin rules. | P1 |
| File and content access off | `WebSettings.setAllowFileAccess` / `setAllowContentAccess` | Framework | n/a | Yes, both false | Implemented | | P0 |
| Mixed content blocked | `WebSettings.setMixedContentMode(NEVER_ALLOW)` | Framework | n/a | Yes | Implemented | | P0 |
| No multiple windows | `setSupportMultipleWindows(false)` / `javaScriptCanOpenWindowsAutomatically=false` | Framework | n/a | Yes | Implemented | Popup login flows will not work. Documented limitation. | P1 |
| WebAuthn (passkeys) | `WebSettingsCompat.setWebAuthenticationSupport` | 1.12.0 | `WEB_AUTHENTICATION` | No | Not used | First-party sites only, needs `assetlinks.json` (S9). No Conditional UI (S10). | P3 |
| Payment Request | `WebSettingsCompat.setPaymentRequestEnabled` | 1.14.0 | `PAYMENT_REQUEST` | No | Not used (off by default) | Requires `<queries>`. No payments in scope. | Rejected |
| Metrics opt-out | manifest `android.webkit.WebView.MetricsOptOut=true` | Framework meta-data | n/a | No | Not implemented | Google documents this as the opt-out (S5). Cheap and privacy-positive. | P0 |
| Safe Browsing manifest default | manifest `android.webkit.WebView.EnableSafeBrowsing` | Framework | n/a | No | Not used | Runtime setting controls it instead. | n/a |
| Proxy override | `ProxyController` / `Profile.setProxyOverride` | Not verified in release notes read | `PROXY_OVERRIDE` (not verified) | No | Not used | Only relevant with a privacy proxy; not in scope. | Rejected |

## Privacy and storage

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Clear cookies | `CookieManager.removeAllCookies` | Framework | n/a | Yes | Partially | Works on default profile only. | P1 |
| Clear web storage | `android.webkit.WebStorage.deleteAllData` | Framework | n/a | Yes | Partially | Does not promise to clear network cache or service workers (S1, 1.13.0). | P1 |
| Full clear (cache, storage, cookies, service workers) | `WebStorageCompat` delete APIs | 1.13.0 | `DELETE_BROWSING_DATA` | No | Not used | Preferred by Jetpack (S1). Requires a dependency upgrade and CI verification. | P1 |
| Third-party cookie control | `WebSettings.setAcceptThirdPartyCookies` (framework) / `CookieManager` | Framework | n/a | Yes (config) | Implemented | Default per `PrivacyConfig`. | P1 |
| Partitioned cookies | `WebSettingsCompat.setPartitionedCookiesEnabled` | 1.13.0 | feature check required | No | Not used | Could reduce cross-site cookie reuse. Verify effect before enabling. | P2 |
| Multi-profile isolation | `ProfileStore`, `Profile`, `WebViewCompat.setProfile` | 1.9.0 | `MULTI_PROFILE` (needs `MULTI_PROCESS`) | No | Not used | Own cookie jar, storage, geolocation, service workers (S3). Profile delete is blocked while loaded (S4). Biggest privacy gap today. | P1 |
| Per-profile custom headers | `Profile.addCustomHeader` / `clearCustomHeader` | 1.15.0 | `CUSTOM_REQUEST_HEADERS` | No | Not used | Candidate delivery route for `Sec-GPC` (see GPC row). Requires a profile. | P2 |
| Global Privacy Control signal | `navigator.globalPrivacyControl` / `Sec-GPC` | n/a | n/a | No | Not implemented | MDN: WebView Android has no native support (S14). Options: document-start script plus per-profile header. Unverified end to end. | P2 |
| Attribution reporting control | `WebSettingsCompat.setAttributionRegistrationBehavior` | 1.9.0 | `ATTRIBUTION_REGISTRATION_BEHAVIOR` | No | Deprecated for WebView 152+ (S2) | Not relevant to a privacy-first build; no action. | Rejected |
| User-agent client hints override | `WebSettingsCompat.setUserAgentMetadata` | 1.9.0 | feature check required | No | Not used | Only needed if the UA string is changed (desktop mode). Verify consistency. | P3 |
| Media Integrity API control | `WebSettingsCompat.setWebViewMediaIntegrityApiStatus` | 1.10.0 | feature check required | No | Not used | Can disable the API. Consider disabling for privacy. Verify feature name. | P2 |
| Socket tagging | WebView socket tagging API | 1.13.0 | feature check required | No | Not used | Accounting only. Not a privacy control. | P3 |

## Permissions

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Web permission requests (camera, mic, etc.) | `WebChromeClient.onPermissionRequest` | Framework | n/a | Yes, always `deny()` | Implemented as deny-all | Honest but not "real permission management" (REQ-PERM-01). | P1 |
| Geolocation prompt | `WebChromeClient.onGeolocationPermissionsShowPrompt` | Framework | n/a | Yes, via `PermissionPolicy` (always DENY) | Implemented as deny-all | Google: secure origins only (S5). | P1 |
| Geolocation per origin | `GeolocationPermissions` / `Profile.getGeolocationPermissions` | 1.9.0 for profile | feature check | No | Not used | Needed for per-site decisions. | P1 |
| Download handling | `setDownloadListener` | Framework | n/a | Yes | Implemented | Risk checks in `DownloadRisk`. | P1 |

## Navigation, state, and performance

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Navigation listener | `WebViewCompat` navigation listener APIs | 1.16.0 (stable) | `NAVIGATION_LISTENER` | No | Not used | Better navigation state than `WebViewClient` callbacks. Not required. | P3 |
| Save state with size control | `WebViewCompat.saveState` | 1.14.0 | `SAVE_STATE` | No | Not used | Google advises it to avoid the 1 MB `savedInstanceState` limit (S5). | P2 |
| Async startup | `WebViewCompat.startUpWebView` | 1.13.0 (experimental) / 1.16.0 (stable overload) | feature check required | No | Not used | Startup time. Verify on device before adoption. | P3 |
| URL prefetch / prerender | `Profile.prefetchUrlAsync`, prerender APIs | 1.13.0 (experimental) | `PREFETCH_URL_V5`, `PRERENDER_URL_V2` | No | Rejected for default | Sends requests to other origins before user intent. Privacy conflict. | Rejected |
| Back-forward cache | `WebSettingsCompat` back-forward cache settings (experimental; exact class name not verified here) | 1.12.0 | `BACK_FORWARD_CACHE_SETTINGS*` | No | Not used | Experimental. | P3 |
| Warm up renderer | `Profile.warmUpRendererProcess` | 1.15.0 (experimental) | feature check | No | Not used | Trades memory for start time. | P3 |
| Preconnect | `Profile.preconnect`, `enqueuePreconnect` | 1.15.0 / 1.17.0 | feature check | No | Not used | Opens connections early. Privacy-sensitive. | Rejected |
| Force dark | Algorithmic darkening setting (exact method name not verified here) | Not verified in notes read | `ALGORITHMIC_DARKENING` | No | Not used | Changes page appearance. Not Dark Reader; not in scope without a separate decision. | P3 |

## Input, UI, and content

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Hyperlink context menu items | `WebSettingsCompat.setHyperlinkContextMenuItems` | 1.15.0 | `HYPERLINK_CONTEXT_MENU_ITEMS` | No | Not used | Could add "open in new tab" for links. | P2 |
| Image drag out of WebView | `DropDataContentProvider` (manifest) | 1.7.0 | feature check | No | Not used | Not needed. | P3 |
| Disabled action-mode items | Setter exists per feature flag; exact method name not verified here | 1.x | `DISABLED_ACTION_MODE_MENU_ITEMS` | No | Not used | Could block share or copy for sensitive pages. | P3 |
| Favicon download | `WebSettingsCompat.setDownloadFaviconsEnabled` | 1.17.0 | `DOWNLOAD_FAVICONS_ENABLED` | No | Not used | Default off recommended for privacy. | P3 |
| Text selection / autofill | Framework `autofill`, Credential Manager `PendingGetCredentialRequest` | Credential Manager 1.5 (Android 15 view-based) | n/a | No | Not used | Credential Manager autofill for WebView inputs is not in WebView; system autofill may work via framework (unverified). | P3 |
| Cosmetic filtering | `WebViewCompat` / evaluateJavascript | Framework | n/a | Yes (uBO path) | Implemented | Inserted after load; main frame only (`WEBVIEW_LIMITATIONS.md`). | P1 |
| Voice search | `RecognizerIntent` | n/a | n/a | No | Not used | Would need mic permission. | P3 |
| QR scan | camera permission + local decode | n/a | n/a | No | Not used | Would need camera permission. | P3 |

## Extensions and bridges

| Capability | API | Min AndroidX WebKit | Runtime gate | Used by app | Status | Notes / limits | Priority |
|---|---|---|---|---|---|---|---|
| Extension background WebView | WebView + bridge + `shouldInterceptRequest` | Framework | n/a | Yes | Implemented, confined | `ExtensionRuntime`. Blocks all network except extension origin. | P1 |
| Origin-scoped JS interface | `WebViewCompat.addWebMessageListener` / `WebViewBuilder` (experimental, 1.15.0) | 1.9.0 / 1.15.0 | `WEB_MESSAGE_LISTENER` (not verified) | No | Not used | Would replace bare `addJavascriptInterface` with origin-checked messaging. Not required while the current bridge is confined. | P2 |
| Chromium extension APIs (`chrome.webRequest`, isolated worlds) | none | n/a | n/a | No | Rejected | Not available in System WebView. | Rejected |
| Tampermonkey / userscripts | none | n/a | n/a | No | Rejected | Not implemented; no support claims until tested. | Rejected |

## Platform facts that bound all rows

- Feature availability depends on the installed WebView package (S5). Always check `WebViewFeature.isFeatureSupported` before a gated API.
- Single renderer per profile; no Site Isolation on Android WebView (S11, S12, S13). Cross-site process isolation is not available to this app.
- Debugging is off by default and turns on in release only if the app is debuggable (S7, S8).
- Google Safe Browsing is on by default on supported devices (S5).
