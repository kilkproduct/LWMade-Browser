# Security policy & architecture

## Reporting vulnerabilities

Report privately to the maintainers (repository security advisories / private contact listed on the project page) — do not open a public issue for exploitable flaws. Include: affected version/commit, component (WebView config, Rust engine/JNI, extensions, downloads, storage), reproduction steps, and impact. Expect acknowledgement within a week; fixes land before public disclosure where possible.

Out of scope for reports: vulnerabilities in the Android System WebView provider itself (report via Google's VRP / your OEM), in Android OS, or in third-party filter lists' content (report to the list maintainers).

## Threat model

Assets: browsing history/bookmarks (sensitive), cookies/session tokens in the WebView profile, downloaded files, extension storage, device integrity (no code execution from web content beyond the WebView sandbox), user privacy (no exfiltration channels).

Adversaries considered:
1. **Malicious/pervasive websites** — drive-by exploitation, malicious downloads, permission phishing, SSL interception, fingerprinting.
2. **Malicious filter lists** — parser attack surface in Rust; hostile rules trying to crash or over-block.
3. **Malicious extensions** — code the user installed but that overreaches (storage escape, prompt injection into pages beyond its permissions).
4. **Network attackers** — cleartext downgrade, MITM on filter-list downloads.
5. **Local device attacker** — assumed to already own the unlocked device profile; mitigations here are backup exclusion and app-private storage, not encryption-at-rest (Android file-based encryption covers the rest).

Non-goals: defending against a compromised WebView provider or OS kernel; anonymity vs network observers (use Tor/VPN — this browser is not an anonymity tool).

## WebView security configuration

Applied to every WebView by `WebViewConfigurator` (single choke point; verified on-device by `WebViewConfiguratorTest`):

- `allowFileAccess=false`, `allowContentAccess=false`, `allowFileAccessFromFileURLs=false`, `allowUniversalAccessFromFileURLs=false`
- **JavaScript interfaces**: `addJavascriptInterface` is used exactly once, by the extension host (`ExtensionRuntime`), on the bundled uBO background WebView (synthetic origin `https://lwmade.ubo`, serving only the extension's own files). The background WebView is confined to that origin: navigation to any other URL is cancelled, and every other request (remote scripts, fetch, XHR, subframes) gets an empty 404 (`BackgroundPagePolicy`, unit-tested). Tab WebViews never receive a bridge and no extension script runs inside pages. A page-side nonce was rejected because page script can read it. `BridgeExposureAuditTest` fails the build if a second bridge attachment appears.
- `mixedContentMode=MIXED_CONTENT_NEVER_ALLOW`
- `javaScriptCanOpenWindowsAutomatically=false`, multiple windows unsupported
- `mediaPlaybackRequiresUserGesture=true`
- Geolocation setting off whenever fingerprint protection is on; permission prompts denied regardless (`PermissionPolicy`)
- Safe Browsing via `WebView.setSafeBrowsingEnabled` (default on, user toggle)
- Cache: default mode; no custom `WebViewDatabase` path juggling

Omnibox/navigation hardening (`UrlResolver`, `LwmadeWebViewClient`): `javascript:`, `file:`, `content:`, `data:`, `intent:`, `vbscript:` inputs are rejected/blocked; non-http(s) navigations are either handed to Android explicitly (tel/mailto/sms/intent/market/geo) or blocked. **SSL errors always cancel the load** (`onReceivedSslError → handler.cancel()`); there is no proceed-anyway path and no certificate-error memory.

## Permission handling

- App permissions: exactly one (`INTERNET`). Enforced by `ManifestPrivacyAuditTest`.
- Site permissions (WebChromeClient geolocation + `PermissionRequest` camera/mic/MIDI/protected-media/notifications): **denied by default, always**, via the single `PermissionPolicy.decide` choke point. No prompt UI exists in 0.1.0, so denial is also the only possible outcome — safe by construction. A future prompt must go through this policy object and per-origin storage; it must never auto-grant.
- Downloads: system DownloadManager writes to public Downloads (no app storage permission needed on modern Android). File names are sanitised (`DownloadHandler.sanitizeFileName`: separator/traversal/control-char stripping, length cap) so a hostile `Content-Disposition` cannot escape the target folder. Only http/https URLs are accepted.

## Extension security

- Install is an explicit user action (folder picker → copy → manifest validation). MV3 manifests and background-script extensions are **rejected with named errors** rather than installed half-working.
- Package validation: manifest size ≤ 512 KiB, total ≤ 25 MiB, canonical-path containment for every copied file.
- Permissions: displayed in the manager UI; host access is checked per page before content-script injection (`MatchPattern` + host-permission check). `chrome.tabs.query` withholds URL/title unless the `tabs` permission is present.
- Storage isolation: per-extension directory; keys reject separators/`..`; atomic writes; size caps.
- Content scripts run in the page's **main world** (WebView has no isolated world) — documented reduction vs Chrome. Only user-installed, enabled extensions, only on matched pages.
- Extensions receive **no JNI/native access** and no browser-internal APIs beyond the dispatcher.

## Rust engine / JNI security

- All engine inputs (URLs, filter-list text) are untrusted: parser is bounds-checked Rust (no `unsafe` outside `jni_bridge` handle conversions), regex rules that fail to compile are counted unsupported (no panic path), matcher recursion is replaced by an iterative greedy algorithm with star backtracking (no stack overflow on long URLs).
- Every JNI entry point is wrapped in `catch_unwind`; a Rust panic cannot unwind into the JVM. Null/zero handles return safe defaults.
- Kotlin serialises native calls on one lock; the raw handle is never exposed.
- The engine performs **no IO and no network**; persistence is via Kotlin-managed files (engine's length-prefixed format is re-validated on load).
- Filter-list downloads: HTTPS only (UI enforces), 12 MB cap, 15s/30s timeouts, content treated purely as text rules.

## Storage security

- App-private directories; `allowBackup=false` plus `data_extraction_rules.xml`/`backup_rules.xml` excluding all domains from cloud backup and device transfer.
- SQLite access is parameterised (no string-built SQL with user data; LIKE searches escape `%`/`_`).
- No sensitive data is logged. Console messages from web pages are dropped; the bundled extension's background page console is consumed host-side for boot diagnostics only.

## Known security limitations

1. **WebView sandbox is the boundary.** Renderer exploitation is mitigated by keeping the provider updated (system responsibility) — this app cannot patch Chromium.
2. **Main-world content scripts** (see above): a page can detect/observe extension DOM effects. Extensions are trusted code by definition here.
3. **No certificate pinning** for page loads (browsers must not pin arbitrary sites); pinning applies only conceptually to the app's own fetches, which are HTTPS + platform validation.
4. **Downloaded files** land in public Downloads where other apps may read them (Android scoped-storage rules apply); the browser does not sandbox downloaded content.
5. **Filter-list parse statistics** (cosmetic/unsupported counts) exist because rules are excluded, not approximated — a list claiming full uBO-syntax support will not fully apply here. Documented in WEBVIEW_LIMITATIONS.md.

## Release hygiene

- Release builds: R8 minification + resource shrinking; `proguard-rules.pro` keeps only the JNI class shape. Native `.so` files are built from `rust-core/` by the documented `cargo-ndk` flow (CI builds them for arm64-v8a/armeabi-v7a/x86_64).
- No signing keys, tokens or endpoints are committed. `local.properties` (SDK path) is git-ignored.
