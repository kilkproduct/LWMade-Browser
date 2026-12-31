<div align="center">
  
## LWMade Browser

A **lightweight Android Browser** that is designed for privacy and low resource usage.
<p></p>
</div>

---

## Overview

LWMade Browser is an Android browser that focuses on keeping things lightweight while retaining privacy and security.

This app contains no added analytics or telemetry tracking, no accounts and no cloud sync.

---

## Features

**Ad and tracker blocking**
- Add your own filter lists to block unwanted requests.
  
**Private browsing**
- Browse without adding visits to your browsing history.

**Bookmarks**
- Save and manage your favorite websites.

**Search Engines**
- Choose between DuckDuckGo, Google, Bing, Brave Search, Startpage and Mojeek.

**Extensions**
- Experimental support for Manifest V2 extensions.

**Ad and Tracker Blocking**
- Blocks ads and trackers using built-in privacy features.

---

## Limitations

**Some limits come from Android System WebView itself. [docs/WEBVIEW_LIMITATIONS.md](docs/WEBVIEW_LIMITATIONS.md)**

- Blocking runs inside WebView's request callback. Requests from service workers, cached resources and code outside WebView pass by it, and WebSocket blocking depends on the WebView build.
- Cosmetic rules (the `##` hide rules) are counted during parsing and then ignored. WebView offers no supported way to inject stylesheets, and this app does not use JavaScript injection as a workaround.
- WebView does not report what kind of resource a request is for, so the app infers the type from headers and the URL. Rules limited to one type, such as `$script`, therefore match approximately.
- Fingerprint defenses are on by default. They cover cookies, site permissions and geolocation, and add partial, JavaScript-level protection for canvas, WebGL, audio and font-measurement readouts, plus coarse CPU, memory and GPU strings. Screen size, pixel density, timezone and language stay visible to websites. The privacy dashboard labels each area as supported, partial or unsupported.
- Extensions get a subset of Manifest V2. Background pages, `chrome.webRequest` and isolated content-script worlds have no equivalent on WebView, and Manifest V3 files are refused at install time.
- Private tabs share one WebView profile. They stay out of history, bookmarks and tab restore, while cookies and cache are cleared on request rather than isolated per tab.

---

## License and credits

LWMade Browser is free software under the GNU General Public License version 3.0. See [LICENSE](LICENSE) for the full text. Third-party components, their licenses and credits are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The Rust engine's interface follows the shape of Brave's adblock-rust API. That library is licensed under the Mozilla Public License 2.0 and is not included in this release. The reasoning is recorded in [docs/adr/0002-adblock-rust-evaluation.md](docs/adr/0002-adblock-rust-evaluation.md).

---

