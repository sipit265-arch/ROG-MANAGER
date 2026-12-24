#!/bin/sh
# ROG MANAGER — Automated Android NDK build script for native/cpu_gpu_spoof (arm64-v8a).
# Usage:
#   ANDROID_NDK_HOME=/path/to/ndk sh native/cpu_gpu_spoof/build-ndk.sh [none|shadowhook|dobby]
set -eu

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
BUILD_DIR="${BUILD_DIR:-$SCRIPT_DIR/build-arm64}"
OUT_DIR="${OUT_DIR:-$SCRIPT_DIR/output/zygisk}"
HOOK_ENGINE="${1:-none}"
API_LEVEL="${ANDROID_API:-29}"

NDK="${ANDROID_NDK_HOME:-${NDK_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
    echo "ERROR: ANDROID_NDK_HOME is not set or does not exist."
    echo "Export ANDROID_NDK_HOME=/path/to/android-ndk before running this script."
    exit 1
fi

TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
if [ ! -f "$TOOLCHAIN" ]; then
    echo "ERROR: CMake Android toolchain not found at: $TOOLCHAIN"
    exit 1
fi

if ! command -v cmake >/dev/null 2>&1; then
    echo "ERROR: cmake not found. Install cmake first."
    exit 1
fi

if [ ! -f "$SCRIPT_DIR/third_party/zygisk.hpp" ]; then
    echo "NOTICE: $SCRIPT_DIR/third_party/zygisk.hpp not found."
    echo "Building syntax/stub target without Zygisk registration."
    echo "To build a loadable Zygisk module, place zygisk.hpp into native/cpu_gpu_spoof/third_party/."
fi

EXTRA_FLAGS=""
case "$HOOK_ENGINE" in
    none)       ;;
    shadowhook) EXTRA_FLAGS="-DROG_WITH_SHADOWHOOK=1" ;;
    dobby)      EXTRA_FLAGS="-DROG_WITH_DOBBY=1" ;;
    *)
        echo "ERROR: Unknown hook engine '$HOOK_ENGINE' (expected: none|shadowhook|dobby)"
        exit 2
        ;;
esac

mkdir -p "$BUILD_DIR" "$OUT_DIR"

cmake -S "$SCRIPT_DIR" -B "$BUILD_DIR" \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM="android-$API_LEVEL" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_CXX_FLAGS="$EXTRA_FLAGS"

cmake --build "$BUILD_DIR" --config Release -j"$(nproc 2>/dev/null || echo 4)"

SO_SRC="$BUILD_DIR/librog_cpu_gpu_spoof.so"
if [ -f "$SO_SRC" ]; then
    cp -f "$SO_SRC" "$OUT_DIR/arm64-v8a.so"
    echo "OK: Built $OUT_DIR/arm64-v8a.so"
    sha256sum "$OUT_DIR/arm64-v8a.so" 2>/dev/null || true
else
    echo "ERROR: Expected output not found: $SO_SRC"
    exit 1
fi
