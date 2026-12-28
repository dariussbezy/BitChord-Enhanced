#!/usr/bin/env bash
# Makes the four files the app writes lyrics with, and fails unless each is the
# one whose SHA-256 the app checks (AutomixModelStore.swift).
#
# usage: make.sh <folder>      needs python3 with the packages in requirements.txt
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:?usage: make.sh <folder>}"
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
for size in small turbo; do
  curl -fsSL --retry 4 --retry-all-errors \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-$size.tar.bz2" |
    tar xj -C "$work" --wildcards '*-encoder.int8.onnx' '*-decoder.int8.onnx'
  from="$work/sherpa-onnx-whisper-$size/$size"
  python3 "$here/rebuild.py" "$from-encoder.int8.onnx" "$from-decoder.int8.onnx" "$work/writer-$size"
  mv "$work/writer-$size-encoder.rten" "$work/writer-$size-decoder.rten" "$out/"
  rm -rf "$work/sherpa-onnx-whisper-$size"
done
cp "$here/LICENSES.txt" "$out/"
store="$here/../../AppleApp/Sources/PlaybackSession/AutomixModelStore.swift"
cd "$out"
sha256sum writer-*.rten | tee SHA256SUMS.txt
while read -r sum name; do
  grep -A2 "\"$name\"" "$store" | grep -q "\"$sum\"" || { echo "$name is not the file the app asks for" >&2; exit 1; }
done < SHA256SUMS.txt
