# Requirements specification (deliverable B)

Date: 2026-12-29. Branch `arena/c4506352-lwmade-browser`. Evidence: `RESEARCH.md` (sources S1–S25) and `WEBVIEW_CAPABILITY_MATRIX.md`.

## Priority scale

- **P0**: required for correctness, security, or privacy honesty. Blocks release.
- **P1**: important. Schedule in the next implementation cycle.
- **P2**: useful. Implement when a P0/P1 item does not depend on it.
- **P3**: optional or experimental. Only with a verified test plan.
- **Rejected**: out of scope by product constraint or by a privacy/security reason. The reason is stated.

## Status labels

`Met` (code and evidence show it), `Partially met`, `Not met`, `Unverified` (cannot be confirmed without device or CI evidence).

Each requirement lists: Priority, Benefit, Approach, WebView compatibility, APIs, Dependencies, Privacy/security/performance, Acceptance criteria, Limitations, Current status. Fields that do not apply are omitted.

Contradictions with the existing checklist and docs are recorded under **Resolved contradictions** at the end.

---

## 1. Security and correctness

### REQ-SEC-01 — Remote debugging disabled in release builds
- **Priority:** P0
- **Benefit:** prevents adb hosts from inspecting any WebView, including session data.
- **Approach:** never call `setWebContentsDebuggingEnabled(true)` unconditionally. If developer mode needs it, gate on `ApplicationInfo.FLAG_DEBUGGABLE`.
- **WebView compatibility:** all versions. Auto-enabled only when `android:debuggable="true"` (WebView 113+, S8).
- **APIs:** `WebView.setWebContentsDebuggingEnabled`, `ApplicationInfo.FLAG_DEBUGGABLE`.
- **Dependencies:** none.
- **Privacy/security/performance:** security-positive; no runtime cost.
- **Acceptance:** `grep` finds no unconditional call; a CI check fails the build if one appears; release manifest is not debuggable.
- **Limitations:** the platform flag is also honoured by WebView on debuggable builds, which is intended.
- **Current status:** Met by absence (no call found). A regression guard is not present: **Unverified** until a check exists.

### REQ-SEC-02 — No SSL error bypass
- **Priority:** P0
- **Approach:** `onReceivedSslError` must call `handler.cancel()`.
- **APIs:** `WebViewClient.onReceivedSslError`.
- **Acceptance:** an instrumented test loads a bad-certificate test page and asserts the page does not render.
- **Current status:** Met in code (`LwmadeWebViewClient`). Instrumented test: **Unverified** for this session.

### REQ-SEC-03 — Safe Browsing on by default and honest
- **Priority:** P0
- **Benefit:** warns on known phishing and malware sites.
- **Approach:** keep `safeBrowsingEnabled` default true. Keep the default interstitial unless a custom page is fully tested. Do not describe Safe Browsing as complete: it depends on the platform list (S16).
- **WebView compatibility:** on WebView 122.0.6174.0+ it initialises automatically. Older WebViews need `startSafeBrowsing` (deprecated in 1.13.0, S5).
- **APIs:** `WebSettingsCompat.setSafeBrowsingEnabled`, `SAFE_BROWSING_ENABLE`.
- **Privacy:** Google receives URL checks by design. The settings screen must say so.
- **Current status:** Met in code. Device behaviour: **Unverified**.

### REQ-SEC-04 — One confined JavaScript bridge only
- **Priority:** P0
- **Benefit:** limits native exposure to content the app controls.
- **Approach:** keep the single bridge on the uBO background WebView. Navigation and subresources outside `https://lwmade.ubo` are refused (`BackgroundPagePolicy`). Never attach to tab WebViews.
- **APIs:** `WebView.addJavascriptInterface` (one call only).
- **Acceptance:** `BridgeExposureAuditTest` passes (exactly one attachment, on the background WebView, none in `prepareTabWebView`). Docs describe the same. (Doc mismatch corrected, see Resolved contradictions.)
- **Limitations:** Google documents that `addJavascriptInterface` exposes the object to all frames and the app cannot verify the caller's origin (S25, secondary). The confinement is the mitigation, not a guarantee.
- **Current status:** Met, verified by code reading and a static test.

