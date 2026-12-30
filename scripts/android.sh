#!/usr/bin/env bash
# Compile le cœur Rust pour Android et génère le code Kotlin.
# Demande ANDROID_HOME, un NDK et cargo-ndk.
set -euo pipefail
cd "$(dirname "$0")/.."
scripts/bindings.sh kotlin android/app/src/main/java
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 26 \
  -o android/app/src/main/jniLibs build --release -p tempomoi-ffi
