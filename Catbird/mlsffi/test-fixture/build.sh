#!/usr/bin/env bash
# Compile the additional constructor into a separately named test library.
set -euo pipefail
mode="${1:?usage: build.sh host|android [destination-directory]}"
here="$(cd "$(dirname "$0")" && pwd)"
sdk="$(cd "${CATBIRD_MLS_DIR:-$here/../../../../catbird-mls}" && pwd)"
work="$here/../../build/mls-protocol-fixture/$mode"
mkdir -p "$work/src"
cp "$here/src/lib.rs" "$work/src/lib.rs"
cp "$sdk/Cargo.lock" "$work/Cargo.lock"
python3 - "$here/Cargo.toml.in" "$work/Cargo.toml" "$sdk" <<'PY'
import json, pathlib, sys
template, out, sdk = sys.argv[1:]
pathlib.Path(out).write_text(pathlib.Path(template).read_text().replace("@SDK_PATH@", json.dumps(sdk)))
PY
export CMAKE_POLICY_VERSION_MINIMUM=3.5
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$work/target}"
cd "$sdk"
case "$mode" in
host)
    export CARGO_PROFILE_DEV_DEBUG=0 CARGO_PROFILE_DEV_INCREMENTAL=false
    cargo build --manifest-path "$work/Cargo.toml"
    if [[ "$(uname)" == Darwin ]]; then extension=dylib; else extension=so; fi
    lib="$CARGO_TARGET_DIR/debug/libcatbird_android_fixture.$extension"
    ;;
android)
    android_sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
    ndk="${ANDROID_NDK_HOME:-$android_sdk/ndk/30.0.16248370}"
    toolchain="$(find "$ndk/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -1)/bin"
    export ANDROID_NDK_HOME="$ndk" ANDROID_NDK_ROOT="$ndk" PATH="$toolchain:$PATH"
    target=aarch64-linux-android
    cc="$toolchain/aarch64-linux-android21-clang"
    export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$cc"
    env "CC_$target=$cc" "CC_aarch64_linux_android=$cc" \
        "CXX_$target=$cc++" "CXX_aarch64_linux_android=$cc++" \
        "AR_$target=$toolchain/llvm-ar" "AR_aarch64_linux_android=$toolchain/llvm-ar" \
        "RANLIB_$target=$toolchain/llvm-ranlib" "RANLIB_aarch64_linux_android=$toolchain/llvm-ranlib" \
        cargo rustc --manifest-path "$work/Cargo.toml" --release --target "$target" --lib -- \
            -C "link-arg=$("$cc" -print-libgcc-file-name)" -C link-arg=-Wl,-z,defs
    lib="$CARGO_TARGET_DIR/$target/release/libcatbird_android_fixture.so"
    ;;
*) echo "Unknown fixture test platform: $mode" >&2; exit 1 ;;
esac
destination="${2:-$work/lib}"
mkdir -p "$destination"
output="$destination/$(basename "$lib")"
staged="$(mktemp "$destination/.catbird-fixture.XXXXXX")"
trap 'rm -f "$staged"' EXIT
cp "$lib" "$staged"
if [[ "$mode" == android ]]; then "$toolchain/llvm-strip" --strip-debug "$staged"; fi
mv -f "$staged" "$output"
