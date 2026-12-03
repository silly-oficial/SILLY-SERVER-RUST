#!/usr/bin/env bash
set -euo pipefail
project="$(cd "$(dirname "$0")/.." && pwd)"
ndk="${SILLY_ANDROID_NDK:-${ANDROID_HOME:?Configure ANDROID_HOME}/ndk/28.2.13676358}"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$toolchain/aarch64-linux-android31-clang"
export CC_aarch64_linux_android="$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
export AR_aarch64_linux_android="$toolchain/llvm-ar"
test -x "$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
cd "$project/rust"
rustup target add aarch64-linux-android
cargo build --release --target aarch64-linux-android
out="$project/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
install -m 644 target/aarch64-linux-android/release/libsilly_server.so "$out/libsilly_server.so"
"$toolchain/llvm-readelf" -h "$out/libsilly_server.so" | grep AArch64
"$toolchain/llvm-readelf" --dyn-syms --wide "$out/libsilly_server.so" | grep Java_baby_silly_server_NativeBridge_start
