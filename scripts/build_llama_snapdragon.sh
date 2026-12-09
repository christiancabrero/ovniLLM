#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="$ROOT_DIR/third_party/llama.cpp"

if [ ! -d "$LLAMA_DIR" ]; then
  echo "Cloning ggml-org/llama.cpp..."
  mkdir -p "$ROOT_DIR/third_party"
  git clone --depth 1 https://github.com/ggml-org/llama.cpp.git "$LLAMA_DIR"
fi

cp "$LLAMA_DIR/docs/backend/snapdragon/CMakeUserPresets.json" "$LLAMA_DIR/CMakeUserPresets.json"

docker run --rm --platform linux/amd64 \
  -v "$LLAMA_DIR:/workspace" \
  -w /workspace \
  ghcr.io/snapdragon-toolchain/arm64-android:v0.8 \
  bash -c '
    set -e
    cmake --preset arm64-android-snapdragon-release -B build-snapdragon \
      -DBUILD_SHARED_LIBS=ON \
      -DGGML_BACKEND_DL=ON \
      -DLLAMA_BUILD_TESTS=OFF \
      -DLLAMA_BUILD_EXAMPLES=OFF \
      -DLLAMA_BUILD_SERVER=ON \
      -DLLAMA_OPENSSL=OFF
    cmake --build build-snapdragon -j$(nproc) --target llama ggml ggml-cpu ggml-opencl ggml-hexagon llama-bench llama-completion llama-server
    cmake --install build-snapdragon --prefix pkg-android/llama.cpp
  '

"$ROOT_DIR/scripts/sync_prebuilt_libs.sh"
