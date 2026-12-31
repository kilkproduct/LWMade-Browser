# WebView limitations (blocking & fingerprinting)

Android System WebView is a renderer with a narrow control surface, not a Chromium fork. This document records exactly where that surface ends, so no coverage claim exceeds reality. The in-app privacy dashboard and PRIVACY.md summarise the same facts.

## Request interception (`shouldInterceptRequest`)

What we hook: `WebViewClient.shouldInterceptRequest(WebView, WebResourceRequest)` (API 21+; app minSdk 26). For http/https/ws/wss URLs we classify (Rust engine) and may substitute an empty response.

| Traffic kind | Intercepted? | Notes |
|---|---|---|
| Subresource loads (script/img/css/xhr/media) issued by the page | ✅ Yes (build-dependent completeness) | Shown as blocked in dashboard |
| Main-frame navigation | ⚠️ Partial | Returning a response yields a blank page; we still classify it (document-type rules/exceptions apply) |
| Redirect chains | ⚠️ Each hop re-enters interception | Intermediate redirect targets are classified independently; a blocked redirect target produces an empty response rather than a clean navigation abort |
| POST requests | ⚠️ Body not readable | URL/headers visible; body is never inspected or modified. Blocking a POST returns empty 200 — servers may misbehave; lists are the user's choice |
| Service-worker initiated requests | ❌ No | Service workers run outside the WebViewClient interception path on current providers; their fetches bypass us |
| Cached resources | ❌ No | If the provider serves from cache without a network request, interception may not fire. Hard to force-flush per request without breaking cache semantics |
| WebSockets | ⚠️ Build-dependent | Handshake is a network request and *may* pass interception on some provider versions; the socket stream itself never does. `$websocket` rules therefore match only where the handshake is visible |
| Native/other-app requests | ❌ No | Only this WebView's page loads are visible |
| `data:` / `blob:` / `about:` URLs | ❌ Not classified | Pass through by design (not network requests) |

**No percentage coverage is claimed.** Measure on your device with the dashboard counters + a test page (e.g. block `||doubleclick.net^` from EasyList and visit a page that loads it).

## Cosmetic filtering

Cosmetic support is **partial and not yet verified on a device**.

- uBO's domain-specific element-hiding selectors (`##`, `#@#` exceptions) are applied in the **main frame only**. The host replays uBO's own content-script bootstrap message to the background, and uBO applies the resulting CSS through `tabs.insertCSS`. The host injects it as a `<style>` element with a JSON-quoted body and a SHA-256 key, so repeated triggers replace the sheet instead of stacking copies.
- **Not applied:** generic (page-DOM-dependent) selectors, procedural filters, `#$#` style rules, scriptlets (`+js`), and iframe content. These need page-side scripts, and tab WebViews must not get a JavaScript bridge (see SECURITY.md).
- Because the sheet is inserted after load, hidden elements may flash briefly before the rule applies. Document-start injection would avoid that, but it requires a page-side script, so it is not used.
- Cosmetic counts shown in the dashboard are not yet wired to live hits and are not claimed as blocked content.

## Request-type fidelity

WebView does not report Chromium-style request types. `ResourceTypeInference` combines scheme, main-frame flag, `X-Requested-With`, `Accept`, and URL extension. Consequences: `$script`/`$image` rules are approximate (a script served as `text/plain` with no `.js` suffix and a generic Accept header classifies as OTHER and will not match a script-only rule). This is a known coverage gap, listed in PRIVACY.md.

## Anti-fingerprinting surface

Native defenses (see PRIVACY.md table): third-party cookie blocking, geolocation setting, permission denial. On top of that, a document-start script (`FingerprintShield`) does **readback-only** filtering when fingerprint defenses are on: canvas/WebGL/audio readout perturbation seeded per session and site, font-measurement offsets, coarse `hardwareConcurrency`/`deviceMemory`/`colorDepth` values, generic WebGL GPU strings, and removal of private-address WebRTC ICE candidates. This is JavaScript-level mitigation — detectable by a determined site and therefore reported **Partial**, never Supported; it does not falsify displayed values. **Unsupported** (no usable hook, or changing it would break pages): screen size and DPR, timezone/locale override, font allowlisting (kept default UA intentionally; relay-less WebRTC still exposes the public IP during calls). Any future defense must state its mechanism and honest status; claiming native-equivalent protection for JS wrappers is rejected by policy.

## File uploads

WebView calls `onShowFileChooser` for `<input type=file>`. This app answers it with a system picker that offers only JPEG and PNG (see PRIVACY.md, "File uploads"). Camera capture is not offered. Pages asking only for other types receive a refusal message. Drag-and-drop uploads are not part of this path and are not tested.

## Extensions on WebView

A limited extension runtime exists (see EXTENSIONS.md): the bundled uBO background page runs in a confined WebView. It has no `chrome.webRequest`, no isolated worlds, and no browser-action surfaces beyond a stub host interface. The capability layer is honest scaffolding, not emulation.

## What would change these limits

Compiling/forking Chromium or shipping a custom engine — explicitly out of scope for this project (spec §2/§17). Within WebView, remaining levers are what the code already uses, plus (future) adblock-rust for matching quality (ADR-0002), which does not change interception coverage — it improves rule fidelity where interception fires.
