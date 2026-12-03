#!/usr/bin/env bash
set -euo pipefail
project="$(cd "$(dirname "$0")/.." && pwd)"
ndk="${SILLY_ANDROID_NDK:-${ANDROID_HOME:?Configure ANDROID_HOME}/ndk/28.2.13676358}"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
abi="${SILLY_ANDROID_ABI:-arm64-v8a}"
case "$abi" in
  arm64-v8a) target=aarch64-linux-android; machine=AArch64 ;;
  x86_64) target=x86_64-linux-android; machine='Advanced Micro Devices X86-64' ;;
  *) echo "ABI inválida: $abi" >&2; exit 1 ;;
esac
suffix="${target//-/_}"
upper="${suffix^^}"
linker="$toolchain/${target}31-clang"
test -x "$linker"
export "CARGO_TARGET_${upper}_LINKER=$linker"
export "CC_$suffix=$linker"
export "AR_$suffix=$toolchain/llvm-ar"
cd "$project/rust"
rustup target add "$target"
cargo build --release --target "$target"
out="$project/app/src/main/jniLibs/$abi"
mkdir -p "$out"
install -m 644 "target/$target/release/libsilly_server.so" "$out/libsilly_server.so"
"$toolchain/llvm-readelf" -h "$out/libsilly_server.so" | grep -F "$machine"
"$toolchain/llvm-readelf" --dyn-syms --wide "$out/libsilly_server.so" | grep Java_baby_silly_server_NativeBridge_start
