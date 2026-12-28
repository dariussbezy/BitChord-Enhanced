#!/usr/bin/env bash
# Builds native-core for Android and puts it where the app's build looks for it.
#
# usage: build-android-core.sh [abi…]      arm64-v8a by default; x86_64 for the emulator
# Needs rustup, CMake, Ninja and the NDK (ANDROID_NDK_HOME, or the newest one
# under ANDROID_HOME/ndk).
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$(find "$sdk/ndk" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1)"
fi
[ -d "${ANDROID_NDK_HOME:-}" ] || { echo "No Android NDK: set ANDROID_NDK_HOME" >&2; exit 1; }
export ANDROID_NDK_HOME
tools="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)"
# The SDK's CMake brings Ninja along, for a machine without its own.
command -v ninja >/dev/null || PATH="$(find "$sdk/cmake" -name ninja -type f 2>/dev/null | head -1 | xargs dirname):$PATH"
target_dir="${CARGO_TARGET_DIR:-$root/native-core/target}"

for abi in "${@:-arm64-v8a}"; do
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android ;;
    x86_64) triple=x86_64-linux-android ;;
    *) echo "No such ABI here: $abi" >&2; exit 1 ;;
  esac
  rustup target add "$triple" >/dev/null 2>&1 || true
  name="${triple//-/_}"
  upper="$(echo "$name" | tr '[:lower:]' '[:upper:]')"
  export "CC_$name=$tools/${triple}26-clang" "CXX_$name=$tools/${triple}26-clang++" "AR_$name=$tools/llvm-ar" \
    "RANLIB_$name=$tools/llvm-ranlib" "CARGO_TARGET_${upper}_LINKER=$tools/${triple}26-clang"
  # Android 15 may have pages of 16 KB, and a library laid out for 4 KB does not load there.
  (cd "$root/native-core" && CARGO_PROFILE_RELEASE_STRIP=symbols CARGO_PROFILE_RELEASE_LTO=fat CARGO_PROFILE_RELEASE_CODEGEN_UNITS=1 \
    cargo rustc --release --lib --crate-type cdylib --target "$triple" -- -C link-arg=-Wl,-z,max-page-size=16384)
  out="$root/AndroidApp/app/src/main/jniLibs/$abi"
  mkdir -p "$out"
  cp "$target_dir/$triple/release/libnative_core.so" "$out/"
  ls -l "$out/libnative_core.so"
done
