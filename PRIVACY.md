# Privacy policy & behaviour

This document distinguishes **verified** behaviour (readable in the shipped code / covered by a named test) from **intended** behaviour (designed, not yet proven on hardware in every environment). Where they differ, the document says so. See also [docs/NETWORK_AUDIT.md](docs/NETWORK_AUDIT.md) for the connection inventory and audit procedure.

## Telemetry policy

- **No analytics, no advertising SDKs, no crash-reporting SDKs, no trackers of any kind are linked.** The dependency list in [ARCHITECTURE.md](ARCHITECTURE.md#dependency-policy) is complete; there is no network client in the app except the user-triggered filter-list fetcher.
- No accounts, no registration, no cloud sync, no background workers/services (`WorkManager` is not used; there is no `Service` in the manifest).
- The app itself originates network traffic only for: (1) filter lists **you** add/update in the privacy dashboard, (2) pages and subresources loaded in WebView, (3) whatever your chosen search engine receives when you search, (4) WebView's own Safe Browsing checks (below).
- **Verified:** `ManifestPrivacyAuditTest` (unit test) asserts the manifest requests only `INTERNET` and forbids backup/cleartext; the merged manifest is the source of truth.
- **Not claimed:** "zero network telemetry" as an absolute about the *WebView provider* — that component is Google's/system's code, not ours. Its known behaviours are listed below, not vouched for.

## Network behaviour

| Initiator | Destination | Purpose | Sending browsing data? | Optional? |
|---|---|---|---|---|
| WebView (Safe Browsing, if enabled) | Google Safe Browsing service | URL reputation checks | **Yes** — URLs (in hashed-prefix form per the Safe Browsing protocol) leave the device | **Yes** — Settings toggle, on by default because it is a security feature; turn off for zero Safe Browsing traffic |
| WebView page loads | Website origin | Rendering the page you asked for | The page URL, Referer per web norms, IP, UA | No (that is browsing) |
| User search | DuckDuckGo (default) or chosen engine | Search query | The query text you typed | Engine choice is yours |
| Filter-list fetch | URL **you** entered/confirmed | Downloading rules | Only that fetch (UA `LWMadeBrowser/0.1 (filter-list fetch)`, no identifiers) | Only on your tap |
| Android OS / Play services | Various system endpoints | WebView updates, captive portal, etc. | Platform-controlled, outside this app | No (OS-level) |

Cleartext: the *app's own* sockets are HTTPS-only (`network_security_config.xml`, `usesCleartextTraffic=false`). Pages loaded over http remain possible because the user navigated there; mixed content on HTTPS pages is blocked (`MIXED_CONTENT_NEVER_ALLOW`).

## Data collection

The app collects **no data off-device**. Locally stored, all in app-private storage (`allowBackup=false`, data-extraction rules exclude everything from cloud backup/device transfer):

| Data | Store | Notes |
|---|---|---|
| Bookmarks | SQLite `bookmarks` | User-created only |
| History | SQLite `history` | Normal tabs only; capped at 10,000 rows (oldest trimmed) |
| Download metadata | SQLite `downloads` | Files themselves are in public Downloads via DownloadManager |
| Settings | DataStore preferences file | Includes restorable normal-tab URLs (never private) |
| Filter lists | `files/filter-lists/` | Only lists you added/imported |
| Extension packages + storage | `files/extensions/<id>/` | Per-extension isolated `storage.json` |
| Cookies/cache/DOM storage | WebView profile (system-managed) | Cleared via "Clear browsing data" |

Clearing: History screen (single entries or all), privacy dashboard → Clear browsing data (history / cookies & cache / download records+files), downloads screen (per-file remove). Bookmarks and settings survive those flows by design and are removable individually.

## Private browsing

Private-tab visits are not written to history, not bookmarked automatically, and their URLs are never persisted for restore. **Limits (verified by code inspection, stated honestly):** WebView has one profile — cookies, cache and DOM storage are shared with normal tabs, and a private tab's pages can still write first-party storage that outlives the tab. Closing a private tab destroys its WebView but does not wipe the shared profile. Treat private tabs as "not recorded in history", **not** as engine-level isolation. See ENCRYPTION note in SECURITY.md.

## WebView limitations (summary)

Full detail: [docs/WEBVIEW_LIMITATIONS.md](docs/WEBVIEW_LIMITATIONS.md). Blocking via `shouldInterceptRequest` misses service-worker, cached, native and (build-dependent) WebSocket traffic; cosmetic rules are not applied; request types are inferred. No coverage percentage is claimed anywhere.

## Safe Browsing configuration

On by default (security feature; disabling removes a real protection). Implemented with the API-26+ `WebView.setSafeBrowsingEnabled` toggle in `WebViewConfigurator`. What it sends is governed by Google's Safe Browsing protocol and the installed WebView provider — this app cannot audit Google's binary; the toggle exists precisely so users who distrust that trade-off can opt out. Verified: the toggle is wired to settings and applied to every WebView (`WebViewConfiguratorTest` covers the surrounding baseline on-device).

## Fingerprinting defenses

Implemented **only** where WebView exposes a supported API. No JavaScript is injected into pages, and nothing is randomised per-load (randomisation would increase uniqueness). The in-app dashboard mirrors this table (`FingerprintPolicy`).

| Surface | Status | Detail |
|---|---|---|
| Third-party cookies | **Supported** | Blocked by default (`CookieManager.setAcceptThirdPartyCookies(false)`), toggleable |
| Site permissions (geo/camera/mic/notifications/…) | **Supported** | Denied by default (`PermissionPolicy`); geolocation setting also off under fingerprint protection |
| Canvas / WebGL / AudioContext readout | **Unsupported** | No WebView API exists; Brave's Chromium farbling cannot be ported. Sites can still fingerprint these. |
| Screen size, DPR, hardwareConcurrency, deviceMemory, fonts | **Unsupported** | Renderer reports real device values; no override API |
| User-Agent | **Partial** | Default WebView UA kept (contains device model + WebView version). Not spoofed by default because UA lies break sites and fingerprint worse |
| Timezone / locale | **Unsupported** | OS values, no WebView override |
| WebRTC local IPs | **Partial/Unsupported** | Depends on WebView build; no toggle exposed. Assume exposed unless your build documents mDNS obfuscation |

You can measure your exposure with EFF Cover Your Tracks or amiunique.org in a tab. Expect this browser to look like a typical Android WebView client on the unsupported rows — that is the honest state of the platform, and the dashboard says so in-app.

## Third-party dependencies

| Dependency | Role | Network/data behaviour |
|---|---|---|
| Android System WebView provider | Rendering | See table above; system component, updateable independently |
| AndroidX (core, activity, lifecycle, datastore, compose, documentfile) | Platform/UI | No telemetry in these libraries; DataStore is local file IO |
| Kotlin stdlib / coroutines | Language/runtime | None |
| Rust `jni`, `regex` crates | Filter engine | None (pure computation) |
| Rust `adblock` (adblock-rust) | **Not bundled** in 0.1.0 — see ADR-0002 | — |
| Search engines / filter-list hosts | **User-selected** at runtime | Per table above |

Filter lists themselves (EasyList etc.) are community data fetched from their public URLs only on your action; their content is rules text, treated as untrusted input by the parser (see SECURITY.md).

## Known privacy limitations

1. **WebView is a black box relative to this app.** The provider binary can include its own metrics configurations governed by device/provider settings. We disable what the API exposes (Safe Browsing toggle) and document the rest; we do not claim to control what we cannot call.
2. **Registrable-domain (eTLD+1) logic is simplified** (small built-in suffix list, mirrored in Kotlin and Rust). Third-party classification can be wrong for exotic suffixes; cosmetic impact only (a rule may apply/not-apply at the margins).
3. **No per-site permission memory yet** — because prompts are denied outright, there is nothing to remember. Sites requiring camera/mic/geo will not work; that is intentional in 0.1.0.
4. **Private tabs are history-private, not profile-isolated** (see above).
5. **Request-type inference is heuristic** (headers/extension). `$script`-only rules can miss or over-match at the edges.
6. **First-party tracking is out of scope for any network blocker**: if a site you visit phones home to itself, blocking it would break the site. Exceptions (`@@`) in lists you choose govern this trade-off.

## Verification status

- Executed in the authoring environment: the Python mirror of the Rust matcher (51/51 vectors, `tools/verify_filter_logic.py`) and static audits (manifest permission test logic, source inspection). Rust `cargo test`, Gradle unit tests and instrumented tests are **written and CI-wired but were not executable in the toolchain-less authoring sandbox**; run them per [docs/TESTING.md](docs/TESTING.md) before quoting results. Nothing in this document claims a test passed that did not run.
