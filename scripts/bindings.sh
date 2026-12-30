#!/usr/bin/env bash
# Génère le code Swift ou Kotlin : scripts/bindings.sh swift|kotlin DOSSIER
set -euo pipefail
language=$1
out=$(mkdir -p "$2" && cd "$2" && pwd)
cd "$(dirname "$0")/.."
cargo build -p tempomoi-ffi
lib=target/debug/libtempomoi_ffi.so
[ -f "$lib" ] || lib=target/debug/libtempomoi_ffi.dylib
cargo run -q -p tempomoi-ffi --features bindgen --bin uniffi-bindgen -- \
  generate --library "$lib" --language "$language" --out-dir "$out" --no-format
