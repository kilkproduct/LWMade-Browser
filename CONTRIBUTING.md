# Contributing

## Project structure

```
app/          Android application: MainActivity, AppGraph (manual DI), manifest, resources
ui/           Compose UI: BrowserApp routing, screens, BrowserViewModel
browser/      WebView pool/config/clients, TabManager, UrlResolver, DownloadHandler
privacy/      FilterEngine contract + Rust JNI impl, UrlUtils, fingerprint/permission policy
extensions/   MV2 capability layer: manifest parser, manager, storage, dispatcher, injector
storage/      SQLite (bookmarks/history/downloads), DataStore settings, filter-list files
rust-core/    Rust filter engine (parser, matcher, classification) + JNI bridge
docs/         ADRs and deep-dive docs (limitations, network audit, testing)
tools/        verify_filter_logic.py mirror harness (supplementary checks)
```

Read [ARCHITECTURE.md](ARCHITECTURE.md) first; ADRs in `docs/adr/` explain why things are the way they are. New architectural decisions get a new ADR — do not silently reverse an existing one.

## Coding conventions

- **Kotlin:** official style (`kotlin.code.style=official`), 4-space indent, `PascalCase` types, one responsibility per file. Prefer explicit types at module boundaries. No Android types in pure-logic files (`TabManager`, parsers, policies) so they stay JVM-testable.
- **Rust:** `cargo fmt` clean, edition 2021, std-first. `unsafe` only in `jni_bridge.rs` handle handling, each use commented. Panics must not cross JNI.
- **Errors:** never swallow important failures. UI surfaces them (snackbar/dashboard); native-unavailable is a first-class state, not an exception.
- **Dependencies:** adding one requires justification in ARCHITECTURE.md's dependency policy. Default answer is no (see ADR-0004/0005 for Room/Hilt/navigation rejections).
- **Strings:** user-facing text lives in composables for now (foundation milestone); keep sentences factual — no marketing claims about protection levels.

## The non-negotiables

From the project spec §17 — PRs violating these will be asked to change:

1. No fake features, fake test results, or fake privacy guarantees.
2. No telemetry/analytics/ads SDKs; no new permissions without updating PRIVACY.md + the manifest audit test.
3. No placeholder screens presented as finished; empty states must say what is actually true.
4. No claiming full MV2 compatibility or complete blocking coverage without tests that prove it.
5. Unsupported capabilities return explicit errors (extensions) or explicit UI state (engine unavailable).

## Pull request requirements

- Small, single-purpose PRs; link the issue/ADR.
- Build must be green: `./gradlew testDebugUnitTest :app:assembleDebug` and (for Rust changes) `cargo test --manifest-path rust-core/Cargo.toml`. If you could not run a suite, say so in the PR — never mark unrun tests as passing.
- New behaviour ⇒ new/updated tests in the same PR (Rust vectors for engine rules; JVM tests for pure Kotlin; instrumented tests where Android APIs are involved).
- Docs updated in the same PR when behaviour, capabilities, or limitations change (README/ARCHITECTURE/PRIVACY/SECURITY/EXTENSIONS/BUILDING as applicable). Capability-matrix changes touch code + EXTENSIONS.md + in-app data together.
- Record architectural decisions in `docs/adr/NNNN-title.md`.

## Testing requirements

- Engine/rule changes: extend `rust-core` tests **and** mirror new vectors in `tools/verify_filter_logic.py` (keep the two in sync; the mirror is supplementary, `cargo test` is authoritative).
- Policy/config changes: unit tests beside the policy (e.g. `PrivacyPoliciesTest` patterns).
- Android-framework behaviour (WebView settings, SQLite, JNI): instrumented tests under `src/androidTest` — clearly marked as requiring a device.
- Privacy-sensitive changes: extend the audits (manifest test, NETWORK_AUDIT.md inventory).

## Development workflow

1. `git checkout -b <topic>` from the default branch.
2. Reproduce/observe first (write the failing test where feasible — red → green).
3. Implement minimally; run the relevant suites; update docs/ADR.
4. Open the PR with: what changed, how it was verified (exact commands + environment), known limitations touched.

## Reporting issues

Bugs: steps, expected vs actual, device/WebView version (About screen), relevant logcat (redact URLs if sensitive). Security issues: follow [SECURITY.md](SECURITY.md) — private reporting only.