### REQ-SEC-05 — Renderer crash recovery
- **Priority:** P0
- **Approach:** override `onRenderProcessGone`, remove and destroy the WebView, create a new one, return `true` (S5).
- **APIs:** `WebViewClient.onRenderProcessGone` (API 26).
- **Acceptance:** an instrumented test forces `chrome://crash` on a tab and asserts the app stays up and the tab reloads.
- **Current status:** Met in code for crashes (tab WebView, background WebView; `LwmadeWebViewClient.onRenderProcessGone` returns `true`, and `BrowserViewModel.handleRenderProcessGone` destroys and recreates the tab WebView). Instrumented test: **Unverified** for this session. S13 says WebView can crash the browser process if this callback is not overridden.
- **Update (commit 41ef418):** `BrowserViewModel.attachRendererWatchdog` sets a `WebViewRenderProcessClient` on each new tab WebView (API 29+). `RendererWatchdog` terminates the renderer after 15 s of continuous unresponsiveness; the existing renderer-gone path then reloads the tab. Unit-tested (`RendererWatchdogTest`). Verified by CI unit tests and debug APK build. **Not verified on a device**: no test forces an unresponsive page.

### REQ-SEC-06 — Dependency upgrade to a supported WebKit with CI proof
- **Priority:** P1
- **Benefit:** `WebStorageCompat` (1.13.0), GPC/header and profile APIs, newer security fixes in the provider.
- **Approach:** raise `androidx.webkit` from 1.12.1 to a verified version (1.13.0 is the minimum for REQ-PRIV-04; 1.18.0 is latest stable per S1). Keep `minSdk` 26. The library minimums in the release notes (1.15.0 at 23, 1.16.0 at 24) are below 26, so 26 remains compatible. Verify on CI.
- **APIs:** `WebStorageCompat`, `WebViewFeature.isFeatureSupported`.
- **Dependencies:** a CI build; no local Gradle/JDK is available in this environment.
- **Acceptance:** `:app:assembleDebug` and instrumented CI pass on the new version.
- **Limitations:** upgrading changes behaviour across many APIs and must be tested.
- **Current status:** **Not met** (pinned at 1.12.1).

### REQ-SEC-07 — External intents and schemes handled safely
- **Priority:** P1
- **Benefit:** deep links and intent URLs cannot load into WebView unchecked (MASWE-0035, S15).
- **Approach:** allowlist navigation schemes in `shouldOverrideUrlLoading`; route unknown schemes to the system with user confirmation or deny.
- **Acceptance:** an instrumented test asserts `intent:` and `file:` navigations are not loaded inside a tab.
- **Update (commit 41ef418):** `intent:` is now **blocked** (never parsed or launched), via `ExternalSchemePolicy` (unit-tested, `ExternalSchemePolicyTest`). `tel`, `mailto`, `sms`, `geo` and `market` still launch without a confirmation prompt; the confirmation requirement is still open.
- **Current status:** **Partially met** (verified by reading code and by CI unit tests; no instrumented test). `LwmadeWebViewClient.handleNavigation` loads only `http`/`https` in tabs; `file`, `content`, `javascript`, `data` and other schemes are cancelled. `tel`, `mailto`, `sms`, `intent`, `market` and `geo` go to `BrowserViewModel` `onExternalScheme`, which calls `startActivity(Intent(ACTION_VIEW, uri))` with no user confirmation. The `intent:` scheme is not parsed with `Intent.parseUri`, so it is passed as a raw URI and is expected to fail with "No app can open this link". No instrumented test covers any of this.

### REQ-SEC-08 — Passkeys (WebAuthn) in WebView
- **Priority:** P3
- **Benefit:** sign-in on first-party sites that use passkeys.
- **Approach:** only if needed. `WebSettingsCompat.setWebAuthenticationSupport(..., WEB_AUTHENTICATION_SUPPORT_FOR_APP)` for first-party domains with `assetlinks.json` (S9). Third-party sites cannot use it.
- **Limitations:** no Conditional UI; no cookie sharing with Chrome (S10). Browser mode for arbitrary sites is unverified (see RESEARCH §8).
- **Current status:** **Not implemented**.

## 2. Permissions

