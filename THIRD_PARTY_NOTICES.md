# Third-party notices

This file lists the third-party software included in LWMade Browser, together with license and credit information. LWMade Browser itself is free software under the GNU General Public License version 3.0. See [LICENSE](LICENSE).

## Rust crates

These crates are compiled into `liblwmade_core.so` (see `rust-core/Cargo.toml`).

| Crate | Version used | License |
|---|---|---|
| `jni` | 0.21 | MIT |
| `regex` | 1.x | MIT or Apache License 2.0 (dual licensed) |

The `jni` crate provides the JNI bindings between Kotlin and the Rust engine. The `regex` crate is used for regex filter rules.

## Android and Kotlin libraries

These libraries come from the AndroidX and Kotlin projects and are licensed under the Apache License 2.0, unless noted otherwise. Versions are pinned in `gradle/libs.versions.toml`.

- AndroidX Core (`core-ktx`), Activity Compose, Lifecycle, DataStore Preferences and DocumentFile.
- Jetpack Compose: UI, UI Graphics, Material 3, Material Icons Core, UI Tooling and UI Test (test only).
- Kotlin standard library and kotlinx-coroutines (JetBrains).

The Material icons in `material-icons-core` are from Google's Material Symbols set, Apache License 2.0. The launcher icon shield in `app/src/main/res/drawable/ic_launcher_foreground.xml` is based on the Material shield icon, also Apache License 2.0.

## Test-only dependencies

These are used by the test suites and are not shipped in the release APK.

| Library | License |
|---|---|
| JUnit 4 | Eclipse Public License 1.0 |
| AndroidX Test (JUnit runner, Espresso) | Apache License 2.0 |
| org.json (`org.json:json`) | JSON License, by JSON.org |

## Build tooling

The Gradle wrapper (Gradle 8.9) is included under the Apache License 2.0.

## Evaluated, not included

- Brave's `adblock-rust` (Mozilla Public License 2.0) was evaluated for the filter engine. It is not bundled in this release. The evaluation and the reasons for deferring it are in [docs/adr/0002-adblock-rust-evaluation.md](docs/adr/0002-adblock-rust-evaluation.md).
- No filter list content is redistributed with the app. EasyList, EasyPrivacy and the other lists suggested in the privacy dashboard are fetched from their publishers only when you add them yourself.
