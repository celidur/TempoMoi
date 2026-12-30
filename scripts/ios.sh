#!/usr/bin/env bash
# Compile le cœur Rust pour iPhone et simulateur, puis crée ios/TempoMoiCore.xcframework.
# Demande un Mac avec Xcode.
set -euo pipefail
cd "$(dirname "$0")/.."
export IPHONEOS_DEPLOYMENT_TARGET=17.0
# Sans les verrous pour disques réseau, SQLite n'appelle plus statfs, qu'Apple demande de justifier.
export LIBSQLITE3_FLAGS="-DSQLITE_ENABLE_LOCKING_STYLE=0"
scripts/bindings.sh swift ios/Generated
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
cargo build --release -p tempomoi-ffi --target aarch64-apple-ios
cargo build --release -p tempomoi-ffi --target aarch64-apple-ios-sim
headers=ios/Generated/include
mkdir -p "$headers"
mv ios/Generated/tempomoi_ffiFFI.h "$headers/"
mv ios/Generated/tempomoi_ffiFFI.modulemap "$headers/module.modulemap"
rm -rf ios/TempoMoiCore.xcframework
xcodebuild -create-xcframework \
  -library target/aarch64-apple-ios/release/libtempomoi_ffi.a -headers "$headers" \
  -library target/aarch64-apple-ios-sim/release/libtempomoi_ffi.a -headers "$headers" \
  -output ios/TempoMoiCore.xcframework
