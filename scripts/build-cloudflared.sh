#!/usr/bin/env bash
set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
work="${SILLY_TUNNEL_BUILD_DIR:-$project/app/build/cloudflared}"
version=2026.11.2
checksum=e135894809a639d248f46636088ea8b659ed4d063be4873a541b2d9c2de36790
ndk="${SILLY_ANDROID_NDK:-${ANDROID_HOME:?Configure ANDROID_HOME}/ndk/28.2.13676358}"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC="$toolchain/aarch64-linux-android31-clang"
test -x "$CC"

mkdir -p "$work" "$project/app/src/main/jniLibs/arm64-v8a"
archive="$work/cloudflared-$version.tar.gz"
if [[ ! -f "$archive" ]]; then
    curl -fLsS --retry 2 "https://codeload.github.com/cloudflare/cloudflared/tar.gz/refs/tags/$version" -o "$archive.tmp"
    mv "$archive.tmp" "$archive"
fi
printf '%s  %s\n' "$checksum" "$archive" | sha256sum -c
tar -xf "$archive" -C "$work"

export GOTOOLCHAIN=local GOOS=android GOARCH=arm64 CGO_ENABLED=1
export GOMODCACHE="${GOMODCACHE:-$work/modcache}" GOCACHE="${GOCACHE:-$work/gocache}"
cd "$work/cloudflared-$version"
output="$work/libcloudflared.so"
go build -p 4 -buildvcs=false -trimpath -ldflags "-s -w -linkmode=external -X main.Version=$version" -o "$output" ./cmd/cloudflared
"$toolchain/llvm-readelf" -h "$output" | grep 'AArch64'
"$toolchain/llvm-readelf" -l "$output" | grep '/system/bin/linker64'
install -m 755 "$output" "$project/app/src/main/jniLibs/arm64-v8a/libcloudflared.so"
