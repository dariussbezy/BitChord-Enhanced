#!/usr/bin/env bash
# Makes the file Android times the words of a lyric with, where there is no Core
# ML, and fails unless it is the one whose SHA-256 the app checks (Models.kt).
#
# usage: make.sh <folder>      needs python3 with the packages in requirements.txt
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:?usage: make.sh <folder>}"
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
ear=sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05
curl -fsSL --retry 4 --retry-all-errors "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$ear.tar.bz2" |
  tar xj -C "$work" "$ear/model.int8.onnx" "$ear/tokens.txt"
python3 "$here/rebuild.py" "$work/$ear/model.int8.onnx" "$work/$ear/tokens.txt" "$work/lyric-ear.rten"
mv "$work/lyric-ear.rten" "$out/"
cp "$here/LICENSES.txt" "$out/"
cd "$out"
sha256sum lyric-ear.rten | tee SHA256SUMS.txt
read -r sum _ < SHA256SUMS.txt
grep -q "\"$sum\"" "$here/../../android/app/src/main/java/com/bitchord/app/player/Models.kt" ||
  { echo "lyric-ear.rten is not the file the app asks for" >&2; exit 1; }