### REQ-PERM-01 — Real per-site permission management
- **Priority:** P1
- **Benefit:** users can grant camera, microphone, or location to a site when they choose.
- **Approach:** replace the global deny with per-origin decisions stored locally. Show a clear prompt. Default deny. Revocation available in settings. Use `onPermissionRequest` to grant only the requested resources, and `GeolocationPermissions` for location.
- **APIs:** `WebChromeClient.onPermissionRequest`, `onGeolocationPermissionsShowPrompt`, `GeolocationPermissions`, `Profile.getGeolocationPermissions` (1.9.0).
- **Privacy:** decisions are stored only on device. Permissions are never requested silently.
- **Acceptance:** a test site requests camera; the prompt appears; deny keeps it denied; grant persists per origin; revoke works.
- **Limitations:** WebView requires the app to hold the Android runtime permission for the resource first. This is not yet requested anywhere.
- **Current status:** **Not met**. `PermissionPolicy.decide` returns `DENY` unconditionally (`PrivacyPolicies.kt:37`), and `onPermissionRequest` calls `deny()`.

### REQ-PERM-02 — Location only from secure origins
- **Priority:** P1
- **Approach:** rely on the platform rule (S5). Show the user why a non-HTTPS site is blocked.
- **Current status:** Met by platform; UI message **Unverified**.

## 3. Privacy

### REQ-PRIV-01 — Private tabs labelled honestly
- **Priority:** P0
- **Benefit:** avoids implying isolation the engine does not provide.
- **Approach:** until REQ-PRIV-02 ships, the private-tab UI says "Not saved to history or restored" and does not claim separate cookies or storage. Samsung's "Secret Mode" wording (S23) says cookies and history are deleted on close; LWMade must not promise this until cookies are isolated.
- **Current status:** **Partially met** (`PRIVACY.md` states the limit; UI wording to verify).

### REQ-PRIV-02 — Real private isolation with honest fallback
- **Priority:** P1
- **Benefit:** private tabs use their own cookies, storage, and service workers.
- **Approach:** create a dedicated `Profile` for private tabs via `ProfileStore.getOrCreateProfile("private")` and bind with `WebViewCompat.setProfile` before first load (S3, S4). Check `MULTI_PROFILE` first. If unsupported, keep the honest label from REQ-PRIV-01 and show a visible message.
- **APIs:** `ProfileStore`, `Profile`, `WebViewCompat.setProfile`, `getCookieManager`, `getWebStorage`, `deleteProfile`.
- **WebView compatibility:** `MULTI_PROFILE` needs `MULTI_PROCESS` (S2 internal note, excerpt). Profile deletion throws while WebViews live or the profile is loaded (S4). Each profile gets its own renderer (S13), which uses more memory.
- **Privacy/security:** on close, destroy all private WebViews first, then clean up. Deletion may be asynchronous and is not guaranteed to finish before the call returns (S4). Plan a "pending delete" marker for the next cold start, as the earlier session notes suggest.
- **Acceptance:** cookie set in a private tab is absent from a normal tab; deletion removes it after restart; fallback is shown on a WebView without `MULTI_PROFILE`.
- **Limitations:** WebView still has no Site Isolation (S12). Profile isolation does not stop a compromised renderer from reading its own profile.
- **Current status:** **Not met**. Confirmed by source search this session: no `ProfileStore`, `Profile`, or `WebViewCompat.setProfile` use in any `src/main` Kotlin file, and `android:process` is not set in the manifest. Private tabs share the default WebView data directory. `WebView.setDataDirectorySuffix` (multi-process data separation) is also not used.

### REQ-PRIV-03 — Third-party cookie and partitioned cookie control
- **Priority:** P2
- **Approach:** keep third-party cookies off by default where config says so. Evaluate `setPartitionedCookiesEnabled` (1.13.0) on device before enabling.
- **Current status:** third-party control **Met** in config; partitioned cookies **Not used**.

