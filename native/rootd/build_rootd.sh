#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
SRC_FILE="$SCRIPT_DIR/src/meta_rootd.c"
BUILD_DIR="$SCRIPT_DIR/build"
ASSETS_BIN_ROOT="$REPO_ROOT/app/src/main/assets/bin"

resolve_ndk() {
  for cand in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${NDK_HOME:-}"; do
    if [ -n "$cand" ] && [ -d "$cand/toolchains/llvm/prebuilt" ]; then
      echo "$cand"
      return 0
    fi
  done
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    if [ -n "$sdk" ] && [ -d "$sdk/ndk" ]; then
      local newest
      newest="$(ls -1 "$sdk/ndk" | sort -V | tail -n 1)"
      if [ -n "$newest" ] && [ -d "$sdk/ndk/$newest/toolchains/llvm/prebuilt" ]; then
        echo "$sdk/ndk/$newest"
        return 0
      fi
    fi
  done
  echo "Android NDK r27+ not found." >&2
  return 1
}

NDK_ROOT="$(resolve_ndk)"
HOST_TAG="$(ls -1 "$NDK_ROOT/toolchains/llvm/prebuilt" | head -n 1)"
LLVM_BIN="$NDK_ROOT/toolchains/llvm/prebuilt/$HOST_TAG/bin"
STRIP_BIN="$LLVM_BIN/llvm-strip"

mkdir -p "$BUILD_DIR" "$ASSETS_BIN_ROOT/arm64-v8a" "$ASSETS_BIN_ROOT/armeabi-v7a"

build_one() {
  local abi="$1"
  local compiler="$2"
  shift 2
  local out_bin="$ASSETS_BIN_ROOT/$abi/meta_rootd"
  echo "[meta_rootd] Building $abi ..."
  "$LLVM_BIN/$compiler" \
    -std=c11 -Os -fPIE -pie -Wall -Wextra -Werror -pthread \
    -Wl,-z,relro,-z,now -Wl,--gc-sections -ffunction-sections -fdata-sections \
    "$@" -o "$out_bin" "$SRC_FILE"
  "$STRIP_BIN" --strip-all "$out_bin"
}

build_one arm64-v8a aarch64-linux-android26-clang -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
build_one armeabi-v7a armv7a-linux-androideabi26-clang -mthumb

hash_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

ARM64_BIN="$ASSETS_BIN_ROOT/arm64-v8a/meta_rootd"
ARMV7_BIN="$ASSETS_BIN_ROOT/armeabi-v7a/meta_rootd"
ARM64_SHA="$(hash_file "$ARM64_BIN")"
ARMV7_SHA="$(hash_file "$ARMV7_BIN")"
ARM64_SIZE="$(wc -c < "$ARM64_BIN" | tr -d ' ')"
ARMV7_SIZE="$(wc -c < "$ARMV7_BIN" | tr -d ' ')"

cat > "$BUILD_DIR/rootd_sha256.properties" <<EOF
arm64_sha256=$ARM64_SHA
arm64_size=$ARM64_SIZE
armv7_sha256=$ARMV7_SHA
armv7_size=$ARMV7_SIZE
EOF
cp "$BUILD_DIR/rootd_sha256.properties" "$ASSETS_BIN_ROOT/rootd_sha256.properties"
echo "[meta_rootd] arm64-v8a: ${ARM64_SIZE}B sha256=${ARM64_SHA}"
echo "[meta_rootd] armeabi-v7a: ${ARMV7_SIZE}B sha256=${ARMV7_SHA}"
