# Extensions

LWMade Browser runs two distinct extension paths. They share the same
install storage and manager, but not the same runtime:

1. **Bundled uBlock Origin** — pre-installed, runs in a real background-page
   host (below). This is the extension the app ships and the one the
   Extensions screen toggles.
2. **User-installed extensions** — installed from a local folder, served by
   the older capability dispatcher (content scripts + `storage.local`
   only). Extensions that declare a background page/scripts are still
   rejected at install on this path.

## Bundled uBlock Origin

- **Version**: uBlock Origin 1.57.2 (GPL-3.0), assembled into
  `app/src/main/assets/ubo/ublock-origin-1.57.2.zip` with upstream's own
  `tools/make-chromium.sh` steps and filter-list assets from
  `github.com/uBlockOrigin/uAssets`. Upstream's `LICENSE.txt` ships inside
  the package. To upgrade: replace the zip, bump `BundledExtension.VERSION`
  and `ASSET_PATH`.
- **Install**: extracted on first launch to
  `files/extensions/ublock-origin/` with zip-slip/size guards. The
  extension's `storage/` directory (its settings) survives package
  replacement and app updates; reinstall only happens when the bundled
  install stamp changes. If the user removes it in the Extensions screen,
  a tombstone prevents silent reinstallation. At install, `assets.json`
  is rewritten so lists that ship locally are fetched only from the
  package (upstream CDN/remote URLs would be mixed-content/CORS-blocked
  on the synthetic https origin and stall boot); missing `!#include`
  fragments get empty placeholders so their including lists still load.
- **Runtime**: the background page (`background.html`) runs in a hidden
  dedicated WebView served from `https://lwmade.ubo/` (files read from the
  installed package). A shim injected at document-start provides the
  callback-style `chrome.*` surface; calls cross the `__lwmadeHost`
  Android bridge, and host events are pushed back via `evaluateJavascript`.
  **Tab WebViews get no bridge and no content scripts.** A bridge there is
  reachable by every page, so content-script injection was removed. This
  also means user-installed extensions' `content_scripts` are **not
  injected** in this release. Domain-specific uBO cosmetic filtering is
  driven from the host instead (see WEBVIEW_LIMITATIONS.md).
- **Request blocking**: the browser's interception path asks the runtime
  for a verdict after the built-in Rust engine allows a request. Verdicts
  come from uBO's own `webRequest.onBeforeRequest` listeners (with their
  URL/type filters) and are memoized in a bounded cache. While uBO boots,
  its own suspend semantics are mirrored (subresources held, main frames
  allowed); if the background page never comes up the host fails open
  after a startup window rather than breaking browsing. Extension blocks
  are counted separately in Settings/Privacy statistics — never merged
  into the ads/trackers categories, which come only from classified
  filter lists in the Rust engine.
- **Storage**: `chrome.storage.local` is backed by
  `storage/chrome-storage.json` inside the extension directory (atomic
  writes). A value whose serialized JSON exceeds 64K characters (uBO's
  compiled filter caches are 1–2 MB each) is written to its own file,
  `storage/blobs/<sha256(key)>.json`, and the main file keeps a marker.
  Reads, snapshots, byte counts, and change sets return the real value.
  Blob files are deleted only after the main file no longer refers to
  them, and clearing storage deletes them all. Only values above a
  32 MB sanity cap are skipped. Before this change, values over 1 MB
  were dropped, so uBO recompiled its lists on every cold start.
  `storage.sync`, `storage.managed`, and `storage.session` are
  deliberately absent — uBO feature-detects them and runs local-only.
  Verified: `ExtensionJsonStorageTest` (JVM, run in CI). Whether
  persisted caches shorten the busy period after the first boot has not
  been measured on a device.
- **Post-readiness busy period (open)**: after `background ready`, the
  background page can take several seconds to answer verdict requests.
  Evaluations that take longer than 500 ms fail open (allowed) and are
  not cached. The emulator test retries the canonical-key block check
  for this reason. The root cause of the busy period is not yet
  identified.

