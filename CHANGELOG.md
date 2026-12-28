# Changelog

All notable changes to LWMade Browser are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow SemVer.

## [Unreleased]

## [0.1.0] — 2026-12-27 — foundation milestone

### Added
- Android app (`:app`, `:ui`) in Kotlin + Jetpack Compose + Material 3: single-activity browser with omnibox, back/forward, reload/stop, tab switcher, bookmarks, history, downloads, settings, privacy dashboard, extension manager, about screen.
- Multi-tab browsing (normal + private) with `TabManager` lifecycle and URL-based restore of normal tabs.
- Rust filter engine (`rust-core/`): EasyList network-rule parsing (anchors, wildcards, separators, `$domain`, `$third-party`, resource types, `$match-case`, exceptions, regex rules, hosts syntax), request classification, statistics, length-prefixed on-disk persistence, JNI bridge.
- Ad/tracker blocking in `LwmadeWebViewClient.shouldInterceptRequest` with blocked-request reporting to the privacy dashboard; explicit "engine unavailable" state when the native library is absent.
- User-managed filter lists: add by URL (user-confirmed, HTTPS-only, size-capped), import from file, enable/disable, remove, manual update; stored in app-private files.
- Local storage: SQLite bookmarks/history/download metadata, DataStore settings, file-backed filter lists and extension packages. `allowBackup=false` + data-extraction rules.
- Downloads via system DownloadManager with filename sanitisation and status refresh.
- Secure WebView baseline: no JS bridges, file/content access off, mixed content blocked, Safe Browsing toggle, third-party-cookie blocking, SSL errors always cancel the load, site permissions denied by default.
- Manifest V2 compatibility layer (`:extensions`): manifest parser/validator (MV3 rejected explicitly), capability matrix with loud errors for unsupported APIs, isolated `chrome.storage.local`, permission checks, declarative content-script injection (main-world, documented), lifecycle manager with size/path validation.
- Documentation set: README, ARCHITECTURE, PRIVACY, SECURITY, EXTENSIONS, BUILDING, CONTRIBUTING, plus `docs/WEBVIEW_LIMITATIONS.md`, `docs/NETWORK_AUDIT.md`, `docs/TESTING.md` and ADRs 0001–0005.
- Automated tests: Rust unit/integration tests, Kotlin JVM unit tests (URL utils, omnibox, tabs, inference, download sanitisation, manifest parsing, match patterns, extension storage/API, manifest privacy audit), instrumented tests (database, WebView configuration, JNI engine, startup smoke).
- CI workflow (`.github/workflows/ci.yml`): Rust tests, JVM unit tests, debug assembly, optional Android Rust build.
- `tools/verify_filter_logic.py`: Python mirror of the filter algorithm + shared test vectors for environments without a Rust toolchain (explicitly *not* a substitute for `cargo test`; see docs/TESTING.md).

### Known limitations (documented, not hidden)
- Cosmetic (`##`) rules counted but not applied; request types inferred approximately; service-worker/cached/native traffic not interceptable via WebView. See docs/WEBVIEW_LIMITATIONS.md.
- Anti-fingerprinting limited to supported WebView APIs; canvas/WebGL/screen signals reported unsupported.
- Extensions are a capability-based MV2 subset; no background runtime, no `chrome.webRequest`, no isolated world.
- `adblock-rust` evaluated (ADR-0002) but not yet integrated; the built-in engine shares its API shape for a drop-in swap later.
