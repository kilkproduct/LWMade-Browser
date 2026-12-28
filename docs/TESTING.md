# Testing

## Suites

| Suite | Location | Run command | Needs |
|---|---|---|---|
| Rust unit tests | `rust-core/src/**` `#[cfg(test)]` | `cargo test --manifest-path rust-core/Cargo.toml` | Rust toolchain |
| Rust integration tests | `rust-core/tests/filter_engine_tests.rs` | (same `cargo test`) | Rust toolchain |
| Kotlin JVM unit tests | `*/src/test/**` per module | `./gradlew testDebugUnitTest` | JDK 17 + Android SDK |
| Instrumented tests | `*/src/androidTest/**` | `./gradlew connectedAndroidTest` | device/emulator (+ WebView provider) |
| Privacy audits | `ManifestPrivacyAuditTest`, dashboard/policy tests | part of unit tests | — |
| Mirror harness | `tools/verify_filter_logic.py` | `python3 tools/verify_filter_logic.py` | Python ≥3.11 |

## Coverage map (spec §13)

- **Rust:** filter parsing (options, exceptions, cosmetic/unsupported counting, hosts syntax, regex incl. look-around rejection), domain/URL matching (anchors, wildcards, separators), third-party + domain-option classification, resource types, invalid input, stats, persistence round-trip. Authoritative: `cargo test`.
- **Android (JVM logic):** omnibox resolution incl. dangerous-scheme rejection, tab lifecycle/selection/restore filtering, request-type inference, download filename sanitisation, URL utils parity with Rust vectors, permission/fingerprint policy honesty, settings defaults, manifest privacy audit.
- **Android (instrumented):** SQLite round-trips (bookmarks/history trim/downloads incl. manager id), secure WebView baseline, JNI engine present/absent behaviour, MainActivity startup smoke.
- **Privacy:** telemetry-disabled verification = manifest audit (permissions/backup/cleartext) + dependency policy review + the dynamic procedure in [NETWORK_AUDIT.md](NETWORK_AUDIT.md); tracker blocking = Rust vectors + on-device JNI test + dashboard counters; private-tab isolation = code-enforced non-recording plus documented profile-sharing limits (no test claims isolation WebView cannot provide).
- **Extensions:** manifest parsing (valid/MV3/missing fields/invalid patterns), match patterns, storage isolation + traversal-key rejection, dispatcher (storage.local, getManifest, tabs redaction, named errors for unsupported), install validation (MV3/background/size), lifecycle enable/disable/remove.

## Verification honesty (read before quoting results)

The 0.1.0 authoring environment had **no JDK, no Android SDK, and no Rust toolchain**, and outbound network was restricted to allow-listed hosts (GitHub/PyPI/npm), so `cargo test`, Gradle and instrumented tests **could not be executed there**. What *was* executed:

- `python3 tools/verify_filter_logic.py` — a line-by-line Python port of the matcher/engine algorithm with the same vectors as the Rust tests: **51 passed, 0 failed** (it caught and fixed one real bug during development: `host_of("about:blank")`).
- Static validation: TOML well-formedness (`Cargo.toml`, version catalog), XML well-formedness (16 files), source review passes.

The mirror harness is a development aid for toolchain-less environments. Passing it does **not** mean `cargo test` passed — Rust syntax/API errors (e.g. in `jni_bridge.rs`) can only be caught by compiling. CI (`.github/workflows/ci.yml`) runs the real suites on every push. Run 52253957983 (2026-12-28) was the first fully green run: `cargo test` (unit + integration), all-module JVM unit tests (`testDebugUnitTest`), `:app:assembleDebug` and the cargo-ndk arm64-v8a build all passed. Instrumented results additionally await a device run.

## Writing tests

- Mirror new Rust vectors into `tools/verify_filter_logic.py` in the same change.
- Keep pure logic Android-free so it lands in JVM tests, not instrumented ones.
- A test that cannot fail is worse than none (e.g. do not assert "blocking works" when the native lib may be absent — branch explicitly, as `RustFilterEngineInstrumentedTest` does).
- Privacy claims need an audit trail: code reference + test name in PRIVACY.md/NETWORK_AUDIT.md when you strengthen a claim.
