#!/usr/bin/env bash
set -euo pipefail

# Deploy Hexagon-enabled llama-server + shared libs + launcher script to /sdcard/Download/Fold4Server/
# so both Termux (copied to ~/fold4-server/) and ADB / Wireless Debugging shell can run large MoE models
# and serve Fold4 MoE LLM locally over http://127.0.0.1:8080.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BIN_DIR="$ROOT_DIR/third_party/llama.cpp/build-snapdragon/bin"
JNI_DIR="$ROOT_DIR/android/app/src/main/jniLibs/arm64-v8a"
SERIAL="${1:-}"
ADB_CMD=(adb)
if [ -n "$SERIAL" ]; then
  ADB_CMD=(adb -s "$SERIAL")
fi

TMP_STAGE="$(mktemp -d)"
trap 'rm -rf "$TMP_STAGE"' EXIT

cp "$BIN_DIR/llama-server" "$TMP_STAGE/"
cp "$BIN_DIR/libllama-server-impl.so" "$TMP_STAGE/" 2>/dev/null || true
cp "$BIN_DIR/libllama-common.so" "$TMP_STAGE/"
cp "$BIN_DIR/libmtmd.so" "$TMP_STAGE/" 2>/dev/null || true
cp "$JNI_DIR"/*.so "$TMP_STAGE/"

cat << 'EOF' > "$TMP_STAGE/start_server.sh"
#!/system/bin/sh
# Usage:
#   Termux (CPU, 0 MB DMA-BUF):
#     ~/fold4-server/start_server.sh cpu /path/to/model.gguf [port]
#   ADB / Wireless Debugging shell (Hexagon NPU v75 4x HTP, for 8-14 GB MoE models):
#     sh /sdcard/Download/Fold4Server/start_server.sh npu /path/to/model.gguf [port]

MODE="${1:-cpu}"
MODEL="${2:-/sdcard/Android/data/com.fold4llm.app/files/models/granite-4.0-h-tiny-Q4_K_M.gguf}"
PORT="${3:-8080}"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
RUN_DIR="$SCRIPT_DIR"

# /sdcard is mounted noexec on Android: if invoked from /sdcard via ADB shell, stage into /data/local/tmp/fold4-server
case "$SCRIPT_DIR" in
  /sdcard/*|/storage/*)
    RUN_DIR="/data/local/tmp/fold4-server"
    mkdir -p "$RUN_DIR"
    cp "$SCRIPT_DIR"/* "$RUN_DIR/"
    chmod +x "$RUN_DIR/llama-server" "$RUN_DIR/start_server.sh"
    ;;
esac

export LD_LIBRARY_PATH="$RUN_DIR:/vendor/lib64:/system/lib64"
export ADSP_LIBRARY_PATH="$RUN_DIR;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp"
export CDSP_LIBRARY_PATH="$RUN_DIR;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"

echo "Starting Fold4 local llama-server (mode=$MODE, port=$PORT)..."
echo "Model: $MODEL"

if [ "$MODE" = "npu" ]; then
  export GGML_HEXAGON_DEVICES="HTP0:0,HTP0:1,HTP0:2,HTP0:3"
  exec "$RUN_DIR/llama-server" \
    -m "$MODEL" \
    --host 127.0.0.1 --port "$PORT" \
    -np 1 -c 2048 -b 256 -ub 128 -t 4 -C 0x9c \
    -ngl 99 -sm layer --no-host \
    --jinja
else
  exec "$RUN_DIR/llama-server" \
    -m "$MODEL" \
    --host 127.0.0.1 --port "$PORT" \
    -np 1 -c 2048 -b 256 -ub 128 -t 4 -C 0x9c \
    -dev none -ngl 0 -fa off \
    --jinja
fi
EOF
chmod +x "$TMP_STAGE/start_server.sh"

"${ADB_CMD[@]}" shell "mkdir -p /sdcard/Download/Fold4Server"
"${ADB_CMD[@]}" push "$TMP_STAGE"/* /sdcard/Download/Fold4Server/
echo "Deployed Fold4Server bundle to /sdcard/Download/Fold4Server/"
