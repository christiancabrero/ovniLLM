#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="$ROOT_DIR/third_party/llama.cpp"
BUILD_BIN="$LLAMA_DIR/build-snapdragon/bin"
BUILD_HTP="$LLAMA_DIR/build-snapdragon/ggml/src/ggml-hexagon"
JNILIBS_DIR="$ROOT_DIR/android/app/src/main/jniLibs/arm64-v8a"
PREBUILT_INC="$ROOT_DIR/android/app/src/main/cpp/prebuilt/include"

mkdir -p "$JNILIBS_DIR" "$PREBUILT_INC"

for f in \
  libllama.so \
  libggml.so \
  libggml-base.so \
  libggml-cpu.so \
  libggml-opencl.so \
  libggml-hexagon.so; do
  if [ -f "$BUILD_BIN/$f" ]; then
    cp -f "$BUILD_BIN/$f" "$JNILIBS_DIR/$f"
    echo "Copied $f"
  else
    echo "WARNING: missing $BUILD_BIN/$f"
  fi
done

for v in v73 v75 v79 v81; do
  f="libggml-htp-${v}.so"
  if [ -f "$BUILD_HTP/$f" ]; then
    cp -f "$BUILD_HTP/$f" "$JNILIBS_DIR/$f"
    echo "Copied $f"
  fi
done

cp -f "$LLAMA_DIR/include/"*.h "$PREBUILT_INC/"
cp -f "$LLAMA_DIR/ggml/include/"*.h "$PREBUILT_INC/"
echo "Synced headers and libs:"
ls -lh "$JNILIBS_DIR"