### Supported in the bundled runtime

| API | Behaviour |
|---|---|
| `chrome.storage.local` (get/set/remove/clear/getBytesInUse, onChanged) | ✅ Real, persisted |
| `chrome.alarms` (create/get/getAll/clear/clearAll/onAlarm) | ✅ Real, persisted definitions, coroutine-scheduled |
| `chrome.tabs` (get/query/create/update/remove/reload/sendMessage/executeScript/insertCSS/removeCSS/connect, events) | ✅ Real against the browser's tab model. `executeScript`/`insertCSS` are main-frame only (`frameId != 0` returns empty/error honestly) |
| `chrome.windows` | ⚠️ Single window (id 1); `create` opens a browser tab |
| `chrome.webNavigation` (onCommitted/onCompleted/onDOMContentLoaded/onCreatedNavigationTarget never fires, getFrame/getAllFrames) | ⚠️ Main-frame events from page callbacks; frame info for frame 0 only |
| `chrome.webRequest` onBeforeRequest | ✅ Blocking decisions from uBO's listeners, URL/type filters honoured in the shim |
| `chrome.webRequest` onCompleted/onErrorOccurred | ⚠️ Listener registration accepted; completion events are main-frame only (subresource lifecycle is not observable in WebView). onHeadersReceived/onBeforeRedirect are accepted but never fired (response headers/redirects can't be modified from `shouldInterceptRequest`) |
| `chrome.webRequest.filterResponseData` | ❌ Absent — uBO feature-detects it (`canFilterResponseData`) and disables response-body filtering. HTML/text filtering is therefore off; network + cosmetic + scriptlet filtering still work |
| `chrome.runtime` (getManifest/getURL/getMessage/reload/connect/messaging ports) | ✅ Real; ports routed between background and content contexts |
| `chrome.i18n` | ✅ English messages from the bundled `_locales/en` |
| `chrome.browserAction` | ⚠️ Badge/icon/title calls recorded; no toolbar surface shows them and `onClicked` never fires (no popup host — see below) |
| `chrome.contextMenus` | ⚠️ Model maintained; no UI surface to click items in this release |
| `chrome.privacy` (networkPredictionEnabled, webRTCIPHandlingPolicy, hyperlinkAuditingEnabled) | ⚠️ Values stored and read back; only some map to WebView settings |
| `chrome.commands` | ⚠️ Event exists (uBO requires it to load) but no keyboard shortcuts are surfaced, so it never fires |
| Declarative `content_scripts` | ✅ document-start (or page-start fallback), main world (no isolated world exists in WebView), all frames via document-start registration where supported |

### Not hosted (honest gaps)

- **Popup and dashboard/options pages are not hosted.** The browser-action
  button has no surface in this release, so `popup-fenix.html`,
  `dashboard.html`, and the logger/incpector UIs are unreachable. Network
  blocking, cosmetic filtering, scriptlets, and settings persistence —
  the parts that run without those pages — work. This is a limitation of
  the current UI, not a broken promise: nothing pretends a popup exists.
- **No network from the background page.** The background WebView may load only its own `https://lwmade.ubo` files. Remote fetches, XHR, and subframes from it get an empty 404. Because of this, uBO's own remote list updates cannot run; uBO runs only with the lists packaged in its own bundle. The app's separate list manager feeds the native engine, not uBO. The rule is `BackgroundPagePolicy`.
- **Subframe scriptlet/CSS injection** beyond the main frame depends on
  WebView build support for document-start scripts in all frames;
  otherwise main-frame only.
- **Cosmetic filtering timing**: the host triggers cosmetic CSS on
  `onPageFinished`, so element hiding lands after load and may flash.
  Scriptlets and generic cosmetic filters are not applied (see
  WEBVIEW_LIMITATIONS.md). The cosmetic path has not been verified on a
  device.

## User-installed extensions (legacy dispatcher)

Extensions installed from a folder are validated (`ExtensionManager`):
MV2 only, manifest ≤ 512 KiB, package ≤ 25 MiB, canonical-path traversal
checks, and **background page/scripts are rejected** with
`BackgroundUnsupported` — only the bundled extension runs its background
page. For accepted extensions the dispatcher implements:

| API | Status | Behaviour |
|---|---|---|
| `chrome.storage.local` (get/set/remove/clear) | ✅ Supported | Per-extension isolated JSON file, size-capped, atomic writes |
| `chrome.storage.sync` / `session` | ❌ Unsupported | Explicit error |
| `chrome.runtime.getManifest` | ✅ Supported | Parsed manifest subset as JSON |
| `chrome.runtime.sendMessage` / `onMessage` | ❌ Unsupported | No page-hosted background on this path |
| `chrome.tabs.query` | ⚠️ Partial | Active tab only; URL/title withheld unless `tabs` permission held |
| `chrome.tabs.create` / `tabs.update` | ❌ Unsupported | Extensions cannot create/navigate tabs |
| `chrome.webRequest` | ❌ Unsupported | The Rust engine and the bundled uBO runtime are the blocking paths; folder extensions get neither |
| `browser_action.default_popup` | ⚠️ Partial | Parsed; no popup host is wired, so rendering fails explicitly |
| Declarative `content_scripts` | ⚠️ Partial | Injected via `evaluateJavascript` on matched pages with matching host permission; **main world**; `document_start` on page-start, `document_end`/`idle` on page-finish; main frame only |
| `chrome.permissions.contains` | ✅ Supported | Queries the installed manifest |
| `chrome.permissions.request` | ❌ Unsupported | Fixed at install time |
| Background scripts/page | ❌ Rejected at install | See above |
| `chrome.i18n`, `contextMenus`, `notifications`, others | ❌ Named errors | |

Every dispatcher call is permission-checked and enablement-checked;
unknown/disabled extensions produce `ApiResult.Error` values, never fake
successes.

## Manifest parsing

`ManifestParser` accepts MV2 only: `manifest_version` must be `2`;
`name`/`version` required; `permissions`, `optional_permissions`,
`content_scripts[]` (patterns validated via `MatchPattern`, `run_at`
restricted to the three standard values), `browser_action.default_popup`,
`background.{scripts,page}` (parsed; rejected on the folder path, allowed
for the bundled package), `description`, `icons`. Host permissions are
match patterns (`<all_urls>`, `*://*.example.com/*`, …) matched by
`MatchPattern`; invalid patterns are rejected at parse time.

## Installation & lifecycle

1. Extensions screen → **Install from folder…** (SAF tree picker) for
   user extensions; uBlock Origin needs no action.
2. Validation: manifest exists/parses, package-size and path-safety
   preflight over the whole tree, background rejection (folder path).
3. Files land in `files/extensions/<id>/`; metadata persists in
   `files/extensions/extensions.json`. Install → enabled by default →
   toggle (the bundled runtime starts/stops with the toggle) → remove
   (files + isolated storage deleted).

Nothing installs from the network; there is no Web Store client and no
sideload-from-URL path. That is deliberate: untrusted packages require
the validation above plus an explicit user gesture.

## Compatibility testing

- JVM unit tests: `ManifestParserTest`, `MatchPatternTest`,
  `ExtensionStorageAndApiTest` (storage isolation, dispatcher behaviour,
  install rejection of MV3/background, lifecycle),
  `ChromeStorageAreaTest` (bundled-runtime storage semantics).
- Instrumented: `UboRuntimeInstrumentedTest` boots the bundled runtime on
  the API 35 emulator and asserts real verdicts (blocks
  `pagead2.googlesyndication.com` and `google-analytics.com` from the
  bundled lists, allows first-party scripts, fails open when disabled).
- When a capability changes, update this document in the same change.
  Treat "MV2 compatible" as "MV2-shaped, capability-documented" until a
  broader conformance corpus exists.
