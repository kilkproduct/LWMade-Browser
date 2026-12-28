# ADR-0003: Minimal JNI boundary (jni crate, eight functions)

Status: Accepted (0.1.0)

## Context
Spec §3: Rust for filtering/privacy rules via a "small and well-defined" Kotlin/Rust boundary; Android-specific work stays in Kotlin.

## Decision
- The `jni` crate (0.21) with a single bridge file (`rust-core/src/jni_bridge.rs`) exporting ten `Java_com_lwmade_browser_privacy_RustFilterEngine_native*` functions (create/destroy/loadRules/check/ruleCount/three counters/resetStats/clear). No callbacks into Kotlin, no Java object retention, no global VM handles.
- Handles are boxed-engine pointers passed as `jlong`; Kotlin serialises calls on one lock.
- Every entry point is `catch_unwind`-guarded; null handles and bad input return safe defaults (allow/empty), and the *unavailable* state is surfaced to the user rather than hidden.
- All filtering logic lives in plain Rust (`engine`/`parser`/`rule`) testable without the JVM; JNI is marshalling only.

## Alternatives rejected
- Hand-rolled JNIEnv function-table FFI: error-prone, large unsafe surface for zero benefit.
- Per-request JNI the other direction (Rust calling Kotlin for storage): storage is Android's job; files/DataStore stay Kotlin-side.
- Passing entire rule databases per check: allocation churn on the intercept path.

## Consequences
The contract table in `../ARCHITECTURE.md` is the whole surface; changing it requires editing both files (named together in each file's header) and both test suites (Rust unit tests + Kotlin code-mapping tests + on-device JNI test).
