#!/usr/bin/env bash
# Rebuilds the TTS voice model that was split to fit the upload limit.
set -euo pipefail
cd "$(dirname "$0")/.."
T=app/src/main/assets/tts/hi_IN-rohan
if [ ! -d "$T/espeak-ng-data" ]; then
  for f in "$T/espeak.tar.gz.chunk1" "$T/espeak.tar.gz.chunk2" "$T/espeak.tar.gz.chunk3"; do [ -f "$f" ] || { echo "MISSING $f - extract all 5 parts"; exit 1; }; done
  cat "$T/espeak.tar.gz.chunk1" "$T/espeak.tar.gz.chunk2" "$T/espeak.tar.gz.chunk3" > "$T/espeak.tar.gz"
  echo "c918a111abed3492283647609d119bb3a1b98cb45878de94c203de6177146fb2  $T/espeak.tar.gz" | sha256sum -c -
  tar -xzf "$T/espeak.tar.gz" -C "$T"
  rm "$T/espeak.tar.gz" "$T/espeak.tar.gz.chunk1" "$T/espeak.tar.gz.chunk2" "$T/espeak.tar.gz.chunk3"
  echo "voice data restored"
fi
M=app/src/main/assets/tts/hi_IN-rohan/model.onnx
[ -f "$M" ] && echo "model.onnx already present" && exit 0
for f in "$M.chunk1" "$M.chunk2" "$M.chunk3"; do [ -f "$f" ] || { echo "MISSING $f - extract all 5 parts"; exit 1; }; done
cat "$M.chunk1" "$M.chunk2" "$M.chunk3" > "$M.tmp"
echo "4f2dc5324c762fc676eb65be30b79b65c91848f47c3697ff86de69f3315c5da6  $M.tmp" | sha256sum -c -
mv "$M.tmp" "$M"
rm "$M.chunk1" "$M.chunk2" "$M.chunk3"
echo "model.onnx joined and verified"
