# ADR-0001: Gradle multi-module layout

Status: Accepted (0.1.0)

## Context
Spec §4 prescribes packages/modules `app/`, `ui/`, `browser/`, `privacy/`, `extensions/`, `storage/`, `rust-core/`, `docs/` and allows justified deviations.

## Decision
One Gradle module per prescribed area (`:app`, `:ui`, `:browser`, `:privacy`, `:extensions`, `:storage`) at the repository root, plus `rust-core/` as a Cargo crate and `docs/`. Dependency direction: app → ui → browser/extensions → privacy, browser → storage (exposed via `api` so ui/app see repositories). Pure-logic files avoid Android types to stay JVM-testable.

## Consequences
- Clear ownership and acyclic dependencies; privacy stays a leaf so the JNI contract cannot grow Android-service tendrils.
- Six small `build.gradle.kts` files and per-module manifests — boilerplate accepted in exchange for enforced boundaries.
- `rust-core` builds outside Gradle (`cargo-ndk` script) because Gradle native builds would need extra plugins/toolchain coupling for one crate.
