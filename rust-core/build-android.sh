#!/usr/bin/env bash
# Builds rust-core for Android ABIs into app/src/main/jniLibs/.
# Prerequisites (see docs/BUILDING.md):
#   - Rust stable toolchain (rustup) with Android targets installed
#   - cargo-ndk:  cargo install cargo-ndk
#   - Android NDK (set ANDROID_NDK_HOME, or ANDROID_HOME with an ndk/ dir)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if ! command -v cargo >/dev/null 2>&1; then
    echo "error: cargo not found. Install Rust via https://rustup.rs" >&2
    exit 1
fi
if ! cargo ndk --version >/dev/null 2>&1; then
    echo "error: cargo-ndk not found. Install with: cargo install cargo-ndk" >&2
    exit 1
fi

# Locate the NDK: explicit env wins, otherwise pick the newest under $ANDROID_HOME/ndk.
if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -n "${ANDROID_HOME:-}" ] && [ -d "${ANDROID_HOME}/ndk" ]; then
    ANDROID_NDK_HOME="$(ls -1d "${ANDROID_HOME}"/ndk/* 2>/dev/null | sort | tail -n 1)"
    export ANDROID_NDK_HOME
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    echo "error: no NDK found. Set ANDROID_NDK_HOME or install an NDK under \$ANDROID_HOME/ndk" >&2
    exit 1
fi

# Ensure the Rust targets for our ABIs exist.
for target in aarch64-linux-android armv7-linux-androideabi x86_64-linux-android; do
    rustup target add "$target" >/dev/null 2>&1 || true
done

mkdir -p "$ROOT/app/src/main/jniLibs"
# cargo-ndk reads Cargo.toml from the current directory, so run it from
# rust-core/ and point -o back at the app's jniLibs.
(cd "$ROOT/rust-core" && cargo ndk \
    -t arm64-v8a -t armeabi-v7a -t x86_64 \
    -o "$ROOT/app/src/main/jniLibs" \
    build --release)

echo "Built Android libraries:"
find "$ROOT/app/src/main/jniLibs" -name 'liblwmade_core.so' -print
echo "Now run: ./gradlew assembleDebug"
