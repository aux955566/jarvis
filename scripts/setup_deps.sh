#!/usr/bin/env bash
# Fetches the native dependencies that are not shipped in the source zip.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p thirdparty/sherpa-onnx
bash scripts/join_parts.sh

[ -d thirdparty/llama.cpp ] || git clone --depth 1 --branch b13721 https://github.com/ggml-org/llama.cpp.git thirdparty/llama.cpp
[ -d thirdparty/whisper.cpp ] || git clone --depth 1 --branch v1.9.6 https://github.com/ggml-org/whisper.cpp.git thirdparty/whisper.cpp

AAR=thirdparty/sherpa-onnx/sherpa-onnx-2.0.4.aar
BASE=https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4
if [ ! -s "$AAR" ]; then
  curl -fL -o "$AAR.part" "$BASE/sherpa-onnx-2.0.4.aar" ||
  curl -fL -o "$AAR.part" "$BASE/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"
  mv "$AAR.part" "$AAR"
fi

for f in encoder.int8.onnx decoder.onnx joiner.int8.onnx tokens.txt keywords.txt; do
  [ -s "app/src/main/assets/kws/$f" ] || echo "WARNING: assets/kws/$f missing - 'Hey JARVIS' wake word will not work (mic button still works)."
done
echo "Dependencies ready. Now run: ./gradlew assembleDebug"
