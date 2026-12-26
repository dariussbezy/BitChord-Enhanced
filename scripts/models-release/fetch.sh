#!/usr/bin/env bash
# Fetches the app's five models from where they were first published into a
# folder, with their licences, and fails unless every one is the file whose
# SHA-256 the app checks (AutomixModelStore.swift).
#
# usage: fetch.sh <folder>
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:?usage: fetch.sh <folder>}"
mkdir -p "$out"

apple=https://github.com/bagumamartin/BitChord/releases/download
get() { curl -fsSL --retry 4 --retry-all-errors -o "$out/${1##*/}" "$1"; }
get "$apple/model-beat-this-final0-v1/beat_this_full_int8.onnx"
get "$apple/model-beat-this-final0-coreml-v2/beat_this_final0_coreml.aar"
get "$apple/model-umxhq-vocals-v1/vocals_umxhq_int8.onnx"
get "$apple/model-lyric-timing-v1/lyric_timing.aar"
get https://github.com/kushagrasinghx/BitChord/releases/download/v1.11.1/model_stems_scnet_q8.onnx

cp "$here/SHA256SUMS.txt" "$here/LICENSES.txt" "$out/"
cd "$out"
sha256sum --check --strict SHA256SUMS.txt
# The list itself has to be the app's.
store="$here/../../AppleApp/Sources/PlaybackSession/AutomixModelStore.swift"
while read -r sum name; do
  grep -q "sha256: \"$sum\"" "$store" || { echo "$name is not the file the app asks for" >&2; exit 1; }
done < SHA256SUMS.txt
