# Building LWMade Browser

## Development environment

| Tool | Version | Purpose |
|---|---|---|
| JDK | 17 (Temurin/Adoptium recommended) | Gradle + Android toolchain |
| Gradle | 8.9 (wrapper committed: `./gradlew`) | Build system |
| Android SDK | platform 35, build-tools 35 | `compileSdk/targetSdk 35` |
| Android NDK | 27.x recommended | Rust Android cross-compile |
| Rust | stable (recent; edition 2021 crates) | `rust-core` engine + its tests |
| `cargo-ndk` | latest (`cargo install cargo-ndk`) | Rust → Android `.so` packaging |
| Git | any recent | Sources |

Set `ANDROID_HOME` (or `sdk.dir` in a git-ignored `local.properties`) and, for the Rust step, `ANDROID_NDK_HOME`.

## Android SDK requirements

- minSdk **26** (Android 8.0), target/compile SDK **35**.
- Install via Android Studio's SDK Manager or `sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;27.x"`.

## Rust toolchain

```bash
# https://rustup.rs
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
```

`rust-core` depends only on `jni` and `regex` from crates.io; the first build downloads them.

## Debug builds (fastest path, no Rust)

```bash
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

The APK installs and runs, but the filter engine reports **unavailable** in the privacy dashboard (no `liblwmade_core.so` bundled) — UI/storage/navigation all work; blocking does not. This is intentional and visible, never faked.

Run the JVM tests without a device:

```bash
./gradlew testDebugUnitTest        # all modules' unit tests
cargo test --manifest-path rust-core/Cargo.toml
python3 tools/verify_filter_logic.py   # toolchain-free mirror check (supplementary)
```

## With the Rust engine (real blocking)

```bash
./rust-core/build-android.sh       # or: ./gradlew buildRustCore
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

`build-android.sh` locates the NDK (`ANDROID_NDK_HOME`, else newest `$ANDROID_HOME/ndk/*`), ensures the three Rust targets, and runs `cargo ndk` for `arm64-v8a`, `armeabi-v7a`, `x86_64` into `app/src/main/jniLibs/` (git-ignored). Re-run it whenever Rust code changes; Gradle then packages the `.so` files automatically. On-device JNI verification: `./gradlew :privacy:connectedAndroidTest`.

## Release builds

```bash
./rust-core/build-android.sh
./gradlew :app:assembleRelease      # R8 minify + shrinkResources; JNI class kept via proguard-rules.pro
# app/build/outputs/apk/release/app-release-unsigned.apk — sign with your key:
$ANDROID_HOME/build-tools/35.0.0/apksigner sign --ks <your-keystore> app/build/outputs/apk/release/app-release-unsigned.apk
```

Keystore credentials are never committed; pass them via environment/gradle properties on your machine or CI secrets.

## APK generation summary

| Variant | Command | Native engine |
|---|---|---|
| Debug, UI-only | `./gradlew :app:assembleDebug` | absent (reported unavailable) |
| Debug, full | `gradle buildRustCore && ./gradlew :app:assembleDebug` | arm64-v8a/armeabi-v7a/x86_64 |
| Release, full | same + `:app:assembleRelease` + apksigner | yes, minified |

## Tests

See [docs/TESTING.md](docs/TESTING.md) for the full matrix: Rust (`cargo test`), JVM unit tests (`testDebugUnitTest`), instrumented tests (`connectedAndroidTest`, need device/emulator), privacy audit tests, and the Python mirror harness. **Do not report a suite as passing unless you ran it there.**

## Troubleshooting

- **`cargo-ndk` not found / NDK missing** — install per above; the script prints the exact missing piece and exits non-zero rather than producing a broken APK.
- **Filter engine unavailable in-app** — the APK was built without `jniLibs`; run the Rust step and rebuild. Check `app/src/main/jniLibs/*/liblwmade_core.so` exists before assembling.
- **`Unsupported class file major version`** — Gradle 8.9 needs JDK 17+; check `java -version`.
- **SDK location not found** — set `ANDROID_HOME` or write `sdk.dir=` in `local.properties` (git-ignored).
- **WebView provider missing/ancient on emulator** — install/update "Android System WebView" (or use a Google-APIs emulator image); the About screen shows the detected provider version.
- **R8 removed the JNI entry points (release only)** — `app/proguard-rules.pro` keeps `RustFilterEngine` native methods; if you rename that class, update the rule and the Rust symbol names together.
- **Filter list download fails in-app** — lists are HTTPS-only with a 12 MB cap; check the URL in the privacy dashboard (some lists redirect — redirects are followed).
