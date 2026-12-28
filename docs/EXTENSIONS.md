# Extensions: Manifest V2 compatibility layer

Android System WebView has **no extension runtime**. This project therefore implements a capability-based MV2 compatibility layer: each `chrome.*` API is either really implemented on supported Android APIs, implemented with documented reductions, or returns a clear named error. **Full Chrome MV2 compatibility is not claimed** and must not be until conformance testing (below) supports it.

## Supported / partial / unsupported matrix

Mirrors `ExtensionCapabilities.matrix` in code and the in-app Extensions screen.

| API | Status | Behaviour |
|---|---|---|
| `chrome.storage.local` (get/set/remove/clear) | ✅ Supported | Per-extension isolated JSON file (`<ext>/storage/storage.json`), size-capped, atomic writes |
| `chrome.storage.sync` | ❌ Unsupported | Explicit error: no sync backend exists by design |
| `chrome.storage.session` | ❌ Unsupported | Explicit error |
| `chrome.runtime.getManifest` | ✅ Supported | Returns the parsed manifest subset as JSON |
| `chrome.runtime.sendMessage` / `onMessage` | ❌ Unsupported | No background runtime exists on WebView |
| `chrome.extension.getURL` | ⚠️ Partial | Returns the `extension://<id>/<path>` string; WebView cannot load it, navigation fails openly |
| `chrome.tabs.query` | ⚠️ Partial | Active tab only; URL/title withheld unless `tabs` permission held; no enumeration of other tabs |
| `chrome.tabs.create` / `tabs.update` | ❌ Unsupported | Extensions cannot create/navigate tabs |
| `chrome.webRequest` | ❌ Unsupported | WebView exposes no such hook. The browser's own filter engine is separate and not extension-controlled |
| `browser_action.default_popup` / `setPopup` | ⚠️ Partial | Popup HTML can render via a UI `PopupHost` (stub interface in 0.1.0 — no host wired, so calls currently fail explicitly with "No popup host available") |
| Declarative `content_scripts` | ⚠️ Partial | Injected via `evaluateJavascript` on matched pages with matching host permission; **main world** (no isolated world); `document_start` on page-start, `document_end`/`document_idle` on page-finish. `all_frames` is parsed but only the main frame is injected in 0.1.0 |
| `chrome.permissions.contains` | ✅ Supported | Query against installed manifest |
| `chrome.permissions.request` | ❌ Unsupported | Permissions are fixed at install time |
| Background scripts/page | ❌ Unsupported | Extensions declaring them are **rejected at install** with `BackgroundUnsupported` |
| `chrome.i18n`, `contextMenus`, `notifications`, others | ❌ Unsupported | Named errors |

Every dispatcher call is permission-checked and enablement-checked; unknown/disabled extensions and missing arguments produce `ApiResult.Error` values, never fake successes.

## Manifest parsing

`ManifestParser` accepts MV2 only:

- `manifest_version` must be `2` (3 → `UnsupportedManifestVersion(3)`, missing → version 0 error)
- `name`, `version` required (version charset restricted)
- `permissions`, `optional_permissions`, `content_scripts[]` (matches validated via `MatchPattern`, `run_at` restricted to the three standard values), `browser_action.default_popup`, `background.{scripts,page}` (parsed, then rejected), `description`, `icons`

Host permissions are patterns (`<all_urls>`, `*://*.example.com/*`, …) matched by `MatchPattern` (scheme/host/path with `*` wildcards; `<all_urls>` = http/https/ws/wss). Invalid patterns are rejected at parse time.

## Installation

1. Extensions screen → **Install from folder…** (SAF tree picker).
2. The tree is copied to a cache dir, then `ExtensionManager.install` validates:
   - `manifest.json` exists, ≤ 512 KiB, parses as MV2
   - no background scripts/page (rejected)
   - total package ≤ 25 MiB; every file's canonical path stays inside the destination (traversal/symlink-escape check)
3. Package is copied to `files/extensions/<uuid>/`; metadata (manifest JSON, enabled flag, install time) persists in `files/extensions/extensions.json`.

Nothing installs from the network in 0.1.0; there is no Web Store client and no sideload-from-URL path. That is deliberate: untrusted packages require the validation above plus an explicit user gesture.

## Permissions

Requested permissions are listed on the extension card before/after install. Enforcement points:

- Content-script injection requires URL match **and** host permission (`ExtensionManifest.hasHostAccess`).
- `chrome.tabs.query` redacts URL/title without `tabs`.
- `chrome.storage.*` is inherently per-extension (directory isolation); no cross-extension reads exist.
- Optional permissions are stored/displayed; granting them at runtime is unsupported.

## Lifecycle

Install → enabled by default → toggle enabled/disabled (disabled extensions: no injection, API calls error) → remove (files + isolated storage deleted). State persists across restarts (`extensions.json`).

## Extension development

Write a normal MV2 extension folder (no-zip needed): `manifest.json` with `manifest_version: 2`, no `background` (yet), content scripts with explicit `matches`, and host permissions for those matches. Use only Supported/Partial APIs above; feature-detect by handling the dispatcher's error returns. There is no `chrome.*` JavaScript shim injected into extension pages in 0.1.0 — extension *pages* (popups/background) are not a hosted environment yet, so the dispatcher is exercised by the manager/tests and future page hosting, not by page JS today. That gap is stated plainly rather than papered over with a fake shim.

## Compatibility testing

- JVM unit tests: `ManifestParserTest`, `MatchPatternTest`, `ExtensionStorageAndApiTest` (storage isolation, dispatcher supported/unsupported behaviour, install rejection of MV3/background, lifecycle).
- The matrix above must be updated in the same change as any `ExtensionCapabilities` edit; the in-app screen renders from the same source list.
- Future conformance work: a corpus of real-world MV2 extensions with per-API pass/fail tracking. Until that exists, treat "MV2 compatible" as "MV2-shaped, capability-documented", nothing more.
