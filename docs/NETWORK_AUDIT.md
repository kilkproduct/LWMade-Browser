# Network audit procedure & inventory

Repeatable procedure for enumerating every network destination this browser can cause, separated into **browser-originated** vs **website-originated** traffic. Run it before release claims and after any dependency/WebView-config change.

## Inventory (0.1.0, from code inspection)

### Browser-originated (app code)

| # | Destination | Initiator | Purpose | Contains browsing info? | Optional / disable |
|---|---|---|---|---|---|
| B1 | Filter-list URL entered/confirmed by user | `BrowserViewModel.fetchText` | Download EasyList-format text (12 MB cap, HTTPS only enforced in UI) | No (fixed UA string, no identifiers) | Only on user tap; remove list to stop updates |
| B2 | — (nothing else) | — | No analytics, crash, ads, update-check, or sync endpoints exist in app code | — | — |

### WebView-originated (provider binary, toggled/configured by app)

| # | Destination | Initiator | Purpose | Contains browsing info? | Optional / disable |
|---|---|---|---|---|---|
| W1 | Google Safe Browsing service | WebView provider when `setSafeBrowsingEnabled(true)` | URL reputation lookup (hashed-prefix protocol) | **Yes** — visited URLs in hashed form | Settings → Safe Browsing (default ON as a security feature) |
| W2 | Website origins + subresource hosts | Page loads | Rendering requested pages | URL/Referer/UA/IP per web norms | Inherent to browsing; filter lists can block subresources |
| W3 | WebView component update channels | Android OS/Play | Provider delivery | Platform-controlled | OS-level, outside app control |

### User-selected third parties

| # | Destination | Trigger | Contains browsing info? |
|---|---|---|---|
| U1 | Search engine (DuckDuckGo default; or Bing/Google/Brave/Startpage/Mojeek) | Omnibox search | The query text |
| U2 | Sites/extensions the user intentionally opens/installs from | User action | Per that interaction |

## Audit procedure (device)

Prerequisites: debug build with the Rust engine (`./gradlew buildRustCore :app:assembleDebug`), a test device/emulator, `adb`.

1. **Static pass (no device):**
   - `./gradlew :app:testDebugUnitTest --tests "*ManifestPrivacyAuditTest*"` — asserts single `INTERNET` permission, no backup, no cleartext.
   - `grep -rn "addJavascriptInterface\|http://\|URL(" app ui browser privacy extensions storage` — every hit must be accounted for in the inventory above (fetchText + URL normalization only).
   - Review `gradle/libs.versions.toml` against ARCHITECTURE.md dependency policy; any new dep gets an inventory row.
2. **Dynamic pass (device, fresh install):**
   - `adb logcat -c`
   - Cold-start the app, sit on the default new-tab 60 s idle: expect **no** app-originated connections (W1 may occur only on navigation).
   - Navigate to a page with known tracker subresources (e.g. a page loading doubleclick.net) with EasyList added: confirm dashboard blocked counter increments and `adb logcat` shows no doubleclick fetch succeeding (blocked response is empty).
   - Toggle Safe Browsing off, navigate to a known test URL (e.g. `http://testsafebrowsing.appspot.com/s/phishing.html` is an http test the provider may flag): record behaviour both ways; note W1 presence/absence via a proxy capture (`mitmproxy` with a user CA is **not** reliable against WebView pinning — prefer `adb shell dumpsys connectivity` / `dumpsys netstats` deltas or the provider's own test pages).
   - Add a filter list from the dashboard; verify exactly one fetch to that host, then silence for 5 min (no periodic updates exist).
   - Search once; verify only the chosen engine host is contacted for the query.
   - Clear app data; verify on relaunch no prefetch of lists/search suggestions occurs (no suggestion prefetch is implemented at all).
3. **Record:** date, device, WebView provider version (About screen), build commit, toggles, observed destinations vs inventory deltas. File deltas as doc-update PRs in the same change.

## Findings log

| Date | Build | Environment | Result |
|---|---|---|---|
| 0.1.0 authoring | n/a (no device) | Code inspection + static audit test written | Inventory above derived from source; dynamic pass **not yet executed** — first device run should append its row here |