### REQ-PRIV-04 — Complete browsing-data clear
- **Priority:** P1
- **Benefit:** clear data removes cookies, storage, cache, and service workers together.
- **Approach:** use `WebStorageCompat` delete APIs (1.13.0, S1) instead of `WebStorage.getInstance().deleteAllData()`. Keep `CookieManager` and `clearCache` as backups if needed.
- **APIs:** `WebStorageCompat`, `DELETE_BROWSING_DATA` (S2).
- **Dependencies:** REQ-SEC-06.
- **Acceptance:** after "clear data", a test page's localStorage, cookie, and service worker are gone.
- **Update (commit 41ef418):** `WebStorageCleaner` calls `WebStorageCompat.deleteBrowsingData` (AndroidX WebKit 1.13.0, pin raised from 1.12.1) when `DELETE_BROWSING_DATA` is supported, and falls back to `WebStorage.deleteAllData` otherwise. Compiles in CI. **Not verified on a device:** no test checks that cookies, localStorage and service workers are gone. The completion callback is ignored, so the UI does not wait for deletion to finish.
- **Current status:** **Partially met** (code path changed; device acceptance test not run).

### REQ-PRIV-05 — WebView metrics opt-out
- **Priority:** P0
- **Benefit:** stops the WebView from uploading diagnostic data when the user consents, which the app does not need.
- **Approach:** add `<meta-data android:name="android.webkit.WebView.MetricsOptOut" android:value="true" />` to `<application>` (S5).
- **Acceptance:** manifest contains the entry; `aapt dump badging` or manifest merge output shows it.
- **Current status:** **Met** in code (commit 41ef418). `AndroidManifest.xml` sets `android.webkit.WebView.MetricsOptOut` to `true`. `ManifestPrivacyAuditTest.webViewMetricsAreOptedOut` checks it in CI. A runtime check that the setting takes effect was not run.

### REQ-PRIV-06 — Global Privacy Control signal
- **Priority:** P2
- **Benefit:** tells sites not to sell or share data. Some regions treat this as a legal opt-out signal.
- **Approach:** two candidate routes, both unverified end to end:
  1. Document-start script that defines `navigator.globalPrivacyControl = true` (WebView has no native support, S14). `addDocumentStartJavaScript` is available (1.9.0).
  2. `Sec-GPC: 1` header through `Profile.addCustomHeader` (1.15.0, `CUSTOM_REQUEST_HEADERS`). This needs a profile, so it depends on REQ-PRIV-02.
- **Privacy:** the signal must be off when the user turns it off, and the UI must describe only what is sent.
- **Acceptance:** a test page reads both `navigator.globalPrivacyControl` and the request header. If only one route works, the UI states which.
- **Limitations:** sites may ignore the signal. DuckDuckGo's default (S20, secondary) is not a requirement for LWMade.
- **Current status:** **Not implemented**.

### REQ-PRIV-07 — Content blocking that is measurably correct
- **Priority:** P0
- **Benefit:** blocking the app claims to do is actually happening.
- **Approach:** keep the native Rust engine and the bundled uBO path. Add a test corpus that asserts blocked and allowed URLs, and report counts only from real decisions. Current known limits: unsupported uBO options are counted, not guessed (`parser.rs`).
- **Current status:** Partially met. The earlier session's "background busy" timing issue is still open (see REQ-VER-02).

### REQ-PRIV-08 — Fingerprinting defences with honest coverage labels
- **Priority:** P1
- **Approach:** keep the coverage labels in `PRIVACY.md`. Each surface must state Supported, Partial, or Unsupported on Android System WebView. No surface may be labelled "blocked" without a test.
- **Current status:** Partially met (farbling in code; coverage labels exist). Device tests: **Unverified**.

### REQ-PRIV-09 — WebRTC IP leak prevention
- **Priority:** P1
- **Approach:** keep the candidate-filtering shield. Test it in an instrumented or JVM test that executes the filter.
- **Current status:** Partially met (earlier commits `eced110`). Test execution in CI: **Unverified** in this session.

### REQ-PRIV-10 — No telemetry, analytics, ads, or cloud sync
- **Priority:** P0
- **Approach:** keep the existing network audit (`NETWORK_AUDIT.md`). Run it on every change. Pair with REQ-PRIV-05.
- **Current status:** Met per repository docs; audit re-run **Unverified** this session.

### REQ-PWD-01 — Built-in password manager
- **Priority:** Rejected
- **Reason:** storing credentials in the app adds a high-value target outside Android's credential providers. Credential Manager is the platform path (S9, S10). Users can use their own password manager through the system.

### REQ-PWD-02 — System autofill and credential providers in WebView
- **Priority:** P3
- **Approach:** verify whether framework autofill works in LWMade's WebView on a device. Credential Manager conditional UI is not supported in WebView (S10). Do not claim password-manager support until tested.
- **Current status:** **Unverified**.

