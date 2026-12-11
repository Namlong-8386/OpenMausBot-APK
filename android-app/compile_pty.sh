#!/usr/bin/env bash
set -euo pipefail
NDK="${ANDROID_NDK_HOME:-/workspace/android-sdk/ndk/27.0.12077973}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
SRC="$(dirname "$0")/app/src/main/cpp/pty_jni.c"
OUT_BASE="$(dirname "$0")/app/src/main/jniLibs"

build_abi() {
  local abi="$1"
  local cc="$2"
  mkdir -p "$OUT_BASE/$abi"
  "$TOOLCHAIN/$cc" \
    -shared -fPIC -std=c11 -Wall -Wextra -Os \
    -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 \
    -llog \
    -o "$OUT_BASE/$abi/libopenmaus_pty.so" \
    "$SRC"
  echo "Built $OUT_BASE/$abi/libopenmaus_pty.so"
}

build_abi "arm64-v8a" "aarch64-linux-android24-clang"
build_abi "armeabi-v7a" "armv7a-linux-androideabi24-clang"
build_abi "x86_64" "x86_64-linux-android24-clang"
