# Privacy policy & behaviour

This document distinguishes **verified** behaviour (readable in the shipped code / covered by a named test) from **intended** behaviour (designed, not yet proven on hardware in every environment). Where they differ, the document says so. See also [NETWORK_AUDIT.md](NETWORK_AUDIT.md) for the connection inventory and audit procedure.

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

Clearing: History screen (single entries or all), privacy dashboard → Clear browsing data (history / cookies, site storage & cache / download records+files). "Site storage" covers the WebView cookie jar, localStorage, WebSQL and the HTTP cache. IndexedDB and service-worker registrations are not claimed to be cleared. Downloads screen (per-file remove). Bookmarks and settings survive those flows by design and are removable individually.

## Private browsing

Private-tab visits are not written to history, not bookmarked automatically, and their URLs are never persisted for restore. **Limits (verified by code inspection, stated honestly):** WebView has one profile — cookies, cache and DOM storage are shared with normal tabs, and a private tab's pages can still write first-party storage that outlives the tab. Closing a private tab destroys its WebView but does not wipe the shared profile. Treat private tabs as "not recorded in history", **not** as engine-level isolation. See ENCRYPTION note in SECURITY.md.

## WebView limitations (summary)

Full detail: [WEBVIEW_LIMITATIONS.md](WEBVIEW_LIMITATIONS.md). Blocking via `shouldInterceptRequest` misses service-worker, cached, native and (build-dependent) WebSocket traffic; cosmetic rules are not applied; request types are inferred. No coverage percentage is claimed anywhere.

## Safe Browsing configuration

On by default (security feature; disabling removes a real protection). Implemented with the API-26+ `WebView.setSafeBrowsingEnabled` toggle in `WebViewConfigurator`. What it sends is governed by Google's Safe Browsing protocol and the installed WebView provider — this app cannot audit Google's binary; the toggle exists precisely so users who distrust that trade-off can opt out. Verified: the toggle is wired to settings and applied to every WebView (`WebViewConfiguratorTest` covers the surrounding baseline on-device).

## File uploads (metadata removal)

When a site opens a file picker, the app offers **only JPEG and PNG images**. A page that asks only for other types (PDF, Office, video, audio, or anything else) gets no picker, so an unsanitized file cannot be uploaded through this path.

Each picked file is read, its format is detected from its bytes (the file name and MIME type are not trusted), and a copy is written with metadata removed:

- **JPEG**: EXIF (including GPS), XMP, comments and other application metadata segments are removed. Colour profile, JFIF and image data are kept byte for byte. Bytes after the end-of-image marker are removed.
- **PNG**: text chunks (`tEXt`, `zTXt`, `iTXt`), `eXIf` and `tIME` chunks are removed. Image chunks are kept unchanged.
- **Malformed or truncated files are refused** and not uploaded, with a message. They are never passed through unchanged.
- **Originals are not modified or deleted.** Sanitized copies live in the app cache and are served through a FileProvider limited to that folder. They are deleted before the next picker opens and at app start.
- Files over 25 MB are refused.

Not covered: WebP, PDF, DOCX, MP3, MP4 and any other format; camera capture; drag-and-drop (not part of this path and not tested); uploads a page creates in JavaScript (for example a canvas or a generated Blob). Those paths do not go through the picker and are not sanitized. The removal is verified by JVM unit tests on synthetic files; it has not yet been checked on a device with real camera photos.

## Fingerprinting defenses

Two layers: native settings where WebView exposes an API, and — when fingerprint defenses are on — a document-start script (`FingerprintShield`, androidx.webkit) that filters *readbacks* only (what a site can read out of canvas/WebGL/WebRTC), never the displayed rendering. Nothing is randomised per-load (that would increase uniqueness): canvas noise is seeded per app session, site and pixel position, so repeat visits to the same site read consistently within one app session. The seed changes after the app process restarts, so a site cannot link the same device across restarts. JS-level filtering is detectable by a determined site, so those rows are **Partial**, never **Supported**. The in-app dashboard mirrors this table (`FingerprintPolicy`).

| Surface | Status | Detail |
|---|---|---|
| Third-party cookies | **Supported** | Blocked by default (`CookieManager.setAcceptThirdPartyCookies(false)`), toggleable |
| Site permissions (geo/camera/mic/notifications/…) | **Supported** | Denied by default (`PermissionPolicy`); geolocation setting also off under fingerprint protection |
| Canvas & graphics (WebGL readback) | **Partial** (defenses on) | `getImageData`/`toDataURL`/`toBlob`/`readPixels` results are perturbed by a per-session, per-site ±1 per channel. Displayed pixels are untouched. WebGL unmasked vendor/renderer strings are replaced with generic `WebKit` values. Wrapped prototypes are detectable, hence Partial. **Unsupported** with defenses off. |
| Audio (AudioContext readback) | **Partial** (defenses on) | `AudioBuffer.getChannelData` non-silent samples get a ~1e-7 per-session, per-site offset (silence unchanged); `AnalyserNode.getFloatFrequencyData` gets a tiny per-session, per-site offset. Same wrapped-prototype limitation. **Unsupported** with defenses off. |
| Installed fonts | **Partial** (defenses on) | `measureText().width` gets a sub-0.001 px per-session, per-site offset, which breaks exact width matching. Other measurements still reveal the font list; WebView has no font allowlist. **Unsupported** with defenses off. |
| Hardware (hardwareConcurrency, deviceMemory, colorDepth) | **Partial** (defenses on) | `hardwareConcurrency` is bucketed down to a power of two, capped at 8; `deviceMemory` to a standard bucket; `colorDepth` capped at 24. Values already lower are unchanged. **Unsupported** with defenses off. |
| Screen size, DPR, pixelDepth | **Unsupported** | Left real: sites use them for layout and media queries, and changing them breaks pages |
| Session identity | **Supported** | Farbling key = per-app-process random key + registrable domain of the top-level page (third-party frames use the top site when readable). Private tabs use a second key. The key changes after an app restart and is never persisted. |
| User-Agent | **Partial** | Default WebView UA kept (contains device model + WebView version). Not spoofed by default because UA lies break sites and fingerprint worse |
| Timezone / locale | **Unsupported** | OS values, no WebView override |
| WebRTC local IPs | **Partial** | With defenses on, private-address (RFC1918/link-local/ULA) ICE candidates are filtered from `icecandidate` events, local SDP and `getStats()`. Public (srflx) and relay candidates pass, so during a call a site can still learn your public IP — no browser setting can prevent that without a relay. With defenses off, local addresses may be exposed depending on the WebView build. |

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

- Executed in the authoring environment: the Python mirror of the Rust matcher (51/51 vectors, `tools/verify_filter_logic.py`) and static audits (manifest permission test logic, source inspection). Rust `cargo test` and the Gradle JVM unit tests are **written and CI-wired, and passed in CI run 52253957983 (2026-12-28)**; instrumented tests still await a device run. See [TESTING.md](TESTING.md). Nothing in this document claims a test passed that did not run.