## 4. User interface

### REQ-UI-01 — DuckDuckGo default; compact omnibox
- **Priority:** P0 (existing)
- **Approach:** keep DuckDuckGo as the default search engine (`SettingsRepository`). Keep the omnibox compact with ~4 dp radii for small elements and no gradients or decorative cards.
- **Current status:** Met in code. Screen rendering: **Unverified** this session.

### REQ-UI-02 — Overflow menu grouped, not oversized
- **Priority:** P2
- **Benefit:** familiar and reachable. Chrome's full-height menu is criticised (S22); Samsung's customisable grid (screenshot) shows the cost of too many options.
- **Approach:** a short menu grouped by task: tabs, page, privacy, settings. No feature that is not implemented.
- **Current status:** **Partially met** (menu exists; grouping to verify).

### REQ-UI-03 — Optional bottom toolbar
- **Priority:** P2
- **Benefit:** one-handed use. Firefox offers top or bottom (S21). Chrome users have asked for it (S22).
- **Approach:** a setting with top (default) or bottom placement. The toolbar contents do not change.
- **Current status:** **Not implemented**.

### REQ-UI-04 — Tab switcher with private indicator
- **Priority:** P1
- **Approach:** list or grid view; the private tabs section is visually distinct (Firefox's pattern, S21). Keep close and undo.
- **Current status:** Tab switcher present; private distinction **Unverified**.

### REQ-UI-05 — Privacy card shows real values only
- **Priority:** P0
- **Benefit:** the mockup's "1,284 trackers blocked" is labelled illustrative. Shipping it would misreport protection.
- **Approach:** show counts from the current session or a documented period, starting at zero with an honest empty state. Brave's zero state on a new session (screenshot) is an example of showing real zeros.
- **Current status:** **Not met** for the mockup. The shipped build's card is **Unverified**.

### REQ-UI-06 — Per-site protection panel
- **Priority:** P2
- **Benefit:** users can see blocked counts per site and change the level, as in Brave Shields (S17) and Vivaldi's per-site levels (S18).
- **Approach:** a bottom sheet or compact panel from the omnibox shield. Options: protection level, cookies, fingerprinting, and element blocking if implemented.
- **Current status:** **Partially met** (per-site controls exist in settings; the panel form is not verified).

### REQ-UI-07 — Theme follows system
- **Priority:** P2
- **Approach:** light, dark, and system. No forced page darkening (see Rejected).
- **Current status:** **Unverified**.

### REQ-UI-08 — Accessibility
- **Priority:** P1
- **Approach:** 48 dp minimum touch targets; TalkBack labels on all icon buttons; contrast checks on the dark theme.
- **Current status:** **Unverified**. No accessibility test was run.

### REQ-UI-09 — Rejected UI features
- **Priority:** Rejected
- **Items:** forced page darkening such as "Dark theme sites" (Samsung, supplied screenshot), because Dark Reader is out of scope; Collections (Firefox); tab sync; accounts; AI page summaries and voice assistants (Brave Leo, Firefox summaries); wallet; VPN; rewards; translate (needs a remote service); news feeds; ads of any kind.

## 5. Performance

### REQ-PERF-01 — Lower renderer priority for hidden tabs
- **Priority:** P2
- **Approach:** `setRendererPriorityPolicy(RENDERER_PRIORITY_BOUND, true)` on tab WebViews (S5). Set it after measuring memory on device.
- **Limitations:** lowers the chance hidden tabs stay alive. Requires a measured benefit.
- **Current status:** **Not used**.

### REQ-PERF-02 — Bounded state saving
- **Priority:** P2
- **Approach:** use `WebViewCompat.saveState` (1.14.0) with a size cap and forward-history limit (S5). Fall back to framework `saveState` if the feature is missing.
- **Current status:** **Not used**.

### REQ-PERF-03 — Async startup
- **Priority:** P3
- **Approach:** experiment with `startUpWebView` (stable overload in 1.16.0, S1). Measure cold start on device before adopting.
- **Current status:** **Not used**.

### REQ-PERF-04 — No speculative prefetch or prerender by default
- **Priority:** Rejected
- **Reason:** prefetch and prerender send requests to sites before the user chooses them. This conflicts with the privacy goals. Preconnect (1.15.0 and 1.17.0) is rejected for the same reason.

### REQ-PERF-05 — Back-forward cache
- **Priority:** P3
- **Approach:** experimental APIs only (S1). Do not enable until tested for privacy effects on cache.
- **Current status:** **Not used**.

## 6. Extensions

### REQ-EXT-01 — Bundled uBO kept confined
- **Priority:** P0
- **Approach:** keep the uBO 1.57.2 bundle in `app/src/main/assets/ubo/`. Keep REQ-SEC-04 and the cosmetic path notes in `EXTENSIONS.md`.
- **Current status:** Met in code. The post-readiness busy period is open (REQ-VER-02).

### REQ-EXT-02 — Extension catalogue with honest scope
- **Priority:** P2
- **Approach:** list only installed or bundled extensions with their real capabilities (for example, "no `chrome.webRequest`"). No store integration.
- **Current status:** **Not implemented**.

### REQ-EXT-03 — Origin-checked messaging to replace bare bridge (optional)
- **Priority:** P2
- **Approach:** evaluate `addWebMessageListener` with origin rules (WebKit 1.9.0+; 1.15.0 origin-scoped interfaces are experimental, S1). Replace only if it reduces exposure without breaking uBO.
- **Current status:** **Not used**.

### REQ-EXT-04 — Rejected extension features
- **Priority:** Rejected
- **Items:** AdGuard; Dark Reader; competing blockers; Chromium extension APIs; Tampermonkey support claims until implemented and tested.

## 7. Uploads and downloads

### REQ-UPL-01 — JPEG and PNG upload sanitization
- **Priority:** P0
- **Current status:** Implemented (`UploadSanitizer`, `UploadPolicy`). Unit tests exist; running them in CI is open (REQ-VER-01).

### REQ-UPL-02 — WebP, PDF, DOCX, MP3, MP4
- **Priority:** P2 for each format
- **Current status:** **Unsupported**. Documented as open. No implementation was started.

### REQ-DL-01 — Safer downloads
- **Priority:** P1
- **Approach:** keep `DownloadRisk` and DownloadManager. Show the file name and type before saving. Block automatic downloads by default (Samsung does this, S24).
- **Current status:** Partially met. Unit test run is open (REQ-VER-01).

## 8. Verification

### REQ-VER-01 — Run the outstanding unit tests in CI
- **Priority:** P0
- **Scope:** `ExtensionJsonStorageTest`, `UploadSanitizerTest`, `UploadPolicyTest`, `DownloadRiskTest`.
- **Current status:** **Untested** in this session.

### REQ-VER-02 — Post-readiness busy period in uBO
- **Priority:** P1
- **Evidence:** `verdict eval completed=false` (500 ms timeout) after `background ready`. The earlier fix made the test retry, not the cause.
- **Current status:** **Open**. Root cause not found.

### REQ-VER-03 — FingerprintShield instrumented test ambiguity
- **Priority:** P1
- **Evidence:** `FingerprintShieldInstrumentedTest.kt` failure text was not matched in the earlier posted comment.
- **Current status:** **Open**.

### REQ-VER-04 — Screenshot and UI verification
- **Priority:** P1
- **Approach:** capture the app on an emulator for light and dark themes, private tabs, and the privacy card, and compare with the supplied current screenshots.
- **Current status:** **Untested**.

---

## Rejected list (consolidated)

Chromium or any replacement engine; accounts; cloud sync; telemetry or analytics; ads; built-in password manager; AI assistants; wallet; VPN; rewards; forced page darkening (Dark Reader); AdGuard; competing content blockers; Tampermonkey support claims before testing; prefetch and prerender by default; preconnect by default; Chromium extension APIs; Payment Request.

## Resolved contradictions with the existing checklist and docs

| Existing statement | Evidence | Resolution |
|---|---|---|
| "No `addJavascriptInterface` anywhere" (`ARCHITECTURE.md`, `WebViewConfigurator.kt` header) | One attachment in `ExtensionRuntime.kt:401`; `SECURITY.md` and `BridgeExposureAuditTest` agree with the code | Docs corrected. Requirement REQ-SEC-04 is the controlling statement. |
| "No extension runtime exists" (`WEBVIEW_LIMITATIONS.md`) | `ExtensionRuntime.kt` exists | Doc corrected. The limitation list still applies. |
| "Real permission management" (earlier scope) | `PermissionPolicy.decide` always DENY | Not a doc error. Open as REQ-PERM-01 (P1). |
| Clear data is complete | Framework APIs only | Open as REQ-PRIV-04 (P1). |
| Private tabs are a privacy feature | Shared profile, documented as a limit in `PRIVACY.md` | Consistent. Labelling is REQ-PRIV-01 (P0); isolation is REQ-PRIV-02 (P1). |
| Metrics off | No manifest entry | Open as REQ-PRIV-05 (P0). |
| Illustrative privacy numbers in mockup | Mockup text says "Illustrative value only" | Shipping real values only: REQ-UI-05 (P0). |
| WebView version pinned at 1.12.1 is current | Latest stable 1.18.0 (S1) | Upgrade is REQ-SEC-06 (P1). |

## Status update: implementation commits 41ef418 to e6f6103

Verification levels: **CI** means the Kotlin unit tests, the debug APK build, and the emulator smoke test passed on the commit (GitHub Actions). **Device** means run on a phone or emulator against the requirement's own acceptance test. No device acceptance test has been run for any item below.

| Requirement | New status | Verification | What is still missing |
| --- | --- | --- | --- |
| REQ-SEC-05 renderer crash recovery | Met for crashes; unresponsive renderers terminated after 15 s | CI (`RendererWatchdogTest`) | Device test that forces an unresponsive page |
| REQ-SEC-07 external schemes | `intent:` blocked; `file:`, `content:`, `javascript:`, `data:` blocked; `tel`, `mailto`, `sms`, `geo`, `market` launch without a confirmation prompt | CI (`ExternalSchemePolicyTest`) | Confirmation prompt for hand-off schemes; device test |
| REQ-PRIV-02 private isolation | Implemented: private tabs bind a WebView profile (`PrivateProfiles`, AndroidX WebKit 1.9+ API). One profile per private session; a new one after the last private tab closes. Pending profile names are deleted at the next cold start. Cookies in private tabs use the profile's cookie manager. Without MULTI_PROFILE the app shows a notice | CI (`PrivateSessionLedgerTest`) | Device test (cookie set in a private tab absent from a normal tab; cleanup after restart). Profile deletion is asynchronous and is not confirmed on disk |
| REQ-PRIV-04 browsing-data clear | Uses `WebStorageCompat.deleteBrowsingData` when `DELETE_BROWSING_DATA` is supported; falls back otherwise. WebKit pinned to 1.13.0 | CI (compile) | Device test of cookies, localStorage, service workers |
| REQ-PRIV-05 metrics opt-out | Met: manifest meta-data `android.webkit.WebView.MetricsOptOut=true` | CI (`ManifestPrivacyAuditTest`) | Runtime check that the flag takes effect |
| REQ-PERM-01 per-site permissions | Partially implemented. `PermissionPolicy` grants only with a stored ALLOW, a known origin, and the Android runtime permission. `SitePermissionStore` exists. `onPermissionRequest` maps WebView resources to capabilities. **No prompt UI and no store writer yet, so every request is still denied.** Camera, microphone and location are not declared in the manifest, so they cannot be granted | CI (`SitePermissionDecisionTest`, `WebPermissionsTest`) | Prompt UI, persistence of choices, and a decision on adding runtime permissions (see below) |
| REQ-UPL-02 WebP | Implemented: WebP sanitizer removes EXIF and XMP chunks and clears their VP8X flags. PDF, DOCX, MP3 and MP4 remain unsupported and are refused | CI (`WebpSanitizerTest`) | Device test with real camera WebP files |

**Decision needed from the user.** Camera, microphone and location need Android runtime permissions. Declaring them would break `ManifestPrivacyAuditTest`, which forbids them and which the project uses as a privacy check. I have not weakened that test. Adding these permissions is a privacy policy change and needs your approval.

**Not done.** UI redesign against the current screenshots, the uBO post-readiness busy period, PDF/DOCX/MP3/MP4 upload sanitization, the WebKit upgrade beyond 1.13.0, and the device-level acceptance tests listed above.
